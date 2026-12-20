import { page, pageScript, pageStyle } from './page.mjs';
import { audioRoute,cleanupSessions,audioMarkup,audioScript } from './audio.mjs';
import { photoRoute, photoMarkup, photoScript, probePhotoSchema, PHOTO_MAX_BYTES, PHOTO_MAX_PER_SESSION } from './photos.mjs';
import { whatsappRoute, whatsappConfiguration, probeWhatsAppSchema, WHATSAPP_MAX_RECIPIENTS } from './whatsapp.mjs';
import { directRoute, directConfiguration, probeDirectSchema, DIRECT_MAX_CONTACTS } from './direct.mjs';
import { directPage, directScript, directStyle, directServiceWorker } from './direct-page.mjs';
import { SESSION_MS, CLOCK_SKEW_MS, TOKEN_VERSION, tokenPattern, issuedToken, clockOf } from './policy.mjs';

const headers = {
  'Cache-Control':'no-store', 'Referrer-Policy':'no-referrer',
  'X-Content-Type-Options':'nosniff',
  'Content-Security-Policy':"default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; media-src blob:; img-src blob:; base-uri 'none'; frame-ancestors 'none'; form-action 'none'"
};
const json = (value, status=200) => new Response(JSON.stringify(value), {status, headers:{...headers,'Content-Type':'application/json'}});
async function hash(token) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(token));
  return [...new Uint8Array(bytes)].map(b=>b.toString(16).padStart(2,'0')).join('');
}
async function body(request) {
  if (Number(request.headers.get('Content-Length') || 0) > 2048) throw new Error('body');
  // Read with a strict cap even when a client omits Content-Length.
  const reader=request.body?.getReader(); if (!reader) throw new Error('body');
  const chunks=[]; let size=0;
  try { while(true) {const {done,value}=await reader.read(); if(done) break; size+=value.length; if(size>2048) {await reader.cancel(); throw new Error('body');} chunks.push(value);} }
  finally {reader.releaseLock();}
  const buffer=new Uint8Array(size); let offset=0; for(const chunk of chunks){buffer.set(chunk,offset);offset+=chunk.length;}
  const value=JSON.parse(new TextDecoder().decode(buffer));
  if(!value || Array.isArray(value) || typeof value!=='object') throw new Error('body');
  return value;
}
function validPoint(p, now) {
  return p && Number.isFinite(p.latitude) && p.latitude>=-90 && p.latitude<=90 &&
    Number.isFinite(p.longitude) && p.longitude>=-180 && p.longitude<=180 &&
    Number.isFinite(p.accuracyMeters) && p.accuracyMeters>=0 && p.accuracyMeters<=100000 &&
    Number.isSafeInteger(p.timestampEpochMs) && p.timestampEpochMs<=now+60000 && p.timestampEpochMs>=now-900000;
}
async function authenticate(request, env, column, clock=Date.now) {
  const token=request.headers.get('Authorization')?.replace(/^Bearer /,'');
  if(!tokenPattern.test(token || '')) return null;
  const hashed=await hash(token);
  const session=await env.DB.prepare(`SELECT * FROM sessions WHERE ${column} = ?`).bind(hashed).first();
  if(session)return session;
  if(column==='reader_hash' && await env.DB.prepare('SELECT reader_hash FROM revoked_readers WHERE reader_hash = ?').bind(hashed).first())return {expires_at:0};
  if(column==='reader_hash' && issuedToken(token,clockOf(clock)())?.expired)return {expires_at:0};
  return null;
}
async function capabilities(env) {
  const whatsappConfig = whatsappConfiguration(env);
  const directConfig = directConfiguration(env);
  const checks = { database: 'unconfigured', audio: 'unconfigured', photoSchema: 'unconfigured', whatsappSchema: 'unconfigured', whatsapp: whatsappConfig ? 'configured' : 'unconfigured', directSchema: 'unconfigured', direct: directConfig ? 'configured' : 'unconfigured', limits: 'unconfigured' };
  await Promise.all([
    (async () => {
      if (!env.DB) return;
      try {
        await env.DB.prepare('SELECT token_version,reader_valid_until FROM sessions LIMIT 0').bind().all();
        await env.DB.prepare('SELECT deleted,ready,object_key FROM recordings LIMIT 0').bind().all();
        await env.DB.prepare('SELECT expires_at FROM revoked_readers LIMIT 0').bind().all();
        checks.database = 'ok';
      } catch { checks.database = 'unavailable'; }
    })(),
    (async () => {
      if (!env.DB) return;
      try { await probePhotoSchema(env); checks.photoSchema = 'ok'; }
      catch { checks.photoSchema = 'unavailable'; }
    })(),
    (async () => {
      if (!env.DB) return;
      try { await probeWhatsAppSchema(env); checks.whatsappSchema = 'ok'; }
      catch { checks.whatsappSchema = 'unavailable'; }
    })(),
    (async () => {
      if (!env.DB) return;
      try { await probeDirectSchema(env); checks.directSchema = 'ok'; }
      catch { checks.directSchema = 'unavailable'; }
    })(),
    (async () => {
      if (!env.AUDIO) return;
      try {
        // Probe the binding without creating an object or returning bucket data.
        await env.AUDIO.list({ prefix: '__safeshake_readiness__/', limit: 1 });
        checks.audio = 'ok';
      } catch { checks.audio = 'unavailable'; }
    })(),
  ]);
  if (typeof env.CREATE_LIMIT?.limit === 'function' && typeof env.READ_LIMIT?.limit === 'function') checks.limits = 'ok';
  const tracking = checks.database === 'ok' && checks.limits === 'ok';
  const audioBackup = tracking && checks.audio === 'ok';
  const photoBackup = tracking && checks.audio === 'ok' && checks.photoSchema === 'ok';
  const whatsapp = tracking && !!whatsappConfig && checks.whatsappSchema === 'ok';
  const directAlerts = tracking && !!directConfig && checks.directSchema === 'ok';
  return { apiVersion: 1, ready: tracking && audioBackup && photoBackup && (!whatsappConfig || whatsapp),
    capabilities: { tracking, audioBackup, photoBackup, whatsapp, directAlerts },
    direct: { maxContacts: DIRECT_MAX_CONTACTS, acceptedMeaning: 'provider_accepted_not_delivery' },
    photo: { maxBytes: PHOTO_MAX_BYTES, maxPerSession: PHOTO_MAX_PER_SESSION },
    whatsapp: { maxRecipients: WHATSAPP_MAX_RECIPIENTS, maxInitialPerRecipient: 1, maxPhotosPerRecipient: 1, acceptedMeaning: 'api_accepted_not_delivery',
      transport: whatsappConfig?.transport || 'unconfigured', experimental: whatsappConfig?.transport === 'linked_device' },
    session: { maxDurationMs: SESSION_MS, maxClockSkewMs: CLOCK_SKEW_MS, tokenVersion: TOKEN_VERSION }, checks };
}

export async function handle(request, env, clock=Date.now, fetcher=fetch) {
  const time = clockOf(clock), now = time();
  const url=new URL(request.url), path=url.pathname;
  const direct=await directRoute(request,env,time,authenticate,json,hash,fetcher);
  if(direct)return direct;
  const whatsapp=await whatsappRoute(request,env,time,authenticate,json,hash,body,validPoint,fetcher);
  if(whatsapp)return whatsapp;
  const photo=await photoRoute(request,env,time,authenticate,json,headers,hash);
  if(photo)return photo;
  const audio=await audioRoute(request,env,time,authenticate,json,headers);
  if(audio)return audio;
  if(request.method==='GET' && path==='/health') return json({ok:true});
  if(request.method==='GET' && path==='/v1/capabilities') {
    if (env.READ_LIMIT && !(await env.READ_LIMIT.limit({key:'capabilities:'+(request.headers.get('CF-Connecting-IP') || 'local')})).success) return json({error:'rate_limited'},429);
    const result = await capabilities(env);
    return json(result, result.ready ? 200 : 503);
  }
  if(request.method==='GET' && ['/track','/'].includes(path)) return new Response(page.replace('</main>',photoMarkup+audioMarkup+'</main>'),{headers:{...headers,'Content-Type':'text/html; charset=utf-8'}});
  if(request.method==='GET' && path==='/tracking.js') return new Response(pageScript+audioScript+photoScript,{headers:{...headers,'Content-Type':'text/javascript; charset=utf-8'}});
  if(request.method==='GET' && path==='/tracking.css') return new Response(pageStyle,{headers:{...headers,'Content-Type':'text/css; charset=utf-8'}});
  const directHeaders={...headers,'Content-Security-Policy':"default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; worker-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'"};
  if(request.method==='GET' && path==='/direct')return new Response(directPage,{headers:{...directHeaders,'Content-Type':'text/html; charset=utf-8'}});
  if(request.method==='GET' && path==='/direct.js')return new Response(directScript,{headers:{...directHeaders,'Content-Type':'text/javascript; charset=utf-8'}});
  if(request.method==='GET' && path==='/direct.css')return new Response(directStyle,{headers:{...directHeaders,'Content-Type':'text/css; charset=utf-8'}});
  if(request.method==='GET' && path==='/direct-sw.js')return new Response(directServiceWorker,{headers:{...directHeaders,'Content-Type':'text/javascript; charset=utf-8','Service-Worker-Allowed':'/direct'}});
  if(path==='/v1/sessions' && request.method==='POST') {
    const ip=request.headers.get('CF-Connecting-IP') || 'local';
    if(!(await env.CREATE_LIMIT.limit({key:ip})).success) return json({error:'rate_limited'},429);
    const data=await body(request);
    if(!tokenPattern.test(data.readerToken || '') || !tokenPattern.test(data.writerToken || '') || data.readerToken===data.writerToken) return json({error:'invalid_tokens'},400);
    const reader=await hash(data.readerToken), writer=await hash(data.writerToken);
    const revoked=await env.DB.prepare('SELECT reader_hash FROM revoked_readers WHERE reader_hash = ?').bind(reader).first();
    if(revoked)return json({error:'expired'},410);
    const existing=await env.DB.prepare('SELECT * FROM sessions WHERE reader_hash = ?').bind(reader).first();
    if(existing) {
      if(existing.writer_hash!==writer) return json({error:'conflict'},409);
      if(existing.expires_at<=time()) return json({error:'expired'},410);
      return json({state:existing.state, expiresAt:existing.expires_at});
    }
    const receivedAt = time();
    const readerIssue = issuedToken(data.readerToken, receivedAt), writerIssue = issuedToken(data.writerToken, receivedAt);
    if (readerIssue?.expired || writerIssue?.expired) return json({error:'expired'},410);
    if (!readerIssue || !writerIssue) return json({error:'invalid_token_issuance'},400);
    if(!Number.isSafeInteger(data.expiresAt) || data.expiresAt<=receivedAt || data.expiresAt>receivedAt+SESSION_MS+CLOCK_SKEW_MS) return json({error:'invalid_expiry'},400);
    const expiresAt = Math.min(data.expiresAt, receivedAt + SESSION_MS, readerIssue.validUntil, writerIssue.validUntil);
    const result=await env.DB.prepare('INSERT OR IGNORE INTO sessions(reader_hash,writer_hash,expires_at,updated_at,token_version,reader_valid_until) SELECT ?,?,?,?,?,? WHERE NOT EXISTS (SELECT 1 FROM revoked_readers WHERE reader_hash = ?)').bind(reader,writer,expiresAt,receivedAt,TOKEN_VERSION,readerIssue.validUntil,reader).run();
    if(result.meta.changes!==1) {
      const raced=await env.DB.prepare('SELECT * FROM sessions WHERE reader_hash = ?').bind(reader).first();
      if(raced && raced.writer_hash===writer) return json({state:raced.state,expiresAt:raced.expires_at});
      if(await env.DB.prepare('SELECT reader_hash FROM revoked_readers WHERE reader_hash = ?').bind(reader).first())return json({error:'expired'},410);
      return json({error:'conflict'},409);
    }
    return json({state:'active',expiresAt},201);
  }
  const write=path==='/v1/session';
  const read=path==='/v1/view' || path==='/v1/ack';
  if(!write && !read) return json({error:'not_found'},404);
  if(!((path==='/v1/view' && request.method==='GET') || (path==='/v1/ack' && request.method==='POST') || (write && request.method==='PUT'))) return json({error:'method'},405);
  const session=await authenticate(request,env,write?'writer_hash':'reader_hash',time);
  if(!session) return json({error:'unauthorized'},401);
  if(session.expires_at<=time()) return json({error:'expired'},410);
  if(read && !(await env.READ_LIMIT.limit({key:session.reader_hash})).success) return json({error:'rate_limited'},429);
  if(path==='/v1/view') return json({state:session.state, expiresAt:session.expires_at, updatedAt:session.updated_at,
    acknowledgedAt:session.acknowledged_at, point:session.point?JSON.parse(session.point):null});
  if(path==='/v1/ack') {
    await env.DB.prepare('UPDATE sessions SET acknowledged_at = COALESCE(acknowledged_at, ?) WHERE reader_hash = ?').bind(now,session.reader_hash).run();
    return json({acknowledged:true});
  }
  const data=await body(request);
  if(!['active','safe','stopped'].includes(data.state)) return json({error:'invalid_state'},400);
  if(session.state!=='active') return json({state:session.state}); // cannot reopen an ended session
  if(data.state!=='active') {
    await env.DB.prepare("UPDATE sessions SET state = ?, point = NULL, updated_at = ? WHERE writer_hash = ? AND state = 'active'").bind(data.state,now,session.writer_hash).run();
    const ended=await env.DB.prepare('SELECT * FROM sessions WHERE writer_hash = ?').bind(session.writer_hash).first();
    return json({state:ended.state});
  }
  if(!Number.isSafeInteger(data.sequence) || data.sequence<=0 || !validPoint(data.point,now)) return json({error:'invalid_point'},400);
  const point={latitude:data.point.latitude,longitude:data.point.longitude,accuracyMeters:data.point.accuracyMeters,timestampEpochMs:data.point.timestampEpochMs};
  await env.DB.prepare("UPDATE sessions SET sequence = ?, point = ?, updated_at = ? WHERE writer_hash = ? AND state = 'active' AND sequence < ? AND expires_at > ?")
    .bind(data.sequence,JSON.stringify(point),now,session.writer_hash,data.sequence,now).run();
  return json({state:'active'});
}
export default {
  async fetch(request,env) {
    try {return await handle(request,env);} catch(error) {return json({error:error instanceof SyntaxError || error.message==='body' ? 'invalid_body':'server_error'},error instanceof SyntaxError || error.message==='body'?400:503);}
  },
  async scheduled(_event,env) {
    try {
      const summary = await cleanupSessions(env, Date.now());
      // Aggregate operational data only: no identities, tokens, locations or audio.
      const log=summary.failed>0?console.warn:console.info;
      log(JSON.stringify({event:'cleanup_summary',...summary}));
    } catch {
      console.error(JSON.stringify({event:'cleanup_failed',code:'storage_unavailable'}));
      throw new Error('cleanup_failed');
    }
  }
};
