import { clockOf, SESSION_MS, tokenPattern } from './policy.mjs';

export const PHOTO_MAX_BYTES = 2 * 1024 * 1024;
export const PHOTO_MAX_PER_SESSION = 1;
const photoPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

// The photo schema is an independent capability: an operator can still use
// tracking/audio while applying the optional photo migration.
export async function probePhotoSchema(env) {
  await env.DB.prepare('SELECT id,object_key,captured_at,bytes,content_hash,deleted,ready FROM photos LIMIT 0').bind().all();
}

export async function hasPhotoSchema(env) {
  try { await probePhotoSchema(env); return true; }
  catch (error) {
    if (/no such table:\s*(?:main\.)?photos\b/i.test(String(error?.message))) return false;
    throw error;
  }
}

async function binary(request) {
  if (Number(request.headers.get('Content-Length') || 0) > PHOTO_MAX_BYTES) return null;
  const reader = request.body?.getReader();
  if (!reader) return new Uint8Array();
  const chunks = []; let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > PHOTO_MAX_BYTES) { await reader.cancel(); return null; }
      chunks.push(value);
    }
  } finally { reader.releaseLock(); }
  const bytes = new Uint8Array(size); let offset = 0;
  for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
  return bytes;
}

async function digest(bytes) {
  return [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))].map(b => b.toString(16).padStart(2, '0')).join('');
}

export async function photoRoute(request, env, clock, authenticate, json, headers, hash) {
  const match = /^\/v1\/sessions\/([^/]+)\/photos(?:\/([^/]+))?$/.exec(new URL(request.url).pathname);
  if (!match) return null;
  const [, readerToken, id] = match;
  if (!tokenPattern.test(readerToken)) return json({ error: 'invalid_reader' }, 400);
  if (id !== undefined && !photoPattern.test(id)) return json({ error: 'invalid_id' }, 400);
  if ((id === undefined && request.method !== 'GET') ||
      (id !== undefined && !['GET', 'PUT', 'DELETE'].includes(request.method))) return json({ error: 'method' }, 405);

  const time = clockOf(clock), now = time();
  const writer = request.method === 'PUT' || request.method === 'DELETE';
  const session = await authenticate(request, env, writer ? 'writer_hash' : 'reader_hash', time);
  if (!session) return json({ error: 'unauthorized' }, 401);
  if (session.expires_at <= time()) return json({ error: 'expired' }, 410);
  // A credential for one SOS must never address a different SOS through its URL.
  if (session.reader_hash !== await hash(readerToken)) return json({ error: 'unauthorized' }, 401);
  if (!env.AUDIO) return json({ error: 'photo_backup_unconfigured' }, 503);
  try { await probePhotoSchema(env); }
  catch { return json({ error: 'photo_schema_unavailable' }, 503); }
  if (!(await env.READ_LIMIT.limit({ key: session.reader_hash })).success) return json({ error: 'rate_limited' }, 429);

  const base = '/v1/sessions/' + readerToken + '/photos';
  if (id === undefined) {
    const rows = await env.DB.prepare('SELECT id,captured_at,bytes FROM photos WHERE reader_hash = ? AND deleted = 0 AND ready = 1').bind(session.reader_hash).all();
    if (session.expires_at <= time()) return json({ error: 'expired' }, 410);
    return json({ expiresAt: session.expires_at, photos: rows.results.map(row => ({
      id: row.id, capturedAt: row.captured_at, bytes: row.bytes, url: base + '/' + row.id,
    })) });
  }

  const key = 'photos/' + session.reader_hash + '/' + id;
  let existing = await env.DB.prepare('SELECT * FROM photos WHERE reader_hash = ?').bind(session.reader_hash).first();
  if (request.method === 'GET') {
    if (!existing || existing.id !== id || existing.deleted || !existing.ready) return json({ error: 'not_found' }, 404);
    const object = await env.AUDIO.get(key);
    if (!object) return json({ error: 'unavailable' }, 503);
    if (session.expires_at <= time()) return json({ error: 'expired' }, 410);
    // A deletion during object retrieval must not restore the photo to a reader.
    const current = await env.DB.prepare('SELECT deleted,ready FROM photos WHERE reader_hash = ? AND id = ?').bind(session.reader_hash, id).first();
    if (session.expires_at <= time()) return json({ error: 'expired' }, 410);
    if (!current || current.deleted || !current.ready) return json({ error: 'not_found' }, 404);
    return new Response(object.body, { headers: { ...headers, 'Content-Type': 'image/jpeg',
      'Content-Disposition': `attachment; filename="safeshake-${id}.jpg"` } });
  }

  if (request.method === 'DELETE') {
    // Reserving the only slot bounds tombstones without permitting resurrection
    // if a delayed upload is still on its way from the sender.
    await env.DB.prepare('INSERT OR IGNORE INTO photos(reader_hash,id,object_key,captured_at,bytes,content_hash,deleted) SELECT ?,?,?,?,0,?,1 WHERE EXISTS (SELECT 1 FROM sessions WHERE reader_hash = ? AND expires_at > ?)')
      .bind(session.reader_hash, id, key, now, '', session.reader_hash, time()).run();
    await env.DB.prepare('UPDATE photos SET deleted = 1, ready = 0 WHERE reader_hash = ? AND id = ?').bind(session.reader_hash, id).run();
    await env.AUDIO.delete(key);
    return json({ deleted: true });
  }

  if (session.state !== 'active') return json({ error: 'session_ended' }, 409);
  if (existing && existing.id !== id) return json({ error: 'quota' }, 409);
  if (existing?.deleted) return json({ error: 'deleted' }, 409);
  if (request.headers.get('Content-Type') !== 'image/jpeg') return json({ error: 'content_type' }, 415);
  const capturedAt = Number(request.headers.get('X-Captured-At'));
  if (!request.headers.has('X-Captured-At') || !Number.isSafeInteger(capturedAt) || capturedAt > now + 60000 || capturedAt < now - SESSION_MS) return json({ error: 'capture_time' }, 400);
  const bytes = await binary(request);
  if (!bytes) return json({ error: 'too_large' }, 413);
  if (bytes.length < 5 || bytes[0] !== 0xff || bytes[1] !== 0xd8 || bytes[2] !== 0xff || bytes.at(-2) !== 0xff || bytes.at(-1) !== 0xd9) return json({ error: 'invalid_jpeg' }, 422);
  const contentHash = await digest(bytes);

  // Reserve against a live, active parent in the same statement. A body that
  // finishes after Safe, expiry or cleanup cannot create orphan metadata.
  await env.DB.prepare("INSERT OR IGNORE INTO photos(reader_hash,id,object_key,captured_at,bytes,content_hash) SELECT ?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM sessions WHERE reader_hash = ? AND expires_at > ? AND state = 'active')")
    .bind(session.reader_hash, id, key, capturedAt, bytes.length, contentHash, session.reader_hash, time()).run();
  existing = await env.DB.prepare('SELECT * FROM photos WHERE reader_hash = ?').bind(session.reader_hash).first();
  const live = await env.DB.prepare('SELECT expires_at,state FROM sessions WHERE reader_hash = ?').bind(session.reader_hash).first();
  if (!live || live.expires_at <= time()) return json({ error: 'expired' }, 410);
  if (live.state !== 'active') return json({ error: 'session_ended' }, 409);
  if (!existing || existing.id !== id) return json({ error: 'quota' }, 409);
  if (existing.deleted) return json({ error: 'deleted' }, 409);
  if (existing.bytes !== bytes.length || existing.captured_at !== capturedAt || existing.content_hash !== contentHash) return json({ error: 'conflict' }, 409);
  if (existing.ready) return json({ uploaded: true });

  await env.AUDIO.put(key, bytes, { httpMetadata: { contentType: 'image/jpeg' } });
  const current = () => env.DB.prepare('SELECT p.deleted,p.ready,s.expires_at,s.state FROM photos p LEFT JOIN sessions s ON s.reader_hash = p.reader_hash WHERE p.reader_hash = ? AND p.id = ?').bind(session.reader_hash, id).first();
  async function rejectUncommitted(row) {
    const expired = !row || row.expires_at == null || row.expires_at <= time();
    const deleted = !!row?.deleted;
    // A parallel, identical upload may already have committed before Safe.
    // Preserve that published photo; an unfinished upload cannot publish now.
    if (expired || deleted || !row.ready) {
      if (!expired && !deleted) await env.DB.prepare('UPDATE photos SET deleted = 1, ready = 0 WHERE reader_hash = ? AND id = ? AND ready = 0').bind(session.reader_hash, id).run();
      await env.AUDIO.delete(key);
      if (expired) await env.DB.prepare('DELETE FROM photos WHERE reader_hash = ? AND id = ? AND NOT EXISTS (SELECT 1 FROM sessions WHERE reader_hash = ? AND expires_at > ?)').bind(session.reader_hash, id, session.reader_hash, time()).run();
    }
    return json({ error: expired ? 'expired' : deleted ? 'deleted' : 'session_ended' }, expired ? 410 : 409);
  }
  let row = await current();
  if (!row || row.deleted || row.expires_at == null || row.expires_at <= time() || row.state !== 'active') return rejectUncommitted(row);
  const committed = await env.DB.prepare("UPDATE photos SET ready = 1 WHERE reader_hash = ? AND id = ? AND deleted = 0 AND EXISTS (SELECT 1 FROM sessions WHERE reader_hash = ? AND expires_at > ? AND state = 'active')")
    .bind(session.reader_hash, id, session.reader_hash, time()).run();
  if (committed.meta.changes !== 1) return rejectUncommitted(await current());
  return json({ uploaded: true });
}

export const photoMarkup = '<section><h2>Emergency photo</h2><p>A GPS-stamped photo appears only if the sender enabled sharing. Access ends when this link expires, including after Safe. Downloaded copies cannot be recalled.</p><button id="load-photo">Load emergency photo</button><p id="photo-status" role="status"></p><div id="photos"></div></section>';

export const photoScript = `
const photoUrls=new Set();let photoGeneration=0;
const validPhotoToken=/^[A-Za-z0-9_-]{43}$/.test(token);
function clearPhoto(){photoGeneration++;el('photos').replaceChildren();photoUrls.forEach(u=>URL.revokeObjectURL(u));photoUrls.clear();}
el('load-photo').disabled=!validPhotoToken;
el('load-photo').onclick=async()=>{
 if(!validPhotoToken)return;clearPhoto();const generation=photoGeneration;el('load-photo').disabled=true;
 try{
  if(deadline && Date.now()>=deadline)throw Error('expired');
  const base='/v1/sessions/'+token+'/photos';
  const response=await fetch(base,{headers:{Authorization:'Bearer '+token},cache:'no-store',signal:AbortSignal.timeout(10000)});
  if(response.status===410)deadline=Date.now();if(!response.ok)throw Error('unavailable');
  const data=await response.json();if(generation!==photoGeneration)return;
  if(!Number.isSafeInteger(data.expiresAt) || !Array.isArray(data.photos) || data.photos.length>1)throw Error('unavailable');
  deadline=deadline?Math.min(deadline,data.expiresAt):data.expiresAt;if(Date.now()>=deadline)throw Error('expired');
  if(!data.photos.length){el('photo-status').textContent='No shared photo yet. Reload after the sender connects and captures it.';return;}
  const photo=data.photos[0];
  if(!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(photo.id) || !Number.isSafeInteger(photo.capturedAt))throw Error('unavailable');
  const image=await fetch(base+'/'+photo.id,{headers:{Authorization:'Bearer '+token},cache:'no-store',signal:AbortSignal.timeout(10000)});
  if(image.status===410)deadline=Date.now();if(!image.ok)throw Error('unavailable');
  const blob=await image.blob();if(generation!==photoGeneration || Date.now()>=deadline)return;
  if(blob.size>2097152 || (blob.type && blob.type!=='image/jpeg'))throw Error('unavailable');
  const url=URL.createObjectURL(blob);photoUrls.add(url);
  const picture=document.createElement('img'),label=document.createElement('p');
  picture.alt='Emergency photo with the location details recorded by the sender';picture.className='emergency-photo';picture.src=url;
  label.textContent='Captured '+new Date(photo.capturedAt).toLocaleString()+'. Location and accuracy are recorded in the image; this is not a live view.';
  el('photos').append(picture,label);el('photo-status').textContent='Shared emergency photo.';
 }catch{if(generation===photoGeneration)el('photo-status').textContent=deadline && Date.now()>=deadline?'Photo access expired.':'Photo unavailable, deleted, or sharing is not configured. Check with the sender.';}
 finally{if(generation===photoGeneration)el('load-photo').disabled=!validPhotoToken || (!!deadline && Date.now()>=deadline);}
};
setInterval(()=>{if(deadline && Date.now()>=deadline){clearPhoto();el('load-photo').disabled=true;el('photo-status').textContent='Photo access expired.';}},1000);
`;
