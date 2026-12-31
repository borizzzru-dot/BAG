import {test,before,after} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');

// All media and accounts are synthetic. Server and IPC run in isolated
// userData directories; no production server or real contacts.
const PORT=24000+Math.floor(Math.random()*5000), dirs=[], apps=[];
let server;
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const dir=()=>{const d=mkdtempSync(join(tmpdir(),'bag-media-'));dirs.push(d);return d;};
const VIDEO_B64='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EBAAGAAYWC/0AAiBqPiwAKOYgQNrABECAAEQEAAYABhYL/QACIGo+LAAo5iBA+gAEQIAARAQABgAGFgv9AAIgaj4sACjmIEEZQARAgABEBAAGAAYWC/0AAiBqPiwAKOYgQTiABECAAEQEAAYABhYL/QACIGo+LAAo5iBBV8AEQIAARAQABgAGFgv9AAIgaj4sACjmIEF3AARAgABEBAUYABhYL/QACIGo+LAAKOYgQZZABECAAEQEAAYABhYL/QACIGo+LAAo5iBBtYAEQIAARAQABgAGFgv9AAIgaj4sACjmIEHUwARAgABEBAAGAAYWC/0AAiBqPiwAKOYgQfQABECAAEQEAAYABhYL/QACIGo+LAAo5iBCE0AEQIAARAQABgAGFgv9AAIgaj4sACjmIEIygARAgABEBAAGAAYWC/0AAiBqPiwAKOYgQlHABECAAEQEAAYABhYL/QACIGo+LAAo5iBCcQAEQIAARAQFGAAYWC/0AAiBqPiwACj3oEKQYDwBgCdASp4AKAAAEcIhYWIhYSIAgICdaoD+AIGk48FEJxS0qE4paVCcUtKhOKWlQnFLSoTilpUJxS0qE4paVCbAP7/TRL//FhX8WFfxYV/8WFf/PzO7cX85gCjmIEKvgARAgABEBAAGAAYWC/0AAiBqPiwAKOYgQs7ABECAAEQEAAYABhYL/QACIGo+LAAo5iBC7gAEQIAARAQABgAGFgv9AAIgaj4sACjmIEMNQARAgABEBAAGAAYWC/0AAiBqPiwAKOYgQyyABECAAEQEAAYABhYL/QACIGo+LAAo5iBDS8AEQIAARAQABgAGFgv9AAIgaj4sACjmIENrAARAgABEBAUYABhYL/QACIGo+LAAKOYgQ4pABECAAEQEAAYABhYL/QACIGo+LAAo5iBDqYAEQIAARAQABgAGFgv9AAIgaj4sACjmIEPIwARAgABEBAAGAAYWC/0AAiBqPiwAKOYgQ+gABECAAEQEAAYABhYL/QACIGo+LAAo5iBEB0AEQIAARAQABgAGFgv9AAIgaj4sACjmIEQmgARAgABEBAAGAAYWC/0AAiBqPiwAKOYgREXABECAAEQEAAYABhYL/QACIGo+LAAo5iBEZQAEQIAARAQFGAAYWC/0AAiBqPiwAAcU7trQLq7j7OBALeK94EB8YIBo/CBA7uRs4IH0LeL94EB8YIBo/CCAem7kbOCD6C3i/eBAfGCAaPwggPPu5Czghdwt4r3gQHxggao8IG6u5Gzgh9At4v3gQHxggao8IICoLuRs4InELeL94EB8YIGqPCCBIa7kbOCLuC3i/eBAfGCC67wggFwu5Gzgjawt4v3gQHxgguu8IIDVruQs4I+gLeK94EB8YIQbvCBhruRs4JGULeL94EB8YIQbvCCAmw='; // ffprobe: VP8 WebM, 120 x160, 20.000 seconds, 5558 bytes
before(async()=>{
  server=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,PORT:String(PORT),HOST:'127.0.0.1',USERS_FILE:join(dir(),'users.json')},stdio:'ignore'});
  for(let i=0;i<50;i++){try{if((await fetch('http://127.0.0.1:'+PORT+'/health')).ok)return;}catch{}await sleep(200);}
  throw new Error('Local fixture server unavailable');
});
after(()=>{apps.forEach(a=>a.kill());server?.kill();for(const d of dirs)try{rmSync(d,{recursive:true,force:true});}catch{}});
async function newApp(id,name){
  const a=await launch(0,dir());apps.push(a);
  await a.until("!!document.querySelector('.onb')");
  await a.ev("(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:"+PORT+"';i[1].value="+JSON.stringify(name)+";i[2].value="+JSON.stringify(id)+";document.querySelector('.onb .btn.primary').click();})()");
  await a.until("!!document.querySelector('.app') && document.querySelector('.conn')?.textContent==='в сети'",20000);
  return a;
}
async function click(a,selector){
  const r=await a.ev("(()=>{const e=document.querySelector("+JSON.stringify(selector)+");if(!e)return null;const r=e.getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2,w:r.width,h:r.height};})()");
  assert.ok(r&&r.w>0&&r.h>0,selector);
  for(const [type,buttons] of [['mouseMoved',0],['mousePressed',1],['mouseReleased',0]])await a.cdp('Input.dispatchMouseEvent',{type,x:r.x,y:r.y,button:'left',buttons,clickCount:1});
}
async function chooseMenu(a,label){
  await click(a,'.composer [title="Прикрепить"]');
  await a.until("!!document.querySelector('.menu')");
  const index=await a.ev("[...document.querySelectorAll('.menu button')].findIndex(x=>x.textContent.trim()==="+JSON.stringify(label)+")");
  assert.ok(index>=0,label);await click(a,'.menu button:nth-child('+(index+1)+')');
}
async function selectPhoto(a,source='chooser'){
  await a.ev("(async()=>{const c=document.createElement('canvas');c.width=1600;c.height=900;const g=c.getContext('2d');g.fillStyle='#d23a2f';g.fillRect(0,0,800,900);g.fillStyle='#2f71d2';g.fillRect(800,0,800,900);const blob=await new Promise(r=>c.toBlob(r,'image/png'));const f=new File([blob],'synthetic-photo.png',{type:'image/png'});window.fixturePhoto=blob;const dt=new DataTransfer();dt.items.add(f);const input=document.querySelector('.chat input[type=file]');input.dataset.kind='photo';if("+JSON.stringify(source)+"==='drop'){document.querySelector('.chat').dispatchEvent(new DragEvent('drop',{bubbles:true,cancelable:true,dataTransfer:dt}));}else{input.files=dt.files;input.dispatchEvent(new Event('change',{bubbles:true}));}})()");
  await a.until("!!document.querySelector('.bag-stage-preview img')&&document.querySelector('.bag-stage-preview img').naturalWidth>0");
}
async function selectVideo(a){
  await a.ev("(()=>{const bytes=Uint8Array.from(atob("+JSON.stringify(VIDEO_B64)+"),x=>x.charCodeAt(0));const f=new File([bytes],'synthetic-video.webm',{type:'video/webm'});const dt=new DataTransfer();dt.items.add(f);const input=document.querySelector('.chat input[type=file]');input.dataset.kind='file';input.files=dt.files;input.dispatchEvent(new Event('change',{bubbles:true}));})()");
  await a.until("!!document.querySelector('.bag-stage-preview video')");
}
async function setCaption(a,value){await a.ev("(()=>{const t=document.querySelector('.bag-stage-caption');t.value="+JSON.stringify(value)+";t.dispatchEvent(new Event('input',{bubbles:true}));})()");}
async function openReceived(a,peer,caption){
  await a.until("(!!__bag.client.state.messages["+JSON.stringify(peer)+"]?.some(m=>m.text==="+JSON.stringify(caption)+"))",30000);
  const id=await a.ev("__bag.client.state.messages["+JSON.stringify(peer)+"].find(m=>m.text==="+JSON.stringify(caption)+").id");
  await a.until("[...document.querySelectorAll('.msg')].some(e=>e.querySelector('.txt')?.textContent==="+JSON.stringify(caption)+"&&e.querySelector('.bag-media-thumb'))");
  await a.ev("(()=>{const msg=[...document.querySelectorAll('.msg')].find(e=>e.querySelector('.txt')?.textContent==="+JSON.stringify(caption)+");msg?.querySelector('.bag-media-thumb')?.click();})()");
  await a.until("!!document.querySelector('.bag-media-viewer')");
  await a.until("!!document.querySelector('.bag-view-stage img,.bag-view-stage video,.bag-view-stage [title=\"Загрузить файл\"]')");
  if(await a.ev("!!document.querySelector('.bag-view-stage [title=\"Загрузить файл\"]')"))await click(a,'.bag-view-stage [title="Загрузить файл"]');
  await a.until("!!document.querySelector('.bag-view-stage img,.bag-view-stage video')",30000);
  return id;
}
const closeViewer=a=>a.ev("document.querySelector('.bag-media-viewer [title=\"Закрыть просмотр\"]').click()");

test('Windows media: cancel/HD/compressed encrypted transfer and full-screen playback', {timeout:120000},async()=>{
  const a=await newApp('media_alice','Media Alice'),b=await newApp('media_bob','Media Bob');
  await a.ev("(()=>{const s=document.querySelector('.search input');s.value='media_bob';s.dispatchEvent(new Event('input'));})()");
  await a.until("!!document.querySelector('.chat-i')");
  await a.ev("document.querySelector('.chat-i').click()");
  await a.until("!!document.querySelector('.composer textarea')");
  const count=await a.ev("(__bag.client.state.messages.media_bob||[]).length");
  await selectPhoto(a,'drop');
  // At the desktop's minimum window, send/cancel remain in the real viewport
  // even though the image, format choices and caption exceed the scroll area.
  await a.cdp('Emulation.setDeviceMetricsOverride',{width:780,height:520,deviceScaleFactor:1,mobile:false});
  try{
    await a.until("(()=>{const shell=document.querySelector('.bag-media-stage'),buttons=[...shell.querySelectorAll('footer button')];return buttons.length===2&&buttons.every(b=>{const r=b.getBoundingClientRect(),hit=document.elementFromPoint(r.left+r.width/2,r.top+r.height/2);return !b.disabled&&r.top>=0&&r.bottom<=innerHeight&&b.contains(hit)})})()");
    const layout=await a.ev("(()=>{const q=document.querySelector('.bag-stage-scroll');return {scroll:q.scrollHeight,visible:q.clientHeight,footer:document.querySelector('.bag-stage-content footer').getBoundingClientRect().bottom,window:innerHeight}})()");
    assert.ok(layout.scroll>layout.visible&&layout.footer<=layout.window,JSON.stringify(layout));
    await click(a,'.bag-media-stage [title="Отменить отправку"]');
    await a.until("!document.querySelector('.bag-media-stage')");
  }finally{await a.cdp('Emulation.clearDeviceMetricsOverride');}
  assert.equal(await a.ev("(__bag.client.state.messages.media_bob||[]).length"),count);
  await selectPhoto(a);
  await a.ev("[...document.querySelectorAll('.bag-stage-choice')].find(x=>x.textContent.includes('HD / оригинал')).click()");
  await setCaption(a,'HD fixture');
  await click(a,'.bag-media-stage [title="Отправить медиа"]');
  await a.until("!document.querySelector('.bag-media-stage')",30000);
  // Favorites exists as a chat row before any incoming message. Wait for
  // Alice's exact peer row, not the first row (which could still be Favorites).
  await b.until("!!document.querySelector('.chat-i[data-chat-focus=\"media_alice\"]')",30000);
  await b.ev("document.querySelector('.chat-i[data-chat-focus=\"media_alice\"]').click()");
  await b.until("!!document.querySelector('.composer textarea')&&document.querySelector('.chat-i[data-chat-focus=\"media_alice\"]')?.getAttribute('aria-current')==='true'");
  const hdId=await openReceived(b,'media_alice','HD fixture');
  await b.until("document.querySelector('.bag-view-image')?.naturalWidth===1600");
  assert.equal(await b.ev("(async()=>{const x=await __bag.client.attachmentBlob('media_alice',"+JSON.stringify(hdId)+");return x.size;})()"),await a.ev("fixturePhoto.size"));
  await click(b,'.bag-media-viewer [title="Увеличить фото"]');
  assert.match(await b.ev("document.querySelector('.bag-view-image').style.transform"),/scale\(1\.5\)/);
  await closeViewer(b);
  await selectPhoto(a);
  await setCaption(a,'Compressed fixture');
  await click(a,'.bag-media-stage [title="Отправить медиа"]');
  await a.until("!document.querySelector('.bag-media-stage')",30000);
  const smallId=await openReceived(b,'media_alice','Compressed fixture');
  await b.until("document.querySelector('.bag-view-image')?.naturalWidth===1280");
  assert.equal(await b.ev("(async()=>{const x=await __bag.client.attachmentBlob('media_alice',"+JSON.stringify(smallId)+");return x.type;})()"),'image/jpeg');
  await closeViewer(b);
  await selectVideo(a);await setCaption(a,'Video fixture');await click(a,'.bag-media-stage [title="Отправить медиа"]');
  await a.until("!document.querySelector('.bag-media-stage')",30000);
  const videoId=await openReceived(b,'media_alice','Video fixture');
  await b.until("document.querySelector('.bag-view-video')?.duration>=19");
  if(await b.ev("document.querySelector('.bag-view-video').paused"))await click(b,'.bag-view-controls [title="Воспроизвести"]');
  const t1=await b.ev("document.querySelector('.bag-view-video').currentTime");
  await sleep(2700);
  const t2=await b.ev("document.querySelector('.bag-view-video').currentTime");
  assert.ok(t2>=t1+2,'video stopped or reset: '+t1+' -> '+t2);
  await click(b,'.bag-view-controls [title="Пауза"]');
  const pause=await b.ev("document.querySelector('.bag-view-video').currentTime");
  await sleep(700);assert.ok(Math.abs(await b.ev("document.querySelector('.bag-view-video').currentTime")-pause)<.2);
  await b.ev("(()=>{const s=document.querySelector('.bag-view-controls input[type=range]');s.value=8;s.dispatchEvent(new Event('input'));})()");
  await b.until("Math.abs(document.querySelector('.bag-view-video').currentTime-8)<.3");
  assert.equal(await b.ev("(async()=>{const x=await __bag.client.attachmentBlob('media_alice',"+JSON.stringify(videoId)+");return x.size;})()"),5558);
  await click(b,'.bag-media-viewer [title="Предыдущее медиа"]');
  await b.until("document.querySelector('.bag-view-image')?.naturalWidth===1280");
  assert.match(await b.ev("document.querySelector('.bag-view-counter').textContent"),/2\s*\/\s*3/);
  await closeViewer(b);
});

test('camera and video circle recording: explicit capture, lock/cancel and orientation', {timeout:90000},async()=>{
  const [a,b]=apps;
  const before=await a.ev("(__bag.client.state.messages.media_bob||[]).length");
  await chooseMenu(a,'Сделать фото');
  await a.until("document.querySelector('.bag-camera-source')?.videoWidth>0&&!document.querySelector('.bag-camera-content [title=\"Сделать фото\"]').disabled");
  await click(a,'.bag-camera-content [title="Сделать фото"]');
  await a.until("!!document.querySelector('.bag-stage-preview img')");
  await click(a,'.bag-media-stage [title="Отменить отправку"]');
  assert.equal(await a.ev("(__bag.client.state.messages.media_bob||[]).length"),before);
  // Same paint function drives live square preview and canvas capture track.
  const orientation=await a.ev("(async()=>{const {paintFrame}=await import('app://bag/ui/media-camera.js');const src=document.createElement('canvas');src.width=4;src.height=2;Object.defineProperties(src,{videoWidth:{value:4},videoHeight:{value:2}});const g=src.getContext('2d');g.fillStyle='red';g.fillRect(0,0,2,2);g.fillStyle='blue';g.fillRect(2,0,2,2);const dst=document.createElement('canvas');dst.width=2;dst.height=2;paintFrame(dst,src,{square:true,mirror:false});const a=[...dst.getContext('2d').getImageData(0,0,1,1).data];paintFrame(dst,src,{square:true,mirror:true});const b=[...dst.getContext('2d').getImageData(0,0,1,1).data];return [a,b];})()");
  assert.ok(orientation[0][0]>200&&orientation[0][2]<20&&orientation[1][2]>200&&orientation[1][0]<20,JSON.stringify(orientation));
  await chooseMenu(a,'Видеокружок');
  await a.until("document.querySelector('.bag-camera-source')?.videoWidth>0&&!document.querySelector('.bag-camera-content [title=\"Начать запись без удержания\"]').disabled");
  await click(a,'.bag-camera-content [title="Начать запись без удержания"]');
  await a.until("document.querySelector('.bag-camera-status')?.textContent==='Запись закреплена'",15000);
  await sleep(900);await click(a,'.bag-camera-content [title="Отменить запись"]');
  assert.equal(await a.ev("(__bag.client.state.messages.media_bob||[]).length"),before);
  await chooseMenu(a,'Видеокружок');
  await a.until("document.querySelector('.bag-camera-source')?.videoWidth>0&&!document.querySelector('.bag-camera-content [title=\"Начать запись без удержания\"]').disabled");
  await click(a,'.bag-camera-content [title="Начать запись без удержания"]');
  await a.until("document.querySelector('.bag-camera-status')?.textContent==='Запись закреплена'",15000);
  await sleep(1600);await click(a,'.bag-camera-content [title="Готово"]');
  await a.until("!!document.querySelector('.bag-stage-preview video.round')",15000);
  await click(a,'.bag-media-stage [title="Отправить медиа"]');
  await a.until("!document.querySelector('.bag-media-stage')",30000);
  await b.until("__bag.client.state.messages.media_alice?.some(m=>m.att?.kind==='vnote')",30000);
});
