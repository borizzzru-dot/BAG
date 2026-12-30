// Real native Windows BrowserWindow/IPC verification; no production server or
// account, no capture of a human desktop. Synthetic canvas is a test-only video
// track. The Linux simultaneous-call-ui suite exercises actual two-peer RTP.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtempSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');
const skip=process.platform!=='win32';
const names=['bag-cam-remote','bag-cam-screen','bag-cam-local','bag-cam-localScreen','bag-call-stage'];
const Q=JSON.stringify;

test('Windows Workspace: five native call surfaces, race-free pin, synthetic video, actual native minimize/restore, capture guards, and teardown',{skip,timeout:150000},async()=>{
 const dir=mkdtempSync(join(tmpdir(),'bag-native-workspace-'));let app;
 try{
  writeFileSync(join(dir,'shell-prefs.json'),JSON.stringify({presentationBounds:Object.fromEntries(names.map(name=>[name,{x:-30000,y:-30000,width:490,height:440}]))}));
  app=await launch(0,dir);
  await app.until(`!!document.querySelector('.onb')&&native.callWindowState().then(s=>s.enabled&&!s.hidden)`,30000);
  assert.equal(await app.ev(`window.open('about:blank','bag-cam-localScreen')===null`),true,'No presentation before active call eligibility');
  await app.ev('native.callFocusActive(true)');
  await app.ev(`(()=>{const c=document.createElement('canvas');c.width=320;c.height=180;const g=c.getContext('2d');let i=0;const paint=()=>{g.fillStyle='rgb(28,160,210)';g.fillRect(0,0,320,180);g.fillStyle='white';g.fillRect(i++%290,150,10,10);};paint();const timer=setInterval(paint,50);window.__nativeWorkspace={c,timer,track:c.captureStream(20).getVideoTracks()[0],windows:{}};__nativeWorkspace.open=(name)=>{const w=window.open('about:blank',name);if(!w)return false;const v=w.document.createElement('video');v.autoplay=true;v.muted=true;v.playsInline=true;v.srcObject=new MediaStream([__nativeWorkspace.track]);w.document.body.replaceChildren(v);v.play().catch(()=>{});__nativeWorkspace.windows[name]=w;return true;};})()`);
  // Call Ready immediately after window.open, intentionally before waiting for
  // BrowserWindow registration. Native acknowledgment must establish actual pin.
  for(const [i,name] of names.entries()){
   const result=await app.ev(`(async()=>{if(!__nativeWorkspace.open(${Q(name)}))throw Error('Window denied');return native.callWindowReady(${Q(name)},${i%2===0});})()`);
   assert.equal(result.ready,true,JSON.stringify(result));assert.equal(result.top,i%2===0,JSON.stringify(result));
  }
  await app.until(`native.callWindowsState().then(w=>w.length===5&&w.every(x=>x.visible)&&w.filter(x=>x.top).length===3)`,15000);
  await app.until(`Object.values(__nativeWorkspace.windows).every(w=>w.document.querySelector('video').videoWidth>0)`,15000);
  const state=await app.ev(`(async()=>({windows:await native.callWindowsState(),area:{x:screen.availLeft,y:screen.availTop,w:screen.availWidth,h:screen.availHeight},video:Object.entries(__nativeWorkspace.windows).map(([name,w])=>({name,muted:w.document.querySelector('video').muted,audio:w.document.querySelectorAll('audio').length,tracks:w.document.querySelector('video').srcObject.getTracks().map(t=>t.kind)}))}))()`);
  for(const w of state.windows){const b=w.bounds,r=state.area;assert.ok(b.x>=r.x&&b.y>=r.y&&b.x+b.width<=r.x+r.w&&b.y+b.height<=r.y+r.h,JSON.stringify({name:w.name,b,r}));}
  for(const v of state.video){assert.equal(v.muted,true);assert.equal(v.audio,0);assert.deepEqual(v.tracks,['video']);}
  assert.equal(await app.ev(`window.open('','bag-cam-localScreen')===__nativeWorkspace.windows['bag-cam-localScreen']`),true,'Singleton surface');
  assert.equal(await app.ev(`__nativeWorkspace.windows['bag-cam-screen'].open('about:blank','untrusted')===null`),true);
  // Actual main-process pin IPC, native focus and per-window close.
  await app.ev(`native.popTop('bag-cam-localScreen',true)`);await app.until(`native.callWindowsState().then(ws=>ws.some(x=>x.name==='bag-cam-localScreen'&&x.top))`);
  assert.equal(await app.ev(`native.focusCallWindow('bag-cam-localScreen')`),true);
  await app.until(`native.callWindowsState().then(ws=>ws.some(x=>x.name==='bag-cam-localScreen'&&x.focused))`);
  await app.ev(`__nativeWorkspace.windows['bag-cam-local'].close()`);await app.until(`native.callWindowsState().then(ws=>ws.length===4&&!ws.some(w=>w.name==='bag-cam-local'))`);
  assert.equal(await app.ev('native.callStageFullscreen(true)'),true);
  await app.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-call-stage'&&w.fullscreen))`);
  assert.equal(await app.ev('native.callStageFullscreen(false)'),true);
  await app.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-call-stage'&&!w.fullscreen))`);
  // Native automatic window while the actual parent BrowserWindow is minimized.
  await app.ev('native.minimizeCallWindow()');await app.until(`native.callWindowState().then(s=>s.hidden)`,15000);
  const autoReady=await app.ev(`(async()=>{if(!__nativeWorkspace.open('bag-cam-auto'))return {ready:false};return native.callWindowReady('bag-cam-auto',true)})()`);assert.equal(autoReady.ready,true);assert.equal(autoReady.top,true);
  await app.until(`(async()=>{const s=await native.callPipState();return s.open&&s.visible&&s.top&&__nativeWorkspace.windows['bag-cam-auto'].document.querySelector('video')?.videoWidth>0})()`,15000);
  const pip=await app.until(`(async()=>{const a=await native.callPipState();if(!a.open||!a.visible||!a.top)return false;await new Promise(r=>setTimeout(r,200));const b=await native.callPipState();return b.open&&b.visible&&b.top?b:false})()`,15000);assert.equal(pip.open,true);assert.equal(pip.top,true);
  await app.ev('native.show()');await app.until(`native.callPipState().then(s=>!s.open)`);await app.until(`native.callWindowState().then(s=>!s.hidden)`);
  // Verify native capture guard. On a platform reporting exclusion support the
  // guard must activate; if the runner cannot assert protection, child surfaces
  // must fail closed rather than remain visible. This is affinity-state evidence,
  // not a hardware desktop pixel-capture or acoustic/WASAPI measurement.
  await app.ev('native.callPipCaptureState(true)');
  const guarded=await app.ev(`(async()=>({window:await native.callWindowState(),children:await native.callWindowsState()}))()`);
  if(guarded.window.mainProtected)assert.ok(guarded.children.every(w=>w.protected||!w.visible));
  else assert.ok(guarded.children.every(w=>w.protected||!w.visible),'Unprotected native preview survives active capture');
  await app.ev('native.callPipCaptureState(false)');
  await app.until(`native.callWindowState().then(s=>!s.mainProtected)`);
  await app.ev('native.callFocusActive(false)');await app.until(`native.callWindowsState().then(w=>w.length===0)`);
  assert.equal(await app.ev(`native.callFocusState().then(s=>!s.active&&!s.fullscreen)`),true);
  console.log('Actual native Windows Workspace surfaces:',JSON.stringify({windows:state.windows,guarded,pip}));
 }finally{if(app){await app.ev(`if(window.__nativeWorkspace){clearInterval(__nativeWorkspace.timer);__nativeWorkspace.track.stop()}`).catch(()=>{});app.kill();}rmSync(dir,{recursive:true,force:true,maxRetries:5,retryDelay:200});}
});
