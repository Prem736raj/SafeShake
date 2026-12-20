import { test } from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { photoScript } from '../src/photos.mjs';

function fixture(responses, token='a'.repeat(43)) {
  let now = Date.now(); const elements = new Map(), timers = [], calls = [], revoked = [];
  const make = tag => ({ tag, children: [], disabled: false, textContent: '',
    append(...nodes) { this.children.push(...nodes); }, replaceChildren() { this.children = []; },
  });
  const el = id => { if (!elements.has(id)) elements.set(id, make(id)); return elements.get(id); };
  class Clock extends Date { static now() { return now; } }
  vm.runInNewContext(photoScript, { token, deadline: 0, el, Date: Clock, AbortSignal,
    document: { createElement: make },
    URL: { createObjectURL: () => 'blob:test', revokeObjectURL: url => revoked.push(url) },
    setInterval: fn => timers.push(fn),
    fetch: async (path, options) => { calls.push({ path, options }); return responses.shift(); },
  });
  return { el, calls, revoked, tick: time => { now = time; timers.forEach(fn => fn()); } };
}
const photo = { id: '9b96bd29-673d-436a-bb5e-ac64aa19ee87', capturedAt: Date.now(), bytes: 10 };
const response = data => ({ ok: true, status: 200, json: async () => data, blob: async () => new Blob(['jpeg'], { type: 'image/jpeg' }) });

test('guardian photo is never fetched before a manual click, uses reader auth, and clears on expiry', async () => {
  const expiresAt = Date.now() + 60000;
  const f = fixture([response({ photos: [{ ...photo, url: 'https://untrusted.invalid/exfiltrate' }], expiresAt }), response(null)]);
  assert.equal(f.calls.length, 0);
  await f.el('load-photo').onclick();
  assert.equal(f.calls.length, 2);
  assert.equal(f.calls[1].path, '/v1/sessions/' + 'a'.repeat(43) + '/photos/' + photo.id);
  assert.equal(f.calls[1].options.headers.Authorization, 'Bearer ' + 'a'.repeat(43));
  assert.equal(f.calls[1].options.cache, 'no-store');
  const image = f.el('photos').children[0];
  assert.equal(image.tag, 'img'); assert.equal(image.src, 'blob:test');
  f.tick(expiresAt);
  assert.equal(f.el('photos').children.length, 0);
  assert.deepEqual(f.revoked, ['blob:test']); assert.equal(f.el('load-photo').disabled, true);
});

test('expiry during photo download prevents a late photo from returning to the page', async () => {
  const expiresAt = Date.now() + 60000;
  let finishBlob;
  const f = fixture([response({ photos: [photo], expiresAt }), { ok: true, status: 200,
    blob: () => new Promise(resolve => { finishBlob = resolve; }) }]);
  const pending = f.el('load-photo').onclick();
  await new Promise(resolve => setImmediate(resolve));
  f.tick(expiresAt); finishBlob(new Blob(['jpeg'], { type: 'image/jpeg' })); await pending;
  assert.equal(f.el('photos').children.length, 0);
  assert.equal(f.revoked.length, 0);
});

test('malformed photo metadata and incomplete credentials cannot create image requests or injected markup', async () => {
  const expiresAt = Date.now() + 60000;
  const f = fixture([response({ photos: [{ ...photo, id: '<img src=x onerror=alert(1)>' }], expiresAt })]);
  await f.el('load-photo').onclick();
  assert.equal(f.calls.length, 1); assert.equal(f.el('photos').children.length, 0);
  const invalid = fixture([], 'invalid');
  assert.equal(invalid.el('load-photo').disabled, true);
  await invalid.el('load-photo').onclick(); assert.equal(invalid.calls.length, 0);
});

test('an empty photo list leaves a retry available and expiry during metadata parsing blocks image retrieval', async () => {
  const expiresAt = Date.now() + 60000;
  const empty = fixture([response({ photos: [], expiresAt })]);
  await empty.el('load-photo').onclick();
  assert.equal(empty.calls.length, 1); assert.equal(empty.el('load-photo').disabled, false);
  let finishJson;
  const delayed = fixture([{ ok: true, status: 200, json: () => new Promise(resolve => { finishJson = resolve; }) }]);
  const pending = delayed.el('load-photo').onclick();
  await new Promise(resolve => setImmediate(resolve));
  delayed.tick(expiresAt);
  finishJson({ photos: [photo], expiresAt }); await pending;
  assert.equal(delayed.calls.length, 1); assert.equal(delayed.el('photos').children.length, 0);
  assert.equal(delayed.el('load-photo').disabled, true);
});
