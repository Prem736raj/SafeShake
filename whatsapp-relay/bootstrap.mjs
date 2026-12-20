import { join } from 'node:path';
import { startupError } from './runtime-config.mjs';

// Client.initialize() does not bound initial page navigation. Keep a separate
// overall deadline, even with a longer login wait on a cold/slow host.
export const INITIALIZATION_LIMIT_MS = 180_000;
const AUTH_WAIT_MS = 90_000;

/**
 * Observe only boot progress and failure categories. Never inspect document
 * content, request bodies, URLs, console text, messages or login credentials.
 */
export function createBootstrap(library, chromePath, data) {
  let stage = 'chrome_launch';
  let networkFailure = '';
  let detach = () => {};
  const onLoad = () => { stage = 'web_loaded'; };
  function observeFailure(request) {
    const type = request.resourceType();
    if (type !== 'document' && type !== 'script') return;
    const reason = request.failure()?.errorText;
    // A navigation can legitimately cancel superseded resources.
    if (reason === 'net::ERR_ABORTED') return;
    const category = /^net::ERR_CERT_/.test(reason) ? 'tls'
      : reason === 'net::ERR_NAME_NOT_RESOLVED' ? 'dns'
      : reason === 'net::ERR_BLOCKED_BY_CLIENT' ? 'blocked' : 'network';
    networkFailure ||= type + '_' + category;
  }
  function observeResponse(response) {
    const status = response.status();
    if (!Number.isInteger(status) || status < 400 || status > 599) return;
    const type = response.request().resourceType();
    if (type === 'document' || type === 'script') networkFailure ||= type + '_http_' + status;
  }
  class RelayAuth extends library.LocalAuth {
    async afterBrowserInitialized() {
      await super.afterBrowserInitialized();
      detach();
      stage = 'web_navigation';
      networkFailure = '';
      const page = this.client.pupPage;
      page.once('load', onLoad);
      page.on('requestfailed', observeFailure);
      page.on('response', observeResponse);
      detach = () => {
        page.off('load', onLoad);
        page.off('requestfailed', observeFailure);
        page.off('response', observeResponse);
      };
    }
    async onAuthenticationNeeded() {
      stage = 'login_prompt';
      detach();
      return super.onAuthenticationNeeded();
    }
  }
  const client = new library.Client({
    authStrategy: new RelayAuth({ clientId: 'safeshake', dataPath: join(data, 'account') }),
    // whatsapp-web.js 1.34.8 otherwise forces a Mac Chrome 101 user agent,
    // overriding both the current browser version and host platform.
    userAgent: false,
    qrMaxRetries: 8, authTimeoutMs: AUTH_WAIT_MS, webVersionCache: { type: 'none' },
    puppeteer: { headless: true, executablePath: chromePath, timeout: 60_000 },
  });
  client.on('authenticated', () => { detach(); stage = 'sync'; });
  client.on('ready', () => { detach(); stage = 'ready'; });

  function diagnostic(error) {
    let phase = stage;
    // These two failures have distinct meanings in the pinned Client.inject().
    if (stage === 'web_loaded' && error === 'auth timeout') phase = 'web_runtime';
    if (stage === 'web_loaded' && error?.name === 'TimeoutError' &&
        /^Waiting failed:/.test(error.message)) phase = 'login_state';
    const issue = networkFailure ? ' resource=' + networkFailure : '';
    return 'phase=' + phase + issue + ' ' + (error ? startupError(error) : 'Overall initialization deadline exceeded.');
  }
  return { client, diagnostic, stopObserving: () => detach() };
}
