import test from 'node:test';
import assert from 'node:assert/strict';
import { runtimeOptions, startupError } from '../runtime-config.mjs';

test('linking only never obtains sender configuration even when live routing credentials exist', () => {
  const options = runtimeOptions(['--link-only'], { CHROME_PATH: '/owner/chrome',
    SAFESHAKE_BACKEND_ORIGIN: 'https://sos.example', WHATSAPP_RELAY_KEY: 'synthetic_relay_secret_only_for_tests_123456', WHATSAPP_ALLOWED_RECIPIENTS: '+15555550123' });
  assert.equal(options.linkOnly, true); assert.equal(options.config, null);
});
test('normal sending cannot start without a real backend, key and recipient list', () => {
  assert.throws(() => runtimeOptions([], { CHROME_PATH: '/owner/chrome' }));
  assert.equal(runtimeOptions(['--link-only'], { CHROME_PATH: '/owner/chrome' }).config, null);
});
test('unknown, repeated and browserless setup flags fail closed', () => {
  assert.throws(() => runtimeOptions(['--send'], { CHROME_PATH: '/owner/chrome' }));
  assert.throws(() => runtimeOptions(['--link-only', '--link-only'], { CHROME_PATH: '/owner/chrome' }));
  assert.throws(() => runtimeOptions(['--link-only'], {}));
});

test('startup diagnostics retain the error category without pairing URLs or long secrets', () => {
  const secret = 'A'.repeat(43);
  const result = startupError(new Error('Navigation failed https://web.whatsapp.com/#' + secret + '\nprivate=' + secret + ' +15555550123'));
  assert.match(result, /^Error: Navigation failed/);
  assert.equal(result.includes(secret), false); assert.equal(result.includes('https://'), false); assert.equal(result.includes('15555550123'), false);
});
