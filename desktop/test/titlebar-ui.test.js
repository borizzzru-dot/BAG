import test,{before,after} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdtempSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');
const port=21200+Math.floor(Math.random()*500);let srv,a;
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
before(async()=>{
  srv=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,PORT:String(port),HOST:'127.0.0.1',USERS_FILE:join(mkdtempSync(join(tmpdir(),'bag-caption-')),'u.json')},stdio:'ignore'});
  for(let i=0;i<40;i++){try{if((await fetch('http://127.0.0.1:'+port+'/health')).ok)return}catch{}await sleep(200)}throw Error('local server unavailable');
});
after(()=>{a?.kill();srv?.kill()});
const geometry=`(()=>{const o=navigator.windowControlsOverlay,r=o.getTitlebarAreaRect(),c=document.querySelector('#bag-caption').getBoundingClientRect(),d=document.querySelector('.bag-caption-drag').getBoundingClientRect(),root=document.querySelector('#root').getBoundingClientRect();
return JSON.stringify({visible:o.visible,caption:c.height,areaHeight:r.height,dragX:d.x,areaX:r.x,dragWidth:d.width,areaWidth:r.width,rootTop:root.top,rootBottom:root.bottom,viewport:innerHeight,drag:(getComputedStyle(document.querySelector('.bag-caption-drag')).getPropertyValue('app-region')||getComputedStyle(document.querySelector('.bag-caption-drag')).getPropertyValue('-webkit-app-region')).trim()})})()`;
test('native Window Controls Overlay reserves real geometry and follows user theme choice',async()=>{
  a=await launch(0,mkdtempSync(join(tmpdir(),'bag-caption-ui-')),['--bag-caption-test']);
  await a.until("document.documentElement.dataset.captionOverlay==='on'&&document.documentElement.dataset.captionApplied==='on'&&!!document.querySelector('.onb')");
  const check=async()=>{
    const g=JSON.parse(await a.ev(geometry));assert.equal(g.visible,true);assert.ok(g.areaHeight>0&&g.areaWidth>0,g);
    assert.ok(Math.abs(g.caption-g.areaHeight)<=1,g);assert.ok(Math.abs(g.dragX-g.areaX)<=1&&Math.abs(g.dragWidth-g.areaWidth)<=1,g);
    assert.ok(g.rootTop>=g.caption-1&&g.rootBottom<=g.viewport+1,g);assert.equal(g.drag,'drag');
  };
  await check();
  assert.equal(await a.ev("document.querySelector('#bag-caption span').textContent"),'BAG');
  await a.until("document.querySelector('#bag-caption img').naturalWidth>0");
  await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${port}';i[1].value='Caption test';i[2].value='caption_test';document.querySelector('.onb .btn.primary').click()})()`);
  await a.until("document.querySelector('.conn')?.textContent==='в сети'",20000);
  await a.ev("document.querySelector('.side-h .ibtn[title=Настройки]').click()");
  await a.until("!!document.querySelector('.dlg')");
  await a.ev("[...document.querySelectorAll('.dlg button')].find(x=>x.textContent.trim()==='Оформление').click()");
  await a.until("!!document.querySelector('.tcard[title=Тёмная]')");
  await a.ev("document.querySelector('.tcard[title=Тёмная]').click()");
  await a.until("document.documentElement.dataset.skin==='dark'&&document.documentElement.dataset.captionApplied==='on'");
  const dark=await a.ev("getComputedStyle(document.documentElement).getPropertyValue('--bag-caption-bg')");
  const darkFg=await a.ev("getComputedStyle(document.documentElement).getPropertyValue('--bag-caption-fg')");
  await a.ev("document.querySelector('.tcard[title=Светлая]').click()");
  await a.until("document.documentElement.dataset.skin==='light'&&document.documentElement.dataset.captionApplied==='on'");
  const light=await a.ev("getComputedStyle(document.documentElement).getPropertyValue('--bag-caption-bg')");
  const lightFg=await a.ev("getComputedStyle(document.documentElement).getPropertyValue('--bag-caption-fg')");
  assert.notEqual(dark,light);assert.notEqual(darkFg,lightFg);
  assert.ok(await a.ev("document.querySelector('.ov').getBoundingClientRect().top>=document.querySelector('#bag-caption').getBoundingClientRect().height-1"));
  await check();
  // Resize at actual CDP viewport widths to confirm content never occupies the
  // caption strip. Windows Snap/hover is a native OS function, not a DOM button.
  for(const size of [[780,520,1],[1280,800,1],[780,520,2]]){
    await a.cdp('Emulation.setDeviceMetricsOverride',{width:size[0],height:size[1],deviceScaleFactor:size[2],mobile:false});
    await sleep(250);await check();
  }
  await a.cdp('Emulation.clearDeviceMetricsOverride');
});
