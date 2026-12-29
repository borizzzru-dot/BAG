import {test} from 'node:test';import assert from 'node:assert/strict';
import {mkdtempSync,readFileSync,writeFileSync,existsSync,rmSync,mkdirSync} from 'node:fs';
import {tmpdir} from 'node:os';import {join} from 'node:path';import {createRequire} from 'node:module';import crypto from 'node:crypto';
const {createVault,createMainLog}=createRequire(import.meta.url)('../vault.js');
const fakeOs=material=>{
  const key=crypto.createHash('sha256').update(material).digest();
  return {isEncryptionAvailable:()=>true,encryptString:s=>{const iv=crypto.randomBytes(12),c=crypto.createCipheriv('aes-256-gcm',key,iv);return Buffer.concat([iv,c.update(s,'utf8'),c.final(),c.getAuthTag()]);},decryptString:b=>{const d=crypto.createDecipheriv('aes-256-gcm',key,b.subarray(0,12));d.setAuthTag(b.subarray(-16));return Buffer.concat([d.update(b.subarray(12,-16)),d.final()]).toString('utf8');}};
};
const me={user:'fixture-user',host:'fixture-PC',home:'C:\\Users\\fixture'};
const secret={priv:'fixture-private',token:'fixture-token',id:'fixture',name:'Fixture',pub:'fixture-public',serverUrl:'wss://example.invalid'};
const mk=(dir,key)=>createVault({dir,safeStorage:fakeOs(key),identity:()=>me,platform:'win32'});
const tdir=()=>mkdtempSync(join(tmpdir(),'bag-vault-'));
const legacyRecovery=()=>{
  const salt=crypto.randomBytes(16),iv=crypto.randomBytes(12),key=crypto.scryptSync('bag-vault|'+me.user+'|'+me.host+'|'+me.home,salt,32,{N:1<<14}),c=crypto.createCipheriv('aes-256-gcm',key,iv);
  const ct=Buffer.concat([c.update(JSON.stringify(secret),'utf8'),c.final()]);key.fill(0);return Buffer.concat([Buffer.from('R1'),salt,iv,c.getAuthTag(),ct]);
};
test('redundant protected credential copies, restart and recovery after primary damage',()=>{
  const d=tdir();try{
    const v=mk(d,'K1');assert.equal(v.get().value,null);assert.equal(v.set(secret),true);
    assert.deepEqual(mk(d,'K1').get().value,secret);
    assert.equal(readFileSync(join(d,'secret.bin')).subarray(0,2).toString(),'E2');
    assert.equal(readFileSync(join(d,'secret.rec')).subarray(0,2).toString(),'R2');
    for(const f of ['secret.bin','secret.rec'])assert(!readFileSync(join(d,f)).includes(Buffer.from(secret.priv)));
    writeFileSync(join(d,'secret.bin'),Buffer.from('damaged'));
    const recovered=mk(d,'K1').get();assert.equal(recovered.source,'recovery');assert.deepEqual(recovered.value,secret);
    assert.equal(mk(d,'K1').get().source,'primary');
  }finally{rmSync(d,{recursive:true,force:true});}
});
test('different DPAPI user cannot open or overwrite credentials',()=>{
  const d=tdir();try{mk(d,'K1').set(secret);const before=readFileSync(join(d,'secret.rec'));
    const other=mk(d,'K2');assert.equal(other.get().value,null);assert.throws(()=>other.set({...secret,token:'other'}));assert.deepEqual(readFileSync(join(d,'secret.rec')),before);
  }finally{rmSync(d,{recursive:true,force:true});}
});
test('legacy P1/R1 remains recoverable and is upgraded only after safeStorage verification',()=>{
  const d=tdir();try{
    // Simulates the old insecure/recovery formats without writing actual credentials.
    writeFileSync(join(d,'secret.bin'),Buffer.from('P1'+JSON.stringify(secret)));
    writeFileSync(join(d,'secret.rec'),legacyRecovery());
    const unavailable=createVault({dir:d,safeStorage:{isEncryptionAvailable:()=>false},identity:()=>me,platform:'win32'});
    assert.deepEqual(unavailable.get().value,secret);assert.throws(()=>unavailable.set(secret));
    assert.equal(readFileSync(join(d,'secret.rec')).subarray(0,2).toString(),'R1');
    assert.deepEqual(mk(d,'K1').get().value,secret);
    assert.equal(readFileSync(join(d,'secret.bin')).subarray(0,2).toString(),'E2');
    assert.equal(readFileSync(join(d,'secret.rec')).subarray(0,2).toString(),'R2');
  }finally{rmSync(d,{recursive:true,force:true});}
});
test('legacy E1 primary only still opens and migrates; old R1 recovery after lost key',()=>{
  const d=tdir();try{
    writeFileSync(join(d,'secret.bin'),Buffer.concat([Buffer.from('E1'),fakeOs('K1').encryptString(JSON.stringify(secret))]));
    writeFileSync(join(d,'secret.rec'),legacyRecovery());
    assert.deepEqual(mk(d,'K2').get().value,secret);assert.equal(mk(d,'K2').get().source,'primary');
  }finally{rmSync(d,{recursive:true,force:true});}
});
test('no new plaintext fallback when OS protection absent; explicit clear validates deletion',()=>{
  const d=tdir();try{
    const v=createVault({dir:d,safeStorage:{isEncryptionAvailable:()=>false},platform:'win32'});
    assert.throws(()=>v.set(secret));assert(!existsSync(join(d,'secret.bin'))&&!existsSync(join(d,'secret.rec')));
    const protectedV=mk(d,'K1');assert.throws(()=>protectedV.set({priv:'',token:''}));protectedV.set(secret);protectedV.clear();
    assert.equal(protectedV.get().value,null);
  }finally{rmSync(d,{recursive:true,force:true});}
});
test('journal bounded; failed directory write does not invent data',()=>{
  const d=tdir();try{const missing=join(d,'missing'),v=mk(missing,'K1');assert.throws(()=>v.set(secret));assert.equal(v.get().value,null);
    mkdirSync(missing);assert(v.set(secret));const f=join(d,'bag-main.log'),log=createMainLog(f,{max:2000,keep:10});
    for(let i=0;i<200;i++)log.write('fixture event '+i);assert(log.read().includes('fixture event 199'));assert(log.read().length<4000);
  }finally{rmSync(d,{recursive:true,force:true});}
});
