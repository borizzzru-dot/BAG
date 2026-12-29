'use strict';
// On-disk, opaque encrypted attachment chunks. The server has no content key.
// One bounded ciphertext buffer per operation; neither files nor base64 arrays
// are loaded whole. Metadata stores only routing, byte count, timestamps and
// the encrypted message manifest. Durable chunk offset follows fsync(data).
const fs = require('fs');
const path = require('path');
const ID = /^[a-z0-9_]{4,20}$/;
const MID = /^[A-Za-z0-9_-]{1,128}$/;
const NAME = /^([a-z0-9_]{4,20})!([a-z0-9_]{4,20})!([A-Za-z0-9_-]{1,128})\.json$/;
const B64 = /^[A-Za-z0-9+/]+={0,2}$/;
const CHUNK = 256 * 1024;
const OVERHEAD = 28; // random 96-bit nonce and 128-bit AES-GCM tag
const MIN = 5 * 1024 * 1024 + 1;
const MAX = 100 * 1024 * 1024;
const TTL = 14 * 24 * 3600 * 1000;
const PARTIAL_TTL = 2 * 3600 * 1000;
const GLOBAL = 1024 * 1024 * 1024;
const PARTY = 256 * 1024 * 1024;
const COUNT = 128;
const ACTIVE = 8;
const FREE = 512 * 1024 * 1024;
const chunks = size => Math.ceil(size / CHUNK);
const validSize = size => Number.isSafeInteger(size) && size >= MIN && size <= MAX;
const plainBytes = (size, index) => Math.min(CHUNK, size - index * CHUNK);
const offset = n => n * (CHUNK + OVERHEAD);
const encryptedBytes = size => size + chunks(size) * OVERHEAD;
const committedOffset = (size, n) => n === chunks(size) ? encryptedBytes(size) : offset(n);
const validManifest = s => typeof s === 'string' && s.length >= 36 && s.length <= 32768 && s.length % 4 === 0 && B64.test(s);
const nowDefault = () => Date.now();
function syncDir(dir) {
  const fd = fs.openSync(dir, 'r');
  try { fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
}
function atomicMetadata(dir, meta, value) {
  const tmp = meta + '.tmp';
  let fd;
  try {
    fd = fs.openSync(tmp, 'w', 0o600);
    fs.writeFileSync(fd, JSON.stringify(value), 'utf8');
    fs.fsyncSync(fd); fs.closeSync(fd); fd = undefined;
    fs.renameSync(tmp, meta); syncDir(dir);
  } finally {
    if (fd !== undefined) try { fs.closeSync(fd); } catch (_) {}
    try { fs.unlinkSync(tmp); } catch (_) {}
  }
}
class LargeFiles {
  constructor(dir, opts = {}) {
    this.dir = dir;
    this.now = opts.now || nowDefault;
    this.global = opts.global || GLOBAL;
    this.party = opts.party || PARTY;
    this.free = opts.free ?? FREE;
    fs.mkdirSync(dir, { recursive: true, mode: 0o700 });
    if (!fs.lstatSync(dir).isDirectory()) throw Error('invalid large attachment store');
    fs.chmodSync(dir, 0o700);
    this.prune();
  }
  key(from, to, id) {
    if (typeof from !== 'string' || !ID.test(from) || typeof to !== 'string' || !ID.test(to) ||
        typeof id !== 'string' || !MID.test(id)) throw Error('invalid large attachment route');
    return from + '!' + to + '!' + id;
  }
  paths(key) { return { meta: path.join(this.dir,key+'.json'), data: path.join(this.dir,key+'.bin') }; }
  read(key) {
    const { meta, data } = this.paths(key);
    try {
      const stat = fs.lstatSync(meta);
      if (!stat.isFile() || stat.size > 35000) throw Error('invalid metadata');
      const m = JSON.parse(fs.readFileSync(meta,'utf8'));
      if (!validSize(m.size) || !Number.isSafeInteger(m.next) || m.next < 0 || m.next > chunks(m.size) ||
          !validManifest(m.manifest) || typeof m.done !== 'boolean' ||
          !Number.isSafeInteger(m.updated) || m.updated < 0 ||
          (m.done && m.next !== chunks(m.size))) throw Error('invalid metadata');
      const ds = fs.lstatSync(data);
      if (!ds.isFile() || ds.size < committedOffset(m.size,m.next) ||
          ds.size > encryptedBytes(m.size)) throw Error('invalid data');
      return m;
    } catch (e) { if (e.code === 'ENOENT') return null; throw e; }
  }
  remove(key) {
    const { meta,data } = this.paths(key);
    // First remove discoverability, then bytes; prune later handles orphan.
    for (const p of [meta,data]) { try { fs.unlinkSync(p); } catch (e) { if(e.code!=='ENOENT') throw e; } }
    syncDir(this.dir);
  }
  prune() {
    const found = [];
    for (const name of fs.readdirSync(this.dir)) {
      const match = NAME.exec(name);
      if (!match) continue;
      const key = this.key(match[1],match[2],match[3]);
      const m = this.read(key);
      if (!m || this.now() - m.updated > (m.done ? TTL : PARTIAL_TTL)) { this.remove(key); continue; }
      found.push({key,from:match[1],to:match[2],bytes:encryptedBytes(m.size),written:committedOffset(m.size,m.next),done:m.done});
    }
    // Leftovers from interrupted metadata creation can never become readable.
    for (const name of fs.readdirSync(this.dir)) {
      if (name.endsWith('.json.tmp') && NAME.test(name.slice(0,-4))) {
        fs.unlinkSync(path.join(this.dir,name)); continue;
      }
      if (name.endsWith('.bin') && NAME.test(name.slice(0,-4)+'.json') &&
          !fs.existsSync(path.join(this.dir,name.slice(0,-4)+'.json'))) fs.unlinkSync(path.join(this.dir,name));
    }
    return found;
  }
  begin(from,to,id,size,manifest) {
    if(!validSize(size)||!validManifest(manifest)) return {error:'bad-file'};
    const key=this.key(from,to,id), {meta,data}=this.paths(key);
    const files=this.prune(), prior=this.read(key);
    if(prior) return prior.size===size ? {next:prior.next,done:prior.done} : {error:'file-conflict'};
    const reserved=encryptedBytes(size);
    const total=files.reduce((n,f)=>n+f.bytes,0);
    const fromTotal=files.filter(f=>f.from===from||f.to===from).reduce((n,f)=>n+f.bytes,0);
    const toTotal=files.filter(f=>f.from===to||f.to===to).reduce((n,f)=>n+f.bytes,0);
    if(files.length>=COUNT || files.filter(f=>!f.done).length>=ACTIVE ||
       files.filter(f=>!f.done&&f.from===from).length>=2 ||
       total+reserved>this.global || fromTotal+reserved>this.party || toTotal+reserved>this.party) return {error:'file-storage-full'};
    if (typeof fs.statfsSync==='function') {
      const s=fs.statfsSync(this.dir);
      if (Number(s.bavail)*Number(s.bsize)<reserved+files.reduce((n,f)=>n+f.bytes-f.written,0)+this.free) return {error:'file-storage-full'};
    }
    const fd=fs.openSync(data,'wx',0o600);
    try { fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
    try { atomicMetadata(this.dir,meta,{size,manifest,next:0,done:false,updated:this.now()}); }
    catch(e) { this.remove(key); throw e; }
    return {next:0,done:false};
  }
  put(from,to,id,index,enc) {
    const key=this.key(from,to,id), m=this.read(key), {meta,data}=this.paths(key);
    if(!m || this.now()-m.updated>(m.done?TTL:PARTIAL_TTL)) return {error:'expired-or-unavailable'};
    if(!Number.isSafeInteger(index)||index<0||index>=chunks(m.size)) return {error:'bad-file'};
    if(index<m.next) return {next:m.next,done:m.done}; // retry after lost ACK
    if(index!==m.next||m.done) return {error:'file-order'};
    const length=plainBytes(m.size,index)+OVERHEAD;
    if(typeof enc!=='string'||enc.length!==4*Math.ceil(length/3)||!B64.test(enc)) return {error:'bad-file'};
    const bytes=Buffer.from(enc,'base64');
    if(bytes.length!==length||bytes.toString('base64')!==enc) return {error:'bad-file'};
    if (typeof fs.statfsSync==='function') {
      const s=fs.statfsSync(this.dir);
      if (Number(s.bavail)*Number(s.bsize)<bytes.length+this.free) return {error:'file-storage-full'};
    }
    const fd=fs.openSync(data,'r+');
    try {
      // Remove stale uncommitted tail caused by an interrupted prior write.
      fs.ftruncateSync(fd,offset(index));
      let n=0;
      while(n<bytes.length) {
        const k=fs.writeSync(fd,bytes,n,bytes.length-n,offset(index)+n);
        if(k<=0) throw Error('short write');
        n+=k;
      }
      fs.fsyncSync(fd);
    } finally { fs.closeSync(fd); }
    atomicMetadata(this.dir,meta,{...m,next:index+1,updated:this.now()});
    return {next:index+1,done:false};
  }
  finish(from,to,id) {
    const key=this.key(from,to,id),m=this.read(key),{meta}=this.paths(key);
    if(!m||this.now()-m.updated>(m.done?TTL:PARTIAL_TTL))return {error:'expired-or-unavailable'};
    if(m.next!==chunks(m.size))return {error:'file-incomplete'};
    if(!m.done)atomicMetadata(this.dir,meta,{...m,done:true,updated:this.now()});
    return {next:m.next,done:true};
  }
  manifest(from,to,id) {
    const m=this.read(this.key(from,to,id));
    return m?.done&&this.now()-m.updated<=TTL?m.manifest:null;
  }
  /** Bind a completed immutable transfer to a fresh queue lease. No new
   * content or recipient permission is granted by the renewal. */
  retainManifest(from,to,id) {
    const key=this.key(from,to,id), m=this.read(key), {meta}=this.paths(key);
    if(!m?.done||this.now()-m.updated>TTL)return null;
    atomicMetadata(this.dir,meta,{...m,updated:this.now()});
    return m.manifest;
  }
  get(from,to,id,index) {
    const key=this.key(from,to,id),m=this.read(key),{data}=this.paths(key);
    if(!m?.done||this.now()-m.updated>TTL)return {error:'expired-or-unavailable'};
    if(!Number.isSafeInteger(index)||index<0||index>=chunks(m.size))return {error:'bad-file'};
    const length=plainBytes(m.size,index)+OVERHEAD;
    const bytes=Buffer.alloc(length);
    const fd=fs.openSync(data,'r');
    try {
      let n=0;while(n<length) {
        const k=fs.readSync(fd,bytes,n,length-n,offset(index)+n);
        if(k<=0)throw Error('short read');
        n+=k;
      }
    } finally {fs.closeSync(fd);}
    return {enc:bytes.toString('base64'),index, total:chunks(m.size)};
  }
}
module.exports={LargeFiles,CHUNK,MIN,MAX,TTL,PARTIAL_TTL,OVERHEAD,chunks,encryptedBytes};
