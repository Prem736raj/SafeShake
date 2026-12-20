import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes, randomUUID, createHash } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve, dirname, basename } from 'node:path';
import vm from 'node:vm';
import { handle } from '../src/worker.mjs';
import { cleanupSessions } from '../src/audio.mjs';
import { pageScript } from '../src/page.mjs';
import { SESSION_MS, CLOCK_SKEW_MS } from '../src/policy.mjs';
import { database, limiter } from '../local-db.mjs';
import { token } from './fixtures.mjs';

const digest = value => createHash('sha256').update(value).digest('hex');
const mp4 = new Uint8Array([0,0,0,16,102,116,121,112,77,52,65,32,0,0,0,0]);
function fixture() {
  const clock = { now: Math.floor(Date.now() / 1000) * 1000 };
  const objects = new Map();
  const env = { DB: database(), CREATE_LIMIT: limiter(100), READ_LIMIT: limiter(1000), AUDIO: {
    async put(key, bytes) { objects.set(key, new Uint8Array(bytes)); },
    async get(key) { return objects.has(key) ? {body: objects.get(key)} : null; },
    async delete(keys) { for (const key of Array.isArray(keys) ? keys : [keys]) objects.delete(key); },
    async list() { return {objects: []}; },
  }};
  const call = (path, method='GET', credential=null, body=null, headers={}) => handle(new Request('https://test'+path, {
    method, headers: {...(credential ? {Authorization: 'Bearer '+credential} : {}), ...headers},
    ...(body == null ? {} : {body, duplex:'half'}),
  }), env, () => clock.now);
  async function session(expiresAt=clock.now+SESSION_MS, reader=token(clock.now), writer=token(clock.now)) {
    const response = await call('/v1/sessions','POST',null,JSON.stringify({readerToken:reader,writerToken:writer,expiresAt}));
    assert.equal(response.status,201);
    return {reader,writer,expiresAt:(await response.json()).expiresAt};
  }
  const upload = (session, id=randomUUID(), body=mp4) => call('/v1/audio/'+id,'PUT',session.writer,body,
    {'Content-Type':'audio/mp4','X-Clip-Duration-Ms':'1000','X-Clip-Created-At':String(clock.now)});
  return {env,clock,objects,call,session,upload};
}

test('new sessions use issued v1 credentials and never exceed the two-hour server deadline', async () => {
  const f=fixture(), now=f.clock.now;
  const reader=token(now+CLOCK_SKEW_MS), writer=token(now+CLOCK_SKEW_MS);
  const s=await f.session(now+SESSION_MS+CLOCK_SKEW_MS,reader,writer);
  assert.equal(s.expiresAt,now+SESSION_MS);
  const row=f.env.DB.raw.prepare('SELECT token_version,reader_valid_until FROM sessions').get();
  assert.equal(row.token_version,1);
  assert.equal(row.reader_valid_until,now+CLOCK_SKEW_MS+SESSION_MS);
  for(const issue of [now+CLOCK_SKEW_MS+1000,now-SESSION_MS]) {
    const response=await f.call('/v1/sessions','POST',null,JSON.stringify({readerToken:token(issue),writerToken:token(issue),expiresAt:now+SESSION_MS}));
    assert.equal(response.status,issue>now?400:410);
  }
  const legacy=randomBytes(32); legacy[0]=0xff;
  assert.equal((await f.call('/v1/sessions','POST',null,JSON.stringify({readerToken:legacy.toString('base64url'),writerToken:token(now),expiresAt:now+SESSION_MS}))).status,400);
  assert.equal((await f.call('/v1/sessions','POST',null,JSON.stringify({readerToken:token(now),writerToken:token(now),expiresAt:now+6*60*60*1000}))).status,400);
});

test('versioned revocations remain until creation eligibility ends, then prune without reopening links', async () => {
  const f=fixture(), start=f.clock.now;
  const s=await f.session(start+1000);
  f.clock.now=start+1000;
  await cleanupSessions(f.env,f.clock.now);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM revoked_readers').get().n,1);
  const recreate=()=>f.call('/v1/sessions','POST',null,JSON.stringify({readerToken:s.reader,writerToken:token(f.clock.now),expiresAt:f.clock.now+SESSION_MS}));
  assert.equal((await recreate()).status,410);
  f.clock.now=start+SESSION_MS;
  const summary=await cleanupSessions(f.env,f.clock.now);
  assert.equal(summary.revocationsPruned,1);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM revoked_readers').get().n,0);
  assert.equal((await recreate()).status,410);
  assert.equal((await f.call('/v1/view','GET',s.reader)).status,410);
});

test('legacy active sessions keep read/closure access and legacy revocation hashes are retained', async () => {
  const f=fixture(), now=f.clock.now;
  const reader=randomBytes(32); reader[0]=0xff;
  const writer=randomBytes(32); writer[0]=0xff;
  const r=reader.toString('base64url'),w=writer.toString('base64url');
  f.env.DB.raw.prepare('INSERT INTO sessions(reader_hash,writer_hash,expires_at,updated_at) VALUES(?,?,?,?)').run(digest(r),digest(w),now+1000,now);
  assert.equal((await f.call('/v1/view','GET',r)).status,200);
  assert.equal((await f.call('/v1/sessions','POST',null,JSON.stringify({readerToken:r,writerToken:w,expiresAt:now+SESSION_MS}))).status,200);
  assert.equal((await f.call('/v1/session','PUT',w,JSON.stringify({state:'safe'}))).status,200);
  f.clock.now=now+1000;
  await cleanupSessions(f.env,f.clock.now);
  f.clock.now=now+10*SESSION_MS;
  await cleanupSessions(f.env,f.clock.now);
  assert.equal(f.env.DB.raw.prepare('SELECT expires_at FROM revoked_readers WHERE reader_hash = ?').get(digest(r)).expires_at,null);
  assert.equal((await f.call('/v1/view','GET',r)).status,410);
});

test('an ordinary upload body finishing after session cleanup cannot create orphan audio', async () => {
  const f=fixture(), s=await f.session(f.clock.now+1000);
  let resume, entered;
  const reading=new Promise(resolve=>{entered=resolve;});
  const body=new ReadableStream({async pull(controller){entered();await new Promise(resolve=>{resume=resolve;});controller.enqueue(mp4);controller.close();}}, {highWaterMark:0});
  const uploading=f.upload(s,randomUUID(),body);
  await reading;
  f.clock.now=s.expiresAt;
  await cleanupSessions(f.env,f.clock.now);
  resume();
  assert.equal((await uploading).status,410);
  assert.equal(f.objects.size,0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM recordings').get().n,0);
});

test('an upload finishing its object write after cleanup removes that late object', async () => {
  const f=fixture(), s=await f.session(f.clock.now+1000);
  const put=f.env.AUDIO.put;
  f.env.AUDIO.put=async(key,bytes)=>{f.clock.now=s.expiresAt;await cleanupSessions(f.env,f.clock.now);await put(key,bytes);};
  assert.equal((await f.upload(s)).status,410);
  assert.equal(f.objects.size,0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM recordings').get().n,0);
});

test('one failed storage deletion does not block other expired sessions and reports backlog', async () => {
  const f=fixture(), end=f.clock.now+1000;
  const first=await f.session(end),second=await f.session(end);
  await f.upload(first); await f.upload(second);
  const remove=f.env.AUDIO.delete;
  f.env.AUDIO.delete=async keys=>{if((Array.isArray(keys)?keys:[keys]).some(key=>key.startsWith(digest(first.reader)+'/')))throw Error('temporary_storage_failure');await remove(keys);};
  f.clock.now=end+100;
  const summary=await cleanupSessions(f.env,f.clock.now);
  assert.equal(summary.cleaned,1); assert.equal(summary.failed,1);
  assert.equal(summary.remainingExpired,1); assert.equal(summary.oldestExpiredAgeMs,100);
  assert.equal(f.objects.size,1);
  f.env.AUDIO.delete=remove;
  assert.equal((await cleanupSessions(f.env,f.clock.now)).remainingExpired,0);
  assert.equal(f.objects.size,0);
});

test('cleanup reconciles interrupted legacy orphan metadata and its object', async () => {
  const f=fixture(), reader='a'.repeat(64),id=randomUUID(),key=reader+'/'+id;
  f.objects.set(key,mp4);
  f.env.DB.raw.prepare('INSERT INTO recordings(reader_hash,id,object_key,duration_ms,created_at,bytes) VALUES(?,?,?,?,?,?)').run(reader,id,key,1000,f.clock.now,mp4.length);
  assert.equal((await cleanupSessions(f.env,f.clock.now)).orphansCleaned,1);
  assert.equal(f.objects.size,0);
});

test('capabilities probe schema and audio availability while health remains liveness', async () => {
  const f=fixture();
  const response=await f.call('/v1/capabilities');
  assert.equal(response.status,200);
  const status=await response.json();
  assert.equal(status.ready,true); assert.equal(status.session.maxDurationMs,SESSION_MS);
  assert.deepEqual(status.capabilities,{tracking:true,audioBackup:true,photoBackup:true,whatsapp:false,directAlerts:false});
  f.env.AUDIO.list=async()=>{throw Error('offline');};
  const partial=await f.call('/v1/capabilities');
  assert.equal(partial.status,503);
  assert.equal((await partial.json()).capabilities.audioBackup,false);
  f.env.DB={prepare(){throw Error('missing_schema');}};
  assert.equal((await f.call('/v1/capabilities')).status,503);
  assert.equal((await f.call('/health')).status,200);
});

test('local migration ledger supports reopening a database after non-idempotent migrations', () => {
  const folder=mkdtempSync(join(tmpdir(),'safeshake-migration-'));
  let open;
  try {
    const path=join(folder,'sessions.sqlite');
    open=database(path);open.raw.close();open=null;
    open=database(path);
    assert.equal(open.raw.prepare('SELECT COUNT(*) AS n FROM _safeshake_migrations').get().n,7);
  } finally {
    open?.raw.close();
    // The recursive cleanup is restricted to this test's owned temp directory.
    assert.equal(dirname(resolve(folder)),resolve(tmpdir()));
    assert.ok(basename(folder).startsWith('safeshake-migration-'));
    rmSync(folder,{recursive:true,force:true});
  }
});

test('location response finishing JSON after expiry cannot restore the expired viewer', async () => {
  let now=1000000,timer,finishJson,calls=0;
  const elements=new Map();
  const element=id=>{if(!elements.has(id))elements.set(id,{hidden:true,disabled:true,textContent:'',removeAttribute(name){delete this[name];}});return elements.get(id);};
  class Clock extends Date {static now(){return now;}}
  const data={state:'active',expiresAt:now+1000,acknowledgedAt:null,point:{latitude:0,longitude:0,accuracyMeters:10,timestampEpochMs:now}};
  const context={location:{hash:'#'+'a'.repeat(43)},document:{getElementById:element},Date:Clock,AbortSignal,setInterval(fn){timer=fn;},fetch:async()=>({status:200,ok:true,json:()=>++calls===1?Promise.resolve(data):new Promise(resolve=>{finishJson=resolve;})})};
  vm.runInNewContext(pageScript,context);
  const settle=()=>new Promise(resolve=>setImmediate(resolve));
  await settle();now+=500;timer();await settle();now+=1000;timer();
  finishJson(data);await settle();
  assert.equal(element('location').hidden,true);
  assert.equal(element('maps').href,undefined);
  assert.match(element('status').textContent,/expired/);
});
