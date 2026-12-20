import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { handle } from '../src/worker.mjs';
import { cleanupSessions } from '../src/audio.mjs';
import { PHOTO_MAX_BYTES } from '../src/photos.mjs';
import { SESSION_MS } from '../src/policy.mjs';
import { database, limiter } from '../local-db.mjs';
import { audioBucket } from '../local-audio.mjs';
import { token } from './fixtures.mjs';

// A synthetic JPEG container tests transport/retention, not camera decoding.
const jpeg = new Uint8Array([0xff,0xd8,0xff,0xe0,0,4,0x4a,0x46,0xff,0xd9]);
const hash = value => createHash('sha256').update(value).digest('hex');
const base = session => '/v1/sessions/' + session.reader + '/photos';
const photoPath = (session, id) => base(session) + '/' + id;

function fixture(t) {
  const clock = { now: Math.floor(Date.now() / 1000) * 1000 }, objects = new Map();
  const env = { DB: database(), CREATE_LIMIT: limiter(100), READ_LIMIT: limiter(1000), AUDIO: {
    async put(key, bytes) { objects.set(key, new Uint8Array(bytes)); },
    async get(key) { return objects.has(key) ? { body: objects.get(key) } : null; },
    async delete(keys) { for (const key of Array.isArray(keys) ? keys : [keys]) objects.delete(key); },
    async list() { return { objects: [] }; },
  }};
  t.after(() => env.DB.raw.close());
  const request = (path, method='GET', credential=null, body=null, headers={}) => new Request('https://test' + path, {
    method, headers: { ...(credential ? { Authorization: 'Bearer ' + credential } : {}), ...headers },
    ...(body == null ? {} : { body, duplex: 'half' }),
  });
  const call = (path, method='GET', credential=null, body=null, headers={}) => handle(request(path, method, credential, body, headers), env, () => clock.now);
  async function session(expiresAt=clock.now + SESSION_MS) {
    const reader = token(clock.now), writer = token(clock.now);
    const response = await call('/v1/sessions', 'POST', null, JSON.stringify({ readerToken: reader, writerToken: writer, expiresAt }));
    assert.equal(response.status, 201);
    return { reader, writer, expiresAt: (await response.json()).expiresAt };
  }
  const upload = (session, id, body=jpeg, capturedAt=clock.now) => call(photoPath(session, id), 'PUT', session.writer, body,
    { 'Content-Type': 'image/jpeg', 'X-Captured-At': String(capturedAt) });
  const end = (session, state='safe') => call('/v1/session', 'PUT', session.writer, JSON.stringify({ state }));
  return { env, clock, objects, request, call, session, upload, end };
}

test('photo authentication binds the URL to one SOS, retries match content, and Safe retains a committed photo', async t => {
  const f = fixture(t), s = await f.session(), other = await f.session(), id = randomUUID();
  const path = photoPath(s, id);
  assert.equal((await f.call(path, 'PUT', s.reader, jpeg)).status, 401);
  assert.equal((await f.call(photoPath(other, id), 'PUT', s.writer, jpeg)).status, 401);
  assert.equal((await f.upload(s, id)).status, 200);
  assert.equal((await f.upload(s, id)).status, 200);
  assert.equal(f.objects.size, 1);
  assert.ok(f.objects.has('photos/' + hash(s.reader) + '/' + id));
  const changed = jpeg.slice(); changed[7] ^= 1;
  assert.equal((await f.upload(s, id, changed)).status, 409);
  assert.equal((await f.call(path, 'GET', s.writer)).status, 401);
  assert.equal((await f.call(path, 'GET', other.reader)).status, 401);
  assert.equal((await f.call(path)).status, 401);
  const list = await (await f.call(base(s), 'GET', s.reader)).json();
  assert.equal(list.expiresAt, s.expiresAt);
  assert.deepEqual(list.photos, [{ id, capturedAt: f.clock.now, bytes: jpeg.length, url: path }]);
  await f.end(s);
  assert.equal((await f.upload(s, id)).status, 409);
  const photo = await f.call(path, 'GET', s.reader);
  assert.equal(photo.status, 200);
  assert.equal(photo.headers.get('content-type'), 'image/jpeg');
  assert.equal(photo.headers.get('cache-control'), 'no-store');
  assert.match(photo.headers.get('content-security-policy'), /img-src blob:/);
  assert.deepEqual(new Uint8Array(await photo.arrayBuffer()), jpeg);
  assert.equal((await f.call(base(s), 'GET', s.reader)).status, 200);
});

test('only the owner can delete a photo and deletion before upload is a terminal, bounded tombstone', async t => {
  const f = fixture(t), s = await f.session(), id = randomUUID();
  await f.upload(s, id);
  assert.equal((await f.call(photoPath(s, id), 'DELETE', s.reader)).status, 401);
  await f.end(s, 'stopped');
  assert.equal((await f.call(photoPath(s, id), 'GET', s.reader)).status, 200);
  assert.equal((await f.call(photoPath(s, id), 'DELETE', s.writer)).status, 200);
  assert.equal(f.objects.size, 0);
  assert.equal((await f.call(photoPath(s, id), 'GET', s.reader)).status, 404);
  assert.deepEqual((await (await f.call(base(s), 'GET', s.reader)).json()).photos, []);

  const pending = await f.session(), pendingId = randomUUID();
  assert.equal((await f.call(photoPath(pending, pendingId), 'DELETE', pending.writer)).status, 200);
  assert.equal((await f.upload(pending, pendingId)).status, 409);
  for (let i=0; i<5; i++) await f.call(photoPath(pending, randomUUID()), 'DELETE', pending.writer);
  assert.equal((await f.upload(pending, randomUUID())).status, 409);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM photos WHERE reader_hash = ?').get(hash(pending.reader)).n, 1);
});

test('photo size, JPEG type, capture time, one-photo quota, methods and rate limit are enforced', async t => {
  const f = fixture(t), s = await f.session(), id = randomUUID(), path = photoPath(s, id);
  assert.equal((await f.call(path, 'PUT', s.writer, jpeg, { 'Content-Type': 'text/plain' })).status, 415);
  assert.equal((await f.call(path, 'PUT', s.writer, jpeg, { 'Content-Type': 'image/jpeg' })).status, 400);
  assert.equal((await f.upload(s, id, jpeg, f.clock.now + 60001)).status, 400);
  assert.equal((await f.upload(s, id, jpeg, f.clock.now - SESSION_MS - 1)).status, 400);
  assert.equal((await f.upload(s, id, new Uint8Array(PHOTO_MAX_BYTES + 1))).status, 413);
  assert.equal((await f.upload(s, id, new Uint8Array(12))).status, 422);
  assert.equal((await f.upload(s, id, jpeg.slice(0, -1))).status, 422);
  assert.equal((await f.call(base(s) + '/bad', 'GET', s.reader)).status, 400);
  assert.equal((await f.call(base(s), 'PUT', s.writer, jpeg)).status, 405);
  assert.equal((await f.call(path, 'POST', s.writer, jpeg)).status, 405);
  const atLimit = new Uint8Array(PHOTO_MAX_BYTES); atLimit.set(jpeg.slice(0,3)); atLimit.set([255,217],atLimit.length-2);
  assert.equal((await f.upload(s, id, atLimit)).status, 200);
  assert.equal((await f.upload(s, randomUUID())).status, 409);
  f.env.READ_LIMIT = { async limit() { return { success: false }; } };
  assert.equal((await f.call(base(s), 'GET', s.reader)).status, 429);
});

test('a photo body finishing after Safe or expiry cleanup cannot publish or leave orphan metadata', async t => {
  for (const action of ['safe', 'expire']) {
    const f = fixture(t), s = await f.session(f.clock.now + 1000), id = randomUUID();
    let entered, resume;
    const reading = new Promise(resolve => { entered = resolve; });
    const body = new ReadableStream({ async pull(controller) {
      entered(); await new Promise(resolve => { resume = resolve; }); controller.enqueue(jpeg); controller.close();
    } }, { highWaterMark: 0 });
    const pending = f.upload(s, id, body);
    await reading;
    if (action === 'safe') await f.end(s);
    else { f.clock.now = s.expiresAt; await cleanupSessions(f.env, f.clock.now); }
    resume();
    assert.equal((await pending).status, action === 'safe' ? 409 : 410);
    assert.equal(f.objects.size, 0);
    assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM photos').get().n, 0);
  }
});

test('deletion, Safe and expiry racing photo object writes remove every unpublished late object', async t => {
  for (const action of ['delete', 'safe', 'expire']) {
    const f = fixture(t), s = await f.session(f.clock.now + 1000), id = randomUUID();
    const put = f.env.AUDIO.put;
    f.env.AUDIO.put = async (key, bytes) => {
      if (action === 'delete') await f.call(photoPath(s, id), 'DELETE', s.writer);
      else if (action === 'safe') await f.end(s);
      else { f.clock.now = s.expiresAt; await cleanupSessions(f.env, f.clock.now); }
      await put(key, bytes);
    };
    assert.equal((await f.upload(s, id)).status, action === 'expire' ? 410 : 409);
    assert.equal(f.objects.size, 0);
    assert.equal((await f.call(photoPath(s, id), 'GET', s.reader)).status, action === 'expire' ? 410 : 404);
  }
});

test('a duplicate upload crossing Safe preserves a photo already committed by its first upload', async t => {
  const f = fixture(t), s = await f.session(), id = randomUUID(), put = f.env.AUDIO.put;
  const releases = [];
  let entered;
  const bothEntered = new Promise(resolve => { entered = resolve; });
  f.env.AUDIO.put = async (key, bytes) => {
    await new Promise(resolve => { releases.push(resolve); if (releases.length === 2) entered(); });
    await put(key, bytes);
  };
  const first = f.upload(s, id), second = f.upload(s, id);
  await bothEntered;
  releases[0]();
  assert.equal((await first).status, 200);
  await f.end(s);
  releases[1]();
  assert.equal((await second).status, 409);
  assert.equal(f.objects.size, 1);
  assert.equal((await f.call(photoPath(s, id), 'GET', s.reader)).status, 200);
});

test('expiry denies photo access and cleanup isolates failures and removes orphan photos', async t => {
  const f = fixture(t), end = f.clock.now + 1000;
  const first = await f.session(end), second = await f.session(end), a = randomUUID(), b = randomUUID();
  await f.upload(first, a); await f.upload(second, b);
  const remove = f.env.AUDIO.delete;
  f.env.AUDIO.delete = async keys => {
    if ((Array.isArray(keys) ? keys : [keys]).some(key => key === 'photos/' + hash(first.reader) + '/' + a)) throw Error('temporary_failure');
    await remove(keys);
  };
  f.clock.now = end;
  assert.equal((await f.call(photoPath(first, a), 'GET', first.reader)).status, 410);
  assert.equal((await f.call(base(first), 'GET', first.reader)).status, 410);
  const summary = await cleanupSessions(f.env, f.clock.now);
  assert.equal(summary.cleaned, 1); assert.equal(summary.failed, 1); assert.equal(summary.remainingExpired, 1);
  assert.equal(f.objects.size, 1);
  f.env.AUDIO.delete = remove;
  await cleanupSessions(f.env, f.clock.now);
  assert.equal(f.objects.size, 0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM photos').get().n, 0);

  const orphanReader = 'a'.repeat(64), orphanId = randomUUID(), key = 'photos/' + orphanReader + '/' + orphanId;
  f.objects.set(key, jpeg);
  f.env.DB.raw.prepare('INSERT INTO photos(reader_hash,id,object_key,captured_at,bytes,content_hash) VALUES(?,?,?,?,?,?)').run(orphanReader, orphanId, key, f.clock.now, jpeg.length, '');
  assert.equal((await cleanupSessions(f.env, f.clock.now)).orphansCleaned, 1);
  assert.equal(f.objects.size, 0);
});

test('a photo deletion during object retrieval cannot restore it to the reader response', async t => {
  const f = fixture(t), s = await f.session(), id = randomUUID();
  await f.upload(s, id);
  const get = f.env.AUDIO.get;
  f.env.AUDIO.get = async key => {
    const object = await get(key);
    await f.call(photoPath(s, id), 'DELETE', s.writer);
    return object;
  };
  assert.equal((await f.call(photoPath(s, id), 'GET', s.reader)).status, 404);
});

test('missing photo migration advertises a separate unavailable capability without breaking tracking/audio cleanup', async t => {
  const f = fixture(t), s = await f.session(f.clock.now + 1000);
  const full = await (await f.call('/v1/capabilities')).json();
  assert.equal(full.capabilities.photoBackup, true);
  assert.deepEqual(full.photo, { maxBytes: PHOTO_MAX_BYTES, maxPerSession: 1 });
  f.env.DB.raw.exec('DROP TABLE photos');
  const response = await f.call('/v1/capabilities'), partial = await response.json();
  assert.equal(response.status, 503);
  assert.deepEqual(partial.capabilities, { tracking: true, audioBackup: true, photoBackup: false, whatsapp: false, directAlerts: false });
  assert.equal(partial.checks.photoSchema, 'unavailable');
  const unavailable = await f.call(base(s), 'GET', s.reader);
  assert.equal(unavailable.status, 503);
  assert.equal((await unavailable.json()).error, 'photo_schema_unavailable');
  assert.equal((await f.call('/v1/view', 'GET', s.reader)).status, 200);
  f.clock.now = s.expiresAt;
  assert.equal((await cleanupSessions(f.env, f.clock.now)).cleaned, 1);
});

test('local private storage accepts namespaced photos and refuses traversal keys', async () => {
  const root = await mkdtemp(join(tmpdir(), 'safeshake-photos-'));
  try {
    const bucket = audioBucket(root), key = 'photos/' + 'a'.repeat(64) + '/' + randomUUID();
    await bucket.put(key, jpeg);
    assert.deepEqual((await bucket.get(key)).body, jpeg);
    await assert.rejects(bucket.put('../outside.jpg', jpeg), /invalid_object/);
    await bucket.delete(key);
    assert.equal(await bucket.get(key), null);
  } finally { await rm(root, { recursive: true, force: true }); }
});
