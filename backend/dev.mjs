import http from 'node:http';
import { mkdirSync } from 'node:fs';
import { Readable } from 'node:stream';
import { fileURLToPath } from 'node:url';
import { loadEnvFile } from 'node:process';
import worker from './src/worker.mjs';
import { database,limiter } from './local-db.mjs';
import { audioBucket } from './local-audio.mjs';
try { loadEnvFile(fileURLToPath(new URL('./.dev.vars',import.meta.url))); }
catch(error) { if(error.code!=='ENOENT')throw error; }
const whatsappEnv=Object.fromEntries(['WHATSAPP_GATEWAY_KEY','WHATSAPP_TRANSPORT','WHATSAPP_RELAY_ORIGIN','WHATSAPP_RELAY_KEY','WHATSAPP_ACCESS_TOKEN','WHATSAPP_PHONE_NUMBER_ID','WHATSAPP_TEMPLATE_NAME','WHATSAPP_PHOTO_TEMPLATE_NAME','WHATSAPP_TEMPLATE_LANGUAGE','WHATSAPP_ALLOWED_RECIPIENTS','WHATSAPP_GRAPH_VERSION','VAPID_PUBLIC_KEY','VAPID_PRIVATE_KEY','VAPID_SUBJECT'].map(key=>[key,process.env[key]]));
mkdirSync(new URL('./.data/',import.meta.url),{recursive:true});
const env={...whatsappEnv,DB:database(fileURLToPath(new URL('./.data/sessions.sqlite',import.meta.url))),CREATE_LIMIT:limiter(10),READ_LIMIT:limiter(120),AUDIO:audioBucket(fileURLToPath(new URL('./.data/audio/',import.meta.url)))};
const server=http.createServer(async(req,res)=>{
 try{const request=new Request('http://localhost:8787'+req.url,{method:req.method,headers:req.headers,...(['GET','HEAD'].includes(req.method)?{}:{body:Readable.toWeb(req),duplex:'half'})});const response=await worker.fetch(request,env);res.writeHead(response.status,Object.fromEntries(response.headers));res.end(Buffer.from(await response.arrayBuffer()));}
 catch{res.writeHead(503);res.end('Unavailable');}
});
server.listen(8787,'127.0.0.1',()=>process.stdout.write('SafeShake local backend: http://localhost:8787\n'));
setInterval(()=>worker.scheduled({},env).catch(()=>{}),900000).unref();
