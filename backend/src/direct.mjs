import { generateRequestDetails } from 'web-push';
import { issuedToken, tokenPattern, clockOf } from './policy.mjs';
import { probePhotoSchema } from './photos.mjs';

export const DIRECT_MAX_CONTACTS = 5;
export const DIRECT_INVITE_MS = 10 * 60 * 1000;
export const DIRECT_OWNER_IDLE_MS = 90 * 24 * 60 * 60 * 1000;
const REVOCATION_MS = DIRECT_INVITE_MS + 60_000;
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const string = value => typeof value === 'string' ? value : '';
const ownKeys = (value, allowed) => value && !Array.isArray(value) && typeof value === 'object' && Object.keys(value).every(key => allowed.includes(key));
const bearer = request => /^Bearer ([A-Za-z0-9_-]{43})$/.exec(request.headers.get('Authorization') || '')?.[1];
const activeOwner = (row, now) => row && row.last_used > now - DIRECT_OWNER_IDLE_MS;
const activeSession = (row, now) => row && row.state === 'active' && row.expires_at > now;

class DirectError extends Error {
  constructor(code, status = 400) { super(code); this.status = status; }
}
function freshToken() {
  return btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32))))
    .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function base64Bytes(value, size) {
  if (typeof value !== 'string' || !/^[A-Za-z0-9_-]+$/.test(value)) return false;
  try {
    const decoded = atob(value.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - value.length % 4) % 4));
    return decoded.length === size && btoa(decoded).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '') === value;
  } catch { return false; }
}

export function directConfiguration(env) {
  const publicKey = string(env.VAPID_PUBLIC_KEY), privateKey = string(env.VAPID_PRIVATE_KEY), subject = string(env.VAPID_SUBJECT);
  if (!base64Bytes(publicKey, 65) || !publicKey.startsWith('B') || !base64Bytes(privateKey, 32) || subject.length > 256) return null;
  try {
    const url = new URL(subject);
    if (url.protocol === 'mailto:') {
      if (!/^[^\s@/?#]+@[^\s@/?#]+\.[^\s@/?#]+$/.test(url.pathname) || url.search || url.hash) return null;
    } else if (url.protocol !== 'https:' || !url.hostname || url.username || url.password || url.hash) return null;
  } catch { return null; }
  return { publicKey, privateKey, subject };
}

export async function probeDirectSchema(env) {
  for (const sql of [
    'SELECT id,secret_hash,created_at,last_used FROM direct_owners LIMIT 0',
    'SELECT owner_id,contact_id,invite_hash,invite_expires_at,subscription_json,subscription_hash,manage_hash,paired_at FROM direct_contacts LIMIT 0',
    'SELECT invite_hash,owner_id,contact_id,expires_at,claimed_manage_hash,claimed_subscription_hash FROM direct_invites LIMIT 0',
    'SELECT manage_hash,expires_at FROM direct_revocations LIMIT 0',
    'SELECT reader_hash,owner_id FROM direct_sessions LIMIT 0',
    'SELECT reader_hash,owner_id,contact_id,kind,status FROM direct_attempts LIMIT 0',
  ]) await env.DB.prepare(sql).bind().all();
}
export async function hasDirectSchema(env) {
  try { await probeDirectSchema(env); return true; }
  catch (error) {
    if (/no such table:\s*(?:main\.)?direct_\w+\b/i.test(String(error?.message))) return false;
    throw error;
  }
}

/** Only established browser push services are outbound targets, never an arbitrary URL. */
export function validPushEndpoint(value) {
  if (typeof value !== 'string' || value.length > 2048) return false;
  try {
    const url = new URL(value);
    if (url.protocol !== 'https:' || url.username || url.password || url.hash || url.port || url.href !== value) return false;
    if (url.hostname === 'fcm.googleapis.com') return /^\/(?:wp|fcm\/send)\/[^/?#]+$/.test(url.pathname) && !url.search;
    if (url.hostname === 'updates.push.services.mozilla.com') return /^\/wpush\/v2\/[^/?#]+$/.test(url.pathname) && !url.search;
    if (url.hostname === 'web.push.apple.com') return url.pathname.length > 1 && !url.search;
    if (/^[a-z0-9-]+\.notify\.windows\.com$/.test(url.hostname)) return url.pathname === '/w/' && url.search.length > 1;
    return false;
  } catch { return false; }
}
export function normalizeSubscription(value, now) {
  if (!ownKeys(value, ['endpoint', 'expirationTime', 'keys']) || !validPushEndpoint(value.endpoint) ||
      !ownKeys(value.keys, ['p256dh', 'auth']) || !base64Bytes(value.keys.p256dh, 65) ||
      !value.keys.p256dh.startsWith('B') || !base64Bytes(value.keys.auth, 16) ||
      (value.expirationTime != null && (!Number.isSafeInteger(value.expirationTime) || value.expirationTime <= now))) return null;
  return { endpoint: value.endpoint, expirationTime: value.expirationTime ?? null,
    keys: { p256dh: value.keys.p256dh, auth: value.keys.auth } };
}

async function readJson(request) {
  if (request.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() !== 'application/json') throw new DirectError('content_type', 415);
  if (Number(request.headers.get('Content-Length') || 0) > 4096) throw new DirectError('too_large', 413);
  const reader = request.body?.getReader();
  if (!reader) throw new DirectError('invalid_body');
  const chunks = []; let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > 4096) { await reader.cancel(); throw new DirectError('too_large', 413); }
      chunks.push(value);
    }
  } finally { reader.releaseLock(); }
  const bytes = new Uint8Array(size); let at = 0;
  for (const chunk of chunks) { bytes.set(chunk, at); at += chunk.length; }
  try {
    const value = JSON.parse(new TextDecoder().decode(bytes));
    if (!ownKeys(value, Object.keys(value || {}))) throw new Error();
    return value;
  } catch { throw new DirectError('invalid_body'); }
}

async function authenticateOwner(env, id, secret, now, hash) {
  if (!uuid.test(id || '') || !tokenPattern.test(secret || '')) return null;
  const row = await env.DB.prepare('SELECT id,last_used FROM direct_owners WHERE id = ? AND secret_hash = ?').bind(id, await hash(secret)).first();
  if (!activeOwner(row, now)) return null;
  const updated = await env.DB.prepare('UPDATE direct_owners SET last_used = ? WHERE id = ? AND last_used > ?').bind(now, id, now - DIRECT_OWNER_IDLE_MS).run();
  return updated.meta.changes === 1 ? row : null;
}

async function createInvite(request, env, url, ownerId, contactId, time, hash, json) {
  const data = await readJson(request);
  if (Object.keys(data).length) return json({ error: 'invalid_body' }, 400);
  const now = time(), invite = freshToken(), inviteHash = await hash(invite), expiresAt = now + DIRECT_INVITE_MS;
  await env.DB.prepare(`INSERT OR IGNORE INTO direct_contacts(owner_id,contact_id,created_at)
    SELECT ?,?,? WHERE EXISTS(SELECT 1 FROM direct_owners WHERE id = ? AND last_used > ?)
    AND (SELECT COUNT(*) FROM direct_contacts c
      WHERE c.owner_id = ? AND (c.subscription_json IS NOT NULL OR c.invite_expires_at > ?)) < ?`)
    .bind(ownerId, contactId, now, ownerId, now - DIRECT_OWNER_IDLE_MS, ownerId, now, DIRECT_MAX_CONTACTS).run();
  const updated = await env.DB.prepare(`UPDATE direct_contacts SET invite_hash = ?,invite_expires_at = ? WHERE owner_id = ? AND contact_id = ?
    AND EXISTS(SELECT 1 FROM direct_owners WHERE id = ? AND last_used > ?)
    AND (subscription_json IS NOT NULL OR invite_expires_at > ?
      OR (SELECT COUNT(*) FROM direct_contacts c
        WHERE c.owner_id = ? AND (c.subscription_json IS NOT NULL OR c.invite_expires_at > ?)) < ?)`)
    .bind(inviteHash, expiresAt, ownerId, contactId, ownerId, now - DIRECT_OWNER_IDLE_MS, now, ownerId, now, DIRECT_MAX_CONTACTS).run();
  if (updated.meta.changes !== 1) return json({ error: 'contact_limit' }, 409);
  const inserted = await env.DB.prepare(`INSERT INTO direct_invites(invite_hash,owner_id,contact_id,created_at,expires_at)
    SELECT ?,?,?,?,? WHERE EXISTS(SELECT 1 FROM direct_contacts WHERE owner_id = ? AND contact_id = ? AND invite_hash = ?)`)
    .bind(inviteHash, ownerId, contactId, now, expiresAt, ownerId, contactId, inviteHash).run();
  if (inserted.meta.changes !== 1) return json({ error: 'invite_replaced' }, 409);
  return json({ inviteUrl: url.origin + '/direct#invite=' + invite, expiresAt }, 201);
}

async function subscribe(request, env, time, hash, json) {
  const invite = bearer(request), data = await readJson(request);
  if (!tokenPattern.test(invite || '') || !ownKeys(data, ['subscription', 'manageToken']) || !tokenPattern.test(data.manageToken || '')) return json({ error: 'invalid_subscription' }, 400);
  const now = time(), subscription = normalizeSubscription(data.subscription, now);
  if (!subscription) return json({ error: 'invalid_subscription' }, 400);
  // Validate browser key interoperability through the established library,
  // without contacting a provider or inventing protocol/curve validation here.
  try { generateRequestDetails(subscription, 'SafeShake enrollment validation', { vapidDetails: null, TTL: 0 }); }
  catch { return json({ error: 'invalid_subscription' }, 400); }
  const inviteHash = await hash(invite), manageHash = await hash(data.manageToken), serialized = JSON.stringify(subscription), subscriptionHash = await hash(serialized);
  let row = await env.DB.prepare('SELECT * FROM direct_invites WHERE invite_hash = ?').bind(inviteHash).first();
  if (!row || row.expires_at <= now) return json({ error: 'invite_expired_or_invalid' }, 410);
  // Reserve the invite for this exact enrollment before publishing a subscription.
  // Retrying the same stored manage token recovers a response lost in transit.
  await env.DB.prepare(`UPDATE direct_invites SET claimed_manage_hash = ?, claimed_subscription_hash = ?
    WHERE invite_hash = ? AND claimed_manage_hash IS NULL AND expires_at > ?
    AND EXISTS(SELECT 1 FROM direct_contacts c JOIN direct_owners o ON o.id = c.owner_id
      WHERE c.owner_id = direct_invites.owner_id AND c.contact_id = direct_invites.contact_id AND c.invite_hash = direct_invites.invite_hash AND o.last_used > ?)
    AND NOT EXISTS(SELECT 1 FROM direct_revocations WHERE manage_hash = ? AND expires_at > ?)`)
    .bind(manageHash, subscriptionHash, inviteHash, time(), time() - DIRECT_OWNER_IDLE_MS, manageHash, time()).run();
  row = await env.DB.prepare('SELECT * FROM direct_invites WHERE invite_hash = ?').bind(inviteHash).first();
  if (!row || row.claimed_manage_hash !== manageHash || row.claimed_subscription_hash !== subscriptionHash) return json({ error: 'invite_already_used_or_revoked' }, 409);
  try {
    const updated = await env.DB.prepare(`UPDATE direct_contacts SET subscription_json = ?, subscription_hash = ?, manage_hash = ?,
      paired_at = CASE WHEN manage_hash = ? AND subscription_hash = ? THEN paired_at ELSE ? END, invite_hash = NULL,invite_expires_at = NULL
      WHERE owner_id = ? AND contact_id = ? AND (invite_hash = ? OR (invite_hash IS NULL AND manage_hash = ? AND subscription_hash = ?))
      AND EXISTS(SELECT 1 FROM direct_owners WHERE id = ? AND last_used > ?)
      AND EXISTS(SELECT 1 FROM direct_invites WHERE invite_hash = ? AND claimed_manage_hash = ? AND claimed_subscription_hash = ? AND expires_at > ?)
      AND NOT EXISTS(SELECT 1 FROM direct_revocations WHERE manage_hash = ? AND expires_at > ?)`)
      .bind(serialized, subscriptionHash, manageHash, manageHash, subscriptionHash, time(), row.owner_id, row.contact_id, inviteHash,
        manageHash, subscriptionHash, row.owner_id, time() - DIRECT_OWNER_IDLE_MS, inviteHash, manageHash, subscriptionHash, time(), manageHash, time()).run();
    if (updated.meta.changes !== 1) return json({ error: 'invite_or_subscription_revoked' }, 409);
  } catch (error) {
    if (/UNIQUE constraint/i.test(String(error?.message))) return json({ error: 'manage_token_in_use' }, 409);
    throw error;
  }
  const current = await env.DB.prepare('SELECT manage_hash FROM direct_contacts WHERE owner_id = ? AND contact_id = ?').bind(row.owner_id, row.contact_id).first();
  if (current?.manage_hash !== manageHash) return json({ error: 'subscription_revoked' }, 409);
  return json({ contactId: row.contact_id, manageToken: data.manageToken });
}

async function revokeSubscription(request, env, time, hash, json) {
  const token = bearer(request);
  if (!tokenPattern.test(token || '')) return json({ error: 'unauthorized' }, 401);
  const manageHash = await hash(token);
  await env.DB.prepare(`INSERT INTO direct_revocations(manage_hash,expires_at) VALUES(?,?)
    ON CONFLICT(manage_hash) DO UPDATE SET expires_at = MAX(expires_at,excluded.expires_at)`)
    .bind(manageHash, time() + REVOCATION_MS).run();
  await env.DB.prepare('UPDATE direct_contacts SET subscription_json = NULL,subscription_hash = NULL,manage_hash = NULL,paired_at = NULL WHERE manage_hash = ?').bind(manageHash).run();
  return json({ revoked: true });
}

async function sendDirect(request, env, time, authenticate, json, hash, fetcher, readerToken, config) {
  if (!tokenPattern.test(readerToken)) return json({ error: 'invalid_reader' }, 400);
  const session = await authenticate(request, env, 'writer_hash', time);
  if (!session || session.reader_hash !== await hash(readerToken)) return json({ error: 'unauthorized' }, 401);
  if (session.expires_at <= time()) return json({ error: 'expired' }, 410);
  if (session.state !== 'active') return json({ error: 'session_ended' }, 409);
  const issued = issuedToken(readerToken, time());
  if (!issued || issued.expired) return json({ error: 'versioned_session_required' }, 400);
  const data = await readJson(request);
  if (!ownKeys(data, ['ownerId', 'contactIds', 'photoId']) || !uuid.test(data.ownerId || '') ||
      !Array.isArray(data.contactIds) || data.contactIds.length < 1 || data.contactIds.length > DIRECT_MAX_CONTACTS ||
      data.contactIds.some(id => !uuid.test(id)) || new Set(data.contactIds).size !== data.contactIds.length ||
      (Object.hasOwn(data, 'photoId') && !uuid.test(data.photoId || ''))) return json({ error: 'invalid_contacts' }, 400);
  const owner = await authenticateOwner(env, data.ownerId, request.headers.get('X-Direct-Key'), time(), hash);
  if (!owner) return json({ error: 'owner_unauthorized' }, 401);
  const binding = await env.DB.prepare('SELECT owner_id FROM direct_sessions WHERE reader_hash = ?').bind(session.reader_hash).first();
  if (binding && binding.owner_id !== data.ownerId) return json({ error: 'session_owner_conflict' }, 403);
  const kind = data.photoId ? 'photo' : 'initial';
  const parent = () => env.DB.prepare('SELECT expires_at,state FROM sessions WHERE reader_hash = ?').bind(session.reader_hash).first();
  const currentContact = id => env.DB.prepare(`SELECT c.* FROM direct_contacts c JOIN direct_owners o ON o.id = c.owner_id
    WHERE c.owner_id = ? AND c.contact_id = ? AND c.subscription_json IS NOT NULL AND c.paired_at <= ? AND o.last_used > ?`)
    .bind(data.ownerId, id, issued.issuedAt, time() - DIRECT_OWNER_IDLE_MS).first();
  const photoReady = async () => {
    if (!data.photoId) return true;
    try { await probePhotoSchema(env); } catch { return false; }
    return !!await env.DB.prepare('SELECT id FROM photos WHERE reader_hash = ? AND id = ? AND ready = 1 AND deleted = 0')
      .bind(session.reader_hash, data.photoId).first();
  };
  const eligibleContact = contact => env.DB.prepare(`SELECT c.*,s.expires_at FROM direct_contacts c
    JOIN direct_owners o ON o.id = c.owner_id JOIN sessions s ON s.reader_hash = ?
    JOIN direct_sessions b ON b.reader_hash = s.reader_hash AND b.owner_id = c.owner_id
    WHERE c.owner_id = ? AND c.contact_id = ? AND c.manage_hash = ? AND c.subscription_hash = ?
    AND c.subscription_json IS NOT NULL AND c.paired_at <= ? AND o.last_used > ? AND s.state = 'active' AND s.expires_at > ?
    AND NOT EXISTS(SELECT 1 FROM direct_revocations WHERE manage_hash = ? AND expires_at > ?)
    ${data.photoId ? 'AND EXISTS(SELECT 1 FROM photos WHERE reader_hash = ? AND id = ? AND ready = 1 AND deleted = 0)' : ''}`)
    .bind(session.reader_hash, data.ownerId, contact.contact_id, contact.manage_hash, contact.subscription_hash,
      issued.issuedAt, time() - DIRECT_OWNER_IDLE_MS, time(), contact.manage_hash, time(), ...(data.photoId ? [session.reader_hash,data.photoId] : [])).first();
  if (!await photoReady()) return json({ error: 'photo_not_ready' }, 409);
  // Unpaired, foreign, or newly paired IDs must never prevent alerts to the
  // owner's other authorized contacts. Never bind a session for an empty set.
  const contacts = new Map();
  for (const id of data.contactIds) {
    const contact = await currentContact(id);
    if (contact) contacts.set(id, contact);
  }
  if (!contacts.size) return json({ error: 'contact_not_paired_for_session' }, 403);
  if (!activeSession(await parent(), time())) return json({ error: 'expired_or_ended' }, 409);
  await env.DB.prepare(`INSERT OR IGNORE INTO direct_sessions(reader_hash,owner_id)
    SELECT ?,? WHERE EXISTS(SELECT 1 FROM sessions WHERE reader_hash = ? AND state = 'active' AND expires_at > ?)`)
    .bind(session.reader_hash, data.ownerId, session.reader_hash, time()).run();
  if ((await env.DB.prepare('SELECT owner_id FROM direct_sessions WHERE reader_hash = ?').bind(session.reader_hash).first())?.owner_id !== data.ownerId)
    return json({ error: 'session_owner_conflict_or_ended' }, 409);
  const results = await Promise.all(data.contactIds.map(async id => {
    const contact = contacts.get(id);
    if (!contact) return { contactId: id, status: 'not_paired' };
    const reserved = await env.DB.prepare(`INSERT OR IGNORE INTO direct_attempts(reader_hash,owner_id,contact_id,kind,attempted_at)
      SELECT ?,?,?,?,? WHERE EXISTS(SELECT 1 FROM sessions WHERE reader_hash = ? AND state = 'active' AND expires_at > ?)
      AND EXISTS(SELECT 1 FROM direct_sessions WHERE reader_hash = ? AND owner_id = ?)
      AND EXISTS(SELECT 1 FROM direct_contacts WHERE owner_id = ? AND contact_id = ? AND manage_hash = ? AND subscription_hash = ? AND paired_at <= ?)
      AND EXISTS(SELECT 1 FROM direct_owners WHERE id = ? AND last_used > ?)
      AND NOT EXISTS(SELECT 1 FROM direct_revocations WHERE manage_hash = ? AND expires_at > ?)`)
      .bind(session.reader_hash, data.ownerId, id, kind, time(), session.reader_hash, time(), session.reader_hash, data.ownerId,
        data.ownerId, id, contact.manage_hash, contact.subscription_hash, issued.issuedAt, data.ownerId, time() - DIRECT_OWNER_IDLE_MS,
        contact.manage_hash, time()).run();
    if (reserved.meta.changes !== 1) {
      const previous = await env.DB.prepare('SELECT status FROM direct_attempts WHERE reader_hash = ? AND contact_id = ? AND kind = ?')
        .bind(session.reader_hash, id, kind).first();
      return previous ? { contactId: id, status: 'already_attempted', previousStatus: previous.status } : { contactId: id, status: 'failed' };
    }
    let status = 'unknown', dead = false, submitted = false;
    try {
      const eventId = await hash(session.reader_hash + ':' + id + ':' + kind);
      // One final joined snapshot is the last awaited operation before local
      // request generation and provider submission; no stale parent/consent
      // snapshot can cross a later asynchronous lookup.
      const current = await eligibleContact(contact);
      if (!current) {
        status = 'failed';
      } else {
        const payload = JSON.stringify({ version: 1, title: 'SafeShake SOS',
          body: kind === 'photo' ? 'An emergency photo is ready. Open the private SOS link.' : 'An emergency alert is active. Open the private link for location and photos.',
          url: new URL(request.url).origin + '/track#' + readerToken, expiresAt: current.expires_at, eventId });
        if (new TextEncoder().encode(payload).length > 4096) throw new Error('payload');
        const detail = generateRequestDetails(JSON.parse(current.subscription_json), payload, {
          vapidDetails: config, TTL: Math.max(1, Math.ceil((current.expires_at - time()) / 1000)), urgency: 'high', topic: eventId.slice(0, 32),
        });
        if (current.expires_at <= time()) status = 'failed';
        else {
          submitted = true;
          const response = await fetcher(detail.endpoint, { method: 'POST', headers: detail.headers, body: detail.body,
            redirect: 'error', signal: AbortSignal.timeout(8000) });
          await response.body?.cancel();
          dead = response.status === 404 || response.status === 410;
          status = response.status >= 200 && response.status < 300 ? 'accepted' :
            response.status >= 400 && response.status < 500 && ![408,429].includes(response.status) ? 'failed' : 'unknown';
        }
      }
    } catch { status = submitted ? 'unknown' : 'failed'; }
    if (dead) await env.DB.prepare(`UPDATE direct_contacts SET subscription_json = NULL,subscription_hash = NULL,manage_hash = NULL,paired_at = NULL
      WHERE owner_id = ? AND contact_id = ? AND manage_hash = ? AND subscription_hash = ?`)
      .bind(data.ownerId, id, contact.manage_hash, contact.subscription_hash).run();
    // UPDATE never recreates an attempt removed by expiry cleanup.
    await env.DB.prepare('UPDATE direct_attempts SET status = ? WHERE reader_hash = ? AND contact_id = ? AND kind = ?')
      .bind(status, session.reader_hash, id, kind).run();
    return { contactId: id, status };
  }));
  return json({ results, acceptedMeaning: 'provider_accepted_not_delivery' });
}

export async function directRoute(request, env, clock, authenticate, json, hash, fetcher) {
  const url = new URL(request.url), path = url.pathname;
  const sendMatch = /^\/v1\/sessions\/([^/]+)\/direct$/.exec(path);
  if (!path.startsWith('/v1/direct/') && !sendMatch) return null;
  const time = clockOf(clock), origin = request.headers.get('Origin');
  if ((origin != null && origin !== url.origin) || request.headers.get('Sec-Fetch-Site') === 'cross-site') return json({ error: 'origin' }, 403);
  if (!env.DB || !env.READ_LIMIT || !env.CREATE_LIMIT) return json({ error: 'direct_unconfigured', enabled: false }, 503);
  if (!(await env.READ_LIMIT.limit({ key: 'direct:' + (request.headers.get('CF-Connecting-IP') || 'local') })).success) return json({ error: 'rate_limited' }, 429);
  const config = directConfiguration(env);
  try { await probeDirectSchema(env); } catch { return json({ error: 'direct_schema_unavailable', enabled: false }, 503); }
  // Revocation and owner management remain usable if a VAPID key is removed.
  try {
    if (path === '/v1/direct/config') {
      if (request.method !== 'GET') return json({ error: 'method' }, 405);
      return config ? json({ enabled: true, publicKey: config.publicKey }) : json({ enabled: false, error: 'direct_unconfigured' }, 503);
    }
    if (sendMatch) {
      if (request.method !== 'POST') return json({ error: 'method' }, 405);
      if (!config) return json({ error: 'direct_unconfigured' }, 503);
      return await sendDirect(request, env, time, authenticate, json, hash, fetcher, sendMatch[1], config);
    }
    if (path === '/v1/direct/owners') {
      if (request.method !== 'POST') return json({ error: 'method' }, 405);
      if (!(await env.CREATE_LIMIT.limit({ key: 'direct-owner:' + (request.headers.get('CF-Connecting-IP') || 'local') })).success) return json({ error: 'rate_limited' }, 429);
      const data = await readJson(request);
      if (!ownKeys(data, ['id','secret']) || !uuid.test(data.id || '') || !tokenPattern.test(data.secret || '')) return json({ error: 'invalid_owner' }, 400);
      const now = time(), secretHash = await hash(data.secret);
      await env.DB.prepare('INSERT OR IGNORE INTO direct_owners(id,secret_hash,created_at,last_used) VALUES(?,?,?,?)').bind(data.id, secretHash, now, now).run();
      const row = await env.DB.prepare('SELECT secret_hash,last_used FROM direct_owners WHERE id = ?').bind(data.id).first();
      if (row?.secret_hash !== secretHash) return json({ error: 'owner_conflict' }, 409);
      if (!activeOwner(row, now)) return json({ error: 'owner_expired' }, 410);
      await env.DB.prepare('UPDATE direct_owners SET last_used = ? WHERE id = ?').bind(now, data.id).run();
      return json({ id: data.id });
    }
    if (path === '/v1/direct/subscribe') {
      if (request.method !== 'POST') return json({ error: 'method' }, 405);
      if (!config) return json({ error: 'direct_unconfigured' }, 503);
      return await subscribe(request, env, time, hash, json);
    }
    if (path === '/v1/direct/subscription') {
      if (request.method !== 'DELETE') return json({ error: 'method' }, 405);
      return await revokeSubscription(request, env, time, hash, json);
    }
    const ownerMatch = /^\/v1\/direct\/owners\/([^/]+)\/contacts(?:\/([^/]+)(\/invite)?)?$/.exec(path);
    if (!ownerMatch) return json({ error: 'not_found' }, 404);
    const [, ownerId, contactId, invite] = ownerMatch;
    if (!uuid.test(ownerId) || (contactId && !uuid.test(contactId))) return json({ error: 'invalid_id' }, 400);
    if (!await authenticateOwner(env, ownerId, bearer(request), time(), hash)) return json({ error: 'owner_unauthorized' }, 401);
    if (!contactId && request.method === 'GET') {
      const contacts = await env.DB.prepare(`SELECT c.contact_id,c.subscription_json,c.invite_expires_at AS expires_at FROM direct_contacts c
        WHERE c.owner_id = ? AND (c.subscription_json IS NOT NULL OR c.invite_expires_at > ?) ORDER BY c.created_at,c.contact_id`)
        .bind(ownerId, time()).all();
      return json({ contacts: contacts.results.map(row => ({ id: row.contact_id, status: row.subscription_json ? 'paired' : 'invited',
        ...(row.expires_at > time() ? { expiresAt: row.expires_at } : {}) })) });
    }
    if (contactId && invite && request.method === 'POST') return await createInvite(request, env, url, ownerId, contactId, time, hash, json);
    if (contactId && !invite && request.method === 'DELETE') {
      await env.DB.prepare('DELETE FROM direct_contacts WHERE owner_id = ? AND contact_id = ?').bind(ownerId, contactId).run();
      await env.DB.prepare('DELETE FROM direct_invites WHERE owner_id = ? AND contact_id = ?').bind(ownerId, contactId).run();
      return json({ revoked: true });
    }
    return json({ error: 'method' }, 405);
  } catch (error) {
    if (error instanceof DirectError) return json({ error: error.message }, error.status);
    throw error;
  }
}

export async function cleanupDirect(env, now) {
  const summary = { directOwnersCleaned: 0, directCleanupFailed: 0 };
  if (!await hasDirectSchema(env)) return summary;
  const owners = await env.DB.prepare('SELECT id FROM direct_owners WHERE last_used <= ? ORDER BY last_used LIMIT 100').bind(now - DIRECT_OWNER_IDLE_MS).all();
  for (const owner of owners.results) {
    try {
      const removed = await env.DB.prepare('DELETE FROM direct_owners WHERE id = ? AND last_used <= ?').bind(owner.id, now - DIRECT_OWNER_IDLE_MS).run();
      if (removed.meta.changes !== 1) continue;
      await env.DB.prepare('DELETE FROM direct_contacts WHERE owner_id = ?').bind(owner.id).run();
      await env.DB.prepare('DELETE FROM direct_invites WHERE owner_id = ?').bind(owner.id).run();
      await env.DB.prepare('DELETE FROM direct_attempts WHERE owner_id = ?').bind(owner.id).run();
      await env.DB.prepare('DELETE FROM direct_sessions WHERE owner_id = ?').bind(owner.id).run();
      summary.directOwnersCleaned++;
    } catch { summary.directCleanupFailed++; }
  }
  // Reconcile an interrupted owner cleanup and expired short-lived enrollment data.
  for (const table of ['direct_contacts','direct_invites','direct_attempts','direct_sessions'])
    await env.DB.prepare(`DELETE FROM ${table} WHERE rowid IN (SELECT t.rowid FROM ${table} t LEFT JOIN direct_owners o ON o.id = t.owner_id WHERE o.id IS NULL LIMIT 100)`).bind().run();
  await env.DB.prepare('DELETE FROM direct_invites WHERE rowid IN (SELECT rowid FROM direct_invites WHERE expires_at <= ? LIMIT 100)').bind(now).run();
  await env.DB.prepare('DELETE FROM direct_revocations WHERE rowid IN (SELECT rowid FROM direct_revocations WHERE expires_at <= ? LIMIT 100)').bind(now).run();
  for (const table of ['direct_attempts','direct_sessions'])
    await env.DB.prepare(`DELETE FROM ${table} WHERE rowid IN (SELECT t.rowid FROM ${table} t LEFT JOIN sessions s ON s.reader_hash = t.reader_hash WHERE s.reader_hash IS NULL LIMIT 100)`).bind().run();
  await env.DB.prepare(`DELETE FROM direct_contacts WHERE subscription_json IS NULL AND (invite_expires_at IS NULL OR invite_expires_at <= ?)`)
    .bind(now).run();
  return summary;
}
