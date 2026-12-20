import { test } from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { webcrypto } from 'node:crypto';
import { directPage, directScript, directServiceWorker } from '../src/direct-page.mjs';

const origin='https://alerts.example',invite='a'.repeat(43),reader='r'.repeat(43),eventId='f'.repeat(64);
const STORE='safeshake-direct-pairings-v1';
const contactId='00000000-0000-4000-8000-000000000001';
const publicBytes=new Uint8Array(65).fill(1);publicBytes[0]=4;
const publicKey=Buffer.from(publicBytes).toString('base64url');
const response=(status,data)=>({status,ok:status>=200&&status<300,json:async()=>data});
const deferred=()=>{let resolve,reject;const promise=new Promise((a,b)=>{resolve=a;reject=b;});return {promise,resolve,reject};};
const settle=async()=>{await new Promise(setImmediate);await new Promise(setImmediate);};

function pageFixture(options={}){
 const elements=new Map(),listeners=new Map(),calls=[],stored=new Map(),historyCalls=[];
 if(options.records)stored.set(STORE,JSON.stringify(options.records));
 const stats={permission:0,register:0,subscribe:0,unsubscribe:0};
 let currentSubscription=options.existingSubscription===false?null:{
  options:{applicationServerKey:publicBytes.buffer.slice(0)},
  toJSON(){return {endpoint:'https://fcm.googleapis.com/fcm/send/synthetic-subscription',keys:{p256dh:'p'.repeat(87),auth:'a'.repeat(22)}};},
  async unsubscribe(){stats.unsubscribe++;currentSubscription=null;return true;}
 };
 const manager={
  async getSubscription(){return currentSubscription;},
  async subscribe(settings){
   stats.subscribe++;assert.equal(settings.userVisibleOnly,true);assert.equal(settings.applicationServerKey.length,65);
   currentSubscription={options:{applicationServerKey:publicBytes.buffer.slice(0)},toJSON(){return {endpoint:'https://fcm.googleapis.com/fcm/send/new-synthetic-subscription',keys:{p256dh:'p'.repeat(87),auth:'a'.repeat(22)}};},async unsubscribe(){stats.unsubscribe++;currentSubscription=null;return true;}};
   return currentSubscription;
  }
 };
 const registration={active:{state:'activated'},scope:origin+'/direct',pushManager:manager};
 const location={origin,hash:options.hash??'#invite='+invite,pathname:'/direct',search:''};
 const element=id=>{if(!elements.has(id))elements.set(id,{hidden:false,disabled:true,textContent:''});return elements.get(id);};
 const context={
  location,document:{getElementById:element},isSecureContext:options.secure!==false,
  localStorage:{getItem:key=>stored.get(key)??null,setItem(key,value){if(options.storageBlocked)throw Error('quota');stored.set(key,value);}},
  history:{replaceState(_state,_title,url){historyCalls.push(url);location.hash='';location.search='';location.pathname='/direct';}},
  navigator:{serviceWorker:{async register(path,settings){stats.register++;assert.equal(path,'/direct-sw.js');assert.equal(settings.scope,'/direct');return registration;},async getRegistration(){return registration;}}},
  Notification:{permission:options.permission??'default',async requestPermission(){stats.permission++;return options.permissionResult?options.permissionResult(): 'granted';}},
  PushManager:class{},crypto:webcrypto,URL,URLSearchParams,TextEncoder,Uint8Array,AbortController,setTimeout,clearTimeout,atob,btoa,
  window:{addEventListener(type,handler){listeners.set(type,handler);}},
  async fetch(path,settings){
   calls.push({path,settings});
   if(options.fetch)return options.fetch(path,settings);
   if(path==='/v1/direct/config')return response(200,{enabled:true,publicKey});
   if(path==='/v1/direct/subscribe')return response(200,{contactId,manageToken:JSON.parse(settings.body).manageToken});
   if(path==='/v1/direct/subscription')return response(200,{});
   throw Error('unexpected request');
  }
 };
 vm.runInNewContext(directScript,context);
 return {element,calls,stats,stored,historyCalls,location,registration,context,
  records:()=>JSON.parse(stored.get(STORE)||'[]'),
  event:(type,event={})=>listeners.get(type)?.(event),
  click:id=>element(id).onclick(),settle};
}

test('Direct invite loads only public configuration before an explicit permission gesture',async()=>{
 const f=pageFixture({existingSubscription:false});await f.settle();
 assert.equal(f.stats.permission,0);assert.equal(f.stats.register,0);assert.equal(f.stats.subscribe,0);
 assert.equal(f.calls.length,1);assert.equal(f.calls[0].path,'/v1/direct/config');
 assert.equal(f.calls[0].settings.cache,'no-store');assert.equal(f.calls[0].settings.credentials,'omit');assert.equal(f.calls[0].settings.redirect,'error');
 assert.equal(f.element('direct-enable').disabled,false);
 assert.match(directPage,/role="status"/);assert.match(directPage,/No WhatsApp Business account/);
});

test('an incomplete or ambiguous invite cannot start a pairing',async()=>{
 for(const hash of ['','#'+invite,'#invite=short','#invite='+invite+'&invite='+invite,'#invite='+invite+'&other=1']){
  const f=pageFixture({hash});await f.settle();assert.equal(f.element('direct-enable').disabled,true);
  await f.click('direct-enable');assert.equal(f.stats.permission,0);assert.equal(f.calls.filter(c=>c.path==='/v1/direct/subscribe').length,0);
 }
});

test('declining notification permission never registers a worker or submits a pairing',async()=>{
 const f=pageFixture({permissionResult:async()=> 'denied'});await f.settle();await f.click('direct-enable');
 assert.equal(f.stats.permission,1);assert.equal(f.stats.register,0);assert.equal(f.calls.length,1);assert.equal(f.records().length,0);
 assert.match(f.element('direct-status').textContent,/No pairing was submitted/);
});

test('confirmed opt-in persists only private management controls and removes the invite fragment',async()=>{
 const f=pageFixture({existingSubscription:false});await f.settle();await f.click('direct-enable');
 const claim=f.calls.find(c=>c.path==='/v1/direct/subscribe'),body=JSON.parse(claim.settings.body);
 assert.equal(claim.settings.headers.Authorization,'Bearer '+invite);
 assert.equal(claim.settings.headers['Content-Type'],'application/json');
 assert.match(body.manageToken,/^[A-Za-z0-9_-]{43}$/);assert.equal(body.subscription.endpoint,'https://fcm.googleapis.com/fcm/send/new-synthetic-subscription');
 assert.deepEqual(f.records(),[{manageToken:body.manageToken,state:'confirmed',contactId}]);
 assert.equal(f.location.hash,'');assert.deepEqual(f.historyCalls,['/direct']);
 assert.equal(f.stats.permission,1);assert.equal(f.stats.subscribe,1);
 assert.match(f.element('direct-status').textContent,/Pairing confirmed/);
 assert.doesNotMatch(f.stored.get(STORE),new RegExp(invite));assert.doesNotMatch(f.stored.get(STORE),/endpoint|\/track|location|photo/);
});

test('an ambiguous claim retains its cancellation token and retries the same subscription/token',async()=>{
 let attempts=0;
 const f=pageFixture({permission:'granted',fetch:async(path,settings)=>{
  if(path==='/v1/direct/config')return response(200,{enabled:true,publicKey});
  if(path==='/v1/direct/subscribe'){attempts++;if(attempts===1)throw Error('timeout');return response(200,{contactId,manageToken:JSON.parse(settings.body).manageToken});}
  throw Error('unexpected');
 }});
 await f.settle();await f.click('direct-enable');
 const first=f.calls.filter(c=>c.path==='/v1/direct/subscribe')[0],firstBody=JSON.parse(first.settings.body);
 assert.equal(f.records()[0].state,'pending');assert.match(f.records()[0].inviteHash,/^[a-f0-9]{64}$/);
 assert.match(f.element('direct-status').textContent,/could not be confirmed/);assert.equal(f.location.hash,'#invite='+invite);
 await f.click('direct-enable');const claims=f.calls.filter(c=>c.path==='/v1/direct/subscribe');
 assert.equal(JSON.parse(claims[1].settings.body).manageToken,firstBody.manageToken);
 assert.equal(f.stats.subscribe,0);assert.equal(f.records()[0].state,'confirmed');
});

test('a pending claim can be resumed after reload without storing the raw invite',async()=>{
 const hash=Buffer.from(await webcrypto.subtle.digest('SHA-256',new TextEncoder().encode(invite))).toString('hex');
 const manageToken='m'.repeat(43),f=pageFixture({permission:'granted',records:[{manageToken,state:'pending',inviteHash:hash}]});
 await f.settle();await f.click('direct-enable');
 const body=JSON.parse(f.calls.find(c=>c.path==='/v1/direct/subscribe').settings.body);
 assert.equal(body.manageToken,manageToken);assert.equal(f.records().length,1);assert.equal(f.records()[0].state,'confirmed');
});

test('leaving while a permission prompt is pending prevents later subscription and pairing',async()=>{
 const permission=deferred(),f=pageFixture({permissionResult:()=>permission.promise});await f.settle();
 const operation=f.click('direct-enable');f.event('pagehide');const status=f.element('direct-status').textContent;
 permission.resolve('granted');await operation;
 assert.equal(f.stats.register,0);assert.equal(f.calls.length,1);assert.equal(f.element('direct-status').textContent,status);
});

test('a claim result received after leaving preserves revocation controls without updating a hidden page',async()=>{
 const claim=deferred();let submitted;
 const f=pageFixture({permission:'granted',fetch:async(path,settings)=>{
  if(path==='/v1/direct/config')return response(200,{enabled:true,publicKey});
  if(path==='/v1/direct/subscribe'){submitted=JSON.parse(settings.body);return claim.promise;}
  throw Error('unexpected');
 }});
 await f.settle();const operation=f.click('direct-enable');
 while(!submitted)await f.settle();f.event('pagehide');const status=f.element('direct-status').textContent;
 claim.resolve(response(200,{contactId,manageToken:submitted.manageToken}));await operation;
 assert.equal(f.records()[0].state,'confirmed');assert.equal(f.element('direct-status').textContent,status);
 assert.equal(f.location.hash,'#invite='+invite);
});

test('partial revocation keeps failed controls and does not unsubscribe another remaining pairing',async()=>{
 const one='m'.repeat(43),two='n'.repeat(43);let fail=true;
 const f=pageFixture({hash:'',records:[{manageToken:one,state:'confirmed',contactId},{manageToken:two,state:'confirmed',contactId:'00000000-0000-4000-8000-000000000002'}],fetch:async(path,settings)=>{
  if(path==='/v1/direct/config')return response(200,{enabled:true,publicKey});
  if(path==='/v1/direct/subscription')return response(fail&&settings.headers.Authorization==='Bearer '+two?503:200,{});
  throw Error('unexpected');
 }});
 await f.settle();await f.click('direct-stop');assert.equal(f.records().length,1);assert.equal(f.records()[0].manageToken,two);
 assert.equal(f.stats.unsubscribe,0);assert.match(f.element('direct-status').textContent,/Alerts may still arrive/);
 fail=false;await f.click('direct-stop');assert.equal(f.records().length,0);assert.equal(f.stats.unsubscribe,1);
 assert.match(f.element('direct-status').textContent,/Saved pairings revoked/);
});

test('Stop cancels an unconfirmed pairing using its persisted management token',async()=>{
 const manageToken='m'.repeat(43),f=pageFixture({records:[{manageToken,state:'pending',inviteHash:'b'.repeat(64)}]});
 await f.settle();await f.click('direct-stop');
 const call=f.calls.find(c=>c.path==='/v1/direct/subscription');assert.equal(call.settings.method,'DELETE');assert.equal(call.settings.headers.Authorization,'Bearer '+manageToken);
 assert.equal(f.records().length,0);assert.equal(f.location.hash,'');
});

test('saved alerts remain revocable when notification sending is unconfigured',async()=>{
 const f=pageFixture({hash:'',records:[{manageToken:'m'.repeat(43),state:'confirmed',contactId}],fetch:async(path)=>response(path==='/v1/direct/config'?503:200,{})});
 await f.settle();assert.equal(f.element('direct-enable').disabled,true);assert.equal(f.element('direct-stop').disabled,false);
 await f.click('direct-stop');assert.equal(f.records().length,0);assert.equal(f.stats.unsubscribe,1);
});

test('unsupported contexts and unavailable storage never request permission or report readiness',async()=>{
 for(const options of [{secure:false},{storageBlocked:true}]){
  const f=pageFixture(options);await f.settle();assert.equal(f.element('direct-enable').disabled,true);await f.click('direct-enable');
  assert.equal(f.stats.permission,0);assert.equal(f.stats.register,0);assert.equal(f.calls.length,0);assert.doesNotMatch(f.element('direct-status').textContent,/Pairing confirmed/);
 }
});

function workerFixture(){
 const handlers=new Map(),notifications=[],opened=[],focused=[];let now=1_800_000_000_000,windows=[];
 const context={URL,Date:{now:()=>now},self:{location:{origin},registration:{async showNotification(title,settings){notifications.push({title,settings});}},clients:{async matchAll(){return typeof windows==='function'?windows():windows;},async openWindow(url){opened.push(url);}},addEventListener(type,handler){handlers.set(type,handler);}}};
 vm.runInNewContext(directServiceWorker,context);
 const payload=overrides=>({version:1,title:'SafeShake SOS',body:'Private coordinates should not be previewed.',url:origin+'/track#'+reader,expiresAt:now+60_000,eventId,...overrides});
 return {context,handlers,notifications,opened,focused,payload,setTime:value=>{now=value;},setWindows:value=>{windows=value;},
  async push(data){let completion;handlers.get('push')({data:{text:()=>typeof data==='string'?data:JSON.stringify(data)},waitUntil(value){completion=value;}});await completion;},
  async click(data,action=''){let completion,closed=false;handlers.get('notificationclick')({action,notification:{data,close(){closed=true;}},waitUntil(value){completion=value;}});await completion;return closed;}
 };
}

test('a valid push displays only a generic preview and never fetches SOS location or media',async()=>{
 const f=workerFixture();await f.push(f.payload());assert.equal(f.notifications.length,1);
 const n=f.notifications[0];assert.equal(n.title,'SafeShake SOS alert');assert.equal(n.settings.body,'Open the private link for reported location and available photos.');
 assert.equal(n.settings.tag,'safeshake-direct-'+eventId);assert.equal(n.settings.renotify,false);
 assert.equal(n.settings.data.url,origin+'/track#'+reader);assert.equal(f.opened.length,0);
 assert.deepEqual([...f.handlers.keys()],['push','notificationclick']);assert.doesNotMatch(directServiceWorker,/\bfetch\s*\(|\bcaches\s*\./);
});

test('malformed, foreign, expired and overlong push payloads cannot display a notification',async()=>{
 const f=workerFixture(),valid=f.payload();
 const bad=[null,[],{}, {...valid,version:'1'}, {...valid,url:'https://elsewhere.example/track#'+reader},
  {...valid,url:origin+'/track?next=1#'+reader},{...valid,url:origin+'/other#'+reader},
  {...valid,url:'https://user@alerts.example/track#'+reader},{...valid,url:origin+'/track#short'},
  {...valid,eventId:'g'.repeat(64)},{...valid,title:{}},{...valid,body:'x'.repeat(301)},
  {...valid,expiresAt:1_800_000_000_000},{...valid,expiresAt:1_800_000_000_000+7_260_001},
  {...valid,expiresAt:Infinity},'not json','x'.repeat(4097)];
 for(const value of bad)await f.push(value);
 assert.equal(f.notifications.length,0);assert.equal(f.opened.length,0);
});

test('notification click opens only the validated private page and can focus its exact existing tab',async()=>{
 const f=workerFixture(),data=f.payload();
 assert.equal(await f.click(data),true);assert.deepEqual(f.opened,[data.url]);
 f.setWindows([{url:data.url,async focus(){f.focused.push(data.url);}}]);await f.click(data);
 assert.deepEqual(f.focused,[data.url]);assert.equal(f.opened.length,1);
});

test('a stale or tampered notification click never opens a new page',async()=>{
 const f=workerFixture(),valid=f.payload();
 await f.click({...valid,url:'javascript:alert(1)'});await f.click({...valid,url:'https://elsewhere.example/track#'+reader});
 await f.click(valid,'unexpected-action');f.setTime(valid.expiresAt);await f.click(valid);
 assert.equal(f.opened.length,0);
});

test('expiry while matching browser tabs prevents late focus or navigation',async()=>{
 const f=workerFixture(),matching=deferred(),data=f.payload();f.setWindows(()=>matching.promise);
 const operation=f.click(data);f.setTime(data.expiresAt);
 matching.resolve([{url:data.url,async focus(){f.focused.push(data.url);}}]);await operation;
 assert.equal(f.focused.length,0);assert.equal(f.opened.length,0);
});
