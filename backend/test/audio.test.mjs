import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { token } from './fixtures.mjs';
import { database,limiter } from '../local-db.mjs';
import { handle } from '../src/worker.mjs';
import { cleanupSessions } from '../src/audio.mjs';
function fixture(){
 const objects=new Map();const env={DB:database(),CREATE_LIMIT:limiter(100),READ_LIMIT:limiter(1000),AUDIO:{async put(k,b){objects.set(k,new Uint8Array(b));},async get(k){return objects.has(k)?{body:objects.get(k)}:null;},async delete(keys){for(const k of Array.isArray(keys)?keys:[keys])objects.delete(k);}}};
 const reader=token(),writer=token(),id=randomUUID(),now=Date.now(),expiresAt=now+7200000;
 const call=(path,method='GET',token=reader,body=null,headers={},time=now)=>handle(new Request('https://test'+path,{method,headers:{Authorization:'Bearer '+token,...headers},...(body?{body}:{})}),env,time);
 const create=()=>call('/v1/sessions','POST',null,JSON.stringify({readerToken:reader,writerToken:writer,expiresAt}));
 const bytes=new Uint8Array([0,0,0,16,102,116,121,112,77,52,65,32,0,0,0,0]);
 const upload=(clip=id,token=writer,data=bytes)=>call('/v1/audio/'+clip,'PUT',token,data,{'Content-Type':'audio/mp4','X-Clip-Duration-Ms':'1000','X-Clip-Created-At':now.toString()});
 return {env,reader,writer,id,now,expiresAt,objects,call,create,upload,bytes};
}
test('authenticated audio upload is idempotent, readable by guardian and available after safe',async()=>{const f=fixture();await f.create();assert.equal((await f.upload()).status,200);assert.equal((await f.upload()).status,200);assert.equal(f.objects.size,1);assert.equal((await f.upload(f.id,f.reader)).status,401);assert.equal((await f.call('/v1/audio/'+f.id,'GET',f.writer)).status,401);assert.deepEqual(new Uint8Array(await(await f.call('/v1/audio/'+f.id)).arrayBuffer()),f.bytes);await f.call('/v1/session','PUT',f.writer,JSON.stringify({state:'safe'}));assert.equal((await f.call('/v1/audio/'+f.id)).status,200);assert.equal((await(await f.call('/v1/recordings')).json()).clips.length,1);});
test('deletion removes the object and prevents retry resurrection, including delete before upload',async()=>{const f=fixture();await f.create();await f.upload();assert.equal((await f.call('/v1/audio/'+f.id,'DELETE',f.reader)).status,401);await f.call('/v1/audio/'+f.id,'DELETE',f.writer);assert.equal(f.objects.size,0);assert.equal((await f.upload()).status,409);assert.equal((await f.call('/v1/audio/'+f.id)).status,404);const other=randomUUID();await f.call('/v1/audio/'+other,'DELETE',f.writer);assert.equal((await f.upload(other)).status,409);});
test('expiration denies audio and cleanup deletes objects, metadata and blocks expired link reuse',async()=>{const f=fixture();await f.create();await f.upload();assert.equal((await f.call('/v1/audio/'+f.id,'GET',f.reader,null,{},f.expiresAt)).status,410);await cleanupSessions(f.env,f.expiresAt);assert.equal(f.objects.size,0);assert.equal(f.env.DB.raw.prepare('SELECT COUNT(*) AS n FROM recordings').get().n,0);assert.equal((await f.call('/v1/sessions','POST',null,JSON.stringify({readerToken:f.reader,writerToken:token(),expiresAt:f.expiresAt+7200000}),{},f.expiresAt)).status,410);});
test('body bounds, type and per-session quota are enforced',async()=>{const f=fixture();await f.create();assert.equal((await f.upload(f.id,f.writer,new Uint8Array(1048577))).status,413);assert.equal((await f.upload(f.id,f.writer,new Uint8Array(16))).status,422);assert.equal((await f.call('/v1/audio/'+f.id,'PUT',f.writer,f.bytes,{'Content-Type':'text/plain'})).status,415);for(let i=0;i<30;i++)assert.equal((await f.upload(randomUUID())).status,200);assert.equal((await f.upload()).status,409);});
test('a delete racing an in-flight upload leaves no readable object',async()=>{const f=fixture();await f.create();const original=f.env.AUDIO.put;f.env.AUDIO.put=async(k,b)=>{await f.call('/v1/audio/'+f.id,'DELETE',f.writer);await original(k,b);};assert.equal((await f.upload()).status,409);assert.equal(f.objects.size,0);assert.equal((await f.call('/v1/audio/'+f.id)).status,404);});
