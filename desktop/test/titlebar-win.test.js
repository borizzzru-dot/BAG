import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');

// Native Windows runner: use the actual BAG process with no special caption
// flag, no account or external server, and an isolated profile.
test('actual Windows BAG caption overlay and native theme IPC',{skip:process.platform!=='win32'},async()=>{
 const dir=mkdtempSync(join(tmpdir(),'bag-native-caption-'));let a;
 try{
  a=await launch(0,dir);
  await a.until("document.documentElement.dataset.captionOverlay==='on'&&document.documentElement.dataset.captionApplied==='on'&&!!document.querySelector('.onb')",30000);
  const result=await a.ev(`(async()=>{
    const o=navigator.windowControlsOverlay,r=o.getTitlebarAreaRect(),caption=document.querySelector('#bag-caption').getBoundingClientRect(),root=document.querySelector('#root').getBoundingClientRect();
    const light=await native.titleBarTheme({color:'#F2F6FD',symbolColor:'#142337'});
    const dark=await native.titleBarTheme({color:'#172336',symbolColor:'#F7F9FD'});
    const rejected=await native.titleBarTheme({color:'url(https://invalid.example)',symbolColor:'#FFFFFF'});
    return {visible:o.visible,height:r.height,width:r.width,caption:caption.height,rootTop:root.top,light,dark,rejected};
  })()`);
  assert.equal(result.visible,true);assert.ok(result.height>0&&result.width>0);
  assert.ok(Math.abs(result.height-result.caption)<=1&&result.rootTop>=result.caption-1);
  assert.equal(result.rejected,null);
  if(result.light.system||result.dark.system){assert.equal(result.light.system,true);assert.equal(result.dark.system,true);}
  else{assert.equal(result.light.color,'#F2F6FD');assert.equal(result.dark.color,'#172336');}
  // Real native Windows minimize/restore even with no account. A real
  // Electron call on Linux exercises the complete actual hide/restore PiP
  // renderer and always-on-top geometry under Xvfb.
  await a.ev(`native.minimizeCallWindow()`);
  await a.until(`native.callWindowState().then(s=>s.enabled&&s.hidden)`,15000);
  assert.equal(await a.ev(`native.callPipState().then(s=>s.open)`),false);
  await a.ev(`native.show()`);
  await a.until(`native.callWindowState().then(s=>s.enabled&&!s.hidden)`,15000);
 }finally{a?.kill();rmSync(dir,{recursive:true,force:true,maxRetries:5,retryDelay:200});}
});
