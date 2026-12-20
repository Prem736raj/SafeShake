import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { join } from 'node:path';
import library from 'whatsapp-web.js';
import { createBootstrap, INITIALIZATION_LIMIT_MS } from '../bootstrap.mjs';

// Instantiate the pinned Client to cover its option merging. Never initialize
// Chrome or invoke LocalAuth.beforeBrowserInitialized (which creates a profile).
function fixture() {
  const boot = createBootstrap(library, '/mock/chrome', '/mock/relay');
  const page = new EventEmitter();
  boot.client.pupPage = page;
  return { ...boot, page };
}

test('pinned Client preserves native Chrome identification and bounded login settings', () => {
  const { client, diagnostic } = fixture();
  assert.equal(client.options.userAgent, false);
  assert.equal(client.options.puppeteer.executablePath, '/mock/chrome');
  assert.equal(client.options.puppeteer.args, undefined);
  assert.equal(client.options.bypassCSP, false);
  assert.equal(client.options.authTimeoutMs, 90_000);
  assert.equal(client.options.webVersionCache.type, 'none');
  assert.ok(INITIALIZATION_LIMIT_MS > client.options.authTimeoutMs + client.options.puppeteer.timeout);
  assert.equal(client.authStrategy.clientId, 'safeshake');
  assert.ok(client.authStrategy.dataPath.endsWith(join('mock', 'relay', 'account')));
  assert.match(diagnostic(), /phase=chrome_launch/);
});

test('isolates runtime startup from a login-state timeout after page load', async () => {
  const { client, diagnostic, page } = fixture();
  await client.authStrategy.afterBrowserInitialized();
  assert.match(diagnostic(), /phase=web_navigation/);
  page.emit('load');
  assert.match(diagnostic('auth timeout'), /phase=web_runtime .*runtime/);
  const timeout = { name: 'TimeoutError', message: 'Waiting failed: 60000ms exceeded' };
  assert.match(diagnostic(timeout), /phase=login_state/);
  assert.equal((await client.authStrategy.onAuthenticationNeeded()).failed, false);
  assert.match(diagnostic(), /phase=login_prompt/);
  assert.deepEqual(page.eventNames(), []);
});

test('web failure details are limited to categories and never contain private resource data', async () => {
  const { client, diagnostic, page, stopObserving } = fixture();
  await client.authStrategy.afterBrowserInitialized();
  const bad = (type, errorText) => ({ resourceType: () => type, failure: () => ({ errorText }) });
  page.emit('requestfailed', bad('image', 'net::ERR_NAME_NOT_RESOLVED'));
  page.emit('requestfailed', bad('script', 'net::ERR_ABORTED'));
  assert.doesNotMatch(diagnostic(), /resource=/);
  page.emit('requestfailed', bad('script', 'net::ERR_CERT_INVALID https://private.example/path secret'));
  assert.match(diagnostic(), /resource=script_tls/);
  assert.doesNotMatch(diagnostic(), /private|secret/);
  stopObserving();
  assert.deepEqual(page.eventNames(), []);
});

test('startup stops collecting resource status before an existing session starts syncing', async () => {
  const { client, diagnostic, page } = fixture();
  await client.authStrategy.afterBrowserInitialized();
  page.emit('response', { status: () => 503, request: () => ({ resourceType: () => 'document' }) });
  assert.match(diagnostic(), /resource=document_http_503/);
  client.emit('authenticated');
  assert.deepEqual(page.eventNames(), []);
  assert.match(diagnostic('ready timeout'), /phase=sync .*synchronizing/);
});
