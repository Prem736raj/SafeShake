import { createHash, timingSafeEqual } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { MAX_BODY_BYTES, validatePayload, messageText } from './policy.mjs';

export class RelayLedger {
  constructor(filename) {
    this.db = new DatabaseSync(filename);
    this.db.exec('PRAGMA journal_mode=WAL; CREATE TABLE IF NOT EXISTS attempts(id TEXT PRIMARY KEY,digest TEXT NOT NULL,expires_at INTEGER NOT NULL,status TEXT NOT NULL)');
  }
  reserve(id, digest, expiresAt, now) {
    this.db.prepare('DELETE FROM attempts WHERE expires_at <= ?').run(now);
    const result = this.db.prepare("INSERT OR IGNORE INTO attempts VALUES(?,?,?,'unknown')").run(id, digest, expiresAt);
    return { fresh: result.changes === 1, row: this.db.prepare('SELECT digest,status FROM attempts WHERE id=?').get(id) };
  }
  finish(id, status, now) { this.db.prepare('UPDATE attempts SET status=? WHERE id=? AND expires_at>?').run(status, id, now); }
  close() { this.db.close(); }
}
async function boundedJson(request, maximum = MAX_BODY_BYTES) {
  if (Number(request.headers.get('Content-Length') || 0) > maximum) throw Error('body');
  const reader = request.body?.getReader(); if (!reader) throw Error('body');
  let size = 0; const chunks = [];
  try {
    while (true) { const { done, value } = await reader.read(); if (done) break; size += value.length;
      if (size > maximum) { await reader.cancel(); throw Error('body'); } chunks.push(value); }
  } finally { reader.releaseLock(); }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}
const json = (value, status = 200) => new Response(JSON.stringify(value), { status, headers: {
  'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer',
} });
function authorized(request, key) {
  const header = request.headers.get('Authorization') || '';
  const expected = Buffer.from('Bearer ' + key), actual = Buffer.from(header);
  return expected.length === actual.length && timingSafeEqual(expected, actual);
}
async function readStatus(response) {
  if (!response.ok) { await response.body?.cancel(); return null; }
  const bytes = await boundedJson(new Request('https://internal.invalid', { method: 'POST', body: response.body, duplex: 'half' }), 16384);
  return bytes;
}
/** Only contacts and the exact SOS page supplied by the configured backend are usable. */
export function createRelay({ config, ledger, client, clock = Date.now, fetcher = fetch }) {
  const live = async payload => {
    if (payload.expiresAt <= clock()) return false;
    try {
      const options = { headers: { Authorization: 'Bearer ' + payload.reader }, redirect: 'error', signal: AbortSignal.timeout(5000) };
      const status = await readStatus(await fetcher(config.backend + '/v1/view', options));
      if (!status || status.state !== 'active' || !Number.isSafeInteger(status.expiresAt) || status.expiresAt <= clock()) return false;
      if (payload.kind === 'photo') {
        const photos = await readStatus(await fetcher(config.backend + '/v1/sessions/' + payload.reader + '/photos', options));
        if (!Array.isArray(photos?.photos) || !photos.photos.some(p => p.id === payload.photoId)) return false;
      }
      return payload.expiresAt > clock();
    } catch { return false; }
  };
  return async function handle(request) {
    const path = new URL(request.url).pathname;
    if (path === '/health' && request.method === 'GET') return json({ ok: true });
    if (!authorized(request, config.key)) return json({ error: 'unauthorized' }, 401);
    if (path === '/v1/status' && request.method === 'GET') return json({ ready: client.ready(), state: client.state() });
    if (path !== '/v1/send' || request.method !== 'POST') return json({ error: 'not_found' }, 404);
    if (!client.ready()) return json({ error: 'link_not_ready' }, 503);
    let raw, payload;
    try { raw = await boundedJson(request); payload = validatePayload(raw, config, clock()); }
    catch { return json({ error: 'invalid_payload' }, 400); }
    if (!await live(payload)) return json({ status: 'failed', acceptedMeaning: 'client_accepted_not_delivery' });
    const digest = createHash('sha256').update(JSON.stringify(raw)).digest('hex');
    let reservation;
    try { reservation = ledger.reserve(payload.eventId, digest, payload.expiresAt, clock()); }
    catch { return json({ error: 'ledger_unavailable' }, 503); }
    if (reservation.row.digest !== digest) return json({ error: 'event_conflict' }, 409);
    if (!reservation.fresh) return json({ status: 'already_attempted', previousStatus: reservation.row.status, acceptedMeaning: 'client_accepted_not_delivery' });
    let status = 'unknown';
    try {
      let lookupTimer;
      const recipient = await Promise.race([client.resolve(payload.recipient.slice(1)), new Promise(resolve => {
        lookupTimer = setTimeout(() => resolve(null), 5000);
      })]).finally(() => clearTimeout(lookupTimer));
      if (!recipient || !client.ready() || !await live(payload)) status = 'failed';
      else {
        // The library handles authenticated WhatsApp Web messaging. No mobile UI,
        // lock-screen automation, protocol implementation or cryptographic bypass.
        const send = client.send(recipient, messageText(payload, clock()), payload.photo);
        let timer;
        const result = await Promise.race([send, new Promise(resolve => { timer = setTimeout(() => resolve(null), 15000); })]).finally(() => clearTimeout(timer));
        status = result ? 'accepted' : 'unknown';
      }
    } catch { status = 'unknown'; }
    try { ledger.finish(payload.eventId, status, clock()); } catch { status = 'unknown'; }
    return json({ status, acceptedMeaning: 'client_accepted_not_delivery' });
  };
}
