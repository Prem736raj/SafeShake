import { mkdir,writeFile,readFile,unlink,access } from 'node:fs/promises';
import path from 'node:path';
export function audioBucket(root){
 function target(key){if(!/^(?:photos\/)?[a-f0-9]{64}\/[a-f0-9-]{36}$/.test(key))throw Error('invalid_object');return path.join(root,key);}
 return {
  async put(key,bytes){const file=target(key);await mkdir(path.dirname(file),{recursive:true});await writeFile(file,bytes);},
  async get(key){try{return {body:new Uint8Array(await readFile(target(key)))}}catch(error){if(error.code==='ENOENT')return null;throw error;}},
  async list(){await mkdir(root,{recursive:true});await access(root);return {objects:[]};},
  async delete(keys){for(const key of Array.isArray(keys)?keys:[keys]){try{await unlink(target(key));}catch(error){if(error.code!=='ENOENT')throw error;}}}
 };
}
