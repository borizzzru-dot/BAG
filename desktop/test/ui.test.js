import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
const { launch } = createRequire(import.meta.url)('./smoke.cjs');
const { audit } = createRequire(import.meta.url)('./layout-audit.cjs');

const PORT = 19000 + Math.floor(Math.random() * 500);
let srv; const apps = [];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
before(async () => {
  srv = spawn(process.execPath, ['server.js'], { cwd: new URL('../../server/', import.meta.url), env: { ...process.env, PORT: String(PORT), HOST: '127.0.0.1', USERS_FILE: join(mkdtempSync(join(tmpdir(), 'bag-')), 'u.json') }, stdio: 'ignore' });
  for (let i = 0; i < 40; i++) { try { if ((await fetch(`http://127.0.0.1:${PORT}/health`)).ok) break; } catch {} await sleep(200); }
});
after(() => { apps.forEach((a) => a.kill()); srv?.kill(); });

async function newApp(n, name, id, extra=[]) {
  const dir = mkdtempSync(join(tmpdir(), 'bagui-'));
  const a = await launch(9300 + n + Math.floor(Math.random() * 50) * 10, dir, extra);
  a.dir = dir;
  apps.push(a);
  await a.until(`!!document.querySelector('.onb')`);
  await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${PORT}';i[1].value=${JSON.stringify(name)};i[2].value='${id}';document.querySelector('.onb .btn.primary').click();})()`);
  await a.until(`!!document.querySelector('.app') && document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  // This historical suite explicitly exercises the retained Classic layout.
  // The independent Workspace tests cover the new default and four-feed UI.
  await a.ev(`(async()=>{const {ctx,savePrefs,applyTheme}=await import('app://bag/ui/ctx.js');ctx.prefs.layout='classic';savePrefs();applyTheme();})()`);
  await a.until("document.documentElement.dataset.layout==='classic'");
  return a;
}

test('регистрация в интерфейсе, чат и обмен сообщениями между двумя окнами', async () => {
  const a = await newApp(1, 'Алиса', 'ui_alice',['--bag-pip-test','--bag-focus-test']), b = await newApp(2, 'Боб', 'ui_bob',['--bag-pip-test','--bag-focus-test']);
  // Алиса ищет Боба по ID и пишет
  await a.ev(`(()=>{const s=document.querySelector('.search input');s.value='ui_bob';s.dispatchEvent(new Event('input'));})()`);
  await a.until(`!!document.querySelector('.chat-i')`);
  await a.ev(`document.querySelector('.chat-i').click()`);
  await a.until(`!!document.querySelector('.composer textarea')`);
  await a.until(`document.querySelector('.chat-h b')?.textContent==='Боб'`);
  await a.ev(`(()=>{const t=document.querySelector('.composer textarea');t.value='Привет из окна Алисы';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`);
  await b.until(`[...document.querySelectorAll('.chat-i .prev')].some(e=>e.textContent.includes('Привет из окна Алисы'))`);
  await b.ev(`document.querySelector('.chat-i').click()`);
  await b.until(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Привет из окна Алисы')`);
  await b.ev(`(()=>{const t=document.querySelector('.composer textarea');t.value='Ответ Боба';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`);
  await a.until(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Ответ Боба')`);
  await a.until(`document.querySelector('.msg.me .st.delivered')`);
});

test('видеозвонок между двумя окнами Electron: соединение, показ экрана, завершение', async () => {
  const [a, b] = apps; // окна из прошлого теста
  await b.ev(`window.__ended=[];__bag.calls.on('ended',(...x)=>__ended.push(String(x[0])+'/'+x[1]));window.addEventListener('error',e=>__ended.push('ERR '+e.message));window.addEventListener('unhandledrejection',e=>__ended.push('REJ '+(e.reason&&e.reason.stack||e.reason)));__bag.calls.on('session',s=>__ended.push('S:'+(s?s.phase+'/'+s.ice:'null')))`);
  await a.ev(`window.__ended=[];__bag.calls.on('session',s=>__ended.push('S:'+(s?s.phase+'/'+s.ice:'null')));__bag.calls.on('ended',(...x)=>__ended.push(String(x[0])+'/'+x[1]));window.addEventListener('error',e=>__ended.push('ERR '+e.message));window.addEventListener('unhandledrejection',e=>__ended.push('REJ '+(e.reason&&e.reason.message||e.reason)));`);
  await a.ev(`document.querySelector('.chat-h .ibtn[title="Видеозвонок"]').click()`);
  try { await b.until(`!!document.querySelector('.incoming')`, 15000); }
  catch (e) { console.log('A session', await a.ev(`JSON.stringify(__bag.calls.s)+' conn='+__bag.client.conn+' ended='+JSON.stringify(__ended)`), '\nB session', await b.ev(`JSON.stringify(__bag.calls.s)+' conn='+__bag.client.conn`)); throw e; }
  await b.ev(`[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()`);
  try { await a.until(`!!document.querySelector('.call') && /\\d\\d:\\d\\d/.test(document.querySelector('.call .top span')?.textContent||'')`, 30000); }
  catch (e) { for (const [n, x] of [['A', a], ['B', b]]) console.log(n, await x.ev(`JSON.stringify(__bag.calls.s)+' pc='+(__bag.calls.pc&&__bag.calls.pc.iceConnectionState+'/'+__bag.calls.pc.connectionState+'/'+__bag.calls.pc.signalingState)+' ended='+JSON.stringify(window.__ended||null)`)); throw e; }
  await b.until(`!!document.querySelector('.call') && /\\d\\d:\\d\\d/.test(document.querySelector('.call .top span')?.textContent||'')`, 30000);
  // у обоих пошёл поток видео
  await a.until(`(()=>{const v=document.querySelector('.call video.remote');return v&&v.srcObject&&v.videoWidth>0})()`, 20000);
  await b.until(`(()=>{const v=document.querySelector('.call video.remote');return v&&v.srcObject&&v.videoWidth>0})()`, 20000);
  assert.equal(await a.ev(`__bag.calls.s.dualVideo&&__bag.calls.s.enc&&__bag.calls.s.peerCamOn`),true);
  assert.equal(await b.ev(`__bag.calls.s.dualVideo&&__bag.calls.s.enc&&__bag.calls.s.peerCamOn`),true);
  await a.ev(`window.__cameraSender=__bag.calls.cameraTx.sender;window.__cameraTrack=__cameraSender.track;`);
  // The actual native fullscreen transition fills the monitor, with all call tiles hidden.
  const oldFocusWindow=await a.ev(`native.callFocusState()`);
  await rclick(a,'.call video.remote');
  await a.until(`native.callFocusState().then(s=>s.fullscreen&&s.engaged&&document.querySelector('.call.focus-video')&&Math.abs(s.bounds.width-screen.width)<=2&&Math.abs(s.bounds.height-screen.height)<=2)`,15000);
  assert.equal(await a.ev(`(()=>{const c=document.querySelector('.call');return ['.ctl','.top','.pip','.self-pip','.share-badge'].every(q=>getComputedStyle(c.querySelector(q)).display==='none')&&c.dataset.mainRole==='camera'&&Math.round(c.getBoundingClientRect().top)===0&&Math.round(c.getBoundingClientRect().bottom)===innerHeight})()`),true);
  assert.equal(await a.ev(`__bag.calls.cam.enabled&&__bag.calls.cameraTx.sender.track===__cameraTrack`),true);
  await rclick(a,'.call video.remote');
  await a.until(`native.callFocusState().then(s=>!s.fullscreen&&!s.engaged&&!s.restoring&&!document.querySelector('.call.focus-video'))`,15000);
  assert.deepEqual((await a.ev(`native.callFocusState()`)).bounds,oldFocusWindow.bounds);
  await rclick(a,'.call video.remote');await a.until(`native.callFocusState().then(s=>s.fullscreen&&s.engaged)`);
  for(const type of ['keyDown','keyUp'])await a.cdp('Input.dispatchKeyEvent',{type,key:'Escape',code:'Escape',windowsVirtualKeyCode:27,nativeVirtualKeyCode:27});
  await a.until(`native.callFocusState().then(s=>!s.fullscreen&&!s.engaged&&!s.restoring)`);
  assert.deepEqual((await a.ev(`native.callFocusState()`)).bounds,oldFocusWindow.bounds);
  // Настоящее сворачивание BrowserWindow: видео собеседника переиспользуется без второй аудиодорожки.
  try{
  await a.ev(`window.__callPc=__bag.calls.pc;window.__audioCount=document.querySelectorAll('audio').length;native.minimizeCallWindow()`);
  await a.until(`native.callWindowState().then(s=>s.enabled&&s.hidden)`,15000);
  const pip=await a.until(`(async()=>{const a=await native.callPipState();if(!a.open||!a.visible||!a.top)return false;await new Promise(r=>setTimeout(r,200));const b=await native.callPipState();return b.open&&b.visible&&b.top?b:false})()`,15000);
  assert.equal(pip.top,true);assert.ok(pip.bounds.width>=220&&pip.bounds.height>=132);
  await a.until(`(()=>{const w=window.open('','bag-cam-auto');const v=w?.document.querySelector('video');return v?.videoWidth>0&&v.muted&&v.srcObject.getTracks().length===1&&v.srcObject.getVideoTracks()[0].id===__bag.calls.remote.getVideoTracks()[0].id&&!w.document.querySelector('button,audio')})()`,15000);
  assert.equal(await a.ev(`__bag.calls.pc===__callPc&&document.querySelectorAll('audio').length===__audioCount`),true);
  await a.ev(`native.moveCallPip(${pip.bounds.x-50},${pip.bounds.y-40})`);
  await a.until(`native.callPipState().then(s=>s.open&&s.top&&(s.bounds.x!==${pip.bounds.x}||s.bounds.y!==${pip.bounds.y}))`);
  await a.ev(`native.show()`);
  await a.until(`native.callPipState().then(s=>!s.open)`);
  await a.until(`document.querySelector('.call video.remote').videoWidth>0&&__bag.calls.pc===__callPc`);
  }catch(error){
    console.log('PiP fixture state',await a.ev(`Promise.all([native.callWindowState(),native.callPipState()])`).catch(()=>null));
    await a.ev(`native.show();__bag.calls.hangUp()`).catch(()=>{});
    await b.until(`!document.querySelector('.call')`,10000).catch(()=>{});
    throw error;
  }
  // выключение микрофона
  await a.ev(`document.querySelector('.call .cbtn[title="Микрофон"]').click()`);
  await a.until(`document.querySelector('.call .cbtn[title="Микрофон"]').classList.contains('off')`);
  // показ экрана со звуком системы с выбором из списка
  // панель: только нужные кнопки + шестерёнка слева; остальное в её меню; плашки-подложки нет
  assert.equal(await a.ev(`[...document.querySelectorAll('.call .ctl > button')].filter(b=>getComputedStyle(b).display!=='none').map(b=>b.title).join('|')`), 'Ещё|Микрофон|Камера|Чат|Завершить');
  assert.equal(await a.ev(`getComputedStyle(document.querySelector('.call .ctl'),'::before').display`), 'none');
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click()`);
  await a.until(`!!document.querySelector('.moremenu .mi[title="Показать экран"]')`);
  // правая кнопка по видео собеседника открывает настройки звука и изображения
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click()`);
  await a.until(`!document.querySelector('.moremenu')`);
  await a.ev(`document.querySelector('.call video.remote').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:300,clientY:300}))`);
  await a.until(`!!document.querySelector('.cm') && /Яркость/.test(document.querySelector('.cm').textContent) && /Голос собеседника/.test(document.querySelector('.cm').textContent)`);
  await a.ev(`(()=>{const r=document.querySelector('.cm input[type=range]');r.value=70;r.dispatchEvent(new Event('input'));})()`);
  await a.ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}));document.querySelector('.cm')?.remove();`);
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click()`);
  await a.ev(`document.querySelector('.moremenu .mi[title="Показать экран"]').click()`);
  await a.until(`!!document.querySelector('.shot')`);
  await a.ev(`[...document.querySelectorAll('.dlg .btn.primary')].pop().click()`);
  await a.until(`/Вы показываете экран/.test(document.querySelector('.call .share-badge')?.textContent||'') && getComputedStyle(document.querySelector('.call .share-badge')).display!=='none'`, 20000);
  await b.until(`document.querySelector('.call.sharing-view')`, 15000);
  assert.equal(await a.ev(`document.querySelector('.call video.remote').srcObject===null`),true,'кадр собеседника не должен попасть в захват своего экрана');
  // Both real peer video feeds arrive through the same encrypted call, neither is the local preview.
  await b.until(`(()=>{const c=document.querySelector('.call'),big=c.querySelector('video.remote'),small=c.querySelector('.pip video');return c.dataset.mainRole==='screen'&&c.dataset.secondaryRole==='camera'&&big.videoWidth>0&&small.videoWidth>0&&big.srcObject.getVideoTracks()[0].id!==small.srcObject.getVideoTracks()[0].id&&__bag.calls.remoteVideoRole(big.srcObject.getVideoTracks()[0])==='screen'&&__bag.calls.remoteVideoRole(small.srcObject.getVideoTracks()[0])==='camera';})()`,20000);
  assert.equal(await a.ev(`__bag.calls.cameraTx.sender===__cameraSender&&__cameraSender.track===__cameraTrack&&__bag.calls.shareTx.sender.track!==__cameraTrack&&__cameraTrack.enabled`),true);
  assert.equal(await b.ev(`document.querySelector('.call .feed-label').textContent+'|'+document.querySelector('.call .pip .lbl').textContent`),'Экран собеседника|Камера собеседника');
  await rclick(b,'.call .pip');
  await b.until(`document.querySelector('.call').dataset.mainRole==='camera'&&document.querySelector('.call').dataset.secondaryRole==='screen'`);
  assert.equal(await b.ev(`document.querySelector('.call .feed-label').textContent+'|'+document.querySelector('.call .pip .lbl').textContent`),'Камера собеседника|Экран собеседника');
  await rclick(b,'.call .pip');
  await b.until(`document.querySelector('.call').dataset.mainRole==='screen'`);
  // Real independent presentation windows: same encrypted owner, no extra audio/PC.
  await b.ev(`window.__windowPc=__bag.calls.pc;window.__windowClient=__bag.client;window.__windowAudio=document.querySelectorAll('audio').length;`);
  await rclick(b,'.call .grid-b');
  await b.until(`(()=>{const c=document.querySelector('.call');if(!c.classList.contains('grid-view'))return false;const a=[...c.querySelectorAll('video.remote,.pip,.self-pip')].map(x=>x.getBoundingClientRect());return a.every(r=>r.width>0&&r.height>0)&&a.every((r,i)=>a.every((s,j)=>i===j||r.right<=s.left+1||s.right<=r.left+1||r.bottom<=s.top+1||s.bottom<=r.top+1))})()`);
  await rclick(b,'.call .grid-b');
  await b.until(`!document.querySelector('.call').classList.contains('grid-view')`);
  // Dragging a miniature must not swap feeds; normalized position stays in stage.
  const pos=await b.ev(`(()=>{const p=document.querySelector('.call .pip').getBoundingClientRect();return {x:p.x+p.width/2,y:p.y+p.height/2}})()`);
  await b.cdp('Input.dispatchMouseEvent',{type:'mousePressed',x:pos.x,y:pos.y,button:'left',buttons:1,clickCount:1});
  await b.cdp('Input.dispatchMouseEvent',{type:'mouseMoved',x:Math.max(20,pos.x-140),y:Math.max(110,pos.y-85),button:'left',buttons:1});
  await b.cdp('Input.dispatchMouseEvent',{type:'mouseReleased',x:Math.max(20,pos.x-140),y:Math.max(110,pos.y-85),button:'left',buttons:0,clickCount:1});
  await b.until(`document.querySelector('.call .pip').classList.contains('float-moved')&&document.querySelector('.call').dataset.mainRole==='screen'`);
  await rclick(b,'.call .pip [data-window-action="pop"]');
  await b.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-cam-remote'&&w.visible&&!w.top))`);
  await b.until(`(()=>{const w=window.open('','bag-cam-remote'),v=w?.document.querySelector('video');return v?.videoWidth>0&&v.muted&&v.srcObject.getTracks().length===1&&__bag.calls.remoteVideoRole(__bag.calls.remote.getVideoTracks().find(t=>t.id===v.srcObject.getVideoTracks()[0].id))==='camera'})()`);
  await rclick(b,'.call .main-tile-tools [data-window-action="pop"]');
  await b.until(`native.callWindowsState().then(ws=>ws.filter(w=>w.name==='bag-cam-remote'||w.name==='bag-cam-screen').length===2)`);
  await b.until(`(()=>{const w=window.open('','bag-cam-screen'),v=w?.document.querySelector('video');return v?.videoWidth>0&&v.muted&&v.srcObject.getTracks().length===1&&__bag.calls.remoteVideoRole(__bag.calls.remote.getVideoTracks().find(t=>t.id===v.srcObject.getVideoTracks()[0].id))==='screen'})()`);
  assert.equal(await b.ev(`__bag.calls.pc===__windowPc&&__bag.client===__windowClient&&document.querySelectorAll('audio').length===__windowAudio&&__bag.calls.s.enc`),true);
  await b.ev(`window.open('','bag-cam-screen').document.querySelector('button[aria-label="Поверх окон"]').click()`);
  await b.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-cam-screen'&&w.top))`);
  await b.ev(`window.open('','bag-cam-remote').close()`);
  await b.until(`native.callWindowsState().then(ws=>!ws.some(w=>w.name==='bag-cam-remote')&&document.querySelector('.call').dataset.mainRole==='camera')`);
  await rclick(b,'.call [data-return-role="screen"]');
  await b.until(`document.querySelector('.call').dataset.mainRole==='screen'&&document.querySelector('.call').dataset.secondaryRole==='camera'&&native.callWindowsState().then(ws=>!ws.some(w=>w.name==='bag-cam-screen'))`);
  await rclick(b,'.call .pip [data-window-action="min"]');
  await b.until(`document.querySelector('.call').dataset.secondaryRole===''&&!!document.querySelector('.call [data-return-role="remote"]')`);
  await rclick(b,'.call [data-return-role="remote"]');
  await b.until(`document.querySelector('.call').dataset.secondaryRole==='camera'`);
  await rclick(b,'.call .pip [data-window-action="off"]');
  await b.until(`document.querySelector('.call').dataset.secondaryRole===''&&!!document.querySelector('.call [data-return-role="remote"]')`);
  // Keyboard-accessible restore, not a new camera permission or new call.
  await b.ev(`native.show()`);
  await b.until(`document.hasFocus()`);
  await b.ev(`document.querySelector('.call [data-return-role="remote"]').focus()`);
  await b.until(`document.activeElement===document.querySelector('.call [data-return-role="remote"]')`);
  for(const type of ['keyDown','keyUp'])await b.cdp('Input.dispatchKeyEvent',{type,key:'Enter',code:'Enter',windowsVirtualKeyCode:13,nativeVirtualKeyCode:13});
  await b.until(`document.querySelector('.call').dataset.secondaryRole==='camera'&&__bag.calls.pc===__windowPc`);
  assert.equal(await a.ev(`__cameraTrack.enabled&&__bag.calls.shareTx.sender.track.readyState==='live'`),true);
  // Immersive screen mode keeps the two remote feeds plus an optional, separately closeable self preview.
  const beforePeerFull=await b.ev(`native.callFocusState()`);
  await rclick(b,'.call video.remote');
  await b.until(`native.callFocusState().then(s=>s.fullscreen&&s.engaged&&document.querySelector('.call.focus-video')?.dataset.mainRole==='screen'&&document.querySelector('.call').dataset.secondaryRole==='camera'&&getComputedStyle(document.querySelector('.call .self-pip')).display!=='none'&&document.querySelector('.call .self-pip video').videoWidth>0)`,15000);
  assert.equal(await b.ev(`getComputedStyle(document.querySelector('.call .ctl')).display==='none'&&getComputedStyle(document.querySelector('.call .top')).display==='none'&&getComputedStyle(document.querySelector('.call .pip')).display!=='none'`),true);
  await rclick(b,'.call .pip');
  await b.until(`document.querySelector('.call.focus-video')?.dataset.mainRole==='camera'&&document.querySelector('.call').dataset.secondaryRole==='screen'`);
  assert.equal(await b.ev(`native.callFocusState().then(s=>s.fullscreen&&s.engaged)`),true);
  await rclick(b,'.call .self-pip .self-close');
  await b.until(`getComputedStyle(document.querySelector('.call .self-pip')).display==='none'`);
  assert.equal(await b.ev(`__bag.calls.s.camOn&&__bag.calls.cam.enabled&&__bag.calls.cameraTx.sender.track===__bag.calls.cam&&native.callFocusState().then(s=>s.engaged)`),true);
  await b.ev(`document.querySelector('.call video.remote').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:250,clientY:250}))`);
  await b.until(`[...document.querySelectorAll('.cm button')].some(x=>x.textContent.includes('Показать моё видео'))`);
  await b.ev(`[...document.querySelectorAll('.cm button')].find(x=>x.textContent.includes('Показать моё видео')).click()`);
  await b.until(`getComputedStyle(document.querySelector('.call .self-pip')).display!=='none'`);
  await rclick(b,'.call .pip');
  await b.until(`document.querySelector('.call.focus-video')?.dataset.mainRole==='screen'`);
  await rclick(b,'.call video.remote');
  await b.until(`native.callFocusState().then(s=>!s.fullscreen&&!s.engaged&&!s.restoring&&!document.querySelector('.call.focus-video'))`);
  assert.deepEqual((await b.ev(`native.callFocusState()`)).bounds,beforePeerFull.bounds);
  // The receiver's native floating window follows the remote camera, never the shared screen.
  await b.ev(`native.minimizeCallWindow()`);
  await b.until(`native.callPipState().then(s=>s.open&&s.visible&&s.top)`,15000);
  await b.until(`(()=>{const w=window.open('','bag-cam-auto');const v=w?.document.querySelector('video');return v?.videoWidth>0&&__bag.calls.remoteVideoRole(__bag.calls.remote.getVideoTracks().find(t=>t.id===v.srcObject.getVideoTracks()[0].id))==='camera'})()`,15000);
  await b.ev(`native.show()`);await b.until(`native.callPipState().then(s=>!s.open)`);
  // Camera toggle while sharing sends no replacement of the screen or microphone track.
  await a.ev(`window.__screenTrack=__bag.calls.shareTx.sender.track;document.querySelector('.call .cbtn[title="Камера"]').click()`);
  await b.until(`!__bag.calls.s.peerCamOn&&document.querySelector('.call').dataset.mainRole==='screen'&&document.querySelector('.call').dataset.secondaryRole===''`);
  assert.equal(await a.ev(`__bag.calls.s.sharing&&__bag.calls.shareTx.sender.track===__screenTrack&&!__cameraTrack.enabled&&__bag.calls.mic.enabled===false`),true);
  await a.ev(`document.querySelector('.call .cbtn[title="Камера"]').click()`);
  await b.until(`__bag.calls.s.peerCamOn&&document.querySelector('.call').dataset.mainRole==='screen'&&document.querySelector('.call').dataset.secondaryRole==='camera'`);
  assert.equal(await a.ev(`__bag.calls.s.enc&&__bag.calls.xStats().enc>0`),true);
  assert.equal(await b.ev(`__bag.calls.s.enc&&__bag.calls.xStats().dec>0`),true);

  await a.ev(`(document.querySelector('.call .cbtn[title="Ещё"]').click(), document.querySelector('.moremenu .mi[title="Остановить показ экрана"]').click())`);
  await b.until(`!document.querySelector('.call.sharing-view')`, 15000);
  await a.until(`document.querySelector('.call video.remote').srcObject===__bag.calls.remoteVideoStream('camera')&&__bag.calls.shareTx.sender.track===null&&__cameraSender.track===__cameraTrack`);
  // Синтетический звук вместо недоступного Linux WASAPI: настоящий WebAudio, WebRTC, E2EE и интерфейс выбора экрана.
  await a.ev(`(()=>{const c=__bag.calls, env=c.env, oldNative=env.native, oldMedia=env.mediaDevices;
    window.__shareOriginal={oldNative,oldMedia};
    const ac=new AudioContext(), osc=ac.createOscillator(), dst=ac.createMediaStreamDestination();
    osc.frequency.value=880; osc.connect(dst); osc.start(); ac.resume(); window.__shareTone={ac,osc};
    env.native={...oldNative, chooseScreen:async(id)=>{await oldNative.chooseScreen(id,false);return {audioAllowed:true,excluded:true};}};
    env.mediaDevices={getDisplayMedia:async(constraints)=>{const video=await oldMedia.getDisplayMedia({video:constraints.video,audio:false});const t=dst.stream.getAudioTracks()[0];t.getSettings=()=>({restrictOwnAudio:true});return new MediaStream([...video.getVideoTracks(),t]);}};
  })()`);
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click();document.querySelector('.moremenu .mi[title="Показать экран"]').click()`);
  await a.until(`!!document.querySelector('.shot')`);
  await a.ev(`[...document.querySelectorAll('.dlg .btn.primary')].pop().click()`);
  await a.until(`__bag.calls.s.shareAudio && !document.querySelector('.share-badge input').disabled`, 20000);
  await b.until(`__bag.calls.remote.getAudioTracks().some(t=>__bag.calls.remoteAudioRole(t)==='sys' && !t.muted)`,20000);
  await b.ev(`(()=>{const c=__bag.calls,t=c.remote.getAudioTracks().find(t=>c.remoteAudioRole(t)==='sys'),ac=new AudioContext(),n=ac.createAnalyser();ac.createMediaStreamSource(new MediaStream([t])).connect(n);ac.resume();window.__shareMeter={ac,n};window.__shareRms=()=>{const x=new Float32Array(n.fftSize);n.getFloatTimeDomainData(x);return Math.sqrt(x.reduce((s,v)=>s+v*v,0)/x.length)}})()`);
  await b.until(`__shareRms()>0.05`,20000);
  await b.until(`document.querySelector('.call').dataset.mainRole==='screen'&&document.querySelector('.call').dataset.secondaryRole==='camera'`);
  await a.ev(`(()=>{const r=document.querySelector('.share-badge input');r.value=0;r.dispatchEvent(new Event('input',{bubbles:true}))})()`);
  await b.until(`__shareRms()<0.005`,15000);
  assert.equal(await a.ev(`__bag.calls.mic.enabled`),false);
  await a.ev(`(()=>{const r=document.querySelector('.share-badge input');r.value=100;r.dispatchEvent(new Event('input',{bubbles:true}))})()`);
  await b.until(`__shareRms()>0.05`,15000);
  await a.ev(`(document.querySelector('.call .cbtn[title="Ещё"]').click(), document.querySelector('.moremenu .mi[title="Остановить показ экрана"]').click())`);
  await a.until(`!__bag.calls.s.sharing && !__bag.calls.sysAudio && !__bag.calls.sysSender.track`);
  await b.until(`!document.querySelector('.call.sharing-view')`);
  await a.ev(`__shareTone.osc.stop();__shareTone.ac.close();__bag.calls.env.native=__shareOriginal.oldNative;__bag.calls.env.mediaDevices=__shareOriginal.oldMedia;`);
  await b.ev(`__shareMeter.ac.close()`);
  // Windows 10 with two distinct endpoints, simulated OS only: real screen capture, media tracks and call UI.
  // The fake explicit sink routes into a WebAudio destination (no real speaker / no fake claim of native WASAPI coverage).
  await a.ev(`(()=>{const c=__bag.calls,oldNative=__bag.native,oldEnvNative=c.env.native,oldMedia=c.env.mediaDevices,OldAC=window.AudioContext,md=navigator.mediaDevices,enumerate=md.enumerateDevices;
    const ac=new OldAC(),osc=ac.createOscillator(),dst=ac.createMediaStreamDestination();osc.frequency.value=660;osc.connect(dst);osc.start();ac.resume();
    const t=dst.stream.getAudioTracks()[0];t.getSettings=()=>({restrictOwnAudio:false});
    const devices=[{deviceId:'default',groupId:'speakers',label:'Default speakers'},{deviceId:'real-speakers',groupId:'speakers',label:'Speakers'},{deviceId:'real-headphones',groupId:'headphones',label:'USB Headphones'}].map(x=>({...x,kind:'audiooutput'}));
    class SimSink extends EventTarget { constructor(opts){super();this.ac=new OldAC();this.destination=this.ac.createMediaStreamDestination();this.sinkId=opts.sinkId;}get state(){return this.ac.state;} async setSinkId(id){this.sinkId=id;}resume(){return this.ac.resume();}close(){return this.ac.close();}createMediaStreamSource(st){return this.ac.createMediaStreamSource(st);}createGain(){return this.ac.createGain();} }
    window.__win10={oldNative,oldEnvNative,oldMedia,OldAC,enumerate,ac,osc,t,verified:false};
    window.AudioContext=SimSink;md.enumerateDevices=async()=>devices;
    __bag.native={...oldNative,screenAudioCapability:async()=>({mode:'endpoint'})};
    c.env.native={...oldEnvNative,screenAudioCapability:async()=>({mode:'endpoint'}),chooseScreen:async(id,audio,verified)=>{window.__win10.verified=verified;await oldEnvNative.chooseScreen(id,false);return {audioAllowed:!!verified,endpoint:!!verified};}};
    c.env.mediaDevices={getDisplayMedia:async(constraints)=>{window.__win10.constraints=constraints;const video=await oldMedia.getDisplayMedia({video:constraints.video,audio:false});return new MediaStream([...video.getVideoTracks(),t]);}};
  })()`);
  await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click();document.querySelector('.moremenu .mi[title="Показать экран"]').click()`);
  await a.until(`!!document.querySelector('.dlg select[aria-label="Устройство для голоса собеседника"]')`);
  assert.equal(await a.ev(`[...document.querySelector('.dlg select[aria-label="Устройство для голоса собеседника"]').options].map(o=>o.value).join('|')`),'|real-headphones');
  await a.ev(`(()=>{const sel=document.querySelector('.dlg select[aria-label="Устройство для голоса собеседника"]');sel.value='real-headphones';sel.dispatchEvent(new Event('change',{bubbles:true}));[...document.querySelectorAll('.dlg .btn.primary')].pop().click();})()`);
  await a.until(`__bag.calls.s.shareAudio&&__bag.calls.screenAudioRoute&&__win10.verified&&__win10.constraints.audio.restrictOwnAudio===false`,20000);
  assert.equal(await a.ev(`[...document.querySelectorAll('audio')].every(x=>x.muted&&x.paused)&&__bag.calls.mic.enabled===false`),true);
  await b.until(`__bag.calls.remote.getAudioTracks().some(t=>__bag.calls.remoteAudioRole(t)==='sys'&&!t.muted)`,20000);
  await b.ev(`(()=>{const c=__bag.calls,t=c.remote.getAudioTracks().find(t=>c.remoteAudioRole(t)==='sys'),ac=new AudioContext(),n=ac.createAnalyser();ac.createMediaStreamSource(new MediaStream([t])).connect(n);ac.resume();window.__shareMeter={ac,n};window.__shareRms=()=>{const x=new Float32Array(n.fftSize);n.getFloatTimeDomainData(x);return Math.sqrt(x.reduce((s,v)=>s+v*v,0)/x.length)}})()`);
  await b.until(`__shareRms()>0.05`,20000);
  await a.ev(`navigator.mediaDevices.dispatchEvent(new Event('devicechange'))`);
  await a.until(`__bag.calls.s.sharing&&!__bag.calls.s.shareAudio&&!__bag.calls.screenAudioRoute&&__win10.t.readyState==='ended'&&[...document.querySelectorAll('audio')].every(x=>!x.muted)`,10000);
  await b.until(`__shareRms()<0.005`,15000);
  await a.ev(`(document.querySelector('.call .cbtn[title="Ещё"]').click(),document.querySelector('.moremenu .mi[title="Остановить показ экрана"]').click())`);
  await a.until(`!__bag.calls.s.sharing`);
  await a.ev(`(()=>{const t=__win10,c=__bag.calls;t.osc.stop();t.ac.close();__bag.native=t.oldNative;c.env.native=t.oldEnvNative;c.env.mediaDevices=t.oldMedia;window.AudioContext=t.OldAC;navigator.mediaDevices.enumerateDevices=t.enumerate;})()`);
  await b.ev(`__shareMeter.ac.close()`);
  await rclick(b,'.call .main-tile-tools [data-window-action="pop"]');
  await b.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-cam-remote'))`);
  const beforeHangup=await a.ev(`native.callFocusState()`);
  await rclick(a,'.call video.remote');await a.until(`native.callFocusState().then(s=>s.fullscreen&&s.engaged)`);
  await b.ev(`document.querySelector('.call .cbtn[title="Завершить"]').click()`);
  await a.until(`!document.querySelector('.call')&&native.callFocusState().then(s=>!s.fullscreen&&!s.engaged&&!s.restoring)`);
  await b.until(`!document.querySelector('.call')&&native.callWindowsState().then(ws=>ws.length===0)`,10000);
  assert.deepEqual((await a.ev(`native.callFocusState()`)).bounds,beforeHangup.bounds);

});

// настоящий щелчок мыши по центру элемента (программный .click() обходит mousedown и скрывает ошибки меню)
async function rclick(x, sel) {
  const r = JSON.parse(await x.ev(`(()=>{const e=document.querySelector(${JSON.stringify(sel)});if(!e)return 'null';const r=e.getBoundingClientRect();return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2,w:r.width,h:r.height})})()`));
  assert.ok(r && r.w > 0 && r.h > 0, 'элемент не виден: ' + sel);
  for (const [type, buttons] of [['mouseMoved', 0], ['mousePressed', 1], ['mouseReleased', 0]]) await x.cdp('Input.dispatchMouseEvent', { type, x: r.x, y: r.y, button: 'left', buttons, clickCount: 1 });
}

test('скрепка в чате: пункты меню срабатывают при настоящем щелчке мыши', async () => {
  const [a] = apps;
  await a.until(`!!document.querySelector('.composer .ibtn[title="Прикрепить"]')`);
  const n0 = await a.ev(`document.querySelectorAll('.msg').length`);
  await rclick(a, '.composer .ibtn[title="Прикрепить"]');
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`document.querySelector('.menu button:nth-child(5)').textContent`); // «Событие»/«Опрос» — любой пункт должен открыть окно
  const label = await a.ev(`[...document.querySelectorAll('.menu button')].map(b=>b.textContent).join('|')`);
  assert.match(label, /Фото.*Файл.*Музыка.*Опрос/);
  const idx = (await a.ev(`[...document.querySelectorAll('.menu button')].findIndex(b=>/Опрос/.test(b.textContent))`)) + 1;
  await rclick(a, `.menu button:nth-child(${idx})`);
  await a.until(`!document.querySelector('.menu') && !!document.querySelector('.dlg')`, 5000);
  await a.ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}));document.querySelectorAll('.ov').forEach(e=>e.remove())`);
  assert.equal(await a.ev(`document.querySelectorAll('.msg').length`), n0);
});

test('чат во время звонка: колонка сжимается влево, рядом открывается полноценный чат со вложениями', async () => {
  const [a, b] = apps;
  await a.ev(`document.querySelector('.chat-h .ibtn[title="Видеозвонок"]').click()`);
  await b.until(`!!document.querySelector('.incoming')`, 15000);
  await b.ev(`[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()`);
  for (const x of [a, b]) await x.until(`!!document.querySelector('.call') && /\\d\\d:\\d\\d/.test(document.querySelector('.call .top span')?.textContent||'')`, 30000);
  const cw = (x) => x.ev(`(()=>{const q=(s)=>document.querySelector(s)?.getBoundingClientRect();const s=q('.side'),c=q('.chat'),k=q('.call')||{left:0,width:0};return JSON.stringify({side:Math.round(s.width),chat:Math.round(c.width),chatL:Math.round(c.left),callL:Math.round(k.left),callW:Math.round(k.width),vw:innerWidth})})()`).then(JSON.parse);
  const before = await cw(a);
  assert.equal(before.callL, 0, 'без чата звонок на весь экран');
  // открыть чат настоящим щелчком
  await rclick(a, '.call .cbtn[title="Чат"]');
  await a.until(`document.querySelector('.app').classList.contains('callchat') && document.querySelector('.call').classList.contains('with-chat')`, 5000);
  await a.until(`!!document.querySelector('.chat .composer textarea') && document.querySelector('.chat-h b')?.textContent==='Боб'`, 5000);
  const open = await cw(a);
  assert.ok(open.side < 100, 'колонка чатов должна сжаться: ' + open.side);
  assert.ok(open.chat >= 290, 'чат должен быть полноценным по ширине: ' + open.chat);
  assert.ok(open.callL >= open.side + open.chat, 'звонок должен быть справа от чата: ' + JSON.stringify(open));
  assert.ok(open.callW >= 300, 'звонок остаётся виден: ' + open.callW);
  assert.ok(!/false|undefined|null/.test(await a.ev(`document.querySelector('.chat-h').textContent`)), 'в шапке чата не должно быть служебных слов');
  // в узкой колонке нет текста и поиска, только аватарки
  assert.equal(await a.ev(`getComputedStyle(document.querySelector('.side .search')).display`), 'none');
  assert.equal(await a.ev(`getComputedStyle(document.querySelector('.side .chat-i .grow')).display`), 'none');
  assert.ok(await a.ev(`!!document.querySelector('.side .chat-i .avatar')`));
  // полный набор элементов: ответ/вложения/голос/отправка позже
  for (const t of ['Прикрепить', 'Голосовое сообщение', 'Отправить', 'Отправить позже']) assert.ok(await a.ev(`!!document.querySelector('.chat .composer [title="${t}"]')`), 'нет кнопки ' + t);
  // сообщение уходит собеседнику и появляется у него
  await a.ev(`(()=>{const t=document.querySelector('.chat .composer textarea');t.focus();t.value='Сообщение из чата во время звонка';t.dispatchEvent(new Event('input',{bubbles:true}));t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`);
  await a.until(`[...document.querySelectorAll('.chat .msg .txt')].some(e=>e.textContent.includes('во время звонка'))`, 5000);
  await b.until(`document.querySelector('.cbtn.chatb')?.dataset.n==='1'`, 8000); // у собеседника — счётчик непрочитанного на кнопке «Чат»
  // меню скрепки внутри звонка: пункты кликабельны и окно опроса видно поверх звонка
  await rclick(a, '.chat .composer .ibtn[title="Прикрепить"]');
  await a.until(`!!document.querySelector('.menu')`);
  const idx = (await a.ev(`[...document.querySelectorAll('.menu button')].findIndex(b=>/Опрос/.test(b.textContent))`)) + 1;
  await rclick(a, `.menu button:nth-child(${idx})`);
  await a.until(`!!document.querySelector('.ov .dlg')`, 5000);
  assert.equal(await a.ev(`(()=>{const o=document.querySelector('.ov');return Number(getComputedStyle(o).zIndex)>Number(getComputedStyle(document.querySelector('.call')).zIndex)})()`), true, 'окно должно быть поверх звонка');
  await a.ev(`document.querySelectorAll('.ov').forEach(e=>e.remove())`);
  // File chosen during a call is reviewed first and only sent on explicit confirmation.
  await a.ev(`(()=>{const i=document.querySelector('.chat input[type=file]');const dt=new DataTransfer();dt.items.add(new File(['hello'],'в-звонке.txt',{type:'text/plain'}));i.files=dt.files;i.dispatchEvent(new Event('change',{bubbles:true}));})()`);
  // Inspection is asynchronous: existence alone is not a clickable Send.
  // Also insist on the real hit target rather than firing a DOM click.
  await a.until(`(()=>{const b=document.querySelector('.bag-media-stage [title="Отправить медиа"]');return b&&!b.disabled})()`);
  // Space belongs to the actual media review dialog, not push-to-talk.
  await a.ev(`native.show();__bag.prefs.ptt=true;__bag.calls.setTalking(false);document.querySelector('.bag-media-stage .bag-media-panel').focus()`);
  await a.until(`document.hasFocus()&&document.activeElement===document.querySelector('.bag-media-stage .bag-media-panel')&&!__bag.calls.mic.enabled`);
  await a.cdp('Input.dispatchKeyEvent',{type:'keyDown',key:' ',code:'Space',windowsVirtualKeyCode:32,nativeVirtualKeyCode:32});
  assert.equal(await a.ev(`!__bag.calls.talking&&!__bag.calls.mic.enabled`),true);
  await a.cdp('Input.dispatchKeyEvent',{type:'keyUp',key:' ',code:'Space',windowsVirtualKeyCode:32,nativeVirtualKeyCode:32});
  await a.ev(`__bag.prefs.ptt=false;__bag.calls.setTalking(false)`);
  const hit=await a.ev(`(()=>{const b=document.querySelector('.bag-media-stage [title="Отправить медиа"]'),r=b.getBoundingClientRect(),e=document.elementFromPoint(r.left+r.width/2,r.top+r.height/2),o=b.closest('.bag-media-overlay'),call=document.querySelector('.call');return {actual:!!e&&b.contains(e),rect:[r.left,r.top,r.right,r.bottom],viewport:[innerWidth,innerHeight],target:e?.className||'',above:Number(getComputedStyle(o).zIndex)>Number(getComputedStyle(call).zIndex)}})()`);
  assert.ok(hit.actual&&hit.above, 'Send must be a real visible target above the call: '+JSON.stringify(hit));
  await rclick(a,'.bag-media-stage [title="Отправить медиа"]');
  try {
    await a.until(`!document.querySelector('.bag-media-stage') && __bag.client.state.messages.ui_bob?.some(m=>m.att?.name==='в-звонке.txt') && [...document.querySelectorAll('.chat .msg')].some(e=>e.textContent.includes('в-звонке.txt'))`, 15000);
    await b.until(`__bag.client.state.messages.ui_alice?.some(m=>m.att?.name==='в-звонке.txt'&&m.att.kind==='file')`,15000);
  } catch(e) {
    console.log('Call media stage:',await a.ev(`JSON.stringify({stage:document.querySelector('.bag-stage-status')?.textContent,peer:__bag.openChat,busy:__bag.calls.busy,files:__bag.client.state.messages.ui_bob?.filter(m=>m.att).map(m=>({name:m.att.name,status:m.status,kind:m.att.kind}))})`));
    throw e;
  }
  assert.equal(await a.ev(`!!document.querySelector('.call.with-chat')&&__bag.calls.busy`),true,'Sending a file must not end the call');
  assert.equal(await b.ev(`!!document.querySelector('.call')&&__bag.calls.busy`),true,'Recipient call must remain active');
  // Esc в поле чата не сворачивает звонок
  await a.ev(`document.querySelector('.chat .composer textarea').dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  assert.equal(await a.ev(`document.querySelector('.call').classList.contains('min')`), false);
  // звонок можно свернуть — раскладка возвращается, при возврате чат снова на месте
  await a.ev(`document.querySelector('.call .ibtn[title^="Свернуть"]').click()`);
  await a.until(`!document.querySelector('.app').classList.contains('callchat')`, 3000);
  assert.ok((await cw(a)).side > 300, 'после сворачивания колонка обычная');
  await a.ev(`document.querySelector('.callbar').click()`);
  await a.until(`document.querySelector('.app').classList.contains('callchat')`, 3000);
  // закрыть чат повторным щелчком по «Чат»
  await rclick(a, '.call .cbtn[title="Чат"]');
  await a.until(`!document.querySelector('.app').classList.contains('callchat') && !document.querySelector('.call').classList.contains('with-chat')`, 3000);
  const closed = await cw(a);
  assert.equal(closed.callL, 0); assert.ok(closed.side > 300);
  // завершение звонка при открытом чате возвращает обычную раскладку
  await rclick(a, '.call .cbtn[title="Чат"]');
  await a.until(`document.querySelector('.app').classList.contains('callchat')`, 3000);
  await rclick(a, '.call .cbtn[title="Завершить"]');
  await a.until(`!document.querySelector('.call') && !document.querySelector('.app').classList.contains('callchat')`, 5000);
  assert.ok((await cw(a)).side > 300);
  await b.until(`!document.querySelector('.call')`, 10000);
});

test('поиск: по всем чатам, в чате, фильтры, переход к сообщению', async () => {
  const [a] = apps;
  await a.ev(`(()=>{const s=document.querySelector('.search input');s.value='Ответ';s.dispatchEvent(new Event('input'));})()`);
  await a.until(`document.querySelector('.sec')?.textContent==='Сообщения' && [...document.querySelectorAll('.chat-i mark')].length>0`);
  await a.ev(`[...document.querySelectorAll('.chat-i')].find(e=>e.querySelector('mark')).click()`);
  await a.until(`document.querySelector('.msg.flash') || document.querySelector('.msg mark') === null`);
  // поиск внутри чата (Ctrl+F), подсветка, счётчик
  await a.ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'f',ctrlKey:true,bubbles:true}))`).catch(()=>{});
  await a.ev(`window.dispatchEvent(new KeyboardEvent('keydown',{key:'f',ctrlKey:true,bubbles:true}))`);
  await a.until(`getComputedStyle(document.querySelector('.sbar')).display==='flex'`);
  await a.ev(`(()=>{const i=document.querySelector('.sbar input');i.value='привет';i.dispatchEvent(new Event('input'));})()`);
  await a.until(`document.querySelector('.msg .txt mark') && /1 из 1/.test(document.querySelector('.sbar .hint').textContent)`);
  // дата и фильтр «Ссылки» без совпадений
  await a.ev(`(()=>{const i=document.querySelector('.sbar input');i.value='сегодня';i.dispatchEvent(new Event('input'));})()`);
  await a.until(`document.querySelector('.sbar .hint').textContent==='к дате'`);
  await a.ev(`(()=>{const s=document.querySelector('.sbar select');s.value='link';s.dispatchEvent(new Event('change'));})()`);
  await a.until(`document.querySelector('.sbar .hint').textContent==='не найдено'`);
  await a.ev(`window.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await a.until(`getComputedStyle(document.querySelector('.sbar')).display==='none'`);
});

test('отправить позже и напоминание: планирование, список, срабатывание', async () => {
  const [a, b] = apps;
  await a.ev(`document.querySelector('.chat-i')?.click()`);
  await a.until(`!!document.querySelector('.composer textarea')`);
  await a.ev(`(()=>{const t=document.querySelector('.composer textarea');t.value='Отложенное сообщение';t.dispatchEvent(new Event('input'));document.querySelector('.composer .ibtn[title="Отправить позже"]').click();})()`);
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('Через час')).click()`);
  await a.until(`[...document.querySelectorAll('.chat-h .ibtn')].some(x=>x.title==='Отложенные и напоминания' && x.textContent.includes('1'))`);
  assert.equal(await a.ev(`document.querySelector('.composer textarea').value`), '');
  // у Боба сообщения пока нет
  assert.equal(await b.ev(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Отложенное сообщение')`), false);
  // время пришло
  await a.ev(`(()=>{__bag.client.state.sched.forEach(x=>x.at=Date.now()-1000);__bag.processDue();})()`);
  await b.until(`[...document.querySelectorAll('.msg .txt')].some(e=>e.textContent==='Отложенное сообщение')`, 15000);
  assert.equal(await a.ev(`(__bag.client.state.sched||[]).length`), 0);
  // напоминание о сообщении: меню → Напомнить… → список
  await a.ev(`document.querySelector('.msg .txt').closest('.msg').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,clientX:200,clientY:200}))`);
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('Напомнить')).click()`);
  await a.until(`[...document.querySelectorAll('.menu button')].some(x=>x.textContent.startsWith('Через 15 минут'))`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('Через 15 минут')).click()`);
  assert.equal(await a.ev(`__bag.client.state.rem.length`), 1);
  await a.ev(`(()=>{__bag.client.state.rem[0].at=Date.now()-1;__bag.processDue();})()`);
  assert.equal(await a.ev(`__bag.client.state.rem.length`), 0);
});

test('папки чатов: создание, «В папку…», фильтр, удаление', async () => {
  const [a] = apps;
  await a.ev(`(()=>{const q=document.querySelector('.search input');q.value='';q.dispatchEvent(new Event('input'));})()`);
  await a.ev(`(()=>{[...document.querySelectorAll('.fchip')].find(x=>x.title==='Новая папка').click();})()`);
  await a.until(`!!document.querySelector('.dlg input')`);
  await a.ev(`(()=>{const i=document.querySelector('.dlg input');i.value='Работа';[...document.querySelectorAll('.dlg .btn')].find(x=>x.textContent==='Сохранить').click();})()`);
  await a.until(`[...document.querySelectorAll('.fchip')].some(x=>x.textContent==='Работа' && x.classList.contains('on'))`);
  // в новой папке пока пусто
  assert.equal(await a.ev(`document.querySelectorAll('.chat-i').length`), 0);
  await a.ev(`[...document.querySelectorAll('.fchip')].find(x=>x.textContent==='Все').click()`);
  const peer = await a.ev(`(()=>{const k=Object.keys(__bag.client.state.chats).find(x=>x!==__bag.client.me);return k;})()`);
  await a.ev(`document.querySelector('.chat-i').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,clientX:100,clientY:100}))`);
  await a.until(`!!document.querySelector('.menu')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.startsWith('В папку')).click()`);
  await a.until(`[...document.querySelectorAll('.menu button')].some(x=>x.textContent==='Работа')`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent==='Работа').click()`);
  assert.ok(await a.ev(`!!__bag.client.state.chats[${JSON.stringify(peer)}].folder`));
  await a.ev(`[...document.querySelectorAll('.fchip')].find(x=>x.textContent==='Работа').click()`);
  await a.until(`document.querySelectorAll('.chat-i').length>=1`);
  // удаление папки возвращает чат в общий список
  await a.ev(`__bag.client.state.folders=[];__bag.client.changed()`);
  await a.until(`![...document.querySelectorAll('.fchip')].some(x=>x.textContent==='Работа')`);
  assert.equal(await a.ev(`document.querySelectorAll('.chat-i').length>=1`), true);
});

test('входящий звонок от незнакомого: карточка «Нет в ваших контактах» и добавление в контакты', async () => {
  const [a] = apps;
  await a.ev(`(()=>{const c=__bag.calls;c.s={incoming:true,phase:'ringing',peer:'zz_stranger',video:false};c.emit('session',c.s);})()`);
  await a.until(`!!document.querySelector('.incoming .stranger')`);
  const txt = await a.ev(`document.querySelector('.incoming .stranger').textContent`);
  assert.ok(txt.includes('Нет в ваших контактах') && txt.includes('@zz_stranger') && txt.includes('Раньше не писал'), txt);
  await a.ev(`document.querySelector('.incoming .stranger .btn').click()`);
  await a.until(`__bag.client.state.contacts.some(x=>x.id==='zz_stranger') && !document.querySelector('.incoming .stranger')`);
  // для своего контакта карточки нет
  assert.equal(await a.ev(`document.querySelectorAll('.incoming .stranger').length`), 0);
  await a.ev(`(()=>{const c=__bag.calls;c.s=null;c.emit('session',null);})()`);
});

test('голосовое: «Расшифровать» показывает текст (подставной движок) и сохраняет его в сообщении', async () => {
  const [a] = apps;
  const peer = await a.ev(`(()=>{const k=Object.keys(__bag.client.state.chats).find(x=>x!==__bag.client.me);return k;})()`);
  // сообщение с «голосовым»: короткая тишина в wav
  await a.ev(`(async()=>{
    const c=__bag.client, peer=${JSON.stringify(peer)};
    const n=1600, buf=new ArrayBuffer(44+n*2), v=new DataView(buf), w=(o,s)=>[...s].forEach((ch,i)=>v.setUint8(o+i,ch.charCodeAt(0)));
    w(0,'RIFF');v.setUint32(4,36+n*2,true);w(8,'WAVEfmt ');v.setUint32(16,16,true);v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,16000,true);v.setUint32(28,32000,true);v.setUint16(32,2,true);v.setUint16(34,16,true);w(36,'data');v.setUint32(40,n*2,true);
    let b64='';const u=new Uint8Array(buf);for(let i=0;i<u.length;i++)b64+=String.fromCharCode(u[i]);
    await c.sendMessage(peer,'',{att:{kind:'voice',name:'voice.wav',mime:'audio/wav',data:btoa(b64)}});
    __bag.stt.transcribe=async()=>'Привет, это проверка';
  })()`);
  await a.ev(`(()=>{const q=document.querySelector('.search input');q.value='';q.dispatchEvent(new Event('input'));})()`);
  await a.until(`!!document.querySelector('.chat-i')`);
  await a.ev(`document.querySelector('.chat-i').click()`);
  await a.until(`!!document.querySelector('.stt .stt-go')`, 10000);
  // модель «уже скачана»
  await a.ev(`__bag.stt.has=async()=>true`);
  await a.ev(`document.querySelector('.stt .stt-go').click()`);
  await a.until(`document.querySelector('.stt-t')?.textContent==='Привет, это проверка'`);
  assert.ok(await a.ev(`Object.values(__bag.client.state.messages).flat().some(m=>m.stt==='Привет, это проверка')`));
  await a.ev(`document.querySelector('.stt .stt-a').click()`);
  await a.until(`!!document.querySelector('.stt .stt-go')`);
});

test('движок Vosk загружается в изолированной странице (CSP, WebAssembly, worker); нет модели — ошибка, а не зависание', async () => {
  const [a] = apps;
  const r = await a.ev(`(async()=>{
    const viol=[]; document.addEventListener('securitypolicyviolation',(e)=>viol.push(e.violatedDirective+' '+e.blockedURI));
    const ping = await Promise.race([__bag.stt._probe({cmd:'ping'}), new Promise((r)=>setTimeout(()=>r({timeout:true}),15000))]);
    const bad = await Promise.race([__bag.stt._probe({cmd:'transcribe', pcm:new Float32Array(16000)}), new Promise((r)=>setTimeout(()=>r({timeout:true}),30000))]);
    __bag.stt._release();
    return JSON.stringify({ping,bad,viol,logs:__bag.stt.logs});
  })()`);
  console.log('vosk probe:', r);
  const o = JSON.parse(r);
  assert.deepEqual(o.viol, [], 'CSP заблокировал: ' + o.viol);
  assert.equal(o.ping.pong, true, 'движок не поднялся: ' + r);
  assert.ok(o.bad.error && !o.bad.timeout, 'без модели должна быть ошибка: ' + r);
});

test('модель из tar.gz нашей сборки распаковывается движком (проверка цепочки; настоящая модель в тесте недоступна)', async () => {
  const [a] = apps;
  const { execFileSync } = await import('node:child_process');
  const { mkdirSync, writeFileSync } = await import('node:fs');
  const root = join(a.dir, 'fake'); mkdirSync(join(root, 'model', 'am'), { recursive: true }); mkdirSync(join(root, 'model', 'conf'), { recursive: true });
  writeFileSync(join(root, 'model', 'am', 'final.mdl'), 'not a real model'); writeFileSync(join(root, 'model', 'conf', 'model.conf'), '--sample-frequency=16000\n');
  mkdirSync(join(a.dir, 'stt'), { recursive: true });
  execFileSync('tar', ['czf', join(a.dir, 'stt', 'vosk-ru-0.22.tar.gz'), '-C', root, 'model']);
  const r = await a.ev(`(async()=>{
    const bad = await Promise.race([__bag.stt._probe({cmd:'transcribe', pcm:new Float32Array(16000)}), new Promise((r)=>setTimeout(()=>r({timeout:true}),40000))]);
    __bag.stt._release();
    return JSON.stringify({bad,logs:__bag.stt.logs});
  })()`);
  console.log('vosk fake-model probe:', r);
  const o = JSON.parse(r);
  assert.ok(!o.bad.timeout, 'движок завис на подставной модели: ' + r);
  assert.ok(!/404/.test(o.bad.error || ''), 'файл модели не отдан движку: ' + r);
});

// ---------- аккаунт не должен сбрасываться при запуске ----------
async function restart(a) {
  const { dir } = a; a.kill(); await sleep(1500);
  const n = await launch(9400 + Math.floor(Math.random() * 400), dir); n.dir = dir; apps.push(n);
  return n;
}
const okFiles = async (dir) => { const { existsSync } = await import('node:fs'); return existsSync(join(dir, 'secret.bin')) && existsSync(join(dir, 'secret.rec')); };

test('перезапуск программы: аккаунт на месте, входить заново не нужно (секрет хранится в двух защищённых копиях)', async () => {
  const a = await newApp(11, 'Вера', 'ui_vera');
  await sleep(1500);
  assert.ok(await okFiles(a.dir), 'secret.bin и secret.rec должны быть записаны сразу после входа');
  const b = await restart(a);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_vera');
  assert.equal(await b.ev(`!!document.querySelector('.onb')`), false);
  await b.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);   // и тот же токен принят сервером
});

test('основной защищённый файл секрета испорчен: аккаунт берётся из защищённой резервной копии и файл чинится', async () => {
  const { writeFileSync, readFileSync } = await import('node:fs');
  const a = await newApp(12, 'Глеб', 'ui_gleb');
  await sleep(1500);
  const b0 = a; b0.kill(); await sleep(1500);
  writeFileSync(join(a.dir, 'secret.bin'), Buffer.from('E2\x00испорчено'));
  const b = await launch(9400 + Math.floor(Math.random() * 400), a.dir); b.dir = a.dir; apps.push(b);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_gleb');
  await sleep(500);
  const fixed = readFileSync(join(a.dir, 'secret.bin')).subarray(0, 2).toString();
  assert.equal(fixed, 'E2', 'основная копия должна остаться под защитой ОС');
  assert.equal(readFileSync(join(a.dir, 'secret.rec')).subarray(0, 2).toString(), 'R2', 'резервная копия тоже защищена ОС');
  await b.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  const log = readFileSync(join(a.dir, 'bag-main.log'), 'utf8');
  assert.match(log, /Защищённые копии ключа проверены и восстановлены/);
});

test('локальная база сообщений пропала: остаёмся в том же аккаунте и честно говорим, что истории нет', async () => {
  const { rmSync } = await import('node:fs');
  const a = await newApp(13, 'Дина', 'ui_dina');
  await sleep(1500); a.kill(); await sleep(1500);
  rmSync(join(a.dir, 'IndexedDB'), { recursive: true, force: true });
  const b = await launch(9400 + Math.floor(Math.random() * 400), a.dir); b.dir = a.dir; apps.push(b);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_dina');
  await b.until(`document.body.textContent.includes('историю сообщений')`, 5000);
  await b.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);
});

test('база есть, а ключ прочитать нечем: не предлагаем регистрироваться поверх, показываем причину; «Войти заново» — по подтверждению', async () => {
  const { rmSync, readFileSync, existsSync } = await import('node:fs');
  const a = await newApp(14, 'Егор', 'ui_egor');
  await sleep(1500); a.kill(); await sleep(1500);
  const historyKey = readFileSync(join(a.dir, 'history-key.bin'));
  const historyBackup = readFileSync(join(a.dir, 'history-key.bak'));
  const assertPreserved = () => {
    assert.ok(existsSync(join(a.dir, 'IndexedDB')), 'локальная история не удалена');
    assert.deepEqual(readFileSync(join(a.dir, 'history-key.bin')), historyKey);
    assert.deepEqual(readFileSync(join(a.dir, 'history-key.bak')), historyBackup);
  };
  rmSync(join(a.dir, 'secret.bin'), { force: true }); rmSync(join(a.dir, 'secret.rec'), { force: true });
  const b = await launch(9400 + Math.floor(Math.random() * 400), a.dir); b.dir = a.dir; apps.push(b);
  await b.until(`document.querySelector('.onb .sub')?.textContent==='Не удалось открыть сохранённый аккаунт'`, 20000);
  assert.equal(await b.ev(`document.querySelectorAll('.onb input').length`), 0, 'полей регистрации быть не должно');
  assert.match(await b.ev(`document.querySelector('.onb .err').textContent`), /Ключ устройства недоступен\. История сохранена\./);
  assertPreserved();
  // «Повторить» ничего не стирает: экран тот же
  await b.ev(`[...document.querySelectorAll('.onb .btn')].find(x=>x.textContent==='Повторить').click()`);
  await sleep(1500);
  await b.until(`document.querySelector('.onb .sub')?.textContent==='Не удалось открыть сохранённый аккаунт'`, 20000);
  assertPreserved();
  // «Войти заново» требует подтверждения и только потом открывает обычный вход
  await b.ev(`[...document.querySelectorAll('.onb .btn')].find(x=>x.textContent==='Войти заново').click()`);
  await b.until(`!!document.querySelector('.ov')`);
  assert.equal(await b.ev(`document.querySelectorAll('.onb input').length`), 0);
  assertPreserved();
  await b.ev(`[...document.querySelectorAll('.ov .btn')].find(x=>x.textContent==='Войти заново').click()`);
  await b.until(`document.querySelectorAll('.onb input').length>=3`, 20000);
});

test('контакт без переписки (так выглядит аккаунт после подключения по коду) не ломает следующий запуск', async () => {
  const a = await newApp(15, 'Жанна', 'ui_zhanna');
  await a.ev(`(()=>{const s=__bag.client.state; s.contacts.push({id:'ui_nobody',name:'Никто',fav:false,pub:'',pendingPub:'',keyChanged:false}); s.chats['ui_nobody']={unread:0,lastTime:0}; delete s.messages['ui_nobody']; __bag.client.changed();})()`);
  await sleep(1500);
  const b = await restart(a);
  await b.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await b.ev(`__bag.client.state.profile.id`), 'ui_zhanna');
  assert.equal(await b.ev(`!!__bag.client.state.chats['ui_nobody']`), true);
});

// ---------- вход по QR ----------
async function phone(id, name = 'Телефон', port = PORT) {
  const { register, BagClient } = await import('../src/core/client.js');
  const st = await register({ url: `ws://127.0.0.1:${port}`, name, id, device: 'Android', WS: globalThis.WebSocket });
  const c = new BagClient({ state: st, WS: globalThis.WebSocket, device: 'Android' });
  const hello = new Promise((r) => c.on('hello', r)); c.start(); await hello;
  return c;
}
const qrTab = async (a, port = PORT) => { await a.until(`!!document.querySelector('.onb')`); await a.ev(`document.querySelector('.onb input').value='ws://127.0.0.1:${port}'`); await a.ev(`[...document.querySelectorAll('.onb .tabs button')].find(b=>b.textContent==='Вход по QR').click()`); await a.until(`!!document.querySelector('.qrbox svg')`, 15000); return a.ev(`document.querySelector('.qrbox').dataset.payload`); };
const freshApp = async (n) => { const dir = mkdtempSync(join(tmpdir(), 'bagqr-')); const a = await launch(9300 + n + Math.floor(Math.random() * 50) * 10, dir); a.dir = dir; apps.push(a); return a; };

test('вход по QR: ПК показывает код, телефон сканирует и подтверждает, ПК входит в тот же аккаунт и остаётся в нём после перезапуска', async () => {
  const { parseQrLogin } = await import('../src/core/client.js');
  const ph = await phone('qr_phone');
  ph.state.contacts.push({ id: 'qr_friend', name: 'Друг', fav: true, pub: '', pendingPub: '', keyChanged: false });
  const pc = await freshApp(21);
  const payload = await qrTab(pc);
  const q = parseQrLogin(payload);
  assert.ok(q && q.serverUrl === `ws://127.0.0.1:${PORT}`, 'в QR адрес сервера и код: ' + payload);
  // QR нарисован настоящий и достаточно крупный
  const box = JSON.parse(await pc.ev(`(()=>{const r=document.querySelector('.qrbox svg').getBoundingClientRect();return JSON.stringify({w:r.width,h:r.height,paths:document.querySelector('.qrbox svg path').getAttribute('d').length})})()`));
  assert.ok(box.w >= 200 && box.h >= 200 && box.paths > 500, JSON.stringify(box));
  // телефон видит, что за устройство просит вход, и подтверждает
  const peek = await ph.qrPeek(q.code);
  assert.ok(peek.found && peek.device === 'Windows' && peek.ttl > 0, JSON.stringify(peek));
  assert.deepEqual(await ph.qrApprove(q.code), { ok: true });
  await pc.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await pc.ev(`__bag.client.state.profile.id`), 'qr_phone');
  assert.equal(await pc.ev(`__bag.client.state.profile.pub`), ph.state.profile.pub, 'тот же ключ аккаунта');
  assert.equal(await pc.ev(`!!__bag.client.state.contacts.find(c=>c.id==='qr_friend')`), true, 'контакты перенесены');
  await pc.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  // оба устройства в списке устройств аккаунта
  ph.refreshDevices(); await sleep(500);
  assert.ok(ph.devices.some((d) => d.name === 'Windows'), JSON.stringify(ph.devices));
  // и после перезапуска входить заново не нужно
  await sleep(1500);
  const pc2 = await restart(pc);
  await pc2.until(`!!document.querySelector('.app')`, 20000);
  assert.equal(await pc2.ev(`__bag.client.state.profile.id`), 'qr_phone');
  await pc2.until(`document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  ph.stop();
});

test('QR-код обновляется, когда истёк; старый больше не принимает подтверждение; отказ на телефоне виден на ПК', async () => {
  const { parseQrLogin } = await import('../src/core/client.js');
  // отдельный сервер, где QR-код живёт всего 2,5 с — иначе ждать обновления пришлось бы 3 минуты
  const port2 = PORT + 600;
  const srv2 = spawn(process.execPath, ['server.js'], { cwd: new URL('../../server/', import.meta.url), env: { ...process.env, PORT: String(port2), HOST: '127.0.0.1', QR_TTL_MS: '2500', USERS_FILE: join(mkdtempSync(join(tmpdir(), 'bag-')), 'u2.json') }, stdio: 'ignore' });
  after(() => srv2.kill());
  for (let i = 0; i < 40; i++) { try { if ((await fetch(`http://127.0.0.1:${port2}/health`)).ok) break; } catch {} await sleep(200); }
  const ph = await phone('qr_phone2', 'Телефон', port2);
  const pc = await freshApp(22);
  const p1 = await qrTab(pc, port2);
  await pc.until(`document.querySelector('.qrbox').dataset.payload !== ${JSON.stringify(p1)}`, 15000);   // сервер в тесте держит код 2,5 с
  const p2 = await pc.ev(`document.querySelector('.qrbox').dataset.payload`);
  assert.notEqual(parseQrLogin(p1).code, parseQrLogin(p2).code);
  assert.deepEqual(await ph.qrApprove(parseQrLogin(p1).code), { ok: false, code: 'expired' });
  // отказ
  await ph.qrDeny(parseQrLogin(p2).code);
  await pc.until(`document.querySelector('.err')?.textContent.includes('отклонён')`, 5000);
  assert.equal(await pc.ev(`document.querySelectorAll('.qrbox svg').length`), 0);
  await pc.ev(`[...document.querySelectorAll('.onb .btn')].find(b=>b.textContent==='Показать QR-код снова').click()`);
  await pc.until(`!!document.querySelector('.qrbox svg')`, 15000);
  // уход с вкладки останавливает ожидание: код пропадает с сервера
  const p3 = await pc.ev(`document.querySelector('.qrbox').dataset.payload`);
  await pc.ev(`[...document.querySelectorAll('.onb .tabs button')].find(b=>b.textContent==='Регистрация').click()`);
  await sleep(400);
  assert.equal((await ph.qrPeek(parseQrLogin(p3).code)).found, false);
  ph.stop();
});

// ——— Вёрстка: защита от регрессий (тот же аудит, что и при ручном обходе экранов) ———
const LAYOUT_SIZES = [[780, 520], [1120, 740], [1920, 1080]];
// Приводит экран в нужное состояние при каждом размере окна и собирает все находки аудита (кроме справочных «disabled»)
async function layoutProblems(a, name, arrange, cleanup, sizes = LAYOUT_SIZES) {
  const bad = [];
  for (const [w, h] of sizes) {
    await a.cdp('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: 1, mobile: false });
    await sleep(250);
    if (arrange) { await arrange(); await sleep(300); }
    const res = await audit(a);
    assert.ok(res.count > 0, name + ': на экране не нашлось ни одной кнопки');
    for (const f of res.findings) if (f.kind !== 'disabled') bad.push(`${name} ${w}×${h}: ${f.kind} — ${f.msg} [${f.path}${f.title ? ' «' + f.title + '»' : ''}${f.text ? ' «' + f.text + '»' : ''}]`);
    if (cleanup) await cleanup();
  }
  await a.cdp('Emulation.clearDeviceMetricsOverride');
  return bad;
}
const closeLayers = async (a) => { await a.ev(`document.querySelectorAll('.menu,.cm,.moremenu').forEach((e) => e.remove()); document.querySelectorAll('.ov').forEach((e) => e.remove());`); await sleep(150); };

test('вёрстка: экран входа помещается в окно (с прокруткой), кнопки и вкладки не обрезаны на всех размерах', async () => {
  const a = await freshApp(91);
  await a.until(`!!document.querySelector('.onb')`);
  await a.ev(`document.querySelector('.onb input').value='ws://127.0.0.1:${PORT}'`);
  const bad = [];
  for (const tab of ['Регистрация', 'Вход по QR', 'По коду']) {
    bad.push(...await layoutProblems(a, 'вход «' + tab + '»', async () => { await a.ev(`[...document.querySelectorAll('.onb .tabs button')].find(b=>b.textContent===${JSON.stringify(tab)}).click()`); await sleep(500); }));
  }
  // в самом низком окне карточку входа можно целиком показать прокруткой: верх не «уходит» за край, низ достижим
  await a.cdp('Emulation.setDeviceMetricsOverride', { width: 780, height: 520, deviceScaleFactor: 1, mobile: false });
  for (const tab of ['Регистрация', 'Вход по QR', 'По коду']) {
    await a.ev(`[...document.querySelectorAll('.onb .tabs button')].find(b=>b.textContent===${JSON.stringify(tab)}).click()`); await sleep(500);
    const top = await a.ev(`(()=>{const o=document.querySelector('.onb');o.scrollTop=0;return Math.round(document.querySelector('.onb .card').getBoundingClientRect().top)})()`);
    const bottom = await a.ev(`(()=>{const o=document.querySelector('.onb');o.scrollTop=o.scrollHeight;return Math.round(document.querySelector('.onb .card').getBoundingClientRect().bottom)})()`);
    const scrollable = await a.ev(`(()=>{const o=document.querySelector('.onb');return o.scrollHeight <= o.clientHeight + 1 || ['auto','scroll'].includes(getComputedStyle(o).overflowY)})()`);
    assert.ok(scrollable, `вкладка «${tab}»: карточка входа выше окна, но пользователь не может её прокрутить (overflow не auto)`);
    assert.ok(top >= 0, `вкладка «${tab}»: верх карточки входа обрезан окном (${top}px)`);
    assert.ok(bottom <= 520, `вкладка «${tab}»: низ карточки входа недостижим даже после прокрутки (${bottom}px)`);
  }
  await a.cdp('Emulation.clearDeviceMetricsOverride');
  assert.deepEqual(bad, [], '\n' + bad.join('\n'));
});

test('вёрстка: чат, меню, поиск, настройки, групповые окна — значки по центру, ничего не обрезано и не «мёртвое»', async () => {
  const a = await newApp(92, 'Алиса', 'lay_alice'), b = await newApp(93, 'Боб', 'lay_bob'), v = await newApp(94, 'Вера', 'lay_vera');
  const say = async (x, t) => { await x.ev(`(()=>{const e=document.querySelector('.composer textarea');e.value=${JSON.stringify(t)};e.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`); await sleep(250); };
  const open = async (x, id) => { await x.ev(`(()=>{const s=document.querySelector('.search input');s.value=${JSON.stringify(id)};s.dispatchEvent(new Event('input'));})()`); await x.until(`!!document.querySelector('.chat-i')`); await x.ev(`document.querySelector('.chat-i').click()`); await x.until(`!!document.querySelector('.composer textarea')`); await x.ev(`(()=>{const s=document.querySelector('.search input');s.value='';s.dispatchEvent(new Event('input'));})()`); };
  await open(a, 'lay_vera'); await open(a, 'lay_bob'); await a.until(`document.querySelector('.chat-h b')?.textContent==='Боб'`);
  await say(a, 'Привет!'); await say(a, 'Длинное сообщение для проверки переноса: ' + 'слово '.repeat(40));
  await say(a, 'ссылка https://example.com/очень/длинная/ссылка/которая/не/помещается/в/строку/сообщения?x=1&y=2'); await say(a, 'Нечто'.repeat(30));
  await b.until(`[...document.querySelectorAll('.chat-i .prev')].length>0`);
  const bad = [];
  bad.push(...await layoutProblems(a, 'пустой список и чат', null));
  bad.push(...await layoutProblems(a, 'меню «Прикрепить»', () => rclick(a, '.composer .ibtn[title="Прикрепить"]'), () => closeLayers(a)));
  bad.push(...await layoutProblems(a, 'меню сообщения', async () => { await a.ev(`(()=>{const e=document.querySelector('.msg.me');const r=e.getBoundingClientRect();e.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:r.left+r.width/2,clientY:r.top+r.height/2}))})()`); }, () => closeLayers(a)));
  bad.push(...await layoutProblems(a, 'поиск по чату', async () => { await a.ev(`window.dispatchEvent(new KeyboardEvent('keydown',{key:'f',ctrlKey:true,bubbles:true}))`); }, async () => { await a.ev(`document.querySelector('.sbar [title="Закрыть (Esc)"]')?.click()`); }));
  // Esc при ответе отменяет только ответ, чат остаётся открытым
  await a.ev(`(()=>{const e=document.querySelector('.msg:not(.me)')||document.querySelector('.msg');const r=e.getBoundingClientRect();e.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:r.left+10,clientY:r.top+10}))})()`);
  await a.ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.includes('Ответить'))?.click()`); await sleep(250);
  bad.push(...await layoutProblems(a, 'панель ответа', null));
  await a.ev(`document.querySelector('.composer textarea').dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`); await sleep(250);
  assert.ok(await a.ev(`!!document.querySelector('.composer textarea')`), 'Esc при отмене ответа закрыл весь чат');
  assert.equal(await a.ev(`document.querySelector('.reply-bar').style.display`), 'none', 'Esc не убрал панель ответа');
  // настройки: все вкладки
  await rclick(a, '.side-h .ibtn[title="Настройки"]'); await a.until(`!!document.querySelector('.ov nav button')`);
  const tabs = await a.ev(`[...document.querySelectorAll('.ov nav button')].map(b=>b.textContent)`);
  const heights = new Set();
  for (let i = 0; i < tabs.length; i++) {
    bad.push(...await layoutProblems(a, 'настройки «' + tabs[i] + '»', async () => { await a.ev(`document.querySelectorAll('.ov nav button')[${i}].click()`); await sleep(300); }, null, LAYOUT_SIZES.slice(0, 2)));
  }
  // высота окна настроек не зависит от вкладки
  await a.cdp('Emulation.setDeviceMetricsOverride', { width: 1120, height: 740, deviceScaleFactor: 1, mobile: false });
  for (let i = 0; i < tabs.length; i++) { await a.ev(`document.querySelectorAll('.ov nav button')[${i}].click()`); await sleep(150); heights.add(await a.ev(`Math.round(document.querySelector('.ov .dlg').getBoundingClientRect().height)`)); }
  await a.cdp('Emulation.clearDeviceMetricsOverride');
  assert.equal(heights.size, 1, 'высота окна настроек «прыгает» между вкладками: ' + [...heights].join(', '));
  await closeLayers(a);
  // группа
  bad.push(...await layoutProblems(a, 'окно «Новая группа»', async () => { await rclick(a, '.side-h .ibtn[title="Создать группу"]'); await sleep(300); }, () => closeLayers(a)));
  bad.push(...await layoutProblems(a, 'окно «Групповой звонок»', async () => { await rclick(a, '.side-h .ibtn[title="Групповой звонок"]'); await sleep(300); }, () => closeLayers(a)));
  assert.deepEqual(bad, [], '\n' + bad.join('\n'));
  void v;
});

test('вёрстка: входящий звонок, панель звонка, меню «Ещё» и чат во время звонка', async () => {
  const a = await newApp(95, 'Алиса', 'lay2_alice'), b = await newApp(96, 'Боб', 'lay2_bob');
  await a.ev(`(()=>{const s=document.querySelector('.search input');s.value='lay2_bob';s.dispatchEvent(new Event('input'));})()`);
  await a.until(`!!document.querySelector('.chat-i')`); await a.ev(`document.querySelector('.chat-i').click()`); await a.until(`!!document.querySelector('.composer textarea')`);
  await a.ev(`document.querySelector('.chat-h .ibtn[title="Видеозвонок"]').click()`);
  await b.until(`!!document.querySelector('.incoming')`, 15000);
  const bad = [];
  bad.push(...await layoutProblems(b, 'карточка входящего звонка', null));
  // запас по ширине текста: на другом шрифте/масштабе Windows надписи шире — кнопки должны переноситься, а не вылезать
  bad.push(...await layoutProblems(b, 'карточка входящего звонка (текст шире на 12%)', () => b.ev(`document.documentElement.style.letterSpacing='0.9px'`), () => b.ev(`document.documentElement.style.letterSpacing=''`), LAYOUT_SIZES.slice(0, 2)));
  // аватар и имя прижаты к левому краю карточки, а не к правому
  const left = await b.ev(`(()=>{const c=document.querySelector('.incoming').getBoundingClientRect();const av=document.querySelector('.incoming .row .avatar, .incoming .row img, .incoming .row > *').getBoundingClientRect();return av.left-c.left})()`);
  assert.ok(left < 40, 'аватар во входящем звонке смещён вправо: ' + left + 'px от края карточки');
  await b.ev(`[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()`);
  for (const x of [a, b]) await x.until(`!!document.querySelector('.call') && /\\d\\d:\\d\\d/.test(document.querySelector('.call .top span')?.textContent||'')`, 30000);
  await sleep(1200);
  bad.push(...await layoutProblems(a, 'панель звонка', null));
  bad.push(...await layoutProblems(a, 'меню «Ещё» в звонке', async () => { await a.ev(`document.querySelector('.call .cbtn[title="Ещё"]').click()`); }, async () => { await a.ev(`document.querySelector('.moremenu')&&document.querySelector('.call .cbtn[title="Ещё"]').click()`); await sleep(150); }));
  bad.push(...await layoutProblems(a, 'контекстное меню видео', async () => { await a.ev(`document.querySelector('.call video.remote').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:300,clientY:300}))`); }, async () => { await a.ev(`document.querySelector('.cm')?.remove()`); }));
  bad.push(...await layoutProblems(a, 'чат во время звонка', async () => { await a.ev(`document.querySelector('.call .cbtn[title="Чат"]').click()`); await sleep(500); }, async () => { await a.ev(`document.querySelector('.app.callchat')&&document.querySelector('.call .cbtn[title="Чат"]').click()`); await sleep(300); }, LAYOUT_SIZES.slice(0, 2)));
  // значок «Завершить» — это одна цельная трубка с поворотом, а не набор случайных линий
  assert.equal(await a.ev(`document.querySelectorAll('.call .cbtn.hang svg path').length`), 1);
  await a.ev(`document.querySelector('.call .cbtn[title="Завершить"]').click()`);
  await a.until(`!document.querySelector('.call')`);
  assert.deepEqual(bad, [], '\n' + bad.join('\n'));
});

// Rich chat interoperability: live local server, two actual Electron windows, no external maps.
test('rich chat: advanced poll across clients, map consent, article/task, bulk selection', async () => {
 const a=await newApp(110,'Алиса','rich_alice'),b=await newApp(111,'Боб','rich_bob');
 await a.ev(`(()=>{const s=document.querySelector('.search input');s.value='rich_bob';s.dispatchEvent(new Event('input'));})()`);
 await a.until(`!!document.querySelector('.chat-i')`);await a.ev(`document.querySelector('.chat-i').click()`);await a.until(`!!document.querySelector('.composer textarea')`);
 const picker=async(x,name)=>{await x.ev(`document.querySelector('.composer .ibtn[title="Прикрепить"]').click()`);await x.until(`!!document.querySelector('.menu')`);await x.ev(`[...document.querySelectorAll('.menu button')].find(b=>b.textContent.trim()===${JSON.stringify(name)}).click()`);};
 await picker(a,'Опрос');
 await a.ev(`(()=>{document.querySelector('.rich-form input[placeholder="Текст вопроса"]').value='Вопрос паритета';const opts=document.querySelectorAll('.rich-option input:not([type="file"])');opts[0].value='Первый';opts[1].value='Второй';for(const l of document.querySelectorAll('.rich-check'))if(/Несколько ответов|Имена участников|Добавление вариантов/.test(l.textContent))l.querySelector('input').click();document.querySelector('.dlg .btn.primary').click();})()`);
 await b.until(`[...document.querySelectorAll('.chat-i .prev')].some(e=>e.textContent.includes('Опрос'))`);await b.ev(`document.querySelector('.chat-i').click()`);
 await b.until(`document.querySelectorAll('.rich-poll .rich-opt').length===2`);
 await b.ev(`document.querySelectorAll('.rich-poll .rich-opt').forEach(x=>x.click());document.querySelector('.rich-poll .rich-actions .primary').click()`);
 await a.until(`document.querySelectorAll('.rich-poll .rich-opt').length===2&&/Проголосовало: 1/.test(document.querySelector('.rich-poll').textContent)&&/Боб/.test(document.querySelector('.rich-poll').textContent)`);
 await b.ev(`[...document.querySelectorAll('.rich-poll button')].find(x=>x.textContent==='+ Вариант').click();document.querySelector('.dlg input').value='Третий';document.querySelector('.dlg .btn.primary').click()`);
 await a.until(`document.querySelectorAll('.rich-poll .rich-opt').length===3`);
 await picker(a,'Геопозиция');
 await a.ev(`(()=>{const a=document.querySelectorAll('.rich-form input');a[0].value='55.7558';a[0].dispatchEvent(new Event('input'));a[1].value='37.6176';a[1].dispatchEvent(new Event('input'));})()`);
 await a.until(`!!document.querySelector('.rich-form canvas')`);
 await a.ev(`document.querySelector('.dlg .btn.primary').click()`);
 await b.until(`!!document.querySelector('.rich-location canvas')`);
 assert.equal(await b.ev(`document.querySelector('.rich-location').textContent.includes('55.7558')`),false);
 await b.ev(`[...document.querySelectorAll('.rich-location button')].find(x=>x.textContent==='Загрузить карту').click()`);
 await b.until(`document.querySelector('.dlg h2').textContent.includes('Загрузить карту')`);
 await b.ev(`[...document.querySelectorAll('.dlg .btn')].find(x=>x.textContent==='Отмена').click()`);
 await picker(a,'Статья');await a.ev(`document.querySelector('.rich-form input').value='Статья тест';document.querySelector('.rich-form textarea').value='Текст';document.querySelector('.dlg .btn.primary').click()`);
 await picker(a,'Задачи');await a.ev(`document.querySelector('.rich-form input').value='Задачи тест';document.querySelector('.rich-form textarea').value='Первое\\nВторое';document.querySelector('.dlg .btn.primary').click()`);
 await b.until(`[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent.includes('☐ Первое'))&&[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent.includes('Статья тест'))`);
 await a.ev(`(()=>{const m=[...document.querySelectorAll('.msg')].find(x=>x.textContent.includes('Статья тест'));const r=m.getBoundingClientRect();m.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:r.left,clientY:r.top}));[...document.querySelectorAll('.menu button')].find(x=>x.textContent==='Выбрать').click();[...document.querySelectorAll('.msg .txt')].find(x=>x.textContent.includes('Задачи тест')).click()})()`);
 await a.until(`document.querySelectorAll('.rich-selected').length===2`);
 await a.ev(`[...document.querySelectorAll('.rich-selection button')].find(x=>x.textContent==='Переслать').click()`);await a.until(`document.querySelector('.dlg h2').textContent.includes('2')`);
 await a.ev(`document.querySelector('.dlg select').value='rich_alice';document.querySelector('.dlg .btn.primary').click()`);
 await a.until(`(__bag.client.state.messages.rich_alice||[]).filter(x=>x.reply==='↪ Переслано').length===2`);
 await b.ev(`(()=>{const m=[...document.querySelectorAll('.msg')].find(x=>x.textContent.includes('Статья тест'));m.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:50,clientY:50}));[...document.querySelectorAll('.menu button')].find(x=>x.textContent==='Выбрать').click();[...document.querySelectorAll('.msg .txt')].find(x=>x.textContent.includes('Задачи тест')).click()})()`);
 assert.equal(await b.ev(`[...document.querySelectorAll('.rich-selection button')].some(x=>x.textContent==='Удалить у всех')`),false);
 await b.ev(`[...document.querySelectorAll('.rich-selection button')].find(x=>x.textContent==='Удалить у меня').click()`);await b.until(`document.querySelector('.dlg h2').textContent.includes('Удалить у меня')`);
 await b.ev(`[...document.querySelectorAll('.dlg .btn')].find(x=>x.textContent==='Отмена').click()`);
 assert.equal(await b.ev(`document.querySelectorAll('.rich-selected').length`),2);
 await b.ev(`[...document.querySelectorAll('.rich-selection button')].find(x=>x.textContent==='Удалить у меня').click();[...document.querySelectorAll('.dlg button')].find(x=>x.textContent==='Удалить у меня').click()`);
 await b.until(`![...document.querySelectorAll('.msg .txt')].some(x=>x.textContent.includes('Задачи тест'))`);
 assert.ok(await a.ev(`[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent.includes('Задачи тест'))`));
});

// Actual Electron layout regression; DPI overrides emulate physical window at four scales.
test('BAG glass appearance at 100/125/150/200%: keyboard, narrow layout, no clipped controls',async()=>{
 const a=await newApp(119,'Очень длинное кириллическое имя профиля','design_alice');
 await a.ev(`document.querySelector('.side .chat-i').click()`);await a.until(`!!document.querySelector('.composer textarea')`);
 for(const scale of [1,1.25,1.5,2]){
  const width=Math.floor(1440/scale),height=Math.floor(900/scale);
  await a.cdp('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor:scale,mobile:false});
  await sleep(150);
  const ok=await a.ev(`(()=>{const view=innerWidth,r=document.querySelector('.composer').getBoundingClientRect();return r.left>=0&&r.right<=view+1&&[...document.querySelectorAll('.composer button,.composer textarea,.chat-h button')].filter(e=>e.getClientRects().length).every(e=>{const r=e.getBoundingClientRect();return r.left>=0&&r.right<=view+1&&r.width>0&&r.height>0})})()`);
  assert.ok(ok,'chat controls at '+scale);
  // settings may be hidden by the intentional single-pane layout: use the back control.
  if(await a.ev(`getComputedStyle(document.querySelector('.side')).display==='none'`))await a.ev(`document.querySelector('.narrow-back').click()`);
  await a.ev(`document.querySelector('.side-h .ibtn[title="Настройки"]').click()`);await a.until(`!!document.querySelector('.ov nav button')`);
  await a.ev(`[...document.querySelectorAll('.ov nav button')].find(x=>x.textContent==='Оформление').click()`);await a.until(`!!document.querySelector('.bag-glass-settings input[type=range]')`);
  await a.ev(`(()=>{const s=document.querySelector('.bag-glass-settings select');s.value='natural';s.dispatchEvent(new Event('change'));const r=document.querySelector('.bag-glass-settings input[type=range]');r.value='120';r.dispatchEvent(new Event('input'));r.scrollIntoView({block:'center'});r.focus();})()`);
  assert.equal(await a.ev(`__bag.prefs.glassQuality`),'natural');assert.equal(await a.ev(`__bag.prefs.glass.scale`),120);
  const layout=await a.ev(`(()=>{const e=document.querySelector('.bag-glass-settings input[type=range]'),r=e.getBoundingClientRect(),pane=document.querySelector('.set .pane'),p=pane.getBoundingClientRect();return r.left>=p.left-1&&r.right<=p.right+1&&r.width>0&&pane.scrollWidth<=pane.clientWidth+2})()`);assert.ok(layout,'glass settings did not fit '+scale);
  assert.equal(await a.ev(`document.activeElement.getAttribute('aria-label')`),'Размер панелей');
  await a.ev(`document.activeElement.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true,cancelable:true}))`);await a.until(`!document.querySelector('.ov')`);
  if(!await a.ev(`!!document.querySelector('.composer textarea')`))await a.ev(`document.querySelector('.side .chat-i').click()`);
 }
 // Explicit narrow viewport and keyboard back navigation.
 await a.cdp('Emulation.setDeviceMetricsOverride',{width:560,height:450,deviceScaleFactor:2,mobile:false});await sleep(150);
 assert.equal(await a.ev(`getComputedStyle(document.querySelector('.side')).display`),'none');
 await a.ev(`document.querySelector('.narrow-back').focus();document.querySelector('.narrow-back').click()`);await a.until(`getComputedStyle(document.querySelector('.side')).display!=='none'`);
 await a.ev(`(()=>{const x=document.querySelector('.side .chat-i');x.focus();x.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true,cancelable:true}))})()`);await a.until(`!!document.querySelector('.composer textarea')`);
 await a.cdp('Emulation.clearDeviceMetricsOverride');
 await a.cdp('Emulation.setEmulatedMedia',{features:[{name:'prefers-reduced-transparency',value:'reduce'},{name:'prefers-reduced-motion',value:'reduce'}]});await sleep(200);
 if(await a.ev(`matchMedia('(prefers-reduced-transparency: reduce)').matches`))assert.equal(await a.ev(`__bag.glassAppearance.accessible&&__bag.glassAppearance.colors.chrome===1`),true);
 await a.cdp('Emulation.setEmulatedMedia',{features:[]});
});

test('Обновления: реальное меню О программе, загрузка, отмена, явное подтверждение и сохранение данных', async()=>{
 const a=await newApp(99,'Updater','ui_updater');
 // Test-only synthetic native boundary, not a production update flag or real executable.
 await a.ev(`(()=>{window.__updateFixture={calls:[],listener:null,resolve:null,active:false};const f=__updateFixture;
 const ctx=window.__bag;ctx.native={...ctx.native,info:async()=>({version:'0.6.1',electron:'fixture',chrome:'fixture'}),checkUpdate:async()=>({version:'0.6.2',size:2048}),onUpdateProgress:fn=>(f.listener=fn,()=>{f.listener=null;}),downloadUpdate:v=>{f.calls.push('download:'+v);return new Promise(resolve=>f.resolve=resolve)},cancelUpdate:async()=>{f.calls.push('cancel');f.resolve({ok:false,message:'Скачивание отменено'});},launchUpdate:async v=>{f.calls.push('launch:'+v);return {ok:true,message:'Окно установки открыто.'};}};const prepare=ctx.prepareUpdate;ctx.prepareUpdate=async()=>{f.calls.push('save');return prepare();};})()`);
 await rclick(a,'.side-h .ibtn[title="Настройки"]');
 await a.until(`!!document.querySelector('.ov nav button[data-t="about"]')`);
 await rclick(a,'.ov nav button[data-t="about"]');
 const section='section[aria-label="Обновления BAG"]';
 await a.until(`!!document.querySelector('${section}')`);
 const button=async text=>{const sel=await a.ev(`(()=>{const b=[...document.querySelectorAll('${section} button')].find(x=>x.textContent===${JSON.stringify(text)});if(!b)return null;b.dataset.updateTest='yes';return '[data-update-test="yes"]';})()`);assert(sel);await rclick(a,sel);await a.ev(`document.querySelector('[data-update-test="yes"]')?.removeAttribute('data-update-test')`);};
 await button('Проверить обновления');await a.until(`document.querySelector('${section}').textContent.includes('0.6.2')`);
 await button('Скачать обновление');await a.until('typeof __updateFixture.resolve==="function"');
 await a.ev(`__updateFixture.listener({state:'downloading',received:1024,total:2048})`);
 await a.until(`document.querySelector('${section} progress').value===50`);
 await button('Отменить скачивание');await a.until(`document.querySelector('${section}').textContent.includes('Скачивание отменено')`);
 await button('Скачать обновление');await a.until(`__updateFixture.calls.filter(v=>v.startsWith('download')).length===2`);
 await a.ev(`__updateFixture.resolve({ok:true,ready:true,message:'Файл проверен'})`);
 await a.until(`document.querySelector('${section}').textContent.includes('Установить обновление')`);
 assert.equal(await a.ev(`__updateFixture.calls.some(x=>x.startsWith('launch:'))`),false);
 // The native confirmation belongs to the main process (synthetic boundary
 // returns a cancellation first). No launch happens merely on download.
 await a.ev(`__bag.native.launchUpdate=async v=>{__updateFixture.calls.push('confirm:'+v);return {ok:false,message:'Установка отменена'};}`);
 await button('Установить обновление');await a.until(`document.querySelector('${section}').textContent.includes('Установка отменена')`);
 assert.equal(await a.ev(`__updateFixture.calls.some(x=>x.startsWith('launch:'))`),false);
 await a.ev(`__bag.native.launchUpdate=async v=>{__updateFixture.calls.push('launch:'+v);return {ok:true,message:'Окно установки открыто.'};}`);
 await button('Установить обновление');
 await a.until(`__updateFixture.calls.includes('launch:0.6.2')`);
 assert.deepEqual(await a.ev('__updateFixture.calls.slice(-2)'),['save','launch:0.6.2']);
});

test('real group dialog: search, persistent chips, cancellation and creation from existing contacts', {timeout:65000},async()=>{
  const a=await newApp(110,'Группы','grp_picker_owner');
  await a.ev(`(async()=>{const {register}=await import('app://bag/core/client.js'),c=__bag.client;for(const [name,id] of [['Анна','grp_picker_anna'],['Борис','grp_picker_boris']]){await register({url:'ws://127.0.0.1:${PORT}',name,id});const r=await c.lookup(id);c.ensureContact(id,r.name);}})()`);
  const open=async()=>{await a.ev(`document.querySelector('.side-h .ibtn[title="Создать группу"]').click()`);await a.until(`!!document.querySelector('.participant-picker .group-search')`);};
  const find=async q=>{await a.ev(`(()=>{const x=document.querySelector('.group-search');x.value=${JSON.stringify(q)};x.dispatchEvent(new Event('input',{bubbles:true}));})()`);};
  const choose=async id=>{await a.ev(`document.querySelector('.participant-picker input[data-member-id="${id}"]').click()`);};
  await open();await find('Анн');assert.equal(await a.ev(`document.querySelectorAll('.participant-picker .gsel').length`),1);await choose('grp_picker_anna');
  await find('@grp_picker_boris');await choose('grp_picker_boris');assert.equal(await a.ev(`document.querySelectorAll('.group-chip').length`),2);assert.match(await a.ev(`document.querySelector('.group-count').textContent`),/^3 из 50/);
  await find('не существует');assert.equal(await a.ev(`!!document.querySelector('.group-no-results')`),true);assert.equal(await a.ev(`document.querySelectorAll('.group-chip').length`),2);
  await a.ev(`[...document.querySelectorAll('.ov .dlg-f button')].find(b=>b.textContent==='Отмена').click()`);
  assert.equal(await a.ev(`Object.keys(__bag.client.state.chats).filter(x=>x.startsWith('g-')).length`),0);
  await open();await find('Анна');await choose('grp_picker_anna');await a.ev(`document.querySelector('.ov input[placeholder="Название группы"]').value='Тестовая группа'`);
  await a.ev(`[...document.querySelectorAll('.ov .dlg-f button')].find(b=>b.textContent==='Создать').click()`);
  await a.until(`Object.values(__bag.client.state.chats).some(x=>x.title==='Тестовая группа'&&x.members.includes('grp_picker_anna'))`);
  assert.equal(await a.ev(`Object.values(__bag.client.state.chats).find(x=>x.title==='Тестовая группа').members.length`),2);
});
