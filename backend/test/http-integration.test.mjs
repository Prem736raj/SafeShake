import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { Readable } from 'node:stream';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import worker from '../src/worker.mjs';
import { database, limiter } from '../local-db.mjs';

test('real HTTP requests cover capabilities, session, photo and audio lifecycle', {timeout:30_000}, async () => {
  const objects=new Map();
  const env={DB:database(),CREATE_LIMIT:limiter(100),READ_LIMIT:limiter(1000),AUDIO:{
    async put(key,bytes){objects.set(key,new Uint8Array(bytes));},
    async get(key){return objects.has(key)?{body:objects.get(key)}:null;},
    async delete(keys){for(const key of Array.isArray(keys)?keys:[keys])objects.delete(key);},
    async list(){return {objects:[]};},
  }};
  const server=http.createServer(async(req,res)=>{
    try {
      const request=new Request('http://127.0.0.1'+req.url,{method:req.method,headers:req.headers,
        ...(['GET','HEAD'].includes(req.method)?{}:{body:Readable.toWeb(req),duplex:'half'})});
      const response=await worker.fetch(request,env);
      res.writeHead(response.status,Object.fromEntries(response.headers));
      res.end(Buffer.from(await response.arrayBuffer()));
    } catch {res.writeHead(503);res.end();}
  });
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  try {
    const origin='http://127.0.0.1:'+server.address().port;
    const child=spawn(process.execPath,[fileURLToPath(new URL('./http-smoke.mjs',import.meta.url)),origin],{stdio:['ignore','pipe','pipe'],timeout:25_000});
    let output='';child.stdout.on('data',value=>{output+=value;});child.stderr.on('data',value=>{output+=value;});
    const code=await new Promise((resolve,reject)=>{child.once('exit',resolve);child.once('error',reject);});
    assert.equal(code,0,output);
    assert.match(output,/HTTP smoke passed/);
  } finally {
    server.closeAllConnections();
    await new Promise(resolve=>server.close(resolve));
    env.DB.raw.close();
  }
});
