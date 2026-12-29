const {test}=require('node:test'),assert=require('node:assert/strict'),{spawnSync}=require('node:child_process'),path=require('node:path'),fs=require('node:fs'),os=require('node:os');
test('actual Electron public GitHub update downloads, redirect failure regression and Windows ADS',{skip:process.platform!=='win32',timeout:700000},()=>{
  const env={...process.env};delete env.ELECTRON_RUN_AS_NODE;
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'bag-live-update-'));
  try{const result=spawnSync(require('electron'),[path.join(__dirname,'updater-electron.cjs'),root],{env,encoding:'utf8',timeout:690000,windowsHide:true});
  console.log(result.stdout||'');console.log(result.stderr||'');
  assert.ifError(result.error);assert.equal(result.status,0,'actual Electron updater regression');
  }finally{fs.rmSync(root,{recursive:true,force:true,maxRetries:5,retryDelay:100});}
});
