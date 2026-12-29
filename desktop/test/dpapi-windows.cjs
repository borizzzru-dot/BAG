'use strict';
// Invoked only by Windows CI, with a disposable profile. Real OS-backed
// safeStorage across two distinct Electron processes, not a fake DPAPI.
const {app,safeStorage}=require('electron');
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {createDataVault}=require('../data-vault');
const stage=process.argv[2],dir=process.argv[3];
if(process.platform!=='win32'||!['seed','verify'].includes(stage)||!dir)process.exit(2);
fs.mkdirSync(path.join(dir,'profile'),{recursive:true});app.setPath('userData',path.join(dir,'profile'));
app.whenReady().then(()=>{
  const v=createDataVault({dir:app.getPath('userData'),safeStorage});
  const fixture=Buffer.from('synthetic DPAPI replay fixture');
  if(stage==='seed'){
    assert(v.ensure(true));const e=v.seal('fixture:message',fixture);assert(!e.body.includes(fixture));fs.writeFileSync(path.join(dir,'fixture.bin'),e.body);
  }else{
    assert(v.ensure(false));const b=fs.readFileSync(path.join(dir,'fixture.bin'));assert.deepEqual(v.open('fixture:message',b),fixture);
    v.close();fs.rmSync(v.files.primary);const restored=createDataVault({dir:app.getPath('userData'),safeStorage});assert(restored.ensure(false));assert.deepEqual(restored.open('fixture:message',b),fixture);restored.close();
  }
  v.close();app.quit();
}).catch(()=>{console.error('DPAPI fixture failed');app.exit(1);});
