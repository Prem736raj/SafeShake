import test from 'node:test';
import assert from 'node:assert/strict';
import { configuration, eventId, validatePayload, messageText, MAX_BODY_BYTES } from '../policy.mjs';
import { createRelay, RelayLedger } from '../core.mjs';

const key = 'synthetic_relay_key_for_tests_only_123456789', recipient = '+15555550123', reader = 'A'.repeat(43);
const jpeg = Buffer.from([255, 216, 1, 2, 255, 217]);
const config = configuration({ SAFESHAKE_BACKEND_ORIGIN: 'https://sos.example', WHATSAPP_RELAY_KEY: key, WHATSAPP_ALLOWED_RECIPIENTS: recipient });
function fixture(t) {
  const clock = { now: Date.now() }, sends = [], requests = [], state = { ready: true, active: true, photo: true };
  const ledger = new RelayLedger(':memory:'); t.after(() => ledger.close());
  const client = { ready: () => state.ready, state: () => state.ready ? 'connected' : 'link_required',
    resolve: async value => 'resolved:' + value, send: async (...args) => { sends.push(args); return { id: 'mock' }; } };
  const fetcher = async (url, options) => {
    requests.push({ url, options });
    return new Response(JSON.stringify(url.endsWith('/photos') ? { photos: state.photo ? [{ id: '00000000-0000-4000-8000-000000000001' }] : [] } :
      { state: state.active ? 'active' : 'safe', expiresAt: clock.now + 7200000 }));
  };
  const handle = createRelay({ config, ledger, client, clock: () => clock.now, fetcher });
  const payload = (kind = 'initial') => ({ eventId: eventId(reader, recipient, kind), kind, recipient, expiresAt: clock.now + 7200000,
    viewLink: 'https://sos.example/track#' + reader,
    point: { latitude: 12.3, longitude: 45.6, accuracyMeters: 4.7, timestampEpochMs: clock.now },
    ...(kind === 'photo' ? { photoId: '00000000-0000-4000-8000-000000000001', photoBase64: jpeg.toString('base64') } : {}) });
  const call = (body, auth = key, path = '/v1/send', method = 'POST') => handle(new Request('http://127.0.0.1:8734' + path, {
    method, headers: { Authorization: 'Bearer ' + auth }, ...(method === 'POST' ? { body: typeof body === 'string' ? body : JSON.stringify(body) } : {}) }));
  return { clock, state, sends, requests, client, ledger, payload, call };
}
test('relay configuration never accepts an arbitrary backend origin, weak key or broad recipient list', () => {
  const env = { SAFESHAKE_BACKEND_ORIGIN: config.backend, WHATSAPP_RELAY_KEY: key, WHATSAPP_ALLOWED_RECIPIENTS: recipient };
  for (const origin of ['http://remote.example', 'https://u:p@sos.example', 'https://sos.example/path', 'https://sos.example/?secret=x'])
    assert.throws(() => configuration({ ...env, SAFESHAKE_BACKEND_ORIGIN: origin }));
  assert.throws(() => configuration({ ...env, WHATSAPP_RELAY_KEY: 'short' }));
  assert.throws(() => configuration({ ...env, WHATSAPP_ALLOWED_RECIPIENTS: recipient + ',' + recipient }));
  assert.throws(() => configuration({ ...env, WHATSAPP_ALLOWED_RECIPIENTS: Array.from({ length: 6 }, (_, i) => '+1555555012' + i).join(',') }));
});
test('relay requires its independent secret and a linked account without exposing QR or account details', async t => {
  const f = fixture(t);
  assert.equal((await f.call(f.payload(), 'wrong')).status, 401);
  f.state.ready = false;
  assert.equal((await f.call(f.payload())).status, 503);
  assert.deepEqual(await (await f.call(null, key, '/v1/status', 'GET')).json(), { ready: false, state: 'link_required' });
  assert.equal(f.sends.length, 0);
});
test('a structured initial alert is automatic and does not require any mobile UI action', async t => {
  const f = fixture(t), result = await (await f.call(f.payload())).json();
  assert.equal(result.status, 'accepted');
  assert.equal(f.sends.length, 1);
  assert.equal(f.sends[0][0], 'resolved:15555550123');
  assert.match(f.sends[0][1], /maps.google.com\/\?q=12.3,45.6/);
  assert.match(f.sends[0][1], /Private live SOS page/);
  assert.equal(f.requests[0].url, 'https://sos.example/v1/view');
  assert.equal(f.requests[0].options.headers.Authorization, 'Bearer ' + reader);
  assert.equal(f.requests[0].options.redirect, 'error');
});
test('committed photo is passed directly as bounded JPEG bytes with GPS caption, without a media URL fetch', async t => {
  const f = fixture(t);
  assert.equal((await (await f.call(f.payload('photo'))).json()).status, 'accepted');
  assert.deepEqual(f.sends[0][2], jpeg);
  assert.match(f.sends[0][1], /GPS camera photo attached/);
  assert.ok(f.requests.some(r => r.url.endsWith('/photos')));
  assert.equal(f.requests.some(r => !r.url.startsWith(config.backend)), false);
});
test('duplicate and concurrent requests cannot submit a second WhatsApp message', async t => {
  const f = fixture(t);
  const result = await Promise.all([f.call(f.payload()), f.call(f.payload())]);
  assert.deepEqual((await Promise.all(result.map(r => r.json()))).map(r => r.status).sort(), ['accepted', 'already_attempted']);
  assert.equal(f.sends.length, 1);
  assert.equal((await (await f.call(f.payload())).json()).previousStatus, 'accepted');
});
test('ambiguous client failure is retained as unknown and never blindly sent again', async t => {
  const f = fixture(t); let attempts = 0;
  f.client.send = async () => { attempts++; throw Error('synthetic connection lost'); };
  assert.equal((await (await f.call(f.payload())).json()).status, 'unknown');
  assert.equal((await (await f.call(f.payload())).json()).previousStatus, 'unknown');
  assert.equal(attempts, 1);
});
test('changed content for a reserved event is rejected instead of replacing recipient evidence', async t => {
  const f = fixture(t); await f.call(f.payload());
  const changed = f.payload(); changed.point.latitude = 5;
  assert.equal((await f.call(changed)).status, 409);
  assert.equal(f.sends.length, 1);
});
test('ended, expired or deleted SOS content never reaches the client', async t => {
  const f = fixture(t); f.state.active = false;
  assert.equal((await (await f.call(f.payload())).json()).status, 'failed');
  f.state.active = true; f.state.photo = false;
  assert.equal((await (await f.call(f.payload('photo'))).json()).status, 'failed');
  const old = f.payload(); old.expiresAt = f.clock.now;
  assert.equal((await f.call(old)).status, 400);
  assert.equal(f.sends.length, 0);
});
test('a stop or photo deletion while resolving the recipient is rechecked before send', async t => {
  const f = fixture(t);
  f.client.resolve = async () => { f.state.photo = false; return 'resolved'; };
  assert.equal((await (await f.call(f.payload('photo'))).json()).status, 'failed');
  assert.equal(f.sends.length, 0);
});
test('untrusted URLs, recipients, arbitrary messages and image fields fail before any callback', async t => {
  const f = fixture(t);
  const cases = [{ viewLink: 'https://foreign.example/track#' + reader }, { viewLink: 'https://sos.example/track?x=1#' + reader },
    { recipient: '+15555550999' }, { text: 'arbitrary message' }, { eventId: '0'.repeat(64) }, { photoBase64: 'image' },
    { point: { latitude: 91, longitude: 0, accuracyMeters: 1, timestampEpochMs: f.clock.now } }];
  for (const changes of cases) assert.equal((await f.call({ ...f.payload(), ...changes })).status, 400);
  assert.equal((await f.call('x'.repeat(MAX_BODY_BYTES + 1))).status, 400);
  assert.equal(f.requests.length, 0); assert.equal(f.sends.length, 0);
});
test('payload checks and text explicitly label old or missing location rather than inventing a fix', async t => {
  const f = fixture(t), old = f.payload(); old.point.timestampEpochMs -= 120000;
  assert.match(messageText(validatePayload(old, config, f.clock.now), f.clock.now), /LAST REPORTED/);
  delete old.point;
  assert.match(messageText(validatePayload(old, config, f.clock.now)), /Location unavailable/);
});
test('ledger stores only an event hash, request digest, expiry and outcome and persists reservation', async t => {
  const f = fixture(t); await f.call(f.payload('photo'));
  const row = f.ledger.db.prepare('SELECT * FROM attempts').get();
  assert.deepEqual(Object.keys(row).sort(), ['digest', 'expires_at', 'id', 'status']);
  assert.equal(JSON.stringify(row).includes(reader), false);
  assert.equal(JSON.stringify(row).includes(recipient), false);
});
