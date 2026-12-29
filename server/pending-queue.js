'use strict';
// SQLite durable queue. Modern message payloads are already end-to-end
// encrypted; wrap the complete existing wire envelope at rest as well (old
// Windows/plaintext-compatible relay frames must not be written in clear).
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const DAY = 24*3600*1000;
const TTL = 14*DAY;
const CALL_TTL = 45000;
const MAX_ACK_BATCH = 4096;
const MAX_ROWS = 50000;
const TYPES = new Set(['msg','ack','vote','sync','call-offer']);
const RECEIPT_TYPES = new Set(['msg','ack','vote','sync']);
const DEST_RE = /^[a-z0-9_]{4,20}#[a-f0-9]{64}$/;
const ID_RE = /^[A-Za-z0-9_-]{1,128}$/;
const DEFAULT_GLOBAL = 128*1024*1024;
const DISK_FLOOR = 256*1024*1024;
function sqliteApi() {
  const [major,minor]=process.versions.node.split('.').map(Number);
  if(major<22||(major===22&&minor<13))return null;
  try { return require('node:sqlite').DatabaseSync; } catch (e) {
    if (e.code === 'ERR_UNKNOWN_BUILTIN_MODULE' || e.code === 'MODULE_NOT_FOUND') return null;
    throw e;
  }
}
function fileNames(file) { return { db:file+'.sqlite3', key:file+'.sqlite.key' }; }
function regularFile(file) {
  try { const st=fs.lstatSync(file); if(!st.isFile()) throw Error('invalid queue storage file'); return st; }
  catch(e){if(e.code==='ENOENT')return null;throw e;}
}
function syncDir(file) {
  const fd=fs.openSync(path.dirname(file),'r');
  try{fs.fsyncSync(fd);}finally{fs.closeSync(fd);}
}
function secureCreate(file, bytes) {
  const fd=fs.openSync(file,'wx',0o600);
  try{fs.writeFileSync(fd,bytes);fs.fsyncSync(fd);}finally{fs.closeSync(fd);}
  syncDir(file);
}
function loadSecret(file, dbExists) {
  let st=regularFile(file);
  if(!st){
    if(dbExists)throw Error('SQLite queue key missing; restore matching private key');
    secureCreate(file,crypto.randomBytes(32));st=regularFile(file);
  }
  if(st.size!==32)throw Error('invalid queue key');
  fs.chmodSync(file,0o600);
  return fs.readFileSync(file);
}
function safeGlobal(value) {
  const n=Number(value);
  return Number.isSafeInteger(n)&&n>=1024 ? Math.min(n,DEFAULT_GLOBAL) : DEFAULT_GLOBAL;
}
function validDest(key) { return typeof key==='string'&&DEST_RE.test(key); }
function validId(id) { return typeof id==='string'&&ID_RE.test(id); }
const keyOf=(dest,id)=>dest+'\x00'+id;
function aad(r) { return Buffer.from(JSON.stringify([r.dest,r.delivery_id,r.type,r.ts,r.expires,r.bytes])); }
function rowMeta(r) {
  return {deliveryId:r.delivery_id,type:r.type,ts:r.ts,bytes:r.bytes,expires:r.expires};
}
function decodeEnvelope(secret,r) {
  if(!r)return null;
  const c=crypto.createDecipheriv('aes-256-gcm',secret,r.nonce);
  c.setAAD(aad(r));c.setAuthTag(r.tag);
  const body=Buffer.concat([c.update(r.payload),c.final()]);
  if(body.length!==r.bytes)throw Error('pending envelope size mismatch');
  const out=JSON.parse(body.toString('utf8'));
  if(!out||typeof out!=='object'||Array.isArray(out)||out.type!==r.type)throw Error('pending envelope invalid');
  return {...rowMeta(r),out};
}
// Read the historical object-of-device-arrays incrementally. At most one
// bounded envelope and one 64 KiB chunk are in memory even on a full 1GB VPS.
// This is a strict JSON structure scanner; JSON.parse validates each captured
// key/envelope, and a fatal UTF-8 decoder rejects damaged source bytes.
function streamLegacy(file,st,onRow,maxItems) {
  if(!st)return crypto.createHash('sha256').update('{}').digest('hex');
  const fd=fs.openSync(file,fs.constants.O_RDONLY|(fs.constants.O_NOFOLLOW||0));
  const buf=Buffer.alloc(64*1024), decoder=new TextDecoder('utf-8',{fatal:true}), hash=crypto.createHash('sha256');
  let chunk='',pos=0,eof=false,bytesRead=0;
  function fill(){
    while(pos>=chunk.length){
      if(eof)return false;
      const n=fs.readSync(fd,buf,0,buf.length,null);
      if(n){bytesRead+=n;if(bytesRead>DEFAULT_GLOBAL+32*1024*1024)throw Error('legacy queue size limit');
        hash.update(buf.subarray(0,n));chunk=decoder.decode(buf.subarray(0,n),{stream:true});pos=0;}
      else {chunk=decoder.decode();pos=0;eof=true;}
    }
    return true;
  }
  const peek=()=>fill()?chunk[pos]:null;
  const take=()=>fill()?chunk[pos++]:null;
  function ws(){while(/[ \t\r\n]/.test(peek()||'')&&peek()!==null)take();}
  function expect(c){ws();if(take()!==c)throw Error('invalid legacy queue JSON');}
  function capture(quoted,max){
    ws();if(peek()!==(quoted?'"':'{'))throw Error('invalid legacy queue item');
    const parts=[];let len=0,depth=0,inString=false,escape=false,started=false;
    while(fill()){
      const start=pos;
      while(pos<chunk.length){
        const c=chunk[pos++];
        if(inString){
          if(escape)escape=false;
          else if(c==='\\')escape=true;
          else if(c==='"'){inString=false;if(quoted){parts.push(chunk.slice(start,pos));len+=pos-start;if(len>max)throw Error('legacy key too long');return parts.join('');}}
        }else if(c==='"'){inString=true;started=true;}
        else if(c==='{'||c==='['){depth++;started=true;}
        else if(c==='}'||c===']'){
          depth--;if(depth<0)throw Error('invalid legacy queue item');
          if(started&&depth===0){parts.push(chunk.slice(start,pos));len+=pos-start;if(len>max)throw Error('legacy envelope too long');return parts.join('');}
        }
        if(len+pos-start>max)throw Error('legacy envelope too long');
      }
      parts.push(chunk.slice(start,pos));len+=pos-start;
    }
    throw Error('truncated legacy queue');
  }
  try{
    expect('{');ws();
    const destinations=new Set();
    if(peek()!=='}')for(;;){
      const dest=JSON.parse(capture(true,200));
      if(!validDest(dest)||destinations.has(dest)||destinations.size>=MAX_ROWS)throw Error('invalid legacy destination');
      destinations.add(dest);
      expect(':');expect('[');ws();let count=0;
      if(peek()!==']')for(;;){
        if(count++>=maxItems)throw Error('legacy destination exceeds queue cap');
        const it=JSON.parse(capture(false,10*1024*1024+128*1024));
        onRow(dest,it);
        ws();if(peek()!==',')break;
        take();ws();
      }
      expect(']');ws();if(peek()!==',')break;
      take();ws();
    }
    expect('}');ws();if(peek()!==null)throw Error('trailing legacy queue data');
    const after=fs.fstatSync(fd), current=regularFile(file);
    if(!current||bytesRead!==st.size||after.size!==st.size||after.mtimeMs!==st.mtimeMs||
       current.ino!==st.ino||current.size!==st.size||current.mtimeMs!==st.mtimeMs)throw Error('legacy queue changed during migration');
    return hash.digest('hex');
  }finally{fs.closeSync(fd);}
}
class PendingSQLite {
  constructor(file,{globalMax=DEFAULT_GLOBAL,deviceMax=22*1024*1024,maxItems=300,now=Date.now,checkSpace=true}={}) {
    const DatabaseSync=sqliteApi(); if(!DatabaseSync)throw Error('SQLite queue requires Node 22.13+ with node:sqlite');
    this.file=file;this.paths=fileNames(file);this.now=now;this.globalMax=safeGlobal(globalMax);
    this.deviceMax=deviceMax;this.maxItems=maxItems;this.checkSpace=checkSpace;this.acked=new Map();
    this.secret=loadSecret(this.paths.key,!!regularFile(this.paths.db));
    if(!regularFile(this.paths.db))secureCreate(this.paths.db,Buffer.alloc(0));
    fs.chmodSync(this.paths.db,0o600);
    this.db=new DatabaseSync(this.paths.db);
    try {
      this.db.exec('PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=2000; PRAGMA cache_size=-8192; PRAGMA temp_store=FILE; PRAGMA wal_autocheckpoint=500; PRAGMA journal_size_limit=16777216; PRAGMA secure_delete=ON;');
      this.db.exec(`
        CREATE TABLE IF NOT EXISTS queue_info (name TEXT PRIMARY KEY, value TEXT NOT NULL);
        CREATE TABLE IF NOT EXISTS pending (
          seq INTEGER PRIMARY KEY,
          dest TEXT NOT NULL, delivery_id TEXT NOT NULL,
          type TEXT NOT NULL CHECK(type IN ('msg','ack','vote','sync','call-offer')),
          ts INTEGER NOT NULL, expires INTEGER NOT NULL,
          bytes INTEGER NOT NULL CHECK(bytes>0),
          nonce BLOB NOT NULL CHECK(length(nonce)=12), tag BLOB NOT NULL CHECK(length(tag)=16),
          payload BLOB NOT NULL CHECK(length(payload)=bytes),
          UNIQUE(dest, delivery_id)
        );
        CREATE INDEX IF NOT EXISTS pending_dest_seq ON pending(dest,seq);
        CREATE INDEX IF NOT EXISTS pending_expiry ON pending(expires,bytes);
        CREATE INDEX IF NOT EXISTS pending_dest_usage ON pending(dest,expires,bytes);
        CREATE INDEX IF NOT EXISTS pending_type_dest_seq ON pending(type,dest,seq);
      `);
      this.getInfo=this.db.prepare('SELECT value FROM queue_info WHERE name=?');
      this.setInfo=this.db.prepare('INSERT INTO queue_info(name,value) VALUES(?,?)');
      this.insert=this.db.prepare('INSERT INTO pending(dest,delivery_id,type,ts,expires,bytes,nonce,tag,payload) VALUES(?,?,?,?,?,?,?,?,?)');
      this.lookup=this.db.prepare('SELECT type,expires FROM pending WHERE dest=? AND delivery_id=?');
      this.read=this.db.prepare('SELECT dest,delivery_id,type,ts,expires,bytes,nonce,tag,payload FROM pending WHERE dest=? AND delivery_id=?');
      this.list=this.db.prepare('SELECT delivery_id,type,ts,expires,bytes FROM pending WHERE dest=? AND expires>=? ORDER BY seq');
      this.listCalls=this.db.prepare("SELECT delivery_id FROM pending WHERE dest=? AND type='call-offer' AND expires>=? ORDER BY seq");
      this.msgList=this.db.prepare("SELECT delivery_id FROM pending WHERE dest=? AND type='msg' AND expires>=? ORDER BY seq DESC");
      this.destinations=this.db.prepare("SELECT DISTINCT dest FROM pending WHERE type='msg' AND expires>=? ORDER BY dest LIMIT 4096");
      this.remove=this.db.prepare('DELETE FROM pending WHERE dest=? AND delivery_id=?');
      this.removeDevice=this.db.prepare('DELETE FROM pending WHERE dest=?');
      this.pruneBatch=this.db.prepare('DELETE FROM pending WHERE seq IN (SELECT seq FROM pending WHERE expires<? ORDER BY expires LIMIT 1000)');
      this.deviceUsage=this.db.prepare('SELECT count(*) AS n,coalesce(sum(bytes),0) AS b FROM pending WHERE dest=? AND expires>=?');
      this.totalUsage=this.db.prepare('SELECT count(*) AS n,coalesce(sum(bytes),0) AS b FROM pending WHERE expires>=?');
      this.migrate();
      // Refuse silent operation against corrupted pages, while leaving originals
      // untouched. quick_check reads pages but does not deserialize payloads.
      if(this.db.prepare('PRAGMA quick_check(1)').get()?.quick_check!=='ok')throw Error('SQLite queue integrity check failed');
      for(const suffix of ['-wal','-shm']) if(regularFile(this.paths.db+suffix))fs.chmodSync(this.paths.db+suffix,0o600);
      syncDir(this.paths.db);
    }catch(e){this.db.close();this.secret.fill(0);throw e;}
  }
  tx(fn) {
    this.db.exec('BEGIN IMMEDIATE');
    try { const result=fn();this.db.exec('COMMIT');return result; }
    catch(e){try{this.db.exec('ROLLBACK');}catch(_){}throw e;}
  }
  ensureSpace(extra=0) {
    if(!this.checkSpace)return;
    const st=fs.statfsSync(path.dirname(this.paths.db));
    if(Number(st.bavail)*Number(st.bsize)<DISK_FLOOR+extra)throw Error('queue disk floor');
  }
  seal(dest,delivery_id,ts,out,body=JSON.stringify(out)) {
    const type=out?.type;
    if(!validDest(dest)||!validId(delivery_id)||!TYPES.has(type)||!Number.isSafeInteger(ts)||ts<0||
        typeof body!=='string')throw Error('invalid pending envelope');
    const bytes=Buffer.byteLength(body),expires=ts+(type==='call-offer'?CALL_TTL:TTL);
    if(bytes<1||bytes>10*1024*1024+64*1024||!Number.isSafeInteger(expires))throw Error('invalid pending size or time');
    const r={dest,delivery_id,type,ts,expires,bytes};
    const nonce=crypto.randomBytes(12), c=crypto.createCipheriv('aes-256-gcm',this.secret,nonce);
    c.setAAD(aad(r));const payload=Buffer.concat([c.update(body,'utf8'),c.final()]);
    this.insert.run(dest,delivery_id,type,ts,expires,bytes,nonce,c.getAuthTag(),payload);
    return bytes;
  }
  open(r) { return decodeEnvelope(this.secret,r); }
  migrate() {
    const marker=this.getInfo.get('migration');
    if(marker){
      // A different secret must never start successfully even if queue is empty.
      this.verifyKey();
      return;
    }
    const existing=this.db.prepare('SELECT count(*) AS n FROM pending').get().n;
    if(existing)throw Error('SQLite queue migration marker missing');
    const st=regularFile(this.file);
    if(st)fs.chmodSync(this.file,0o600);
    // Preserve untouched original JSON; one transaction imports every record.
    // Reject oversized/corrupt input rather than silently discard accepted data.
    if(st&&st.size>DEFAULT_GLOBAL+32*1024*1024)throw Error('legacy queue too large for safe online migration');
    this.ensureSpace(st?.size||0);
    this.tx(()=>{
      let count=0,bytes=0;
      const digest=streamLegacy(this.file,st,(dest,it)=>{
        if(!it||typeof it!=='object'||!it.out||typeof it.out!=='object'||Array.isArray(it.out))throw Error('invalid legacy envelope');
        if(count>=MAX_ROWS)throw Error('legacy queue row limit');
        const id=validId(it.deliveryId)?it.deliveryId:crypto.randomUUID();
        bytes+=this.seal(dest,id,it.ts,it.out); count++;
      },this.maxItems);
      const actual=this.db.prepare('SELECT count(*) AS n,coalesce(sum(bytes),0) AS b FROM pending').get();
      if(actual.n!==count||actual.b!==bytes)throw Error('legacy migration verification failed');
      this.setInfo.run('migration',JSON.stringify({schema:1,sha256:digest,count,bytes}));
      this.setInfo.run('key-check',crypto.createHmac('sha256',this.secret).update('BAG SQLite queue key v1').digest('hex'));
    });
    this.db.exec('PRAGMA wal_checkpoint(TRUNCATE)');
  }
  verifyKey() {
    const expected=this.getInfo.get('key-check')?.value;
    const actual=crypto.createHmac('sha256',this.secret).update('BAG SQLite queue key v1').digest('hex');
    if(typeof expected!=='string'||expected.length!==64||
      !crypto.timingSafeEqual(Buffer.from(expected,'hex'),Buffer.from(actual,'hex')))throw Error('SQLite queue key mismatch');
  }
  flushAck() {
    if(!this.acked.size)return;
    this.tx(()=>this.deleteAcked());
    this.acked.clear();
  }
  deleteAcked() {for(const {dest,id} of this.acked.values())this.remove.run(dest,id);}
  ack(dest,id) {
    if(!validDest(dest)||!validId(id))return;
    const r=this.lookup.get(dest,id);
    if(!r||!RECEIPT_TYPES.has(r.type))return;
    // Never grow memory without bound during storage failure. A discarded
    // cleanup hint may replay an already committed/ACKed idempotent envelope.
    if(this.acked.size>=MAX_ACK_BATCH){try{this.flushAck();}catch(_){return;}}
    this.acked.set(keyOf(dest,id),{dest,id});
  }
  enqueueMany(keys,out,senderDevice) {
    const body=JSON.stringify(out),bytes=Buffer.byteLength(body),now=this.now();
    const stable=out.opId||(['msg','sync','ack'].includes(out.type)?out.id:null);
    const accepted=[],rejected=[];
    this.ensureSpace(Math.min(keys.length,5)*(bytes+4096));
    this.tx(()=>{
      this.deleteAcked();
      // Bounded expired-row cleanup; expired rows never count or deliver.
      this.pruneBatch.run(now);
      let total=this.totalUsage.get(now);
      for(const dest of keys){
        if(!validDest(dest))throw Error('invalid queue destination');
        const id=stable?crypto.createHash('sha256').update(JSON.stringify([dest,out.from,senderDevice,out.type,stable])).digest('hex'):crypto.randomUUID();
        const prior=this.lookup.get(dest,id);
        if(prior&&prior.expires>=now){accepted.push(dest);continue;}
        if(prior)this.remove.run(dest,id);
        const usage=this.deviceUsage.get(dest,now);
        if(usage.n>=this.maxItems||usage.b+bytes>this.deviceMax||total.n>=MAX_ROWS||total.b+bytes>this.globalMax){rejected.push(dest);continue;}
        this.seal(dest,id,now,out,body); accepted.push(dest);total.n++;total.b+=bytes;
      }
    });
    this.acked.clear();return {accepted,rejected};
  }
  meta(dest,now=this.now()) {
    return this.list.all(dest,now).filter(r=>!this.acked.has(keyOf(dest,r.delivery_id))).map(rowMeta);
  }
  get(dest,id) {
    if(this.acked.has(keyOf(dest,id)))return null;
    const r=this.read.get(dest,id);
    return r&&r.expires>=this.now()?this.open(r):null;
  }
  latestMessage(dest,now=this.now()) {
    return this.msgList.all(dest,now).find(r=>!this.acked.has(keyOf(dest,r.delivery_id)))?.delivery_id;
  }
  keysWithMessages(now=this.now()) {return this.destinations.all(now).map(r=>r.dest);}
  removeId(dest,id){this.remove.run(dest,id);this.acked.delete(keyOf(dest,id));}
  removeAll(dest){
    this.removeDevice.run(dest);
    for(const [key,row] of this.acked)if(row.dest===dest)this.acked.delete(key);
  }
  removeCallOffers(dest,predicate){
    const ids=this.listCalls.all(dest,this.now()).map(r=>r.delivery_id);
    this.tx(()=>{for(const id of ids){const it=this.get(dest,id);if(it&&predicate(it))this.remove.run(dest,id);}});
  }
  prune(){
    this.flushAck();this.pruneBatch.run(this.now());
    // No long-lived query transaction in the server, WAL stays bounded.
    this.db.exec('PRAGMA wal_checkpoint(PASSIVE)');
  }
  close(){try{this.flushAck();this.db.exec('PRAGMA wal_checkpoint(TRUNCATE)');}finally{this.db.close();this.secret.fill(0);}}
  // For disposable tests and offline rollback only. Never called by relay.
  snapshot(){
    const out=Object.create(null);
    for(const r of this.db.prepare('SELECT dest,delivery_id,type,ts,expires,bytes,nonce,tag,payload FROM pending WHERE expires>=? ORDER BY dest,seq').iterate(this.now())){
      if(this.acked.has(keyOf(r.dest,r.delivery_id)))continue;
      const v=this.open(r);(out[r.dest]||=[]).push({ts:v.ts,bytes:v.bytes,out:v.out,deliveryId:v.deliveryId});
    }
    return out;
  }
}
function wantedBackend(file, mode='auto') {
  if(!['auto','json','sqlite'].includes(mode))throw Error('invalid BAG_QUEUE_BACKEND');
  const migrated=!!regularFile(fileNames(file).db);
  if(mode==='json'&&migrated)throw Error('SQLite queue exists; offline export/archive required before JSON rollback');
  if(mode==='json')return 'json';
  if(sqliteApi())return 'sqlite';
  throw Error('SQLite queue requires compatible Node runtime; no automatic JSON downgrade');
}
/** Offline export/test read-only snapshot; never exposed over WebSocket or HTTP. */
function readQueueSnapshot(file, now=Date.now()) {
  const DatabaseSync=sqliteApi();
  if(!DatabaseSync)throw Error('SQLite queue requires Node 22.13+');
  const paths=fileNames(file), secret=loadSecret(paths.key,true);
  if(!regularFile(paths.db)){secret.fill(0);throw Error('missing SQLite queue');}
  const db=new DatabaseSync(paths.db,{readOnly:true});
  try{
    const expected=db.prepare("SELECT value FROM queue_info WHERE name='key-check'").get()?.value;
    if(expected!==crypto.createHmac('sha256',secret).update('BAG SQLite queue key v1').digest('hex'))throw Error('SQLite queue key mismatch');
    const out=Object.create(null);
    for(const r of db.prepare('SELECT dest,delivery_id,type,ts,expires,bytes,nonce,tag,payload FROM pending WHERE expires>=? ORDER BY dest,seq').iterate(now)){
      const v=decodeEnvelope(secret,r);
      (out[r.dest]||=[]).push({ts:v.ts,bytes:v.bytes,out:v.out,deliveryId:v.deliveryId});
    }
    return out;
  }finally{db.close();secret.fill(0);}
}
module.exports={PendingSQLite,wantedBackend,fileNames,TTL,CALL_TTL,MAX_ROWS,readQueueSnapshot};
