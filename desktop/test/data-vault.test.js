import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtempSync,readFileSync,rmSync,writeFileSync,existsSync} from 'node:fs';
import {tmpdir} from 'node:os';import {join} from 'node:path';import {createRequire} from 'node:module';import crypto from 'node:crypto';
const {createDataVault,createHashSessions}=createRequire(import.meta.url)('../data-vault.js');
const fixtureOs=(material='test-user')=>{
  const key=crypto.createHash('sha256').update(material).digest();
  return {isEncryptionAvailable:()=>true,encryptString:s=>{const iv=crypto.randomBytes(12),c=crypto.createCipheriv('aes-256-gcm',key,iv);return Buffer.concat([iv,c.update(s,'utf8'),c.final(),c.getAuthTag()]);},decryptString:b=>{const d=crypto.createDecipheriv('aes-256-gcm',key,b.subarray(0,12));d.setAuthTag(b.subarray(-16));return Buffer.concat([d.update(b.subarray(12,-16)),d.final()]).toString('utf8');}};
};
test('stable protected key, opaque record identifiers, GCM tampering and cross-record substitution',()=>{
  const dir=mkdtempSync(join(tmpdir(),'bag-data-'));try{
    let v=createDataVault({dir,safeStorage:fixtureOs(),platform:'win32'});
    assert.throws(()=>v.ensure(false));
    assert(v.ensure(true));const plain=Buffer.from('fixture clear history, never stored on disk'),record=v.seal('m:peer:0',plain);
    assert.match(record.key,/^[a-f0-9]{64}$/);assert(!record.key.includes('peer'));assert(!record.body.includes(plain));
    assert.equal(v.token('m:peer:0'),record.key);assert.notEqual(v.token('m:peer:1'),record.key);
    assert.deepEqual(v.open('m:peer:0',record.body),plain);
    assert.throws(()=>v.open('m:peer:1',record.body));
    const tampered=Buffer.from(record.body);tampered[tampered.length-1]^=1;assert.throws(()=>v.open('m:peer:0',tampered));
    v.close();v=createDataVault({dir,safeStorage:fixtureOs(),platform:'win32'});assert(v.ensure());assert.deepEqual(v.open('m:peer:0',record.body),plain);
    const {primary,backup}=v.files;assert(existsSync(primary)&&existsSync(backup));assert(!readFileSync(primary).includes(plain));
    v.close();rmSync(primary);v=createDataVault({dir,safeStorage:fixtureOs(),platform:'win32'});v.ensure();assert(existsSync(primary));assert.deepEqual(v.open('m:peer:0',record.body),plain);v.close();
    const snapshot=readFileSync(backup);const other=createDataVault({dir,safeStorage:fixtureOs('other-user'),platform:'win32'});assert.throws(()=>other.ensure(true));assert.deepEqual(readFileSync(backup),snapshot);
    writeFileSync(primary,Buffer.from('broken'));writeFileSync(backup,Buffer.from('broken'));assert.throws(()=>createDataVault({dir,safeStorage:fixtureOs(),platform:'win32'}).ensure(true));
  }finally{rmSync(dir,{recursive:true,force:true});}
});
test('no plaintext fallback when DPAPI unavailable or Linux basic_text',()=>{
  const dir=mkdtempSync(join(tmpdir(),'bag-data-'));try{
    const unavailable=createDataVault({dir,safeStorage:{isEncryptionAvailable:()=>false},platform:'win32'});
    assert.throws(()=>unavailable.ensure(true));assert(!existsSync(unavailable.files.primary));
    const weak=createDataVault({dir,safeStorage:{...fixtureOs(),getSelectedStorageBackend:()=> 'basic_text'},platform:'linux'});
    assert.throws(()=>weak.ensure(true));assert(!existsSync(weak.files.primary));
  }finally{rmSync(dir,{recursive:true,force:true});}
});
test('incremental bounded attachment hashing and expiry',()=>{
  let now=0;const h=createHashSessions({now:()=>now,max:1,ttl:10});
  const id=h.start();assert.throws(()=>h.start());h.update(id,Buffer.from('abc'));assert.throws(()=>h.update(id,Buffer.alloc(256*1024+1)));
  h.update(id,Buffer.from('def'));assert.deepEqual(h.finish(id),{size:6,sha256:crypto.createHash('sha256').update('abcdef').digest('hex')});
  const stale=h.start();now=11;assert.throws(()=>h.finish(stale));assert(h.start());
});
