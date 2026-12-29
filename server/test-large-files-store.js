'use strict';
const assert=require('node:assert/strict'), fs=require('fs'),path=require('path'),os=require('os'),crypto=require('crypto');
const {LargeFiles,CHUNK,MIN,MAX,TTL,PARTIAL_TTL,chunks,encryptedBytes}=require('./large-files');
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'bag-chunk-store-'));
let now=1000000;
const opts={now:()=>now,free:0,global:3*MAX,party:2*MAX};
const key=crypto.randomBytes(32),from='sender_big',to='receiver_big',id='test100',size=MAX;
const plaintext=Buffer.alloc(CHUNK,0xab);
const expected=crypto.createHash('sha256');
function seal(index,bytes) {
  const nonce=crypto.randomBytes(12),c=crypto.createCipheriv('aes-256-gcm',key,nonce);
  c.setAAD(Buffer.from(['bag-file-chunk-v1',from,to,id,size,index].join('|')));
  return Buffer.concat([nonce,c.update(bytes),c.final(),c.getAuthTag()]).toString('base64');
}
function open(index,enc) {
  const raw=Buffer.from(enc,'base64'),c=crypto.createDecipheriv('aes-256-gcm',key,raw.subarray(0,12));
  c.setAAD(Buffer.from(['bag-file-chunk-v1',from,to,id,size,index].join('|')));
  c.setAuthTag(raw.subarray(-16));
  return Buffer.concat([c.update(raw.subarray(12,-16)),c.final()]);
}
try{
  let store=new LargeFiles(dir,opts);
  const manifest=Buffer.alloc(80,2).toString('base64');
  assert.equal(store.begin(from,to,id,MAX+1,manifest).error,'bad-file');
  assert.equal(store.begin(from,to,id,MIN-1,manifest).error,'bad-file');
  assert.deepEqual(store.begin(from,to,id,size,manifest),{next:0,done:false});
  assert.equal(store.get(from,to,id,0).error,'expired-or-unavailable');
  assert.equal(store.finish(from,to,id).error,'file-incomplete');
  assert.equal(store.put(from,to,id,1,seal(1,plaintext)).error,'file-order');
  assert.equal(store.put(from,to,id,0,'abc').error,'bad-file');
  for(let i=0;i<chunks(size);i++){
    const enc=seal(i,plaintext);
    const ack=store.put(from,to,id,i,enc);
    assert.equal(ack.next,i+1);
    expected.update(plaintext);
    if(i===3){
      // Durable restart including a simulated uncommitted write tail.
      fs.appendFileSync(path.join(dir,[from,to,id].join('!')+'.bin'),Buffer.alloc(100,99));
      store=new LargeFiles(dir,opts);
      assert.deepEqual(store.begin(from,to,id,size,Buffer.alloc(80,3).toString('base64')),{next:4,done:false});
      assert.equal(store.put(from,to,id,3,enc).next,4);
    }
  }
  assert.equal(store.finish(from,to,id).done,true);
  assert.equal(store.manifest(from,to,id),manifest);
  assert.equal(store.manifest(from,'outsider',id),null);
  assert.equal(store.get(from,'outsider',id,0).error,'expired-or-unavailable');
  assert.equal(fs.statSync(path.join(dir,[from,to,id].join('!')+'.bin')).size,encryptedBytes(size));
  const actual=crypto.createHash('sha256');
  store=new LargeFiles(dir,opts);
  for(let i=0;i<chunks(size);i++){
    const r=store.get(from,to,id,i);
    assert.equal(r.index,i);assert.equal(r.total,chunks(size));
    actual.update(open(i,r.enc));
  }
  assert.equal(actual.digest('hex'),expected.digest('hex'));
  assert.equal(store.begin(from,to,'quota',MAX,manifest).error,'file-storage-full');
  assert.equal(store.begin('other_sender','other_receiver','partial',MIN,manifest).next,0);
  now+=PARTIAL_TTL+1;store.prune();
  assert.equal(store.get('other_sender','other_receiver','partial',0).error,'expired-or-unavailable');
  assert(store.manifest(from,to,id));
  now+=TTL-PARTIAL_TTL-2;
  assert.equal(store.retainManifest(from,to,id),manifest,'fresh queue lease renews an existing completed transfer');
  now+=PARTIAL_TTL+2;store.prune();
  assert.equal(store.manifest(from,to,id),manifest,'old expiry does not strand newly queued manifest');
  now+=TTL;store.prune();
  assert.equal(store.manifest(from,to,id),null);
  console.log('OK: 100 MiB cap; encrypted fixed chunks; bounded per-account storage; restart/resume and uncommitted-tail recovery; full SHA-256; recipient key isolation; expiry');
}finally{fs.rmSync(dir,{recursive:true,force:true});}
