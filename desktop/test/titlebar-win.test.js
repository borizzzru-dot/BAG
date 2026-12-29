import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtempSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createRequire} from 'node:module';
import {spawnSync} from 'node:child_process';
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

// Read-only Windows non-client hit test at the former minimize/maximize/close area.
// WM_NCHITTEST, unlike a renderer/CDP click, exercises actual native hit routing.
function realFullscreenHitTest(){
 const script=`
 Add-Type @'
 using System;
 using System.Runtime.InteropServices;
 public static class BagProbe {
   [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X,Y; public POINT(int x,int y){X=x;Y=y;} }
   [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
   [DllImport("user32.dll")] public static extern IntPtr WindowFromPoint(POINT p);
   [DllImport("user32.dll", SetLastError=true)] public static extern IntPtr SendMessageTimeout(IntPtr hWnd,uint msg,IntPtr wp,IntPtr lp,uint flags,uint timeout,out IntPtr result);
   public static int Hit(int x,int y) {
     IntPtr w=WindowFromPoint(new POINT(x,y)); if(w==IntPtr.Zero)return -999;
     IntPtr result; IntPtr ok=SendMessageTimeout(w,0x84,IntPtr.Zero,new IntPtr((y << 16)|(x & 0xffff)),2,2000,out result);
     return ok==IntPtr.Zero?-999:result.ToInt32();
   }
 }
'@
 [void][BagProbe]::SetProcessDPIAware()
 Add-Type -AssemblyName System.Windows.Forms
 $r=[System.Windows.Forms.Screen]::PrimaryScreen.Bounds
 @([BagProbe]::Hit($r.Right-25,$r.Top+18),[BagProbe]::Hit($r.Right-70,$r.Top+18),[BagProbe]::Hit($r.Right-115,$r.Top+18)) | ConvertTo-Json -Compress
 `;
 const r=spawnSync('powershell.exe',['-NoProfile','-NonInteractive','-Command',script],{encoding:'utf8',timeout:15000,windowsHide:true});
 assert.equal(r.status,0,String(r.error||r.stderr||r.stdout));return JSON.parse(r.stdout.trim());
}
async function verifyPhysicalFullscreen(a){
 // Paint only a synthetic isolated fixture, then inspect a genuine monitor thumbnail
 // from Electron desktopCapturer (not webContents.capturePage, which omits nonclient chrome).
 await a.ev(`(()=>{const p=document.createElement('div');p.id='bag-native-focus-probe';p.style.cssText='position:fixed;inset:0;background:rgb(211,19,153);z-index:2147483647;pointer-events:none';document.body.append(p);})()`);
 try{
  await a.until(`(async()=>{
   const sources=(await native.listScreens()).filter(s=>s.screen&&s.thumb);
   for(const src of sources){
    const img=new Image();img.src=src.thumb;await img.decode();const c=document.createElement('canvas');c.width=img.width;c.height=img.height;
    const g=c.getContext('2d',{willReadFrequently:true});g.drawImage(img,0,0);const data=g.getImageData(0,0,c.width,c.height).data;
    const ratio=(x0,y0,x1,y1)=>{let good=0,total=0;for(let y=Math.max(1,Math.floor(c.height*y0));y<Math.min(c.height-1,Math.ceil(c.height*y1));y++)for(let x=Math.max(1,Math.floor(c.width*x0));x<Math.min(c.width-1,Math.ceil(c.width*x1));x++){const i=(y*c.width+x)*4;total++;if(Math.abs(data[i]-211)<18&&Math.abs(data[i+1]-19)<18&&Math.abs(data[i+2]-153)<18)good++;}return good/Math.max(total,1)};
    const v={width:c.width,height:c.height,center:ratio(.3,.3,.7,.7),topRight:ratio(.75,.004,.997,.047),bottom:ratio(.15,.955,.85,.997)};
    window.__nativeFocusEvidence=v;
    if(v.center>.99&&v.topRight>.985&&v.bottom>.985)return true;
   }
   return false;
  })()`,20000);
  console.log('Physical monitor fullscreen evidence',await a.ev(`__nativeFocusEvidence`));
  const hits=realFullscreenHitTest();
  console.log('Native fullscreen former caption hit tests',hits);
  assert.equal(hits.length,3);
  assert.ok(hits.every(v=>v===1),JSON.stringify(hits)+' — former caption region must be client content, not hidden buttons');
 }finally{await a.ev(`document.querySelector('#bag-native-focus-probe')?.remove()`).catch(()=>{});}
}
// Real native fullscreen and exact geometry restoration, including a prior maximized window.
for(const maximized of [false,true])test('actual Windows call fullscreen restores '+(maximized?'maximized':'normal')+' window and caption',{skip:process.platform!=='win32'},async()=>{
 const dir=mkdtempSync(join(tmpdir(),'bag-focus-native-'));let a;
 try{
  writeFileSync(join(dir,'shell-prefs.json'),JSON.stringify({maximized,bounds:{x:40,y:40,width:940,height:620}}));
  a=await launch(0,dir);
  await a.until(`document.documentElement.dataset.captionOverlay==='on'&&native.callFocusState().then(s=>s.maximized===${maximized})`,30000);
  const before=await a.ev(`native.callFocusState()`);
  assert.equal(before.maximized,maximized);
  const denied=await a.ev(`native.callFocusSet(true)`);assert.equal(denied.engaged,false);assert.equal(denied.fullscreen,false);
  // The app's renderer reports active-call eligibility; the real native window, not a mock, changes fullscreen.
  await a.ev(`native.callFocusActive(true)`);
  await a.ev(`native.callFocusSet(true)`);
  await a.until(`native.callFocusState().then(s=>s.engaged&&s.fullscreen&&Math.abs(s.bounds.height-screen.height)<=2&&Math.abs(s.bounds.width-screen.width)<=2)`,15000);
  await a.until(`document.documentElement.dataset.captionOverlay==='off'&&document.querySelector('#bag-caption').getBoundingClientRect().height===0&&native.callFocusState().then(s=>s.captionHeight===0&&!s.maximized)`,10000);
  // Raw navigator WCO metadata can report a stale/one-pixel rect for the existing custom overlay;
  // actual native fullscreen, effective application inset and physical screen pixels are the gates.
  console.log('Native fullscreen WCO raw metadata',await a.ev(`(()=>{const o=navigator.windowControlsOverlay,r=o.getTitlebarAreaRect();return {visible:o.visible,height:r.height,caption:document.querySelector('#bag-caption').getBoundingClientRect().height}})()`));
  await verifyPhysicalFullscreen(a);
  await a.ev(`native.callFocusSet(false)`);
  await a.until(`native.callFocusState().then(s=>!s.engaged&&!s.fullscreen&&!s.restoring&&s.maximized===${maximized})`,15000);
  const after=await a.ev(`native.callFocusState()`);
  assert.deepEqual(after.bounds,before.bounds);assert.deepEqual(after.normalBounds,before.normalBounds);assert.equal(after.captionHeight,36);
  await a.until(`navigator.windowControlsOverlay.visible&&document.documentElement.dataset.captionOverlay==='on'`,10000);
  // Hang-up / losing active-call eligibility also leaves native fullscreen.
  await a.ev(`native.callFocusSet(true)`);await a.until(`native.callFocusState().then(s=>s.fullscreen&&s.engaged)`);
  await a.ev(`native.callFocusActive(false)`);await a.until(`native.callFocusState().then(s=>!s.fullscreen&&!s.engaged&&!s.restoring)`);
  const restored=await a.ev(`native.callFocusState()`);assert.deepEqual(restored.bounds,before.bounds);assert.deepEqual(restored.normalBounds,before.normalBounds);assert.equal(restored.captionHeight,36);
 }finally{a?.kill();rmSync(dir,{recursive:true,force:true,maxRetries:5,retryDelay:200});}
});
