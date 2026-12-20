/** Recipient opt-in UI. Reader URLs, locations and photos are never cached here. */
export const directPage = `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light dark"><title>SafeShake Direct</title><link rel="stylesheet" href="/direct.css"><script defer src="/direct.js"></script></head>
<body><main>
<header><svg class="shield" viewBox="0 0 64 64" aria-hidden="true"><path d="M32 5 54 13v18c0 14-10 23-22 28C20 54 10 45 10 31V13Z" fill="currentColor"/><path d="m36 15-16 20h11l-3 14 17-21H34Z" fill="var(--paper)"/></svg><p class="brand">SafeShake Direct</p></header>
<h1>Be there when it matters</h1><p class="intro">Receive SOS notifications from the person who invited you.</p>
<ol class="steps"><li><span aria-hidden="true">1</span>Know the sender</li><li><span aria-hidden="true">2</span>Allow alerts</li><li><span aria-hidden="true">3</span>Open their SOS</li></ol>
<section class="card" aria-labelledby="receive-title"><h2 id="receive-title">Receive SOS alerts</h2><p id="direct-status" role="status" aria-live="polite">Checking this browser…</p><button id="direct-enable" disabled>Enable SOS notifications</button><button id="direct-retry" class="secondary" hidden>Check connection again</button><p id="direct-count" class="small" hidden></p><button id="direct-stop" class="secondary" hidden disabled>Stop all saved SafeShake alerts</button></section>
<p class="small">Only enable alerts if you know and trust the person who shared this invite. No WhatsApp Business account is needed.</p>
<details><summary>Privacy &amp; important details</summary><p>Notifications open the sender’s private SOS page with reported location and any shared photo. A notification does not confirm a current position or that help is coming. Contact the person directly when needed.</p><p>Your browser’s push service and this SafeShake server handle the notification subscription. This browser stores private pairing controls so you can stop alerts. It does not save a history of SOS links, locations or images.</p><p>The notification preview is generic. The SOS link is private, expires within two hours and may open without a new sign-in. Keep your phone secure. Anyone you share that link with can access the shared SOS.</p><p>Browser, phone settings, internet and permission can delay or block notifications, even with the tab closed. Use a supported browser; some browsers may require adding the site to the home screen. Keep another contact method ready. To stop future alerts, use the button above or your browser’s site-notification settings. Received copies cannot be recalled.</p></details>
<footer>realbon labs · <a href="mailto:realbonlabs@gmail.com">Support</a></footer>
</main></body></html>`;

export const directStyle = `:root{font:17px/1.5 system-ui,sans-serif;color:#143c38;background:#edf5f2;--paper:#fff;--accent:#006b5d;--muted:#476b65}*{box-sizing:border-box}body{margin:0}main{max-width:560px;margin:3vh auto;padding:24px}header{display:flex;align-items:center;gap:12px}.shield{width:44px;height:44px;color:var(--accent)}.brand{font-weight:750;letter-spacing:.02em}h1{font-size:clamp(1.9rem,6vw,2.5rem);line-height:1.15;margin:24px 0 12px}h2{font-size:1.15rem;margin:0 0 12px}.intro{color:var(--muted);margin-top:0}.steps{list-style:none;padding:0;display:flex;gap:8px;justify-content:space-between;margin:24px 0}.steps li{flex:1;text-align:center;font-size:.82rem}.steps span{display:block;margin:0 auto 8px;width:32px;height:32px;line-height:32px;border-radius:50%;background:#d4e9e2;color:var(--accent);font-weight:750}.card{padding:24px;background:var(--paper);border-radius:20px;box-shadow:0 7px 30px #153c3810}button{display:block;width:100%;font:inherit;font-weight:650;border:2px solid var(--accent);border-radius:12px;padding:13px 12px;background:var(--accent);color:white;cursor:pointer;margin-top:12px;min-height:52px}button.secondary{background:transparent;color:var(--accent)}button:disabled{opacity:.55;cursor:default}button:focus-visible,summary:focus-visible,a:focus-visible{outline:3px solid #d99324;outline-offset:4px}p{overflow-wrap:anywhere}.small,details,footer{font-size:.85rem;color:var(--muted)}details{margin:24px 0}summary{cursor:pointer;font-weight:650;min-height:36px}details p{margin:12px 0}footer{padding:16px 0}a{color:var(--accent)}[hidden]{display:none!important}@media(prefers-color-scheme:dark){:root{color:#e5f3ee;background:#101e1b;--paper:#1d302b;--accent:#7ce0c7;--muted:#b4cdc5}button:not(.secondary){color:#102c25}.steps span{background:#263f36}.card{box-shadow:none}}@media(prefers-reduced-motion:reduce){*{scroll-behavior:auto}}`;

export const directScript = String.raw`
(()=>{
 'use strict';
 const STORE='safeshake-direct-pairings-v1', TOKEN=/^[A-Za-z0-9_-]{43}$/, UUID=/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/, HASH=/^[a-f0-9]{64}$/;
 const el=id=>document.getElementById(id);
 let records=[], config=null, busy=false, stopped=false, version=0, storageOK=true, invite=null;
 const live=v=>!stopped && v===version;
 function say(text,v=version){if(live(v))el('direct-status').textContent=text;}
 function fragment(){try{const p=new URLSearchParams(location.hash.slice(1));return [...p.keys()].length===1 && TOKEN.test(p.get('invite')||'')?p.get('invite'):null;}catch{return null;}}
 function read(){
  const raw=localStorage.getItem(STORE);if(raw===null)return [];
  const rows=JSON.parse(raw);if(!Array.isArray(rows)||rows.length>20)throw Error('storage');
  const seen=new Set();
  return rows.map(r=>{
   if(!r||typeof r!=='object'||!TOKEN.test(r.manageToken||'')||seen.has(r.manageToken))throw Error('storage');
   seen.add(r.manageToken);
   if(r.state==='pending'&&HASH.test(r.inviteHash||''))return {manageToken:r.manageToken,state:'pending',inviteHash:r.inviteHash};
   if(r.state==='confirmed'&&UUID.test(r.contactId||''))return {manageToken:r.manageToken,state:'confirmed',contactId:r.contactId};
   throw Error('storage');
  });
 }
 function save(next){records=next;try{const raw=JSON.stringify(next);localStorage.setItem(STORE,raw);if(localStorage.getItem(STORE)!==raw)throw Error();}catch{throw Error('storage');}}
 function supported(){return isSecureContext && 'serviceWorker' in navigator && typeof PushManager!=='undefined' && typeof Notification!=='undefined' && typeof crypto!=='undefined' && typeof crypto.getRandomValues==='function' && !!crypto.subtle;}
 function render(){
  if(stopped)return;
  el('direct-enable').disabled=busy||!storageOK||!config?.enabled||!invite||!supported()||(records.length>=20&&!records.some(r=>r.state==='pending'));
  el('direct-enable').textContent=busy?'Please wait…':'Enable SOS notifications';
  el('direct-stop').hidden=records.length===0;el('direct-stop').disabled=busy||records.length===0;
  el('direct-count').hidden=records.length===0;
  const pending=records.filter(r=>r.state==='pending').length;
  el('direct-count').textContent='Saved alerts: '+records.length+(pending?' · '+pending+' awaiting confirmation':'')+'.';
 }
 async function api(path,options={}){
  const controller=new AbortController(),timer=setTimeout(()=>controller.abort(),10000);
  try{
   const response=await fetch(path,{...options,credentials:'omit',cache:'no-store',redirect:'error',signal:controller.signal});
   if(!response.ok){const error=Error('request');error.status=response.status;throw error;}
   if(options.method==='DELETE')return {};
   const data=await response.json();if(!data||typeof data!=='object'||Array.isArray(data))throw Error('response');return data;
  }finally{clearTimeout(timer);}
 }
 function bytes(key){
  if(typeof key!=='string'||!/^[A-Za-z0-9_-]{87}$/.test(key))throw Error('key');
  const raw=atob(key.replace(/-/g,'+').replace(/_/g,'/')+'=');
  const result=Uint8Array.from(raw,c=>c.charCodeAt(0));if(result.length!==65||result[0]!==4)throw Error('key');return result;
 }
 function randomToken(){return btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');}
 async function fingerprint(token){const digest=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(token));return [...new Uint8Array(digest)].map(b=>b.toString(16).padStart(2,'0')).join('');}
 async function activeRegistration(){
  const registration=await navigator.serviceWorker.register('/direct-sw.js',{scope:'/direct',updateViaCache:'none'});
  if(registration.active)return registration;
  const worker=registration.installing||registration.waiting;if(!worker)throw Error('worker');
  await new Promise((resolve,reject)=>{
   const timer=setTimeout(()=>finish(Error('worker')),15000);
   const change=()=>{if(worker.state==='activated')finish();else if(worker.state==='redundant')finish(Error('worker'));};
   function finish(error){clearTimeout(timer);worker.removeEventListener('statechange',change);error?reject(error):resolve();}
   worker.addEventListener('statechange',change);change();
  });
  return registration;
 }
 function clearInvite(token){if(invite===token){invite=null;history.replaceState(null,'','/direct');}}
 async function initialize(){
  const v=++version;stopped=false;invite=fragment();config=null;el('direct-retry').hidden=true;
  try{records=read();save(records);storageOK=true;}catch{storageOK=false;say('Browser storage is unavailable. Use a supported browser and ask the sender to revoke any old pairing.',v);render();return;}
  if(!supported()){say('Open this invite in a supported browser with site notifications available. Some browsers require adding the site to the home screen.',v);render();return;}
  if(Notification.permission==='denied')say('Notifications are blocked. Allow this site in browser settings before enabling alerts.',v);
  else say('Checking the SafeShake server…',v);render();
  try{
   const data=await api('/v1/direct/config');if(!live(v))return;
   if(data.enabled!==true)throw Error('config');bytes(data.publicKey);config={enabled:true,publicKey:data.publicKey};
   if(Notification.permission==='denied')say('Notifications are blocked. Allow this site in browser settings before enabling alerts.',v);
   else if(records.length>=20&&!records.some(r=>r.state==='pending'))say('This browser has reached its saved-alert limit. Stop old alerts before accepting another invite.',v);
   else if(invite)say('Know the sender? Enable notifications to accept this private invite.',v);
   else if(records.length)say('Pairing controls are saved on this browser. Ask the sender to confirm your pairing in SafeShake.',v);
   else say('Open a private invite from a trusted SafeShake sender to enable alerts.',v);
  }catch{if(live(v)){say('SafeShake Direct is not available on this server right now. You can still revoke saved pairings or try the connection again.',v);el('direct-retry').hidden=false;}}
  finally{if(live(v))render();}
 }
 el('direct-enable').onclick=async()=>{
  if(busy||!storageOK||!config?.enabled||!invite||!supported()||(records.length>=20&&!records.some(r=>r.state==='pending')))return;
  const v=version, token=invite, publicKey=config.publicKey;busy=true;render();
  try{
   // Request permission in this user gesture, before any network or worker wait.
   const permission=Notification.permission==='granted'?'granted':await Notification.requestPermission();
   if(!live(v))return;
   if(permission!=='granted'){say('Notifications were not allowed. No pairing was submitted. You can allow this site in browser settings and try again.',v);return;}
   const registration=await activeRegistration();if(!live(v))return;
   let subscription=await registration.pushManager.getSubscription();if(!live(v))return;
   const publicBytes=bytes(publicKey),existingKey=subscription?.options?.applicationServerKey;
   if(existingKey){const old=new Uint8Array(existingKey);if(old.length!==publicBytes.length||old.some((b,i)=>b!==publicBytes[i]))throw Error('different-key');}
   if(!subscription)subscription=await registration.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:publicBytes});
   if(!live(v))return;
   const inviteHash=await fingerprint(token);if(!live(v))return;
   let pending=records.find(r=>r.state==='pending'&&r.inviteHash===inviteHash);
   if(!pending){if(records.length>=20)throw Error('pairing-limit');pending={manageToken:randomToken(),state:'pending',inviteHash};save([...records,pending]);}
   if(!live(v))return;
   say('Confirming the private pairing…',v);
   const data=await api('/v1/direct/subscribe',{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},body:JSON.stringify({subscription:subscription.toJSON(),manageToken:pending.manageToken})});
   if(!UUID.test(data.contactId||'')||data.manageToken!==pending.manageToken)throw Error('response');
   // Persist the already-authorized result even if the user has since left the page.
   save(records.map(r=>r.manageToken===pending.manageToken?{manageToken:r.manageToken,state:'confirmed',contactId:data.contactId}:r));
   if(live(v)){clearInvite(token);say('Pairing confirmed. This browser can receive SOS notifications. Delivery still depends on browser, phone and internet settings.',v);}
  }catch(error){
   if(live(v)){
    if(error.message==='pairing-limit')say('This browser has reached its saved-alert limit. Stop old alerts before accepting another invite.',v);
    else if(error.message==='different-key')say('This browser has an older server notification key. Stop its saved alerts before accepting a new invite.',v);
    else if(error.message==='storage'){storageOK=false;say('Browser storage failed. A pairing may be active. Keep this page open and use Stop to revoke saved pairing controls.',v);}
    else if([401,404,409,410].includes(error.status))say('This invite is invalid, used, expired or revoked. Ask the sender for a new invite; use Stop to cancel any unconfirmed pairing.',v);
    else say('Pairing could not be confirmed. Keep this invite and retry, or use Stop to cancel the pending pairing. Do not rely on alerts yet.',v);
   }
  }finally{busy=false;if(!stopped)render();}
 };
 el('direct-stop').onclick=async()=>{
  if(busy||!records.length)return;
  const v=version,token=invite,snapshot=records.slice();busy=true;render();say('Revoking saved pairing controls…',v);
  const results=await Promise.allSettled(snapshot.map(async row=>{await api('/v1/direct/subscription',{method:'DELETE',headers:{Authorization:'Bearer '+row.manageToken}});return row.manageToken;}));
  const removed=new Set(results.filter(r=>r.status==='fulfilled').map(r=>r.value));
  let persisted=true;try{save(records.filter(r=>!removed.has(r.manageToken)));}catch{persisted=false;}
  try{
   if(records.length){say('Some pairings could not be revoked. Alerts may still arrive. Retry Stop when connected; confirmed removals are kept.',v);}
   else{
    // Unsubscribe only after every pairing managed by this page was revoked.
    const registration=await navigator.serviceWorker.getRegistration('/direct');
    if(registration?.scope===location.origin+'/direct')await (await registration.pushManager.getSubscription())?.unsubscribe();
    if(live(v)){clearInvite(token);say(persisted?'Saved pairings revoked. To receive alerts again, open a new invite.':'Saved server pairings were revoked, but this browser could not clear its local records. Check site storage.',v);}
   }
  }catch{say('Saved server pairings were revoked. Browser subscription cleanup could not finish; check this site’s notification settings.',v);}
  finally{busy=false;if(!stopped)render();}
 };
 el('direct-retry').onclick=()=>{if(!busy)initialize();};
 window.addEventListener('pagehide',()=>{stopped=true;version++;});
 window.addEventListener('pageshow',event=>{if(event.persisted)initialize();});
 window.addEventListener('hashchange',()=>initialize());
 initialize();
})();
`;

/** No fetch handler: this worker never caches a private SOS, location or image. */
export const directServiceWorker = String.raw`
'use strict';
function safeDirectNotification(value,now=Date.now()){
 if(!value||typeof value!=='object'||Array.isArray(value)||value.version!==1||
  typeof value.title!=='string'||value.title.length>100||typeof value.body!=='string'||value.body.length>300||
  typeof value.eventId!=='string'||!/^[a-f0-9]{64}$/.test(value.eventId)||
  !Number.isSafeInteger(value.expiresAt)||value.expiresAt<=now||value.expiresAt>now+7260000||
  typeof value.url!=='string'||value.url.length>2048)return null;
 try{
  const target=new URL(value.url),origin=new URL(self.location.origin);
  const secure=origin.protocol==='https:'||(origin.protocol==='http:'&&['localhost','127.0.0.1','[::1]'].includes(origin.hostname));
  if(!secure||target.origin!==origin.origin||target.username||target.password||target.pathname!=='/track'||target.search||!/^#[A-Za-z0-9_-]{43}$/.test(target.hash))return null;
  return {version:1,url:target.href,expiresAt:value.expiresAt,eventId:value.eventId,
   title:value.title==='SafeShake photo ready'?'SafeShake photo ready':'SafeShake SOS alert',
   body:'Open the private link for reported location and available photos.'};
 }catch{return null;}
}
self.addEventListener('push',event=>{
 event.waitUntil((async()=>{
  let data;try{const text=event.data?.text();if(typeof text!=='string'||text.length>4096)return;data=safeDirectNotification(JSON.parse(text));}catch{return;}
  if(!data)return;
  await self.registration.showNotification(data.title,{body:data.body,tag:'safeshake-direct-'+data.eventId,renotify:false,data});
 })());
});
self.addEventListener('notificationclick',event=>{
 event.notification.close();
 event.waitUntil((async()=>{
  if(event.action)return;
  const data=safeDirectNotification(event.notification.data);if(!data)return;
  const windows=await self.clients.matchAll({type:'window',includeUncontrolled:true});
  if(!safeDirectNotification(data))return;
  const existing=windows.find(client=>client.url===data.url);
  if(existing&&typeof existing.focus==='function'){await existing.focus();return;}
  if(safeDirectNotification(data))await self.clients.openWindow(data.url);
 })());
});
`;
