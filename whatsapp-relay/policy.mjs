import { createHash } from 'node:crypto';

export const MAX_PHOTO_BYTES = 2 * 1024 * 1024;
export const MAX_BODY_BYTES = 3 * 1024 * 1024;
const token = /^[A-Za-z0-9_-]{43}$/;
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const e164 = /^\+[1-9]\d{6,14}$/;
export const validKey = value => typeof value === 'string' && /^[A-Za-z0-9_-]{32,256}$/.test(value);
export function origin(value, local = false) {
  try {
    const url = new URL(value);
    if (url.username || url.password || url.search || url.hash || url.pathname !== '/' ||
        !(url.protocol === 'https:' || local && url.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname))) return null;
    return url.origin;
  } catch { return null; }
}
export function configuration(env) {
  const backend = origin(env.SAFESHAKE_BACKEND_ORIGIN, env.RELAY_ALLOW_LOCAL_HTTP === 'true');
  const recipients = (env.WHATSAPP_ALLOWED_RECIPIENTS || '').split(',').map(v => v.trim());
  if (!backend || !validKey(env.WHATSAPP_RELAY_KEY) || !recipients.length || recipients.length > 5 ||
      recipients.some(v => !e164.test(v)) || new Set(recipients).size !== recipients.length) throw Error('Invalid relay origin, key or recipient allowlist.');
  return { backend, key: env.WHATSAPP_RELAY_KEY, recipients: new Set(recipients) };
}
export function eventId(reader, recipient, kind) {
  return createHash('sha256').update(`safeshake-relay-v1:${reader}:${recipient}:${kind}`).digest('hex');
}
export function validatePayload(value, config, now = Date.now()) {
  if (!value || Array.isArray(value) || typeof value !== 'object' || Object.keys(value).some(k =>
    !['eventId', 'kind', 'recipient', 'expiresAt', 'viewLink', 'point', 'photoId', 'photoBase64'].includes(k))) throw Error('invalid_payload');
  if (!config.recipients.has(value.recipient) || !['initial', 'photo'].includes(value.kind) ||
      !Number.isSafeInteger(value.expiresAt) || value.expiresAt <= now || value.expiresAt > now + 7_260_000) throw Error('invalid_payload');
  const url = new URL(value.viewLink);
  if (url.origin !== config.backend || url.username || url.password || url.pathname !== '/track' || url.search || !token.test(url.hash.slice(1))) throw Error('invalid_link');
  const reader = url.hash.slice(1);
  if (value.eventId !== eventId(reader, value.recipient, value.kind)) throw Error('invalid_event');
  const point = value.point;
  if (point != null && (!point || Array.isArray(point) || typeof point !== 'object' || Object.keys(point).some(k =>
      !['latitude', 'longitude', 'accuracyMeters', 'timestampEpochMs'].includes(k)) ||
      !Number.isFinite(point.latitude) || point.latitude < -90 || point.latitude > 90 ||
      !Number.isFinite(point.longitude) || point.longitude < -180 || point.longitude > 180 ||
      !Number.isFinite(point.accuracyMeters) || point.accuracyMeters < 0 || point.accuracyMeters > 100000 ||
      !Number.isSafeInteger(point.timestampEpochMs) || point.timestampEpochMs > now + 60000 || point.timestampEpochMs < now - 7_200_000)) throw Error('invalid_point');
  let photo;
  if (value.kind === 'photo') {
    if (!uuid.test(value.photoId || '') || typeof value.photoBase64 !== 'string' || value.photoBase64.length > Math.ceil(MAX_PHOTO_BYTES / 3) * 4 ||
        !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(value.photoBase64)) throw Error('invalid_photo');
    photo = Buffer.from(value.photoBase64, 'base64');
    if (photo.length < 4 || photo.length > MAX_PHOTO_BYTES || photo.toString('base64') !== value.photoBase64 ||
        photo[0] !== 255 || photo[1] !== 216 || photo.at(-2) !== 255 || photo.at(-1) !== 217) throw Error('invalid_photo');
  } else if (value.photoId != null || value.photoBase64 != null) throw Error('invalid_photo');
  return { ...value, reader, photo };
}
export function messageText(payload, now = Date.now()) {
  const fix = payload.point;
  const location = fix ? `${now - fix.timestampEpochMs > 90000 ? 'LAST REPORTED; ' : ''}GPS: ${fix.latitude.toFixed(6)}, ${fix.longitude.toFixed(6)}\nRecorded ${new Date(fix.timestampEpochMs).toISOString()}; accuracy +/-${Math.round(fix.accuracyMeters)} m\nhttps://maps.google.com/?q=${fix.latitude},${fix.longitude}` : 'Location unavailable; check the private page for updates.';
  return `SafeShake SOS. Please check on me.\n${location}\n${payload.kind === 'photo' ? 'GPS camera photo attached.\n' : ''}Private live SOS page (original two-hour expiry): ${payload.viewLink}\nAutomated alert requested by the account owner.`;
}
