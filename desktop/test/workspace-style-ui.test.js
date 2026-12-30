import {test,before,after} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdtempSync,mkdirSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');
const apps=[];let srv;
const PORT=21400+Math.floor(Math.random()*500);
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const dir=mkdtempSync(join(tmpdir(),'bag-layout-'));
before(async()=>{
  srv=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,PORT:String(PORT),HOST:'127.0.0.1',USERS_FILE:join(dir,'users.json')},stdio:'ignore'});
  for(let i=0;i<50;i++){try{if((await fetch('http://127.0.0.1:'+PORT+'/health')).ok)return}catch{}await sleep(200)}
  throw Error('fixture server not ready');
});
after(()=>{apps.forEach(a=>a.kill());srv?.kill()});
async function openSettings(a){
  if(await a.ev("getComputedStyle(document.querySelector('.side')).display==='none'"))await a.ev("document.querySelector('.narrow-back').click()");
  await a.ev("document.querySelector('.side-h .ibtn[title=\"Настройки\"]').click()");
  await a.until("!!document.querySelector('.ov nav button[data-t=look]')");
  await a.ev("document.querySelector('.ov nav button[data-t=look]').click()");
  await a.until("!!document.querySelector('.bag-layout-select')");
}
async function style(a,id){
  await a.ev(`(()=>{const x=document.querySelector('.bag-layout-select');x.value=${JSON.stringify(id)};x.dispatchEvent(new Event('change',{bubbles:true}))})()`);
  await a.until(`document.documentElement.dataset.layout===${JSON.stringify(id)}&&JSON.parse(localStorage.getItem('bag.prefs')).layout===${JSON.stringify(id)}`);
}
async function selfChat(a){
  if(!await a.ev("!!document.querySelector('.composer textarea')")) await a.ev("document.querySelector('.side .chat-i').click()");
  await a.until("!!document.querySelector('.composer textarea')");
}
async function shot(a,name){
  if(!process.env.BAG_TEST_SCREENSHOT_DIR)return;
  // The Classic dialog still uses its original fade/pop animation. Do not
  // capture a translucent first frame; wait for finite transitions to paint.
  await sleep(320);
  await a.ev("new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)))");
  mkdirSync(process.env.BAG_TEST_SCREENSHOT_DIR,{recursive:true});
  const r=await a.cdp('Page.captureScreenshot',{format:'png'});
  assert.ok(r.result?.data);
  writeFileSync(join(process.env.BAG_TEST_SCREENSHOT_DIR,name+'.png'),Buffer.from(r.result.data,'base64'));
}
test('real Electron: new workspace, old classic, actual settings migration/reload and both narrow layouts',{timeout:180000},async()=>{
  const profile=join(dir,'profile');mkdirSync(profile);
  const a=await launch(9790,profile);apps.push(a);
  await a.until("!!document.querySelector('.onb')");
  assert.equal(await a.ev("document.documentElement.dataset.layout"),'workspace');
  await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${PORT}';i[1].value='Стиль BAG';i[2].value='layout_user';document.querySelector('.onb .btn.primary').click()})()`);
  await a.until("document.querySelector('.conn')?.textContent==='в сети'",20000);
  await selfChat(a);
  // Actual desktop shell: rail, top search, bottom account controls, resize
  // from keyboard and pointer; keep conversation and draft across navigation.
  await a.cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
  await sleep(160);
  assert.equal(await a.ev("(()=>{const s=document.querySelector('.side'),rail=document.querySelector('.workspace-rail'),head=s.querySelector('.side-h'),search=s.querySelector('.search'),list=s.querySelector('.list');return rail.getBoundingClientRect().width>40&&search.getBoundingClientRect().top<list.getBoundingClientRect().top&&head.getBoundingClientRect().top>=list.getBoundingClientRect().bottom-1})()"),true);
  await a.ev("document.querySelector('.workspace-rail [data-rail=archive]').click()");
  await a.until("document.querySelector('.workspace-rail [data-rail=archive]').getAttribute('aria-current')==='page'");
  await a.ev("document.querySelector('.workspace-rail [data-rail=chats]').click()");
  await a.until("document.querySelector('.workspace-rail [data-rail=chats]').getAttribute('aria-current')==='page'");
  await a.ev("(()=>{const r=document.querySelector('.workspace-resizer');r.focus();r.dispatchEvent(new KeyboardEvent('keydown',{key:'Home',bubbles:true}));r.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowRight',bubbles:true}))})()");
  assert.equal(await a.ev("JSON.parse(localStorage.getItem('bag.prefs')).sideWidth"),224);
  const handle=await a.ev("(()=>{const x=document.querySelector('.workspace-resizer').getBoundingClientRect();return {x:Math.round(x.left+x.width/2),y:Math.round(x.top+x.height/2)}})()");
  await a.cdp('Input.dispatchMouseEvent',{type:'mousePressed',button:'left',clickCount:1,x:handle.x,y:handle.y,buttons:1});
  await a.cdp('Input.dispatchMouseEvent',{type:'mouseMoved',button:'left',x:handle.x+32,y:handle.y,buttons:1});
  await a.cdp('Input.dispatchMouseEvent',{type:'mouseReleased',button:'left',clickCount:1,x:handle.x+32,y:handle.y,buttons:0});
  await a.until("JSON.parse(localStorage.getItem('bag.prefs')).sideWidth===256");
  await a.ev("document.querySelector('.workspace-resizer').dispatchEvent(new MouseEvent('dblclick',{bubbles:true}))");
  assert.equal(await a.ev("JSON.parse(localStorage.getItem('bag.prefs')).sideWidth"),300);
  await a.ev("document.querySelector('.composer textarea').value='Несохранённый черновик'");
  await a.ev("window.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowLeft',altKey:true,bubbles:true,cancelable:true}))");
  await a.until("!document.querySelector('.composer textarea')");
  await a.ev("window.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowRight',altKey:true,bubbles:true,cancelable:true}))");
  await a.until("document.querySelector('.composer textarea')?.value==='Несохранённый черновик'");
  assert.equal(await a.ev("document.querySelector('.caption-view-title').textContent===__bag.client.nameOf(__bag.client.me)"),true);
  await a.ev("(()=>{const t=document.querySelector('.composer textarea');t.value='';t.dispatchEvent(new Event('input',{bubbles:true}))})()");
  await a.ev("document.querySelector('.workspace-input-device').click()");
  await a.until("!!document.querySelector('.workspace-device-menu')");
  await a.ev("[...document.querySelectorAll('.workspace-device-menu button')].find(b=>b.textContent.includes('Системное по умолчанию')).click()");
  assert.equal(await a.ev("__bag.prefs.mic"),'default');
  await a.ev("document.querySelector('.workspace-input-device').click()");
  await a.until("!!document.querySelector('.workspace-device-menu')");
  await a.ev("[...document.querySelectorAll('.workspace-device-menu button')].find(b=>b.textContent.includes('Автоматически')).click()");
  assert.equal(await a.ev("__bag.prefs.mic"),'');
  await a.ev("document.querySelector('.workspace-output-device').click()");
  await a.until("!!document.querySelector('.workspace-device-menu input[type=range]')");
  await a.ev("(()=>{const r=document.querySelector('.workspace-device-menu input[type=range]');r.value=65;r.dispatchEvent(new Event('input',{bubbles:true}))})()");
  assert.equal(await a.ev("__bag.prefs.vol"),65);
  await a.ev("(()=>{const r=document.querySelector('.workspace-device-menu input[type=range]');r.value=100;r.dispatchEvent(new Event('input',{bubbles:true}));document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))})()");
  await a.until("!document.querySelector('.workspace-device-menu')");
  await a.cdp('Emulation.clearDeviceMetricsOverride');await sleep(160);
  assert.equal(await a.ev("(()=>{const n=document.querySelector('.side-h .me b');return n.clientWidth>0&&n.scrollWidth<=n.clientWidth+1})()"),true,'short Cyrillic profile label fits in Workspace');
  // Keep a real message across style changes; no second client or mutation of history.
  await a.ev("(()=>{const t=document.querySelector('.composer textarea');t.value='Проверяем оформление BAG';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}))})()");
  await a.until("[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent==='Проверяем оформление BAG')");
  await a.ev("window.__styleClient=__bag.client;window.__styleChat=document.querySelector('.chat');window.__styleComposer=document.querySelector('.composer textarea')");
  await openSettings(a);
  // CSSOM may serialize color-mix as color(srgb ... / alpha), so measure
  // the resulting alpha byte through a 1x1 canvas rather than matching rgb().
  const dialogPaint=await a.ev(`(()=>{const ov=getComputedStyle(document.querySelector('.ov')),d=getComputedStyle(document.querySelector('.dlg'));const c=document.createElement('canvas');c.width=c.height=1;const g=c.getContext('2d');g.fillStyle=d.backgroundColor;g.fillRect(0,0,1,1);return {overlayOpacity:ov.opacity,overlayAnimation:ov.animationName,dialogOpacity:d.opacity,dialogAnimation:d.animationName,background:d.backgroundColor,alpha:g.getImageData(0,0,1,1).data[3]}})()`);
  console.log('Workspace settings paint',dialogPaint);
  assert.deepEqual([dialogPaint.overlayOpacity,dialogPaint.overlayAnimation,dialogPaint.dialogOpacity,dialogPaint.dialogAnimation,dialogPaint.alpha],['1','none','1','none',255],'Workspace dialog is opaque/readable immediately');
  assert.equal(await a.ev("document.querySelector('.bag-layout-select option[value=classic]').textContent"),'Классический BAG');
  // Visit every real settings page at Windows-equivalent 125% scaling. Both
  // pane and category list must remain independently scrollable at this size.
  await a.cdp('Emulation.setDeviceMetricsOverride',{width:1152,height:720,deviceScaleFactor:1.25,mobile:false});await sleep(160);
  const tabIds=await a.ev("[...document.querySelectorAll('.bag-settings nav button[data-t]')].map(x=>x.dataset.t)");
  assert.equal(new Set(tabIds).size,10);
  for(const id of tabIds){
    await a.ev('document.querySelector(".bag-settings nav button[data-t='+id+']").click()');
    await a.until('!!document.querySelector(".settings-page[data-settings-page='+id+'] > *")');
    assert.equal(await a.ev("[...document.querySelectorAll('.settings-page > p.err')].some(e=>e.textContent.includes('Не удалось загрузить настройки'))"),false,'settings tab loaded without fallback '+id);
    const geometry=await a.ev("(()=>{const n=document.querySelector('.bag-settings nav'),p=document.querySelector('.bag-settings .pane'),d=document.querySelector('.bag-settings').getBoundingClientRect();return {nav:getComputedStyle(n).overflowY,pane:getComputedStyle(p).overflowY,visible:d.left>=0&&d.top>=0&&d.right<=innerWidth+.5&&d.bottom<=innerHeight+.5,content:p.clientHeight>0&&p.clientWidth>0}})()");
    assert.deepEqual(geometry,{nav:'auto',pane:'auto',visible:true,content:true},'settings tab '+id);
  }
  await a.ev("document.querySelector('.bag-settings nav button[data-t=look]').click()");
  await a.until("!!document.querySelector('.bag-layout-select')");
  await a.cdp('Emulation.clearDeviceMetricsOverride');await sleep(160);

  // Search is implemented on actual settings sections, not a cosmetic field.
  await a.ev("(()=>{const q=document.querySelector('.settings-search');q.value='микрофон шум';q.dispatchEvent(new Event('input',{bubbles:true}))})()");
  assert.deepEqual(await a.ev("[...document.querySelectorAll('.bag-settings nav button:not([hidden])')].map(x=>x.dataset.t)"),['audio']);
  await a.ev("document.querySelector('.bag-settings nav button[data-t=audio]').click()");
  await a.until("!!document.querySelector('.settings-profile-buttons')");
  await a.ev("document.querySelector('.settings-profile-buttons [data-profile=studio]').click()");
  assert.deepEqual(await a.ev("[__bag.prefs.aec,__bag.prefs.ns,__bag.prefs.agc]"),[false,false,false]);
  await a.ev("document.querySelector('.settings-profile-buttons [data-profile=voice]').click()");
  assert.deepEqual(await a.ev("[__bag.prefs.aec,__bag.prefs.ns,__bag.prefs.agc]"),[true,true,true]);
  await a.ev("(()=>{const q=document.querySelector('.settings-search');q.value='';q.dispatchEvent(new Event('input',{bubbles:true}))})()");
  // A delayed microphone grant must not survive a quick tab change. Wrap the
  // real fake-device Chromium capture, delay only returning its MediaStream.
  await a.ev("(()=>{const md=navigator.mediaDevices;window.__realGum=md.getUserMedia.bind(md);window.__testCapture=null;md.getUserMedia=async c=>{const st=await __realGum(c);window.__testCapture=st;await new Promise(r=>setTimeout(r,350));return st}})()");
  await a.ev("[...document.querySelectorAll('.settings-page button')].find(b=>b.textContent==='Проверить микрофон').click();document.querySelector('.bag-settings nav button[data-t=look]').click()");
  await a.until("!!document.querySelector('.bag-layout-select')");
  await a.until("__testCapture?.getTracks().length>0&&__testCapture.getTracks().every(t=>t.readyState==='ended')",10000);
  await a.ev("navigator.mediaDevices.getUserMedia=__realGum;document.querySelector('.bag-settings nav button[data-t=video]').click()");
  await a.until("!!document.querySelector('.settings-camera-preview')");
  await a.ev("[...document.querySelectorAll('.settings-page button')].find(b=>b.textContent==='Проверить камеру').click()");
  await a.until("document.querySelector('.settings-camera-preview')?.srcObject?.getVideoTracks()?.some(t=>t.readyState==='live')",15000);
  await a.ev("window.__testCamera=document.querySelector('.settings-camera-preview').srcObject;document.querySelector('.bag-settings nav button[data-t=look]').click()");
  await a.until("!!document.querySelector('.bag-layout-select')&&__testCamera.getTracks().every(t=>t.readyState==='ended')");
  await a.ev("(()=>{const r=document.querySelector('input[aria-label=\"Размер текста сообщений\"]');r.value=18;r.dispatchEvent(new Event('input',{bubbles:true}));const d=document.querySelector('select[aria-label=\"Плотность чатов\"]');d.value='compact';d.dispatchEvent(new Event('change',{bubbles:true}))})()");
  assert.deepEqual(await a.ev("[getComputedStyle(document.querySelector('.msg .txt')).fontSize,JSON.parse(localStorage.getItem('bag.prefs')).chatDensity]"),['18px','compact']);
  await a.ev("(()=>{const r=document.querySelector('input[aria-label=\"Размер текста сообщений\"]');r.value=14;r.dispatchEvent(new Event('input',{bubbles:true}));const d=document.querySelector('select[aria-label=\"Плотность чатов\"]');d.value='comfortable';d.dispatchEvent(new Event('change',{bubbles:true}))})()");

  // Palette, accent, glass preference and call settings are independent of layout.
  await a.ev("document.querySelector('.tcard[title=\"Тёмная\"]').click()");
  await a.until("document.documentElement.dataset.theme==='dark'");
  const before=await a.ev("JSON.stringify({theme:__bag.prefs.theme,glass:__bag.prefs.glass,quality:__bag.prefs.glassQuality,fx:__bag.prefs.fx,accent:__bag.prefs.accent,camBps:__bag.prefs.camBps})");
  await style(a,'classic');
  assert.equal(await a.ev("getComputedStyle(document.querySelector('.workspace-rail')).display"),'none');
  assert.equal(await a.ev("getComputedStyle(document.querySelector('.workspace-resizer')).display"),'none');
  assert.equal(await a.ev("getComputedStyle(document.querySelector('.chat .msgs')).position"),'absolute','classic keeps original overlay structure');
  assert.equal(await a.ev("JSON.stringify({theme:__bag.prefs.theme,glass:__bag.prefs.glass,quality:__bag.prefs.glassQuality,fx:__bag.prefs.fx,accent:__bag.prefs.accent,camBps:__bag.prefs.camBps})"),before);
  await style(a,'workspace');
  assert.equal(await a.ev("getComputedStyle(document.querySelector('.chat .msgs')).position"),'relative');
  assert.equal(await a.ev("__styleClient===__bag.client&&__styleChat===document.querySelector('.chat')&&__styleComposer===document.querySelector('.composer textarea')"),true);
  await a.ev("document.querySelector('.ov .dlg-h button').click()");
  await shot(a,'workspace-main');
  // Verify normal-flow chrome never overlaps history and all visible composer
  // controls remain within the view at common Windows display scaling sizes.
  for(const scale of [1,1.25,1.5,2]){
    const width=Math.floor(1440/scale),height=Math.floor(900/scale);
    await a.cdp('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor:scale,mobile:false});
    await sleep(160);
    const fits=await a.ev(`(()=>{const r=q=>document.querySelector(q).getBoundingClientRect(),m=r('.msgs'),t=r('.top-stack'),b=r('.bot-stack');return m.top>=t.bottom-1&&m.bottom<=b.top+1&&m.height>0&&[...document.querySelectorAll('.composer button,.composer textarea,.chat-h button')].filter(x=>x.getClientRects().length).every(x=>{const q=x.getBoundingClientRect();return q.width>0&&q.height>0&&q.left>=-1&&q.right<=innerWidth+1&&q.top>=0&&q.bottom<=innerHeight+1})})()`);
    assert.equal(fits,true,'workspace chrome at '+scale);
  }
  await a.cdp('Emulation.clearDeviceMetricsOverride');await sleep(150);
  await openSettings(a);await style(a,'classic');await shot(a,'classic-appearance');
  await a.ev("document.querySelector('.ov .dlg-h button').click()");await shot(a,'classic-main');
  // Reload the whole renderer/user profile with saved layout; this is not a
  // fake dataset override or local change to the production account.
  await a.ev("location.reload()");await a.until("document.querySelector('.conn')?.textContent==='в сети'",20000);
  assert.equal(await a.ev("document.documentElement.dataset.layout"),'classic');
  await selfChat(a);
  assert.equal(await a.ev("getComputedStyle(document.querySelector('.chat .msgs')).position"),'absolute');
  await a.until("[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent==='Проверяем оформление BAG')");
  await openSettings(a);await style(a,'workspace');await shot(a,'workspace-appearance');
  await a.ev("document.querySelector('.ov .dlg-h button').click()");
  await a.ev("location.reload()");await a.until("document.querySelector('.conn')?.textContent==='в сети'",20000);
  assert.equal(await a.ev("document.documentElement.dataset.layout"),'workspace');
  // Migration of an actual older persisted preference record.
  await a.ev("(()=>{const p=JSON.parse(localStorage.getItem('bag.prefs'));delete p.layout;localStorage.setItem('bag.prefs',JSON.stringify(p));location.reload()})()");
  await a.until("document.querySelector('.conn')?.textContent==='в сети'",20000);
  assert.equal(await a.ev("document.documentElement.dataset.layout"),'workspace');
  assert.equal(await a.ev("JSON.stringify({theme:__bag.prefs.theme,glass:__bag.prefs.glass,quality:__bag.prefs.glassQuality,fx:__bag.prefs.fx,accent:__bag.prefs.accent,camBps:__bag.prefs.camBps})"),before);
});
