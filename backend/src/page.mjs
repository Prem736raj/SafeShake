export const page = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>SafeShake emergency</title><link rel="stylesheet" href="/tracking.css"><script defer src="/tracking.js"></script></head><body><main><p class="brand">SafeShake</p><h1>Emergency location</h1><p id="status" role="status" aria-live="polite">Connecting…</p><section id="location" hidden><h2>Latest reported position</h2><p id="coordinates"></p><p id="time"></p><p id="accuracy"></p><a id="maps" target="_blank" rel="noopener noreferrer">Open in Google Maps</a></section><p id="acknowledged"></p><button id="ack" disabled>I saw this alert</button><p id="expiry"></p><p class="note">Anyone with this private link can view and acknowledge this alert. An acknowledgement does not confirm that help is coming. Contact the person directly or local emergency services when needed.</p></main></body></html>`;
export const pageStyle = `:root{font:18px/1.6 system-ui,sans-serif;color:#153e3b;background:#edf5f2}body{margin:0}main{max-width:560px;margin:5vh auto;padding:28px}h1{font-size:2rem;line-height:1.2}h2{font-size:1.15rem}.brand{font-weight:700;color:#00685b}section{background:white;border-radius:18px;padding:22px;margin:24px 0}button,a{display:inline-block;font:inherit;border-radius:10px;padding:12px 18px;background:#00685b;color:white;border:0;text-decoration:none;cursor:pointer}button:disabled{background:#586d69;cursor:default}.note{font-size:.9rem}#status{font-weight:600}.emergency-photo{display:block;width:100%;height:auto;border-radius:10px}*[hidden]{display:none}`;
export const pageScript = `
const token=location.hash.slice(1);
const el=id=>document.getElementById(id); let ended=false, deadline=0, busy=false;
function hide(){el('location').hidden=true;el('maps').removeAttribute('href');el('coordinates').textContent='';el('ack').disabled=true;}
async function poll(){
 if(ended || busy)return; busy=true;
 try{
  const response=await fetch('/v1/view',{headers:{Authorization:'Bearer '+token},cache:'no-store',signal:AbortSignal.timeout(10000)});
  if(ended)return;
  if(response.status===410){hide();ended=true;el('status').textContent='This emergency link has expired.';return;}
  if(response.status===401){hide();el('status').textContent='This link is not available yet, invalid, or expired. It may activate when the sender reconnects. Check with the sender directly. Retrying…';return;}
  if(!response.ok)throw Error('connection');const data=await response.json();
  if(ended || (deadline && Date.now()>=deadline) || Date.now()>=data.expiresAt){hide();ended=true;el('status').textContent='This emergency link has expired.';return;}
  deadline=deadline?Math.min(deadline,data.expiresAt):data.expiresAt;
  el('expiry').textContent='Link expires '+new Date(deadline).toLocaleString()+'.';
  el('acknowledged').textContent=data.acknowledgedAt?'A link holder acknowledged this alert at '+new Date(data.acknowledgedAt).toLocaleTimeString()+'.':'';
  el('ack').disabled=!!data.acknowledgedAt || data.state!=='active';
  if(data.state!=='active'){hide();ended=true;el('status').textContent=data.state==='safe'?'The sender marked “I’m safe”. Location sharing has ended.':'Location sharing has stopped. The sender has not marked “I’m safe”.';return;}
  el('status').textContent=data.point?'SOS active — position updates may be delayed.':'SOS active — waiting for a location update.';
  el('location').hidden=!data.point;
  if(data.point){const p=data.point;el('coordinates').textContent=p.latitude.toFixed(5)+', '+p.longitude.toFixed(5);el('time').textContent='Reported '+new Date(p.timestampEpochMs).toLocaleString()+'. '+(Date.now()-p.timestampEpochMs>90000?'STALE — this is not a current position.':'');el('accuracy').textContent='Approximate accuracy: '+Math.round(p.accuracyMeters)+' metres.';el('maps').href='https://www.google.com/maps/search/?api=1&query='+p.latitude+','+p.longitude;}
 }catch{if(!ended){hide();el('status').textContent='Connection lost. Current location and status cannot be confirmed. Trying again…';}}finally{busy=false;}
}
el('ack').onclick=async()=>{el('ack').disabled=true;try{const r=await fetch('/v1/ack',{method:'POST',headers:{Authorization:'Bearer '+token},signal:AbortSignal.timeout(10000)});if(!r.ok)throw Error();await poll();}catch{el('acknowledged').textContent='Acknowledgement could not be sent. Retry when connected.';el('ack').disabled=false;}};
if(!/^[A-Za-z0-9_-]{43}$/.test(token)){ended=true;el('status').textContent='The full private emergency link is required.';}else{poll();setInterval(()=>{if(deadline && Date.now()>=deadline){hide();ended=true;el('status').textContent='This emergency link has expired.';}else poll();},5000);}
`;
