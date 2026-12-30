'use strict';
const {app,net}=require('electron'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {releases,selectRelease,electronAssetFetch,pinUpdateDirectory,downloadVerified,verifyLocal}=require('../verified-update');
app.setPath('userData',path.join(process.env.RUNNER_TEMP,'bag-qa-downloads-profile'));
async function main(){
 const downloads=app.getPath('downloads');const existed=fs.existsSync(downloads);
 console.log('Windows default Downloads directory exists before fixture setup:',existed);
 fs.writeFileSync(path.join(process.env.RUNNER_TEMP,'bag-downloads-path.txt'),downloads);
 // Clean Windows hosted runner can lack the standard Downloads folder. The
 // fixture records that fact, then creates only its OS-designated folder.
 if(!existed){fs.mkdirSync(downloads,{recursive:true});console.log('Created runner OS-designated Downloads folder, required by published updater.');}
 const root=await fs.promises.mkdtemp(path.join(await fs.promises.realpath(downloads),'BAG-audit-diagnostic-'));
 try{
   const list=await releases(net.fetch.bind(net)),asset=selectRelease(list,false,'0.8.1');
   assert(asset);assert.equal(asset.sha256,'f54e9e9ebbb0461f6848b8c0a264c46f9d22659d3e4623792437a373c228db6a');
   const f=path.join(root,asset.name),pin=await pinUpdateDirectory(root);
   await downloadVerified({fetch:(u,o)=>electronAssetFetch(net,u,o),asset,dest:f,markInternet:true,signal:AbortSignal.timeout(300000)});
   await verifyLocal(f,asset,{directory:pin});
   console.log('Exact released 0.8.1 bytes passed genuine Electron net stack, Windows Downloads destination, ADS, canonical path and file identity.');
 }finally{await fs.promises.rm(root,{recursive:true,force:true});}
}
app.whenReady().then(main).then(()=>app.exit(0),e=>{console.error('Updater diagnostic error',e?.stack||e);app.exit(1);});