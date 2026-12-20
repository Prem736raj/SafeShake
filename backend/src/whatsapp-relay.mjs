import { Buffer } from 'node:buffer';

export function relayConfiguration(env) {
  const key = env.WHATSAPP_RELAY_KEY;
  if (typeof key !== 'string' || !/^[A-Za-z0-9_-]{32,256}$/.test(key)) return null;
  try {
    const url = new URL(env.WHATSAPP_RELAY_ORIGIN);
    if (url.protocol !== 'https:' || url.username || url.password || url.pathname !== '/' || url.search || url.hash) return null;
    return { relayOrigin: url.origin, relayKey: key };
  } catch { return null; }
}
async function read(response) {
  const reader = response.body?.getReader(); if (!reader) throw Error('response');
  let size = 0; const chunks = [];
  try { while (true) { const { done, value } = await reader.read(); if (done) break; size += value.length;
    if (size > 8192) { await reader.cancel(); throw Error('response'); } chunks.push(value); } }
  finally { reader.releaseLock(); }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}
export async function linkedStatus(config, fetcher) {
  try {
    const response = await fetcher(config.relayOrigin + '/v1/status', {
      headers: { Authorization: 'Bearer ' + config.relayKey }, redirect: 'error', signal: AbortSignal.timeout(3000),
    });
    if (!response.ok) { await response.body?.cancel(); return { ready: false, state: 'unavailable' }; }
    const data = await read(response);
    return { ready: data.ready === true && data.state === 'connected',
      state: ['connected', 'initializing', 'link_required', 'auth_failed', 'disconnected'].includes(data.state) ? data.state : 'unavailable' };
  } catch { return { ready: false, state: 'unavailable' }; }
}
export async function sendLinked(config, { readerToken, recipient, kind, expiresAt, viewLink, point, photoId, photoBytes }, hash, fetcher) {
  try {
    const id = await hash(`safeshake-relay-v1:${readerToken}:${recipient}:${kind}`);
    const response = await fetcher(config.relayOrigin + '/v1/send', {
      method: 'POST', headers: { Authorization: 'Bearer ' + config.relayKey, 'Content-Type': 'application/json' },
      redirect: 'error', signal: AbortSignal.timeout(25000),
      body: JSON.stringify({ eventId: id, recipient, kind, expiresAt, viewLink, ...(point ? { point } : {}),
        ...(photoBytes ? { photoId, photoBase64: Buffer.from(photoBytes).toString('base64') } : {}) }),
    });
    if (!response.ok) { await response.body?.cancel(); return { status: response.status >= 500 || response.status === 408 ? 'unknown' : 'failed' }; }
    const result = await read(response);
    const status = result.status === 'already_attempted' ? result.previousStatus : result.status;
    return { status: ['accepted', 'failed', 'unknown'].includes(status) ? status : 'unknown' };
  } catch { return { status: 'unknown' }; }
}
