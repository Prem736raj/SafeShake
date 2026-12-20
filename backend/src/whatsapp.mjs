import { clockOf, SESSION_MS, tokenPattern } from './policy.mjs';
import { PHOTO_MAX_BYTES, probePhotoSchema } from './photos.mjs';
import { relayConfiguration, linkedStatus, sendLinked } from './whatsapp-relay.mjs';

export const WHATSAPP_MAX_RECIPIENTS = 5;
const e164 = /^\+[1-9]\d{6,14}$/;
const photoPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const text = value => typeof value === 'string' ? value : '';

export function whatsappConfiguration(env) {
  const gateway = text(env.WHATSAPP_GATEWAY_KEY);
  const accessToken = text(env.WHATSAPP_ACCESS_TOKEN);
  const phoneId = text(env.WHATSAPP_PHONE_NUMBER_ID);
  const template = text(env.WHATSAPP_TEMPLATE_NAME);
  const photoTemplate = text(env.WHATSAPP_PHOTO_TEMPLATE_NAME);
  const language = text(env.WHATSAPP_TEMPLATE_LANGUAGE);
  const version = text(env.WHATSAPP_GRAPH_VERSION) || 'v26.0';
  const transport = text(env.WHATSAPP_TRANSPORT) || 'cloud_api';
  const entries = text(env.WHATSAPP_ALLOWED_RECIPIENTS).split(',').map(value => value.trim());
  if (!/^[A-Za-z0-9_-]{32,256}$/.test(gateway) || entries.length > WHATSAPP_MAX_RECIPIENTS || !entries.every(value => e164.test(value))) return null;
  if (transport === 'linked_device') {
    const relay = relayConfiguration(env);
    return relay ? { gateway, transport, ...relay, recipients: new Set(entries) } : null;
  }
  if (transport !== 'cloud_api' || !/^[\x21-\x7e]{20,4096}$/.test(accessToken) ||
      !/^[1-9]\d{4,29}$/.test(phoneId) || !/^[a-z0-9_]{1,512}$/.test(template) ||
      !/^[a-z0-9_]{1,512}$/.test(photoTemplate) || !/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(language) ||
      !/^v[1-9]\d{0,2}\.0$/.test(version) || entries.length > WHATSAPP_MAX_RECIPIENTS || !entries.every(value => e164.test(value))) return null;
  return { gateway, transport, accessToken, phoneId, template, photoTemplate, language, version, recipients: new Set(entries) };
}

export async function probeWhatsAppSchema(env) {
  await env.DB.prepare('SELECT reader_hash,recipient_hash,kind,attempted_at,status FROM whatsapp_attempts LIMIT 0').bind().all();
}

export async function hasWhatsAppSchema(env) {
  try { await probeWhatsAppSchema(env); return true; }
  catch (error) {
    if (/no such table:\s*(?:main\.)?whatsapp_attempts\b/i.test(String(error?.message))) return false;
    throw error;
  }
}

async function sameKey(actual, expected, hash) {
  if (typeof actual !== 'string' || actual.length > 256) return false;
  const a = await hash(actual), b = await hash(expected);
  let difference = 0;
  for (let i=0; i<a.length; i++) difference |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return difference === 0;
}

async function limitedBytes(body, maximum) {
  const reader = new Response(body).body?.getReader();
  if (!reader) return new Uint8Array();
  let size = 0; const chunks = [];
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > maximum) { await reader.cancel(); return null; }
      chunks.push(value);
    }
  } finally { reader.releaseLock(); }
  const bytes = new Uint8Array(size); let offset = 0;
  for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
  return bytes;
}

async function graph(config, operation, payload, fetcher) {
  try {
    const multipart = payload instanceof FormData;
    const response = await fetcher('https://graph.facebook.com/' + config.version + '/' + config.phoneId + '/' + operation, {
      method: 'POST', redirect: 'error', signal: AbortSignal.timeout(8000),
      headers: { Authorization: 'Bearer ' + config.accessToken, Accept: 'application/json',
        ...(multipart ? {} : { 'Content-Type': 'application/json' }) },
      body: multipart ? payload : JSON.stringify(payload),
    });
    if (!response.ok) {
      await response.body?.cancel();
      return { status: response.status >= 400 && response.status < 500 && response.status !== 408 ? 'failed' : 'unknown' };
    }
    const bytes = await limitedBytes(response.body, 16384);
    if (!bytes) return { status: 'unknown' };
    const data = JSON.parse(new TextDecoder().decode(bytes));
    if (operation === 'media') return typeof data.id === 'string' && /^[1-9]\d{0,39}$/.test(data.id) ? { status: 'accepted', id: data.id } : { status: 'unknown' };
    return typeof data.messages?.[0]?.id === 'string' && data.messages[0].id.startsWith('wamid.') ? { status: 'accepted' } : { status: 'unknown' };
  } catch { return { status: 'unknown' }; }
}

export async function whatsappRoute(request, env, clock, authenticate, json, hash, readBody, validPoint, fetcher) {
  if (new URL(request.url).pathname === '/v1/whatsapp/status') {
    if (request.method !== 'GET') return json({ error: 'method' }, 405);
    const config = whatsappConfiguration(env);
    if (!config) return json({ error: 'whatsapp_unconfigured' }, 503);
    if (!await sameKey(request.headers.get('X-Alert-Gateway-Key'), config.gateway, hash)) return json({ error: 'unauthorized' }, 401);
    if (!(await env.READ_LIMIT.limit({ key: 'whatsapp-status:' + (request.headers.get('CF-Connecting-IP') || 'local') })).success) return json({ error: 'rate_limited' }, 429);
    const status = config.transport === 'linked_device' ? await linkedStatus(config, fetcher) : { ready: true, state: 'configured' };
    return json({ ...status, transport: config.transport, requiresTransport: true, experimental: config.transport === 'linked_device', checked: config.transport === 'linked_device' ? 'linked_client_connection' : 'configuration_only_not_meta_delivery' });
  }
  const match = /^\/v1\/sessions\/([^/]+)\/whatsapp$/.exec(new URL(request.url).pathname);
  if (!match) return null;
  if (request.method !== 'POST') return json({ error: 'method' }, 405);
  const readerToken = match[1], time = clockOf(clock);
  if (!tokenPattern.test(readerToken)) return json({ error: 'invalid_reader' }, 400);
  const session = await authenticate(request, env, 'writer_hash', time);
  if (!session || session.reader_hash !== await hash(readerToken)) return json({ error: 'unauthorized' }, 401);
  if (session.expires_at <= time()) return json({ error: 'expired' }, 410);
  if (session.state !== 'active') return json({ error: 'session_ended' }, 409);
  const config = whatsappConfiguration(env);
  if (!config) return json({ error: 'whatsapp_unconfigured' }, 503);
  if (!await sameKey(request.headers.get('X-Alert-Gateway-Key'), config.gateway, hash)) return json({ error: 'gateway_unauthorized' }, 401);
  try { await probeWhatsAppSchema(env); }
  catch { return json({ error: 'whatsapp_schema_unavailable' }, 503); }
  if (!(await env.READ_LIMIT.limit({ key: session.reader_hash })).success) return json({ error: 'rate_limited' }, 429);

  let data;
  try { data = await readBody(request); }
  catch { return json({ error: 'invalid_body' }, 400); }
  if (Object.keys(data).some(key => !['recipients', 'photoId', 'point', 'transport'].includes(key)) || !Array.isArray(data.recipients) ||
      data.recipients.length < 1 || data.recipients.length > WHATSAPP_MAX_RECIPIENTS ||
      data.recipients.some(recipient => typeof recipient !== 'string' || !e164.test(recipient)) || new Set(data.recipients).size !== data.recipients.length) return json({ error: 'invalid_recipients' }, 400);
  // A sender may have changed since the phone checked status. Never substitute
  // a different account type, even on retries or requests from older clients.
  if (data.transport !== config.transport) return json({ error: 'sender_changed' }, 409);
  if (!data.recipients.some(recipient => config.recipients.has(recipient))) return json({ error: 'recipient_not_allowed' }, 403);
  // Avoid reserving an attempt while the owner has not linked the relay or it
  // is offline. Requests after reservation remain deduplicated even if ambiguous.
  if (config.transport === 'linked_device' && !(await linkedStatus(config, fetcher)).ready) return json({ error: 'whatsapp_link_not_ready' }, 503);
  const hasPhoto = Object.hasOwn(data, 'photoId');
  if (hasPhoto && !photoPattern.test(data.photoId || '')) return json({ error: 'invalid_photo' }, 400);
  if (data.point != null && !validPoint(data.point, time())) return json({ error: 'invalid_point' }, 400);

  const parent = () => env.DB.prepare('SELECT expires_at,state,point FROM sessions WHERE reader_hash = ?').bind(session.reader_hash).first();
  const active = row => row && row.expires_at > time() && row.state === 'active';
  let live = await parent();
  if (!live || live.expires_at <= time()) return json({ error: 'expired' }, 410);
  if (!active(live)) return json({ error: 'session_ended' }, 409);
  let point;
  try { point = live.point ? JSON.parse(live.point) : data.point || null; }
  catch { return json({ error: 'location_unavailable' }, 503); }
  if (point && (!Number.isSafeInteger(point.timestampEpochMs) || !validPoint(point, point.timestampEpochMs) ||
      point.timestampEpochMs > time() + 60000 || point.timestampEpochMs < time() - SESSION_MS)) return json({ error: 'location_unavailable' }, 503);

  let photoBytes;
  if (hasPhoto) {
    if (!env.AUDIO) return json({ error: 'photo_backup_unconfigured' }, 503);
    try { await probePhotoSchema(env); }
    catch { return json({ error: 'photo_schema_unavailable' }, 503); }
    const photo = await env.DB.prepare('SELECT object_key,bytes FROM photos WHERE reader_hash = ? AND id = ? AND ready = 1 AND deleted = 0').bind(session.reader_hash, data.photoId).first();
    if (!photo) return json({ error: 'photo_not_ready' }, 409);
    // Construct the key from this authenticated SOS rather than accepting a URL
    // or a storage key supplied by a caller or another session.
    const object = await env.AUDIO.get('photos/' + session.reader_hash + '/' + data.photoId);
    if (!object) return json({ error: 'photo_unavailable' }, 503);
    photoBytes = await limitedBytes(object.body, PHOTO_MAX_BYTES);
    if (!photoBytes || photoBytes.length !== photo.bytes) return json({ error: 'photo_unavailable' }, 503);
    const current = await env.DB.prepare('SELECT ready,deleted FROM photos WHERE reader_hash = ? AND id = ?').bind(session.reader_hash, data.photoId).first();
    if (!current?.ready || current.deleted) return json({ error: 'photo_not_ready' }, 409);
  }

  const kind = hasPhoto ? 'photo' : 'initial', attempts = [];
  for (const recipient of data.recipients) {
    if (!config.recipients.has(recipient)) {
      attempts.push({ recipient, status: 'not_allowed' });
      continue;
    }
    const recipientHash = await hash('whatsapp:' + recipient);
    // Reservation and parent/quota checks are atomic. If execution is lost
    // after this statement, a retry cannot send a second message.
    const reserved = await env.DB.prepare("INSERT OR IGNORE INTO whatsapp_attempts(reader_hash,recipient_hash,kind,attempted_at,status) SELECT ?,?,?,?,'unknown' WHERE EXISTS (SELECT 1 FROM sessions WHERE reader_hash = ? AND state = 'active' AND expires_at > ?) AND (EXISTS (SELECT 1 FROM whatsapp_attempts WHERE reader_hash = ? AND recipient_hash = ?) OR (SELECT COUNT(DISTINCT recipient_hash) FROM whatsapp_attempts WHERE reader_hash = ?) < 5)")
      .bind(session.reader_hash, recipientHash, kind, time(), session.reader_hash, time(), session.reader_hash, recipientHash, session.reader_hash).run();
    if (reserved.meta.changes === 1) attempts.push({ recipient, recipientHash, reserved: true });
    else {
      const previous = await env.DB.prepare('SELECT status FROM whatsapp_attempts WHERE reader_hash = ? AND recipient_hash = ? AND kind = ?').bind(session.reader_hash, recipientHash, kind).first();
      attempts.push(previous ? { recipient, status: 'already_attempted', previousStatus: previous.status } : { recipient, status: 'failed' });
    }
  }
  const pending = attempts.filter(attempt => attempt.reserved);
  async function finish(attempt, status) {
    await env.DB.prepare('UPDATE whatsapp_attempts SET status = ? WHERE reader_hash = ? AND recipient_hash = ? AND kind = ?').bind(status, session.reader_hash, attempt.recipientHash, kind).run();
    attempt.status = status;
  }
  if (pending.length) {
    live = await parent();
    if (!active(live)) await Promise.all(pending.map(attempt => finish(attempt, 'failed')));
    else {
      let media;
      if (hasPhoto && config.transport === 'cloud_api') {
        const current = await env.DB.prepare('SELECT ready,deleted FROM photos WHERE reader_hash = ? AND id = ?').bind(session.reader_hash, data.photoId).first();
        if (!current?.ready || current.deleted) media = { status: 'failed' };
        else {
          const form = new FormData();
          form.set('messaging_product', 'whatsapp'); form.set('type', 'image/jpeg');
          form.set('file', new Blob([photoBytes], { type: 'image/jpeg' }), 'safeshake-emergency.jpg');
          media = await graph(config, 'media', form, fetcher);
        }
      }
      if (media && media.status !== 'accepted') await Promise.all(pending.map(attempt => finish(attempt, media.status)));
      else {
        const coordinates = point ? point.latitude.toFixed(6) + ', ' + point.longitude.toFixed(6) : 'Location pending';
        const recorded = point ? (time() - point.timestampEpochMs > 90000 ? 'STALE; ' : '') + 'Recorded ' + new Date(point.timestampEpochMs).toISOString() + '; accuracy +/-' + Math.round(point.accuracyMeters) + ' m' : 'No GPS fix reported yet';
        const viewLink = new URL(request.url).origin + '/track#' + readerToken;
        await Promise.all(pending.map(async attempt => {
          // Recheck after a media upload and before each outgoing message.
          if (!active(await parent())) { await finish(attempt, 'failed'); return; }
          if (hasPhoto) {
            const current = await env.DB.prepare('SELECT ready,deleted FROM photos WHERE reader_hash = ? AND id = ?').bind(session.reader_hash, data.photoId).first();
            if (!current?.ready || current.deleted) { await finish(attempt, 'failed'); return; }
          }
          if (!active(await parent())) { await finish(attempt, 'failed'); return; }
          if (config.transport === 'linked_device') {
            const sent = await sendLinked(config, { readerToken, recipient: attempt.recipient, kind,
              expiresAt: live.expires_at, viewLink, point, ...(hasPhoto ? { photoId: data.photoId, photoBytes } : {}) }, hash, fetcher);
            await finish(attempt, sent.status);
            return;
          }
          const components = [{ type: 'body', parameters: [coordinates, recorded, viewLink].map(value => ({ type: 'text', text: value })) }];
          if (media) components.unshift({ type: 'header', parameters: [{ type: 'image', image: { id: media.id } }] });
          const sent = await graph(config, 'messages', { messaging_product: 'whatsapp', recipient_type: 'individual',
            to: attempt.recipient.slice(1), type: 'template', template: { name: hasPhoto ? config.photoTemplate : config.template,
              language: { code: config.language }, components } }, fetcher);
          await finish(attempt, sent.status);
        }));
      }
    }
  }
  return json({ results: attempts.map(({ recipient, status, previousStatus }) => ({ recipient, status, ...(previousStatus ? { previousStatus } : {}) })),
    acceptedMeaning: 'api_accepted_not_delivery' });
}
