import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes, randomUUID, createHash } from 'node:crypto';
import { generateVAPIDKeys } from 'web-push';
import { database, limiter } from '../local-db.mjs';
import { handle } from '../src/worker.mjs';
import { cleanupSessions } from '../src/audio.mjs';
import { directConfiguration, validPushEndpoint, DIRECT_INVITE_MS, DIRECT_OWNER_IDLE_MS } from '../src/direct.mjs';
import { SESSION_MS } from '../src/policy.mjs';
import { token } from './fixtures.mjs';

// Ephemeral in-memory fixture keys exercise the established library. They are
// never written as deployment credentials, printed, or used for a real push.
const vapid = generateVAPIDKeys();
const receiver = generateVAPIDKeys();
const opaque = () => randomBytes(32).toString('base64url');
const hash = value => createHash('sha256').update(value).digest('hex');
const jpeg = new Uint8Array([255,216,255,224,0,4,74,70,255,217]);
const subscription = (changes={}) => ({ endpoint: 'https://fcm.googleapis.com/wp/mock-recipient', expirationTime: null,
  keys: { p256dh: receiver.publicKey, auth: randomBytes(16).toString('base64url') }, ...changes });

function fixture(t) {
  const clock = { now: Math.floor(Date.now()/1000)*1000 }, objects = new Map(), calls = [];
  const transport = { handler: async () => new Response('', { status: 201 }) };
  const env = { DB: database(), CREATE_LIMIT: limiter(1000), READ_LIMIT: limiter(10000),
    VAPID_PUBLIC_KEY: vapid.publicKey, VAPID_PRIVATE_KEY: vapid.privateKey, VAPID_SUBJECT: 'mailto:realbonlabs@gmail.com',
    AUDIO: {
      async list() { return { objects: [] }; },
      async put(key, bytes) { objects.set(key, new Uint8Array(bytes)); },
      async get(key) { return objects.has(key) ? { body: objects.get(key) } : null; },
      async delete(keys) { for (const key of Array.isArray(keys) ? keys : [keys]) objects.delete(key); },
    },
  };
  t.after(() => env.DB.raw.close());
  const fetcher = async (url, options) => { calls.push({ url, options }); return transport.handler(url, options); };
  const call = (path, method='GET', credential=null, data=null, headers={}) => handle(new Request('https://sos.example'+path, {
    method, headers: { ...(credential ? { Authorization: 'Bearer '+credential } : {}),
      ...(data == null ? {} : { 'Content-Type': 'application/json' }), ...headers },
    ...(data == null ? {} : { body: typeof data === 'string' ? data : JSON.stringify(data), duplex: 'half' }),
  }), env, () => clock.now, fetcher);
  async function owner(id=randomUUID(), secret=opaque()) {
    assert.equal((await call('/v1/direct/owners','POST',null,{id,secret})).status,200);
    return { id, secret };
  }
  const contacts = o => call('/v1/direct/owners/'+o.id+'/contacts','GET',o.secret);
  const invite = (o, id=randomUUID()) => call('/v1/direct/owners/'+o.id+'/contacts/'+id+'/invite','POST',o.secret,{});
  const revokeContact = (o, id) => call('/v1/direct/owners/'+o.id+'/contacts/'+id,'DELETE',o.secret);
  const claim = (inviteToken, sub=subscription(), manageToken=opaque(), headers={}) => call('/v1/direct/subscribe','POST',inviteToken,{subscription:sub,manageToken},headers);
  const unsubscribe = manage => call('/v1/direct/subscription','DELETE',manage);
  async function pair(o, id=randomUUID(), sub=subscription()) {
    const response = await invite(o, id); assert.equal(response.status,201);
    const link = await response.json(), inviteToken = new URL(link.inviteUrl).hash.slice('#invite='.length), manageToken = opaque();
    const paired = await claim(inviteToken, sub, manageToken); assert.equal(paired.status,200);
    assert.deepEqual(await paired.json(),{contactId:id,manageToken});
    return { id, inviteToken, manageToken, sub, expiresAt: link.expiresAt };
  }
  async function session() {
    clock.now += 1000; // The pairing must predate this SOS's issued credential.
    const reader=token(clock.now), writer=token(clock.now), expiresAt=clock.now+SESSION_MS;
    assert.equal((await call('/v1/sessions','POST',null,{readerToken:reader,writerToken:writer,expiresAt})).status,201);
    return { reader, writer, expiresAt };
  }
  const send = (s,o,ids,data={},headers={}) => call('/v1/sessions/'+s.reader+'/direct','POST',s.writer,
    {ownerId:o.id,contactIds:ids,...data},{'X-Direct-Key':o.secret,...headers});
  const end = (s, state='safe') => call('/v1/session','PUT',s.writer,{state});
  async function photo(s, id=randomUUID()) {
    const response = await handle(new Request('https://sos.example/v1/sessions/'+s.reader+'/photos/'+id, {
      method:'PUT', headers:{Authorization:'Bearer '+s.writer,'Content-Type':'image/jpeg','X-Captured-At':String(clock.now)},body:jpeg,
    }),env,()=>clock.now,fetcher);
    assert.equal(response.status,200); return id;
  }
  return { env, clock, calls, objects, transport, call, owner, contacts, invite, claim, pair, unsubscribe, revokeContact, session, send, end, photo };
}

function beforeQuery(f, pattern, action, operation='first') {
  const prepare=f.env.DB.prepare.bind(f.env.DB); let fired=false;
  f.env.DB.prepare=sql=>{
    const statement=prepare(sql);
    return {bind(...values){
      const bound=statement.bind(...values);
      return {...bound,[operation]:async()=>{
        if(!fired && pattern(sql,values)){fired=true;await action();}
        return bound[operation]();
      }};
    }};
  };
}

test('Direct owner identity is independent, idempotent, hashed and isolated', async t => {
  const f=fixture(t), a=await f.owner(), b=await f.owner();
  assert.equal((await f.call('/v1/direct/owners','POST',null,a)).status,200);
  assert.equal((await f.call('/v1/direct/owners','POST',null,{id:a.id,secret:b.secret})).status,409);
  assert.equal((await f.call('/v1/direct/owners/'+a.id+'/contacts','GET',b.secret)).status,401);
  const row=f.env.DB.raw.prepare('SELECT * FROM direct_owners WHERE id = ?').get(a.id);
  assert.equal(row.secret_hash,hash(a.secret));assert.equal(JSON.stringify(row).includes(a.secret),false);
  assert.deepEqual(await(await f.contacts(a)).json(),{contacts:[]});
  assert.equal((await f.call('/v1/direct/owners','POST',null,{id:'wrong',secret:opaque()})).status,400);
  assert.equal((await f.call('/v1/direct/owners','POST',null,{...a,arbitrary:'field'})).status,400);
});

test('Direct capabilities are optional and never expose private VAPID material', async t => {
  const f=fixture(t), status=await(await f.call('/v1/capabilities')).json();
  assert.equal(status.capabilities.directAlerts,true);assert.equal(status.ready,true);
  assert.equal(JSON.stringify(status).includes(vapid.privateKey),false);
  assert.deepEqual(await(await f.call('/v1/direct/config')).json(),{enabled:true,publicKey:vapid.publicKey});
  delete f.env.VAPID_PRIVATE_KEY;
  const unconfigured=await(await f.call('/v1/capabilities')).json();
  assert.equal(unconfigured.capabilities.directAlerts,false);assert.equal(unconfigured.ready,true);
  assert.equal((await f.call('/v1/direct/config')).status,503);
  f.env.VAPID_PRIVATE_KEY=vapid.privateKey;
  f.env.DB.raw.exec('DROP TABLE direct_attempts');
  const partial=await(await f.call('/v1/capabilities')).json();
  assert.equal(partial.capabilities.directAlerts,false);assert.equal(partial.capabilities.tracking,true);assert.equal(partial.ready,true);
  assert.equal((await f.call('/v1/direct/config')).status,503);
  assert.equal(f.calls.length,0);
});

test('Direct configuration and subscription destinations reject arbitrary network targets', async t => {
  const f=fixture(t);
  for(const endpoint of ['http://fcm.googleapis.com/wp/x','https://127.0.0.1/wp/x','https://localhost/wp/x',
    'https://fcm.googleapis.com.evil.example/wp/x','https://evil.example/','https://fcm.googleapis.com/wp/x#secret',
    'https://a@fcm.googleapis.com/wp/x','https://fcm.googleapis.com:8443/wp/x','https://fcm.googleapis.com/v1/projects/x',
    'https://updates.push.services.mozilla.com/other/x','https://fcm.googleapis.com/wp/x?url=https://localhost'])
    assert.equal(validPushEndpoint(endpoint),false,endpoint);
  assert.equal(validPushEndpoint('https://fcm.googleapis.com/wp/valid'),true);
  assert.equal(validPushEndpoint('https://updates.push.services.mozilla.com/wpush/v2/valid'),true);
  assert.equal(validPushEndpoint('https://web.push.apple.com/valid'),true);
  assert.equal(validPushEndpoint('https://wns2-test.notify.windows.com/w/?token=valid'),true);
  f.env.VAPID_SUBJECT='javascript:alert(1)';assert.equal(directConfiguration(f.env),null);
  f.env.VAPID_SUBJECT='mailto:realbonlabs@gmail.com?subject=inject';assert.equal(directConfiguration(f.env),null);
});

test('Direct invitations require same-origin explicit claim and allow only one exact retryable enrollment', async t => {
  const f=fixture(t), o=await f.owner(), id=randomUUID();
  const link=await(await f.invite(o,id)).json(), inviteToken=new URL(link.inviteUrl).hash.slice(8), sub=subscription(), manage=opaque();
  assert.match(link.inviteUrl,/^https:\/\/sos\.example\/direct#invite=[A-Za-z0-9_-]{43}$/);
  assert.equal((await f.claim(inviteToken,sub,manage,{Origin:'https://evil.example'})).status,403);
  assert.equal((await f.claim(inviteToken,sub,manage,{Origin:'null'})).status,403);
  assert.equal((await f.claim(inviteToken,sub,manage,{Origin:'https://sos.example'})).status,200);
  const pairedAt=f.env.DB.raw.prepare('SELECT paired_at FROM direct_contacts').get().paired_at;
  f.clock.now+=1000;
  assert.equal((await f.claim(inviteToken,sub,manage)).status,200);
  assert.equal(f.env.DB.raw.prepare('SELECT paired_at FROM direct_contacts').get().paired_at,pairedAt);
  assert.equal((await f.claim(inviteToken,sub,opaque())).status,409);
  assert.equal((await f.claim(inviteToken,subscription(),manage)).status,409);
  assert.deepEqual(await(await f.contacts(o)).json(),{contacts:[{id,status:'paired'}]});
  const raw=JSON.stringify(f.env.DB.raw.prepare('SELECT * FROM direct_invites').get());
  assert.equal(raw.includes(inviteToken),false);assert.equal(raw.includes(manage),false);
});

test('Direct validates body/key/expiration bounds before consuming an invite', async t => {
  const f=fixture(t), o=await f.owner(), info=await(await f.invite(o)).json(), inviteToken=new URL(info.inviteUrl).hash.slice(8);
  const invalidPoint=Buffer.alloc(65);invalidPoint[0]=4;
  for(const sub of [subscription({endpoint:'https://127.0.0.1/private'}),subscription({keys:{p256dh:'bad',auth:'bad'}}),
    subscription({keys:{p256dh:invalidPoint.toString('base64url'),auth:randomBytes(16).toString('base64url')}}),
    subscription({expirationTime:f.clock.now}),subscription({extra:'arbitrary'})])
    assert.equal((await f.claim(inviteToken,sub)).status,400);
  assert.equal((await f.call('/v1/direct/subscribe','POST',inviteToken,{subscription:subscription(),manageToken:opaque(),extra:true})).status,400);
  assert.equal((await f.call('/v1/direct/subscribe','POST',inviteToken,'x'.repeat(4097))).status,413);
  assert.equal((await f.call('/v1/direct/subscribe','POST',inviteToken,'{')).status,400);
  assert.equal((await f.call('/v1/direct/subscribe','POST',inviteToken,{}, {'Content-Type':'text/plain'})).status,415);
  assert.equal((await f.claim(inviteToken)).status,200);
});

test('Direct expired and replaced invitations cannot enroll or disturb an existing pairing', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o);
  const replacement=await(await f.invite(o,p.id)).json(), replacementToken=new URL(replacement.inviteUrl).hash.slice(8);
  assert.equal((await f.claim(p.inviteToken,p.sub,p.manageToken)).status,409);
  const rows=await(await f.contacts(o)).json();assert.equal(rows.contacts[0].status,'paired');
  assert.equal(f.env.DB.raw.prepare('SELECT manage_hash FROM direct_contacts').get().manage_hash,hash(p.manageToken));
  f.clock.now=replacement.expiresAt;
  assert.equal((await f.claim(replacementToken)).status,410);
  assert.equal(f.env.DB.raw.prepare('SELECT manage_hash FROM direct_contacts').get().manage_hash,hash(p.manageToken));
});

test('Direct concurrent invitation creation and claims enforce five slots and one claimant', async t => {
  const f=fixture(t), o=await f.owner();
  const attempts=await Promise.all(Array.from({length:8},()=>f.invite(o)));
  assert.equal(attempts.filter(r=>r.status===201).length,5);
  assert.equal((await(await f.contacts(o)).json()).contacts.length,5);
  const link=await attempts.find(r=>r.status===201).json(), inviteToken=new URL(link.inviteUrl).hash.slice(8);
  const claims=await Promise.all([f.claim(inviteToken),f.claim(inviteToken)]);
  assert.equal(claims.filter(r=>r.status===200).length,1);
  assert.equal(claims.filter(r=>r.status===409).length,1);
});

test('Direct recipient cancellation tombstones an in-flight or unknown enrollment and works without VAPID', async t => {
  const f=fixture(t), o=await f.owner(), info=await(await f.invite(o)).json(), inviteToken=new URL(info.inviteUrl).hash.slice(8), manage=opaque();
  beforeQuery(f,sql=>sql.startsWith('UPDATE direct_contacts SET subscription_json = ?'),()=>f.unsubscribe(manage),'run');
  assert.equal((await f.claim(inviteToken,subscription(),manage)).status,409);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_contacts WHERE subscription_json IS NOT NULL').get().n,0);
  const second=await f.pair(o);
  delete f.env.VAPID_PRIVATE_KEY;
  assert.equal((await f.unsubscribe(second.manageToken)).status,200);
  assert.equal((await f.unsubscribe(opaque())).status,200);
  assert.equal((await f.revokeContact(o,second.id)).status,200);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_contacts WHERE subscription_json IS NOT NULL').get().n,0);
});

test('Direct owner revocation during claim cannot publish a removed contact', async t => {
  const f=fixture(t), o=await f.owner(), id=randomUUID(), info=await(await f.invite(o,id)).json(), inviteToken=new URL(info.inviteUrl).hash.slice(8);
  beforeQuery(f,sql=>sql.startsWith('UPDATE direct_contacts SET subscription_json = ?'),()=>f.revokeContact(o,id),'run');
  assert.equal((await f.claim(inviteToken)).status,409);
  assert.deepEqual(await(await f.contacts(o)).json(),{contacts:[]});
});

test('Direct authenticates writer, owner, paired channels and session identity before any provider work', async t => {
  const f=fixture(t), a=await f.owner(), b=await f.owner(), p=await f.pair(a), q=await f.pair(b), s=await f.session();
  const path='/v1/sessions/'+s.reader+'/direct', body={ownerId:a.id,contactIds:[p.id]};
  assert.equal((await f.call(path,'POST',s.reader,body,{'X-Direct-Key':a.secret})).status,401);
  assert.equal((await f.send(s,a,[p.id],{}, {'X-Direct-Key':b.secret})).status,401);
  assert.equal((await f.send(s,a,[q.id])).status,403);
  const other=await f.session();
  assert.equal((await f.call('/v1/sessions/'+other.reader+'/direct','POST',s.writer,body,{'X-Direct-Key':a.secret})).status,401);
  assert.equal((await f.send(s,a,[p.id,p.id])).status,400);
  assert.equal((await f.send(s,a,[p.id],{url:'https://evil.example'})).status,400);
  assert.equal(f.calls.length,0);
  assert.equal((await f.send(s,a,[p.id])).status,200);
  assert.equal((await f.send(s,b,[q.id])).status,403);
  assert.equal(f.calls.length,1);
});

test('Direct mixed batches deliver once to the previously paired contact only, including photos', async t => {
  const f = fixture(t), owner = await f.owner(), other = await f.owner();
  const paired = await f.pair(owner), foreign = await f.pair(other), revoked = await f.pair(owner);
  const session = await f.session(), photoId = await f.photo(session);
  await f.unsubscribe(revoked.manageToken);
  f.clock.now += 1000;
  const late = await f.pair(owner);
  const ids = [randomUUID(), paired.id, foreign.id, late.id, revoked.id];
  for (const body of [{}, { photoId }]) {
    for (const expected of ['accepted', 'already_attempted']) {
      const response = await f.send(session, owner, ids, body);
      assert.equal(response.status, 200);
      const { results } = await response.json();
      assert.deepEqual(results.map(row => row.contactId), ids);
      assert.deepEqual(results.map(row => row.status), ['not_paired', expected, 'not_paired', 'not_paired', 'not_paired']);
    }
  }
  assert.deepEqual(f.calls.map(c => c.url), [paired.sub.endpoint, paired.sub.endpoint]);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_attempts').get().n, 2);
});

test('Direct does not send an older SOS to a newly paired contact or accept legacy session issuance', async t => {
  const f=fixture(t), o=await f.owner(), s=await f.session();
  f.clock.now+=1000;const p=await f.pair(o);
  assert.equal((await f.send(s,o,[p.id])).status,403);
  const reader=opaque(), writer=opaque();
  f.env.DB.raw.prepare('INSERT INTO sessions(reader_hash,writer_hash,expires_at,updated_at) VALUES(?,?,?,?)').run(hash(reader),hash(writer),f.clock.now+SESSION_MS,f.clock.now);
  assert.equal((await f.send({reader,writer},o,[p.id])).status,400);
  assert.equal(f.calls.length,0);
});

test('Direct uses encrypted bounded Web Push, original expiry and per-event deduplication', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o), s=await f.session();
  const first=await(await f.send(s,o,[p.id])).json();
  assert.deepEqual(first,{results:[{contactId:p.id,status:'accepted'}],acceptedMeaning:'provider_accepted_not_delivery'});
  const sent=f.calls[0];assert.equal(sent.url,p.sub.endpoint);assert.equal(sent.options.redirect,'error');
  assert.equal(sent.options.headers['Content-Encoding'],'aes128gcm');assert.match(sent.options.headers.Authorization,/^vapid /);
  assert.equal(sent.options.headers.TTL,7200);assert.equal(sent.options.headers.Urgency,'high');
  assert.equal(sent.options.headers.Topic.length,32);assert.ok(sent.options.body.length<4096);
  assert.equal(Buffer.from(sent.options.body).includes(Buffer.from(s.reader)),false);
  assert.equal(JSON.stringify(sent.options.headers).includes(o.secret),false);
  assert.equal((await(await f.send(s,o,[p.id])).json()).results[0].previousStatus,'accepted');assert.equal(f.calls.length,1);
  const photoId=await f.photo(s);
  assert.equal((await(await f.send(s,o,[p.id],{photoId})).json()).results[0].status,'accepted');assert.equal(f.calls.length,2);
  assert.equal((await(await f.send(s,o,[p.id],{photoId})).json()).results[0].status,'already_attempted');assert.equal(f.calls.length,2);
  const rows=JSON.stringify(f.env.DB.raw.prepare('SELECT * FROM direct_attempts').all());
  assert.equal(rows.includes(s.reader),false);assert.equal(rows.includes(o.secret),false);assert.equal(rows.includes(p.sub.endpoint),false);
});

test('Direct concurrent duplicate requests reserve once even before the provider responds', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o), s=await f.session(), started=Promise.withResolvers(), release=Promise.withResolvers();
  f.transport.handler=async()=>{started.resolve();await release.promise;return new Response('',{status:201});};
  const first=f.send(s,o,[p.id]);await started.promise;
  const second=await(await f.send(s,o,[p.id])).json();
  assert.equal(second.results[0].status,'already_attempted');assert.equal(second.results[0].previousStatus,'unknown');
  release.resolve();assert.equal((await first).status,200);assert.equal(f.calls.length,1);
});

test('Direct provider rejections and ambiguous attempts are distinct and never blindly resent', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o);
  for(const [code,status] of [[400,'failed'],[503,'unknown'],[429,'unknown'],['throw','unknown']]) {
    const s=await f.session();f.transport.handler=async()=>{if(code==='throw')throw Error('mock timeout');return new Response('',{status:code});};
    const result=await(await f.send(s,o,[p.id])).json();assert.equal(result.results[0].status,status);
    const count=f.calls.length;const retried=await(await f.send(s,o,[p.id])).json();
    assert.equal(retried.results[0].status,'already_attempted');assert.equal(retried.results[0].previousStatus,status);assert.equal(f.calls.length,count);
  }
});

test('Direct removes a dead provider subscription without deleting another contact', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o), q=await f.pair(o), s=await f.session();
  f.transport.handler=async()=>new Response('',{status:410});
  assert.equal((await(await f.send(s,o,[p.id])).json()).results[0].status,'failed');
  const rows=(await(await f.contacts(o)).json()).contacts;assert.deepEqual(rows.map(r=>r.id),[q.id]);
  assert.equal((await f.send(s,o,[p.id])).status,403);assert.equal(f.calls.length,1);
});

test('Direct final provider boundary rechecks Safe, recipient revocation and committed photo deletion', async t => {
  for(const scenario of ['safe','unsubscribe','photo-delete']) {
    const f=fixture(t), o=await f.owner(), p=await f.pair(o), s=await f.session();
    const photoId=scenario==='photo-delete'?await f.photo(s):null;
    beforeQuery(f,sql=>sql.includes('JOIN sessions s ON s.reader_hash = ?'),async()=>{
      if(scenario==='safe')await f.end(s);
      else if(scenario==='unsubscribe')await f.unsubscribe(p.manageToken);
      else await f.call('/v1/sessions/'+s.reader+'/photos/'+photoId,'DELETE',s.writer);
    });
    const result=await(await f.send(s,o,[p.id],photoId?{photoId}:{})).json();
    assert.equal(result.results[0].status,'failed',scenario);assert.equal(f.calls.length,0,scenario);
  }
});

test('Direct rejects missing/foreign/deleted photos and an ended or expired SOS', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o), s=await f.session(), other=await f.session(), foreign=await f.photo(other);
  assert.equal((await f.send(s,o,[p.id],{photoId:randomUUID()})).status,409);
  assert.equal((await f.send(s,o,[p.id],{photoId:foreign})).status,409);
  const own=await f.photo(s);await f.call('/v1/sessions/'+s.reader+'/photos/'+own,'DELETE',s.writer);
  assert.equal((await f.send(s,o,[p.id],{photoId:own})).status,409);
  await f.end(s);assert.equal((await f.send(s,o,[p.id])).status,409);
  f.clock.now=other.expiresAt;assert.equal((await f.send(other,o,[p.id])).status,410);
  assert.equal(f.calls.length,0);
});

test('Direct expiry cleanup cannot recreate an attempt after a delayed provider response', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o), s=await f.session();
  f.transport.handler=async()=>{f.clock.now=s.expiresAt;await cleanupSessions(f.env,f.clock.now);return new Response('',{status:201});};
  assert.equal((await f.send(s,o,[p.id])).status,200);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_attempts').get().n,0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_sessions').get().n,0);
});

test('Direct idle-owner/enrollment cleanup is bounded and does not reset core capability', async t => {
  const f=fixture(t), o=await f.owner(), p=await f.pair(o);await f.unsubscribe(p.manageToken);await f.invite(o);
  f.clock.now+=DIRECT_INVITE_MS+60_001;
  await cleanupSessions(f.env,f.clock.now);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_invites').get().n,0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_revocations').get().n,0);
  f.clock.now+=DIRECT_OWNER_IDLE_MS;
  assert.equal((await f.contacts(o)).status,401);
  const summary=await cleanupSessions(f.env,f.clock.now);assert.equal(summary.directOwnersCleaned,1);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_owners').get().n,0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM direct_contacts').get().n,0);
  assert.equal((await(await f.call('/v1/capabilities')).json()).capabilities.tracking,true);
});

test('Direct method/rate safeguards and dedicated service-worker headers are enforced', async t => {
  const f=fixture(t);
  assert.equal((await f.call('/v1/direct/config','POST',null,{})).status,405);
  assert.equal((await f.call('/v1/direct/subscription','GET')).status,405);
  const sw=await f.call('/direct-sw.js');assert.equal(sw.status,200);
  assert.equal(sw.headers.get('Service-Worker-Allowed'),'/direct');
  assert.match(sw.headers.get('Content-Security-Policy'),/worker-src 'self'/);
  assert.equal(sw.headers.get('Cache-Control'),'no-store');
  f.env.READ_LIMIT={async limit(){return {success:false};}};
  assert.equal((await f.call('/v1/direct/config')).status,429);
});
