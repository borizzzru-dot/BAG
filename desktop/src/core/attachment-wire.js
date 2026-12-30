// Wire-compatible Android ChunkedAttachment.kt; encrypted chunks are independently authenticated.
import * as C from './crypto.js';
export const CHUNK=256*1024, DEFERRED=512*1024, LEGACY=5*1024*1024, MAX_FILE=100*1024*1024;
export const FILE_KINDS=new Set(['photo','file','music','voice','vnote']);
export const validId=x=>typeof x==='string'&&/^[A-Za-z0-9_-]{1,128}$/.test(x);
export const validAccount=x=>typeof x==='string'&&/^[a-z0-9_]{4,20}$/.test(x);
export const shaValid=x=>typeof x==='string'&&/^[a-f0-9]{64}$/.test(x);
export const cleanName=x=>String(x||'file').replace(/[^\p{L}\p{N} ._-]/gu,'_').trim().slice(0,60)||'file';
export const cleanMime=x=>String(x||'application/octet-stream').slice(0,128);
export const sha256=async bytes=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),b=>b.toString(16).padStart(2,'0')).join('');
export function partCount(size){if(!Number.isSafeInteger(size)||size<1||size>MAX_FILE)throw Error('bad-file');return Math.ceil(size/CHUNK);}
export function partLength(size,index){if(!Number.isSafeInteger(index)||index<0||index>=partCount(size))throw Error('bad-file');return Math.min(CHUNK,size-index*CHUNK);}
export const wireAAD=(from,to,id,size,index)=>`bag-file-chunk-v1|${from}|${to}|${id}|${size}|${index}`;
export async function sealPart(key,from,to,id,size,index,bytes){if(bytes.length!==partLength(size,index))throw Error('bad-file');return C.seal(key,wireAAD(from,to,id,size,index),bytes);}
export async function openPart(key,from,to,id,size,index,enc){const n=partLength(size,index);if(typeof enc!=='string'||enc.length!==4*Math.ceil((n+28)/3))return null;const b=await C.open(key,wireAAD(from,to,id,size,index),enc);return b?.length===n?b:null;}
export const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms));
export function manifestAtt(a){if(!a||!FILE_KINDS.has(a.kind)||!shaValid(a.sha256||a.remoteSha256)||!Number.isSafeInteger(a.size)||a.size<=DEFERRED||a.size>MAX_FILE||(a.size>LEGACY&&a.kind==='photo'))return null;return {kind:a.kind,name:cleanName(a.name),mime:cleanMime(a.mime),size:a.size,rh:a.sha256||a.remoteSha256};}
export function parseRemoteAtt(a){if(!a||Object.hasOwn(a,'data'))return null;const m=manifestAtt({...a,sha256:a.rh});if(!m)return null;return {kind:m.kind,name:m.name,mime:m.mime,size:m.size,remoteSha256:m.rh,has:false};}
export function sameFile(a,b){return !!a&&!!b&&a.kind===b.kind&&cleanName(a.name)===cleanName(b.name)&&cleanMime(a.mime)===cleanMime(b.mime);}
export const retryableReason=r=>['network','busy','storage','queue-full','file-storage-full','offline','push-failed','expired-or-unavailable'].includes(r);
