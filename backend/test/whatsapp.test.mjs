import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { handle } from '../src/worker.mjs';
import { cleanupSessions } from '../src/audio.mjs';
import { PHOTO_MAX_BYTES } from '../src/photos.mjs';
import { whatsappConfiguration } from '../src/whatsapp.mjs';
import { createRelay, RelayLedger } from '../../whatsapp-relay/core.mjs';
import { configuration as relayConfig } from '../../whatsapp-relay/policy.mjs';
import { SESSION_MS } from '../src/policy.mjs';
import { database, limiter } from '../local-db.mjs';
import { token } from './fixtures.mjs';

const recipient = '+15555550123', secondRecipient = '+15555550124';
const gateway = 'mock_gateway_secret_only_for_tests_123456';
const jpeg = new Uint8Array([255,216,255,224,0,4,74,70,255,217]);
const endpoint = session => '/v1/sessions/' + session.reader + '/whatsapp';
const accepted = () => new Response(JSON.stringify({ messages: [{ id: 'wamid.mock' }] }));

function linkedFixture(t) {
  const f = fixture(t);
  f.env.WHATSAPP_TRANSPORT = 'linked_device';
  f.env.WHATSAPP_RELAY_ORIGIN = 'https://relay.example';
  f.env.WHATSAPP_RELAY_KEY = 'synthetic_server_relay_secret_only_123456';
  for (const name of ['WHATSAPP_ACCESS_TOKEN', 'WHATSAPP_PHONE_NUMBER_ID', 'WHATSAPP_TEMPLATE_NAME', 'WHATSAPP_PHOTO_TEMPLATE_NAME', 'WHATSAPP_TEMPLATE_LANGUAGE']) delete f.env[name];
  f.transport.handler = async url => new Response(JSON.stringify(url.endsWith('/v1/status') ? { ready: true, state: 'connected' } : { status: 'accepted', acceptedMeaning: 'client_accepted_not_delivery' }));
  return f;
}

test('linked WhatsApp needs no Business credentials but remains explicit and independently authenticated', async t => {
  const f = linkedFixture(t), s = await f.session();
  const caps = await (await f.call('/v1/capabilities')).json();
  assert.equal(caps.whatsapp.transport, 'linked_device'); assert.equal(caps.whatsapp.experimental, true);
  assert.equal(caps.capabilities.whatsapp, true);
  assert.equal((await f.call('/v1/whatsapp/status')).status, 401);
  const status = await (await f.call('/v1/whatsapp/status', 'GET', null, null, { 'X-Alert-Gateway-Key': gateway })).json();
  assert.equal(status.ready, true); assert.equal(status.transport, 'linked_device');
  assert.equal((await f.post(s)).status, 200);
  const sent = f.calls.find(c => c.url.endsWith('/v1/send'));
  assert.equal(sent.options.headers.Authorization, 'Bearer ' + f.env.WHATSAPP_RELAY_KEY);
  assert.equal(sent.options.redirect, 'error');
  const data = JSON.parse(sent.options.body);
  assert.equal(data.recipient, recipient); assert.equal(data.kind, 'initial');
  assert.equal(data.viewLink, 'https://sos.example/track#' + s.reader);
  assert.match(data.eventId, /^[a-f0-9]{64}$/);
  assert.equal(f.calls.some(c => c.url.includes('graph.facebook.com')), false);
});

test('unlinked or offline relay does not reserve an attempt, so an active SOS can retry later', async t => {
  const f = linkedFixture(t), s = await f.session();
  f.transport.handler = async () => new Response(JSON.stringify({ ready: false, state: 'link_required' }));
  assert.equal((await f.post(s)).status, 503);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n, 0);
  f.transport.handler = async url => new Response(JSON.stringify(url.endsWith('/v1/status') ? { ready: true, state: 'connected' } : { status: 'accepted' }));
  assert.equal((await (await f.post(s)).json()).results[0].status, 'accepted');
});

test('linked photo sends only authenticated committed JPEG bytes and GPS metadata with one event', async t => {
  const f = linkedFixture(t), s = await f.session(); await f.report(s);
  const id = await f.photo(s);
  assert.equal((await (await f.post(s, { recipients: [recipient], photoId: id })).json()).results[0].status, 'accepted');
  const data = JSON.parse(f.calls.find(c => c.url.endsWith('/v1/send')).options.body);
  assert.equal(data.kind, 'photo'); assert.equal(data.photoId, id);
  assert.deepEqual(new Uint8Array(Buffer.from(data.photoBase64, 'base64')), jpeg);
  assert.equal(data.point.latitude, f.point().latitude);
  await f.post(s, { recipients: [recipient], photoId: id });
  assert.equal(f.calls.filter(c => c.url.endsWith('/v1/send')).length, 1);
});

test('linked timeout or ambiguous reply remains unknown and retries never send a duplicate', async t => {
  const f = linkedFixture(t), s = await f.session();
  f.transport.handler = async url => {
    if (url.endsWith('/v1/status')) return new Response(JSON.stringify({ ready: true, state: 'connected' }));
    throw Error('synthetic response loss');
  };
  assert.equal((await (await f.post(s)).json()).results[0].status, 'unknown');
  const repeated = await (await f.post(s)).json();
  assert.equal(repeated.results[0].previousStatus, 'unknown');
  assert.equal(f.calls.filter(c => c.url.endsWith('/v1/send')).length, 1);
});

test('Safe during relay preflight prevents a late automatic send', async t => {
  const f = linkedFixture(t), s = await f.session();
  f.transport.handler = async () => { await f.end(s); return new Response(JSON.stringify({ ready: true, state: 'connected' })); };
  assert.equal((await f.post(s)).status, 409);
  assert.equal(f.calls.filter(c => c.url.endsWith('/v1/send')).length, 0);
});

test('relay configuration rejects insecure origins, keys and unknown transport without falling back', async t => {
  const f = linkedFixture(t);
  for (const url of ['http://relay.example', 'https://user:password@relay.example', 'https://relay.example/path', 'https://relay.example/?key=x']) {
    assert.equal(whatsappConfiguration({ ...f.env, WHATSAPP_RELAY_ORIGIN: url }), null);
  }
  assert.equal(whatsappConfiguration({ ...f.env, WHATSAPP_RELAY_KEY: 'weak' }), null);
  assert.equal(whatsappConfiguration({ ...f.env, WHATSAPP_TRANSPORT: 'automatic_magic' }), null);
});


test('gateway and linked relay interoperate with real SOS reader auth, JPEG verification and no mobile send UI', async t => {
  const f = linkedFixture(t), s = await f.session(); await f.report(s);
  const id = await f.photo(s), submitted = [];
  const ledger = new RelayLedger(':memory:'); t.after(() => ledger.close());
  const relay = createRelay({ config: relayConfig({ SAFESHAKE_BACKEND_ORIGIN: 'https://sos.example',
    WHATSAPP_RELAY_KEY: f.env.WHATSAPP_RELAY_KEY, WHATSAPP_ALLOWED_RECIPIENTS: recipient }), ledger,
    clock: () => f.clock.now,
    client: { ready: () => true, state: () => 'connected', resolve: async number => 'owned:' + number,
      send: async (...args) => { submitted.push(args); return { id: 'synthetic' }; } },
    fetcher: (url, options) => f.call(new URL(url).pathname, 'GET', options.headers.Authorization.slice(7)),
  });
  f.transport.handler = (url, options) => relay(new Request(url, { ...options }));
  const result = await (await f.post(s, { recipients: [recipient], photoId: id })).json();
  assert.equal(result.results[0].status, 'accepted');
  assert.equal(submitted.length, 1); assert.equal(submitted[0][0], 'owned:15555550123');
  assert.deepEqual(new Uint8Array(submitted[0][2]), jpeg);
  assert.match(submitted[0][1], /Private live SOS page/);
  await f.post(s, { recipients: [recipient], photoId: id });
  assert.equal(submitted.length, 1);
});

function fixture(t) {
  const clock = { now: Math.floor(Date.now()/1000)*1000 }, calls = [], objects = new Map();
  const transport = { handler: async () => accepted() };
  const env = { DB: database(), CREATE_LIMIT: limiter(100), READ_LIMIT: limiter(1000),
    WHATSAPP_GATEWAY_KEY: gateway, WHATSAPP_ACCESS_TOKEN: 'mock-access-token-only-for-tests',
    WHATSAPP_PHONE_NUMBER_ID: '123456789012345', WHATSAPP_TEMPLATE_NAME: 'safeshake_alert',
    WHATSAPP_PHOTO_TEMPLATE_NAME: 'safeshake_photo', WHATSAPP_TEMPLATE_LANGUAGE: 'en_US',
    WHATSAPP_ALLOWED_RECIPIENTS: recipient + ',' + secondRecipient,
    AUDIO: {
      async put(key, bytes) { objects.set(key, new Uint8Array(bytes)); },
      async get(key) { return objects.has(key) ? { body: objects.get(key) } : null; },
      async delete(keys) { for (const key of Array.isArray(keys) ? keys : [keys]) objects.delete(key); },
      async list() { return { objects: [] }; },
    },
  };
  t.after(() => env.DB.raw.close());
  // All Graph calls are injected mocks. Tests never call Meta or real recipients.
  const fetcher = async (url, options) => { calls.push({ url, options }); return transport.handler(url, options); };
  const call = (path, method='GET', credential=null, body=null, headers={}) => handle(new Request('https://sos.example' + path, {
    method, headers: { ...(credential ? { Authorization: 'Bearer ' + credential } : {}), ...headers },
    ...(body == null ? {} : { body, duplex: 'half' }),
  }), env, () => clock.now, fetcher);
  async function session(expiresAt=clock.now+SESSION_MS) {
    const reader=token(clock.now), writer=token(clock.now);
    const response=await call('/v1/sessions','POST',null,JSON.stringify({ readerToken: reader, writerToken: writer, expiresAt }));
    assert.equal(response.status,201);
    return { reader, writer, expiresAt: (await response.json()).expiresAt };
  }
  const post = (s, data={ recipients:[recipient] }, headers={}) => call(endpoint(s), 'POST', s.writer,
    JSON.stringify({ transport: env.WHATSAPP_TRANSPORT || 'cloud_api', ...data }), { 'X-Alert-Gateway-Key': gateway, ...headers });
  const point = (changes={}) => ({ latitude:12.9, longitude:77.6, accuracyMeters:20, timestampEpochMs:clock.now, ...changes });
  const report = (s, p=point()) => call('/v1/session','PUT',s.writer,JSON.stringify({ state:'active', sequence:1, point:p }));
  const end = s => call('/v1/session','PUT',s.writer,JSON.stringify({ state:'safe' }));
  const photo = async (s, id=randomUUID()) => {
    assert.equal((await call('/v1/sessions/'+s.reader+'/photos/'+id,'PUT',s.writer,jpeg,{ 'Content-Type':'image/jpeg', 'X-Captured-At':String(clock.now) })).status,200);
    return id;
  };
  return { env, clock, calls, objects, transport, call, session, post, point, report, end, photo };
}

test('WhatsApp requires the writer, matching SOS, gateway secret and fixed recipient allowlist before any external call', async t => {
  const f=fixture(t), s=await f.session(), other=await f.session(), body=JSON.stringify({ recipients:[recipient] });
  assert.equal((await f.call(endpoint(s),'POST',s.reader,body,{ 'X-Alert-Gateway-Key':gateway })).status,401);
  assert.equal((await f.call(endpoint(other),'POST',s.writer,body,{ 'X-Alert-Gateway-Key':gateway })).status,401);
  assert.equal((await f.call(endpoint(s),'POST',s.writer,body)).status,401);
  assert.equal((await f.post(s,undefined,{ 'X-Alert-Gateway-Key':'wrong' })).status,401);
  assert.equal((await f.post(s,{ recipients:['+15555550999'] })).status,403);
  assert.equal(f.calls.length,0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n,0);
});

test('WhatsApp rejects a missing or changed sender before probing, reserving or sending', async t => {
  for (const make of [fixture, linkedFixture]) {
    const f = make(t), s = await f.session();
    const status = await (await f.call('/v1/whatsapp/status', 'GET', null, null, { 'X-Alert-Gateway-Key': gateway })).json();
    assert.equal(status.requiresTransport, true);
    const calls = f.calls.length;
    for (const transport of [undefined, null, status.transport === 'cloud_api' ? 'linked_device' : 'cloud_api']) {
      const response = await f.post(s, { recipients: [recipient], transport });
      assert.equal(response.status, 409);
      assert.equal((await response.json()).error, 'sender_changed');
    }
    assert.equal(f.calls.length, calls);
    assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n, 0);
  }
});

test('WhatsApp isolates unauthorized recipients for initial and photo sends on both transports', async t => {
  for (const make of [fixture, linkedFixture]) {
    const f = make(t), s = await f.session(), photoId = await f.photo(s);
    if (make === fixture) f.transport.handler = async url => url.endsWith('/media') ? Response.json({ id: '9876' }) : accepted();
    const recipients = ['+15555550999', recipient, secondRecipient];
    for (const body of [{ recipients }, { recipients, photoId }]) {
      const result = await (await f.post(s, body)).json();
      assert.deepEqual(result.results.map(r => r.status), ['not_allowed', 'accepted', 'accepted']);
      const retry = await (await f.post(s, body)).json();
      assert.deepEqual(retry.results.map(r => r.status), ['not_allowed', 'already_attempted', 'already_attempted']);
    }
    const targets = f.calls.filter(c => /\/(send|messages)$/.test(c.url)).map(c => {
      const data = JSON.parse(c.options.body);
      return data.recipient || '+' + data.to;
    });
    assert.deepEqual(targets.sort(), [recipient, recipient, secondRecipient, secondRecipient]);
    assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n, 4);
  }
});

test('WhatsApp capability checks local configuration/schema without probing Meta or breaking other capabilities', async t => {
  const f=fixture(t), s=await f.session();
  const full=await(await f.call('/v1/capabilities')).json();
  assert.equal(full.capabilities.whatsapp,true); assert.equal(full.whatsapp.maxRecipients,5);
  assert.equal(full.whatsapp.acceptedMeaning,'api_accepted_not_delivery');
  assert.equal(JSON.stringify(full).includes(gateway),false);
  assert.equal(JSON.stringify(full).includes(recipient),false);
  for(const key of ['WHATSAPP_GATEWAY_KEY','WHATSAPP_ACCESS_TOKEN','WHATSAPP_PHONE_NUMBER_ID','WHATSAPP_TEMPLATE_NAME','WHATSAPP_PHOTO_TEMPLATE_NAME','WHATSAPP_TEMPLATE_LANGUAGE','WHATSAPP_ALLOWED_RECIPIENTS']) {
    const previous=f.env[key]; delete f.env[key];
    assert.equal(whatsappConfiguration(f.env),null,key);
    assert.equal((await f.post(s)).status,503);
    f.env[key]=previous;
  }
  const allowlist=f.env.WHATSAPP_ALLOWED_RECIPIENTS;
  f.env.WHATSAPP_ALLOWED_RECIPIENTS=Array.from({length:6},(_,i)=>'+1555555012'+i).join(',');
  assert.equal(whatsappConfiguration(f.env),null);
  f.env.WHATSAPP_ALLOWED_RECIPIENTS=allowlist;
  f.env.DB.raw.exec('DROP TABLE whatsapp_attempts');
  const partial=await f.call('/v1/capabilities'), data=await partial.json();
  assert.equal(partial.status,503);
  assert.deepEqual(data.capabilities,{ tracking:true, audioBackup:true, photoBackup:true, whatsapp:false, directAlerts:false });
  assert.equal((await f.post(s)).status,503);
  assert.equal(f.calls.length,0);
  f.clock.now=s.expiresAt;
  assert.equal((await cleanupSessions(f.env,f.clock.now)).cleaned,1);
});

test('initial WhatsApp template derives location from the stored fix and records only hashed recipients', async t => {
  const f=fixture(t), s=await f.session(); await f.report(s);
  const response=await f.post(s,{ recipients:[recipient], point:f.point({ latitude:1, longitude:2 }) });
  const data=await response.json();
  assert.equal(response.status,200); assert.equal(data.results[0].status,'accepted');
  assert.equal(data.acceptedMeaning,'api_accepted_not_delivery');
  assert.equal(f.calls.length,1); assert.equal(f.calls[0].url,'https://graph.facebook.com/v26.0/123456789012345/messages');
  const { options }=f.calls[0], payload=JSON.parse(options.body);
  assert.equal(options.headers.Authorization,'Bearer '+f.env.WHATSAPP_ACCESS_TOKEN);
  assert.equal(options.headers['X-Alert-Gateway-Key'],undefined); assert.equal(options.redirect,'error');
  assert.equal(payload.to,recipient.slice(1)); assert.equal(payload.type,'template');
  assert.equal(payload.template.name,'safeshake_alert'); assert.equal(payload.template.language.code,'en_US');
  const parameters=payload.template.components[0].parameters;
  assert.equal(parameters[0].text,'12.900000, 77.600000');
  assert.match(parameters[1].text,/accuracy \+\/-20 m/);
  assert.equal(parameters[2].text,'https://sos.example/track#'+s.reader);
  const ledger=f.env.DB.raw.prepare('SELECT * FROM whatsapp_attempts').all();
  assert.equal(ledger.length,1); assert.match(ledger[0].recipient_hash,/^[a-f0-9]{64}$/);
  assert.equal(JSON.stringify(ledger).includes(recipient),false);
  assert.equal(JSON.stringify(ledger).includes(s.reader),false);
  const retry=await(await f.post(s)).json();
  assert.equal(retry.results[0].status,'already_attempted'); assert.equal(retry.results[0].previousStatus,'accepted');
  assert.equal(f.calls.length,1);
});

test('initial alert can show location pending or a validated fallback, while stale reported positions are labelled', async t => {
  const f=fixture(t), pending=await f.session(), fallback=await f.session(), stale=await f.session();
  await f.post(pending);
  assert.equal(JSON.parse(f.calls[0].options.body).template.components[0].parameters[0].text,'Location pending');
  await f.post(fallback,{ recipients:[recipient], point:f.point() });
  assert.equal(JSON.parse(f.calls[1].options.body).template.components[0].parameters[0].text,'12.900000, 77.600000');
  await f.report(stale,f.point({ timestampEpochMs:f.clock.now-100000 }));
  await f.post(stale);
  assert.match(JSON.parse(f.calls[2].options.body).template.components[0].parameters[1].text,/STALE/);
});

test('WhatsApp rejects arbitrary message fields, invalid fixes, malformed/oversize recipient bodies and methods', async t => {
  const f=fixture(t), s=await f.session();
  for(const data of [
    { recipients:[recipient], message:'arbitrary text' },
    { recipients:[recipient], viewLink:'https://untrusted.invalid' },
    { recipients:[recipient,recipient] }, { recipients:[] }, { recipients:['15555550123'] },
    { recipients:[recipient], point:f.point({ latitude:91 }) },
    { recipients:[recipient], point:f.point({ timestampEpochMs:f.clock.now-900001 }) },
    { recipients:[recipient], point:f.point({ timestampEpochMs:f.clock.now+60001 }) },
    { recipients:[recipient], photoId:'invalid' },
  ]) assert.equal((await f.post(s,data)).status,400);
  assert.equal((await f.call(endpoint(s),'GET',s.writer)).status,405);
  assert.equal((await f.call(endpoint(s),'POST',s.writer,'x'.repeat(2049),{ 'X-Alert-Gateway-Key':gateway })).status,400);
  assert.equal((await f.call(endpoint(s),'POST',s.writer,'[1]',{ 'X-Alert-Gateway-Key':gateway })).status,400);
  f.env.READ_LIMIT={ async limit(){return { success:false };} };
  assert.equal((await f.post(s)).status,429);
  assert.equal(f.calls.length,0);
});

test('WhatsApp uploads the committed private photo as multipart then sends the approved image-header template once', async t => {
  const f=fixture(t), s=await f.session(); await f.report(s); const photoId=await f.photo(s);
  f.transport.handler=async url => url.endsWith('/media') ? new Response(JSON.stringify({ id:'987654321' })) : accepted();
  await f.post(s);
  const response=await f.post(s,{ recipients:[recipient,secondRecipient], photoId });
  assert.deepEqual((await response.json()).results.map(result=>result.status),['accepted','accepted']);
  assert.equal(f.calls.length,4);
  const media=f.calls[1]; assert.match(media.url,/\/media$/); assert.ok(media.options.body instanceof FormData);
  assert.equal(media.options.body.get('messaging_product'),'whatsapp'); assert.equal(media.options.body.get('type'),'image/jpeg');
  assert.deepEqual(new Uint8Array(await media.options.body.get('file').arrayBuffer()),jpeg);
  const payload=JSON.parse(f.calls[2].options.body);
  assert.equal(payload.template.name,'safeshake_photo');
  assert.deepEqual(payload.template.components[0],{ type:'header', parameters:[{ type:'image', image:{ id:'987654321' } }] });
  const retry=await(await f.post(s,{ recipients:[recipient,secondRecipient], photoId })).json();
  assert.equal(retry.results.every(result=>result.status==='already_attempted'),true);
  assert.equal(f.calls.length,4);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n,3);
});

test('uncommitted, foreign or deleted photos cannot trigger Meta uploads, and oversized storage reads are bounded', async t => {
  const f=fixture(t), s=await f.session(), other=await f.session(), photoId=await f.photo(other);
  assert.equal((await f.post(s,{ recipients:[recipient], photoId })).status,409);
  const ownId=await f.photo(s);
  const get=f.env.AUDIO.get;
  f.env.AUDIO.get=async()=>({ body:new Uint8Array(PHOTO_MAX_BYTES+1) });
  assert.equal((await f.post(s,{ recipients:[recipient], photoId:ownId })).status,503);
  f.env.AUDIO.get=async key=>{
    const object=await get(key);
    await f.call('/v1/sessions/'+s.reader+'/photos/'+ownId,'DELETE',s.writer);
    return object;
  };
  assert.equal((await f.post(s,{ recipients:[recipient], photoId:ownId })).status,409);
  assert.equal(f.calls.length,0);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n,0);
});

test('definite rejection is failed while timeouts, server errors and malformed acceptance remain unknown with no automatic retry', async t => {
  const f=fixture(t);
  const cases=[
    [async()=>new Response('{}',{status:400}),'failed'],
    [async()=>new Response('{}',{status:429}),'failed'],
    [async()=>new Response('{}',{status:500}),'unknown'],
    [async()=>{throw new DOMException('mock timeout','TimeoutError');},'unknown'],
    [async()=>new Response('{broken'),'unknown'],
    [async()=>new Response('{}'),'unknown'],
  ];
  for(const [handler,expected] of cases){
    const s=await f.session(); f.transport.handler=handler;
    const count=f.calls.length, first=await(await f.post(s)).json();
    assert.equal(first.results[0].status,expected);
    const retry=await(await f.post(s)).json();
    assert.equal(retry.results[0].status,'already_attempted'); assert.equal(retry.results[0].previousStatus,expected);
    assert.equal(f.calls.length,count+1);
  }
});

test('concurrent duplicate WhatsApp requests reserve once even before the first response arrives', async t => {
  const f=fixture(t), s=await f.session();
  let entered, finish;
  const sending=new Promise(resolve=>{entered=resolve;});
  f.transport.handler=async()=>{entered();return new Promise(resolve=>{finish=resolve;});};
  const first=f.post(s); await sending;
  const second=await(await f.post(s)).json();
  assert.equal(second.results[0].status,'already_attempted'); assert.equal(second.results[0].previousStatus,'unknown');
  finish(accepted());
  assert.equal((await(await first).json()).results[0].status,'accepted');
  assert.equal(f.calls.length,1);
});

test('Safe and expiry stop a delayed request before reservation and photo upload completion does not send a late message', async t => {
  for(const action of ['safe','expire']){
    const f=fixture(t), s=await f.session(f.clock.now+1000);
    let entered, resume;
    const reading=new Promise(resolve=>{entered=resolve;});
    const body=new ReadableStream({async pull(controller){entered();await new Promise(resolve=>{resume=resolve;});controller.enqueue(new TextEncoder().encode(JSON.stringify({transport:'cloud_api',recipients:[recipient]})));controller.close();}}, {highWaterMark:0});
    const pending=f.call(endpoint(s),'POST',s.writer,body,{ 'X-Alert-Gateway-Key':gateway });
    await reading;
    if(action==='safe')await f.end(s);else {f.clock.now=s.expiresAt;await cleanupSessions(f.env,f.clock.now);}
    resume();
    assert.equal((await pending).status,action==='safe'?409:410);
    assert.equal(f.calls.length,0); assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n,0);
  }
  const f=fixture(t), s=await f.session(), photoId=await f.photo(s);
  f.transport.handler=async url=>{assert.match(url,/\/media$/);await f.end(s);return new Response(JSON.stringify({id:'987654321'}));};
  const result=await(await f.post(s,{ recipients:[recipient],photoId })).json();
  assert.equal(result.results[0].status,'failed'); assert.equal(f.calls.length,1);
});

test('an in-flight provider response after expiry cleanup cannot recreate the hashed ledger', async t => {
  const f=fixture(t), s=await f.session(f.clock.now+1000);
  f.transport.handler=async()=>{f.clock.now=s.expiresAt;await cleanupSessions(f.env,f.clock.now);return accepted();};
  assert.equal((await(await f.post(s)).json()).results[0].status,'accepted');
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM whatsapp_attempts').get().n,0);
  assert.equal((await f.post(s)).status,401);
});

test('the per-session five-recipient limit survives an operator allowlist change', async t => {
  const f=fixture(t), s=await f.session();
  const recipients=Array.from({length:5},(_,i)=>'+1555555012'+i);
  f.env.WHATSAPP_ALLOWED_RECIPIENTS=recipients.join(',');
  assert.equal((await(await f.post(s,{recipients})).json()).results.every(result=>result.status==='accepted'),true);
  const count=f.calls.length;
  f.env.WHATSAPP_ALLOWED_RECIPIENTS='+15555550199';
  const denied=await(await f.post(s,{recipients:['+15555550199']})).json();
  assert.equal(denied.results[0].status,'failed'); assert.equal(f.calls.length,count);
  assert.equal(f.env.DB.raw.prepare('SELECT COUNT(DISTINCT recipient_hash) AS n FROM whatsapp_attempts').get().n,5);
});
