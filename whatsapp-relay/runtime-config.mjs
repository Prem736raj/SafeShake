import { configuration } from './policy.mjs';

/** Linking is an explicit setup action and never creates a sending endpoint. */
export function runtimeOptions(args, env) {
  if (args.some(arg => arg !== '--link-only') || new Set(args).size !== args.length) throw Error('Usage: node server.mjs [--link-only]');
  if (typeof env.CHROME_PATH !== 'string' || !env.CHROME_PATH.trim()) throw Error('Set CHROME_PATH to an owner-managed, updated Chrome executable. No browser is downloaded automatically.');
  const linkOnly = args.includes('--link-only');
  return { linkOnly, chromePath: env.CHROME_PATH, config: linkOnly ? null : configuration(env) };
}

/** Startup diagnostics must not print pairing tokens, login URLs or a full stack. */
export function startupError(error) {
  if (error === 'auth timeout') return 'WhatsApp Web did not finish loading its runtime.';
  if (error === 'ready timeout') return 'WhatsApp Web did not finish synchronizing.';
  const name = /^[A-Za-z][A-Za-z0-9_]*$/.test(error?.name || '') ? error.name : 'Error';
  const message = String(error?.message || 'No diagnostic supplied')
    .replace(/https?:\/\/[^\s]+/g, '[URL]')
    .replace(/[A-Za-z0-9_+/=-]{32,}/g, '[private value]')
    .replace(/\+?\d{7,}/g, '[number]')
    .replace(/[\r\n\t]+/g, ' ').slice(0, 400);
  return `${name}: ${message}`;
}
