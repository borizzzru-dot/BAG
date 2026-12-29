'use strict';
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),os=require('node:os'),crypto=require('node:crypto');
const {spawnSync}=require('node:child_process');
const {PendingSQLite,wantedBackend,fileNames,TTL,CALL_TTL,readQueueSnapshot}=require('./pending-queue');
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'bag-sqlite-'));
const file=path.join(dir,'pending.json'), p=fileNames(file);
const dest=(id)=>id+'#'+crypto.createHash('sha256').update('fixture-'+id).digest('hex');
const a=dest('queue_alice'),b=dest('queue_bob'),c=dest('queue_carol');
const DAY=24*3600*1000;
let now=Date.now();
const opts={globalMax:8192,deviceMax:4096,maxItems:300,now:()=>now,checkSpace:false};
const legacyText='synthetic legacy clear envelope must never appear in SQLite bytes';
const msg=(id,enc='fixture-opaque-client-envelope')=>({type:'msg',from:'queue_sender',to:'queue_alice',id,enc});
const raw=JSON.stringify({[a]:[
  {ts:now-13*DAY,out:msg('old_valid')},
  {ts:now-15*DAY,deliveryId:'expired_fixture',out:msg('old_expired')},
  {ts:now-1000,deliveryId:'old_call',out:{type:'call-offer',from:'queue_sender',to:'queue_alice',cid:'call1',enc:'opaque-call'}},
  {ts:now-46000,deliveryId:'expired_call',out:{type:'call-offer',from:'queue_sender',to:'queue_alice',cid:'call2',enc:'opaque-call'}},
  {ts:now-1000,deliveryId:'legacy_text',out:{type:'msg',from:'queue_sender',to:'queue_alice',id:'legacy_fixture',text:legacyText}}
]});
fs.writeFileSync(file,raw,{mode:0o600});
let q;
try{
  q=new PendingSQLite(file,opts);
  assert.equal(q.db.prepare('PRAGMA journal_mode').get().journal_mode,'wal');
  assert.equal(q.db.prepare('PRAGMA synchronous').get().synchronous,2);
  const marker=JSON.parse(q.getInfo.get('migration').value);
  assert.equal(marker.count,5);assert.equal(marker.sha256,crypto.createHash('sha256').update(raw).digest('hex'));
  assert.equal(fs.readFileSync(file,'utf8'),raw,'original legacy JSON must remain unchanged');
  assert.equal(q.meta(a).length,3,'14-day message TTL / 45-second call TTL');
  assert.equal(q.get(a,'expired_fixture'),null);assert.equal(q.get(a,'expired_call'),null);
  assert.equal(q.get(a,'legacy_text').out.text,legacyText);
  for(const f of [p.db,p.db+'-wal',p.db+'-shm',p.key])if(fs.existsSync(f)){
    if(process.platform!=='win32')assert.equal(fs.statSync(f).mode&0o777,0o600);
    assert(!fs.readFileSync(f).includes(Buffer.from(legacyText)),'clear legacy payload appeared in SQLite storage');
  }
  assert.throws(()=>wantedBackend(file,'json'),/offline export/,'no stale JSON fallback');
  const old=q.meta(a).find(it=>it.deliveryId!=='legacy_text'&&it.type==='msg').deliveryId;
  assert.equal(q.get(a,old).out.id,'old_valid');
  // Stable id, one immutable envelope per destination; simultaneous linked
  // devices share a single transaction and reject only on quota.
  assert.deepEqual(q.enqueueMany([a,b],msg('multi'),'sender-device'),{accepted:[a,b],rejected:[]});
  const stable=q.meta(a).find(it=>q.get(a,it.deliveryId)?.out.id==='multi').deliveryId;
  q.enqueueMany([a,b],msg('multi','changed-nonce'),'sender-device');
  assert.equal(q.meta(a).filter(it=>q.get(a,it.deliveryId)?.out.id==='multi').length,1);
  assert.equal(q.get(a,stable).out.enc,'fixture-opaque-client-envelope');
  assert.notEqual(q.meta(b)[0].deliveryId,stable);
  // Inject failure on the second recipient; no first-recipient partial commit.
  q.db.exec("CREATE TRIGGER fixture_abort BEFORE INSERT ON pending WHEN NEW.dest='"+c+"' BEGIN SELECT RAISE(ABORT,'fixture failure'); END");
  assert.throws(()=>q.enqueueMany([b,c],msg('must_rollback'),'sender-device'));
  assert(!q.meta(b).some(it=>q.get(b,it.deliveryId)?.out.id==='must_rollback'));
  q.db.exec('DROP TRIGGER fixture_abort');
  // ACK removes in-memory visibility immediately; if process crashes before
  // batch commit the same delivery ID remains safely replayable.
  q.ack(a,stable);assert.equal(q.get(a,stable),null);
  assert(readQueueSnapshot(file,now)[a].some(it=>it.deliveryId===stable));
  q.db.close();q.secret.fill(0);q=null;
  q=new PendingSQLite(file,opts);
  assert(q.get(a,stable),'ACK-before-flush restart must replay, not drop');
  q.ack(a,stable);q.ack(a,'legacy_text');q.flushAck();
  assert(!readQueueSnapshot(file,now)[a].some(it=>it.deliveryId===stable||it.deliveryId==='legacy_text'));
  // Simulate actual abrupt process exit with a committed accepted envelope.
  q.close();q=null;
  const child=spawnSync(process.execPath,['-e',
    'const {PendingSQLite}=require("./pending-queue");const p=JSON.parse(process.argv[1]);const q=new PendingSQLite(p.file,{globalMax:8192,deviceMax:4096,now:()=>p.now,checkSpace:false});const r=q.enqueueMany([p.a],p.out,"fixture-child");if(r.accepted.length!==1)process.exit(2);process.exit(0);',
    JSON.stringify({file,now,a,out:msg('crash_commit')})],{cwd:__dirname,encoding:'utf8'});
  assert.equal(child.status,0,child.stderr);
  q=new PendingSQLite(file,opts);
  assert(q.meta(a).some(it=>q.get(a,it.deliveryId)?.out.id==='crash_commit'));
  const keep=q.meta(a).length;
  assert.deepEqual(q.enqueueMany([a],msg('too_big','z'.repeat(5000)),'sender-device'),{accepted:[],rejected:[a]});
  assert.equal(q.meta(a).length,keep,'quota never removes accepted messages');
  now+=DAY;assert.equal(q.get(a,old)?.out.id,'old_valid','14 days inclusively');
  now++;assert.equal(q.get(a,old),null,'expiration excludes old message');
  q.prune();assert.equal(q.lookup.get(a,old),undefined);
  assert.equal(q.get(a,'old_call'),null);
  q.removeAll(b);assert.equal(q.meta(b).length,0);
  q.close();q=null;
  // Read-only export contains current, not stale migration backup. Wrong key
  // or absent key never silently starts an empty queue.
  const exportDest=path.join(dir,'rollback.private.json');
  const snapshot=readQueueSnapshot(file,now);
  const exportProc=spawnSync(process.execPath,['export-pending.js','--offline',file,exportDest],{cwd:__dirname,encoding:'utf8'});
  assert.equal(exportProc.status,0,exportProc.stderr);
  assert.deepEqual(JSON.parse(fs.readFileSync(exportDest,'utf8')),JSON.parse(JSON.stringify(readQueueSnapshot(file))));
  if(process.platform!=='win32')assert.equal(fs.statSync(exportDest).mode&0o777,0o600);
  const key=fs.readFileSync(p.key);fs.writeFileSync(p.key,crypto.randomBytes(32),{mode:0o600});
  assert.throws(()=>new PendingSQLite(file,opts),/key mismatch/);
  fs.writeFileSync(p.key,key,{mode:0o600});
  q=new PendingSQLite(file,opts);assert.equal(q.meta(a).length,snapshot[a].length);q.close();q=null;
  fs.renameSync(p.key,p.key+'.backup');
  assert.throws(()=>new PendingSQLite(file,opts),/key missing/);
  fs.renameSync(p.key+'.backup',p.key);
  // Malformed legacy input rolls migration back and does not overwrite backup.
  const bad=path.join(dir,'bad.json'),badRaw=JSON.stringify({[a]:[{ts:now,out:msg('first')},{ts:now,out:{type:'bad'}}]});
  fs.writeFileSync(bad,badRaw,{mode:0o600});assert.throws(()=>new PendingSQLite(bad,opts));
  assert.equal(fs.readFileSync(bad,'utf8'),badRaw);
  const {DatabaseSync}=require('node:sqlite');const check=new DatabaseSync(fileNames(bad).db,{readOnly:true});
  assert.equal(check.prepare('SELECT count(*) n FROM pending').get().n,0);check.close();
  // Stream a legacy envelope spanning multiple UTF-8 chunks, with escaped
  // quotes/braces and non-ASCII data; no giant source parse at startup.
  const boundary=path.join(dir,'boundary.json'),sample=('Ж🌿"{}[]\\\\').repeat(30000);
  fs.writeFileSync(boundary,JSON.stringify({[a]:[{ts:now,out:{type:'msg',from:'queue_sender',to:'queue_alice',id:'boundary_fixture',text:sample}}]}),{mode:0o600});
  q=new PendingSQLite(boundary,opts);const bid=q.meta(a)[0].deliveryId;
  assert.equal(q.get(a,bid).out.text,sample);
  // Corrupt only a disposable ciphertext row: authentication fails, and the
  // row remains for explicit recovery instead of being silently acknowledged.
  q.db.prepare('UPDATE pending SET tag=? WHERE dest=? AND delivery_id=?').run(Buffer.alloc(16,0),a,bid);
  assert.throws(()=>q.get(a,bid));assert.equal(q.meta(a).length,1);
  q.close();q=null;
  console.log('OK: SQLite WAL FULL, streaming migration count/digest/UTF-8, encrypted legacy payload, per-device stable IDs, transactional abort, crash replay/ACK, 14-day/45s TTL, quotas, ciphertext authentication, safe export and missing/wrong key refusal');
}finally{if(q)try{q.close();}catch(_){}fs.rmSync(dir,{recursive:true,force:true});}
