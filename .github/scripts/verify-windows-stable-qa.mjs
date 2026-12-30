// Disposable Windows runner only. Re-audit exact published release binaries; no publication.
import assert from 'node:assert/strict';
import {spawn,spawnSync} from 'node:child_process';
import {mkdirSync,statSync,createReadStream,writeFileSync,existsSync,readFileSync,copyFileSync,createWriteStream,readdirSync,rmSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {createServer} from 'node:net';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {setTimeout as sleep} from 'node:timers/promises';
import {pipeline} from 'node:stream/promises';
import {Readable} from 'node:stream';

assert.equal(process.platform,'win32'); assert.equal(process.env.GITHUB_ACTIONS,'true'); assert.equal(process.env.RUNNER_ENVIRONMENT,'github-hosted');
const targetVersion='0.8.1';
assert.match(targetVersion,/^\d+\.\d+\.\d+$/,'Invalid candidate version');
assert.notEqual(targetVersion,'0.8.0','Candidate must differ from upgrade baseline');
const root=join(process.env.RUNNER_TEMP,'bag-candidate-'+targetVersion+'-fixture');
mkdirSync(root,{recursive:true});const install=join(root,'installed'), profile=join(root,'upgrade-profile'), portableProfile=join(root,'portable-profile');
mkdirSync(profile,{recursive:true});mkdirSync(portableProfile,{recursive:true});
const assetPath=(version,kind)=>join(root,`BAG-${kind}-${version}.exe`);
async function sha(file){const h=createHash('sha256');for await(const b of createReadStream(file))h.update(b);return h.digest('hex');}
const old='0.8.0', oldSha='aa58db540e7282dac9815e411ccfbf07b4f87a315c51131d66d007b010cce13d', oldSize=126906404, oldName='BAG-Setup-0.8.0.exe';
const headers={'User-Agent':'BAG-candidate-verification'};
const oldRelease=await fetch('https://api.github.com/repos/borizzzru-dot/BAG/releases/tags/win-v0.8.0',{headers,signal:AbortSignal.timeout(30000)});assert(oldRelease.ok);
const metadata=await oldRelease.json();assert.equal(metadata.draft,false);assert.equal(metadata.prerelease,false);
const oldAsset=metadata.assets.find(x=>x.name===oldName);assert.equal(oldAsset.digest,'sha256:'+oldSha);assert.equal(oldAsset.size,oldSize);
const oldURL='https://github.com/borizzzru-dot/BAG/releases/download/win-v0.8.0/'+oldName;assert.equal(oldAsset.browser_download_url,oldURL);
const response=await fetch(oldURL,{signal:AbortSignal.timeout(300000)});assert(response.ok);await pipeline(Readable.fromWeb(response.body),createWriteStream(assetPath(old,'Setup'),{flags:'wx'}));
assert.equal(statSync(assetPath(old,'Setup')).size,oldSize);assert.equal(await sha(assetPath(old,'Setup')),oldSha);
const stable=await fetch('https://api.github.com/repos/borizzzru-dot/BAG/releases/tags/win-v0.8.1',{headers,signal:AbortSignal.timeout(30000)});assert(stable.ok);
const released=await stable.json();assert.equal(released.draft,false);assert.equal(released.prerelease,false);assert.equal(released.target_commitish,'58bffbbd0749b71940e3061675db20031dc538ed');
const expected={Setup:[126914061,'f54e9e9ebbb0461f6848b8c0a264c46f9d22659d3e4623792437a373c228db6a'],Portable:[115654255,'68ecb0a802c30db652e4f36ffdbfa7d93a9c7d5c521f58d9c73b3cdced7ecb59']};
for(const kind of ['Setup','Portable']){
 const name=`BAG-${kind}-${targetVersion}.exe`,asset=released.assets.find(x=>x.name===name);
 assert.deepEqual([asset.size,asset.digest],[expected[kind][0],'sha256:'+expected[kind][1]]);
 const url='https://github.com/borizzzru-dot/BAG/releases/download/win-v0.8.1/'+name;assert.equal(asset.browser_download_url,url);
 const r=await fetch(url,{signal:AbortSignal.timeout(300000)});assert(r.ok);await pipeline(Readable.fromWeb(r.body),createWriteStream(assetPath(targetVersion,kind),{flags:'wx'}));
 assert.equal(statSync(assetPath(targetVersion,kind)).size,expected[kind][0]);assert.equal(await sha(assetPath(targetVersion,kind)),expected[kind][1]);console.log('Published bytes independently verified',name,expected[kind]);
}
function run(exe,args,{timeout=180000,verbatim=false}={}){
 return new Promise((resolve,reject)=>{const p=spawn(exe,args,{windowsVerbatimArguments:verbatim,stdio:'ignore',windowsHide:true});const timer=setTimeout(()=>{spawnSync('taskkill',['/PID',String(p.pid),'/T','/F'],{stdio:'ignore'});reject(Error('Timed out: '+exe));},timeout);p.on('error',e=>{clearTimeout(timer);reject(e);});p.on('exit',code=>{clearTimeout(timer);try{assert.equal(code,0,'Nonzero exit: '+exe);resolve();}catch(e){reject(e);}});});
}
async function installVersion(v){
 // NSIS official /S plus /D=path LAST and unquoted. Explicit runner-only per-user destination.
 await run(assetPath(v,'Setup'),['/S','/D='+install],{verbatim:true});
 const exe=join(install,'BAG.exe');assert(existsSync(exe),'Installed BAG.exe missing in requested directory');
 const p=spawnSync('powershell.exe',['-NoProfile','-Command',"(Get-Item -LiteralPath $env:BAG_CHECK_EXE).VersionInfo.ProductVersion"],{env:{...process.env,BAG_CHECK_EXE:exe},encoding:'utf8'});
 assert.equal(p.status,0);assert.match(p.stdout.trim(),new RegExp('^'+v.replaceAll('.','\\.')+'(?:\\.0)?$'),'PE product version mismatch');
 console.log('Installed BAG.exe PE product version',p.stdout.trim());
 return exe;
}
async function freePort(){const s=createServer();await new Promise((r,j)=>{s.once('error',j);s.listen(0,'127.0.0.1',r);});const port=s.address().port;await new Promise(r=>s.close(r));return port;}
async function launch(exe,dir,dpr){
 const port=await freePort(),p=spawn(exe,[`--user-data-dir=${dir}`,`--remote-debugging-port=${port}`,'--remote-debugging-address=127.0.0.1',`--force-device-scale-factor=${dpr}`],{stdio:'ignore',windowsHide:false});
 let ws=null,dead=false; p.on('exit',()=>{dead=true;});
 const stop=async()=>{try{ws?.close();}catch{} if(!dead)spawnSync('taskkill',['/PID',String(p.pid),'/T','/F'],{stdio:'ignore'});await sleep(1500);};
 try{
  let target;for(let i=0;i<120&&!target;i++){await sleep(500);try{target=(await(await fetch(`http://127.0.0.1:${port}/json`,{signal:AbortSignal.timeout(2000)})).json()).find(t=>t.type==='page'&&t.url.startsWith('app://bag/'));}catch{}if(dead&&!target)throw Error('BAG launcher exited before UI');}
  assert(target,'Published executable did not expose its test UI');
  ws=new WebSocket(target.webSocketDebuggerUrl);await new Promise((r,j)=>{const t=setTimeout(()=>j(Error('CDP connection timeout')),5000);ws.onopen=()=>{clearTimeout(t);r();};ws.onerror=()=>{clearTimeout(t);j(Error('CDP connection failed'));};});
  let id=0;const pending=new Map();ws.onmessage=e=>{const m=JSON.parse(e.data);const cb=pending.get(m.id);if(cb){pending.delete(m.id);cb(m);}};
  const cdp=(method,params={})=>new Promise((r,j)=>{const n=++id;const t=setTimeout(()=>{pending.delete(n);j(Error('CDP timeout: '+method));},20000);pending.set(n,m=>{clearTimeout(t);m.error?j(Error('CDP '+method+' failed')):r(m.result);});ws.send(JSON.stringify({id:n,method,params}));});
  const ev=async expression=>{const r=await cdp('Runtime.evaluate',{expression,awaitPromise:true,returnByValue:true});if(r.exceptionDetails)throw Error('Fixture evaluation failed: '+(r.exceptionDetails.exception?.description||r.exceptionDetails.text));return r.result?.value;};
  const until=async expr=>{for(let i=0;i<80;i++){try{if(await ev(expr))return;}catch{}await sleep(250);}throw Error('Published UI assertion timed out: '+expr);};
  const screenshot=async name=>{const r=await cdp('Page.captureScreenshot',{format:'png'});writeFileSync(join(root,name+'.png'),Buffer.from(r.data,'base64'));};
  const graceful=async()=>{try{await cdp('Browser.close');}catch{}for(let i=0;i<50&&!dead;i++)await sleep(100);if(!dead){await stop();throw Error('Browser.close did not exit normally');}assert.equal(p.exitCode,0,'graceful process exit code');await sleep(1000);};
  return {ev,until,screenshot,stop,graceful,pid:p.pid};
 }catch(e){await stop();throw e;}
}
async function uiChecks(a,version,dpr,isPortable,label){
 await a.until('!!document.querySelector(".onb") || !!document.querySelector(".app")');
 const info=await a.ev('native.info()');assert.equal(info.version,version);assert.equal(info.platform,'win32');assert.equal(info.portable,isPortable);
 await a.until('document.fonts.status==="loaded"');
 if(version===targetVersion){
   try{const audio=await a.ev(`(async()=>{try{const d=await navigator.mediaDevices.enumerateDevices();return {rendererAudioOutput:d.filter(x=>x.kind==='audiooutput').length,rendererAudioInput:d.filter(x=>x.kind==='audioinput').length,displayMediaAPI:typeof navigator.mediaDevices.getDisplayMedia==='function'};}catch(_){return {unavailable:true};}})()`);
   console.log('Renderer audio endpoint visibility (no capture requested)',JSON.stringify(audio));}catch(_){console.log('Renderer audio endpoint visibility unavailable');}
 }
 const layout=await a.ev(`({dpr:devicePixelRatio, width:innerWidth, scroll:document.documentElement.scrollWidth, fonts:document.fonts.status, visible:document.body.innerText.includes('BAG')})`);
 assert(Math.abs(layout.dpr-dpr)<0.02,'Forced Chromium scale factor mismatch');assert(layout.scroll<=layout.width+1,'Unexpected horizontal body overflow');assert.equal(layout.fonts,'loaded');
 if(version===targetVersion){
   await a.until("document.documentElement.dataset.captionOverlay==='on'&&document.documentElement.dataset.captionApplied==='on'");
   const g=await a.ev(`(()=>{const o=navigator.windowControlsOverlay,r=o.getTitlebarAreaRect(),c=document.querySelector('#bag-caption').getBoundingClientRect(),d=document.querySelector('.bag-caption-drag').getBoundingClientRect(),root=document.querySelector('#root').getBoundingClientRect();return {visible:o.visible,caption:c.height,areaHeight:r.height,dragX:d.x,areaX:r.x,dragWidth:d.width,areaWidth:r.width,rootTop:root.top,rootBottom:root.bottom,viewport:innerHeight,label:document.querySelector('#bag-caption span').textContent,icon:document.querySelector('#bag-caption img').naturalWidth,drag:(getComputedStyle(document.querySelector('.bag-caption-drag')).getPropertyValue('app-region')||getComputedStyle(document.querySelector('.bag-caption-drag')).getPropertyValue('-webkit-app-region')).trim()};})()`);
   assert(g.visible&&g.areaHeight>0&&g.areaWidth>0,JSON.stringify(g));assert(Math.abs(g.caption-g.areaHeight)<=1&&Math.abs(g.dragX-g.areaX)<=1&&Math.abs(g.dragWidth-g.areaWidth)<=1,JSON.stringify(g));
   assert(g.rootTop>=g.caption-1&&g.rootBottom<=g.viewport+1,JSON.stringify(g));assert.equal(g.drag,'drag');assert.equal(g.label,'BAG');assert(g.icon>0);
   console.log('Native caption geometry',JSON.stringify(g));
 }
 await a.screenshot(label);
 console.log(label,'real renderer ready at Chromium scale',layout.dpr);
}

let app=null,updateFailure=null;
try{
 const exe=await installVersion(old);
 app=await launch(exe,profile,1);await uiChecks(app,old,1,false,'old-onboarding-100');
 const seeded=await app.ev(`(async()=>{
   const {emptyState}=await import('app://bag/core/client.js');const store=await import('app://bag/ui/store.js');
   const st=emptyState();st.serverUrl='ws://127.0.0.1:1';
   st.profile={id:'fixture_owner',name:'Fixture owner',pub:'fixture-public',priv:'fixture-private',token:'fixture-token'};
   st.chats.fixture_peer={unread:0,lastTime:0};st.contacts.push({id:'fixture_peer',name:'Fixture peer',pub:'',pendingPub:'',fav:false,keyChanged:false});
   st.messages.fixture_peer=[{id:'fixture_msg',text:'candidate-upgrade-sentinel',fromMe:false,status:'delivered',time:Date.now(),att:{kind:'file',name:'fixture.bin',mime:'application/octet-stream',size:13,data:btoa('fixture bytes')}},{id:'fixture_queued',text:'offline-outbox-sentinel',fromMe:true,status:'sending',time:Date.now()}];
   if(await store.saveState(native,st)!==true)return false;
   const prior=JSON.parse(localStorage.getItem('bag.prefs')||'{}');localStorage.setItem('bag.prefs',JSON.stringify({...prior,layout:'classic',theme:'dark'}));
   const back=await store.loadStateEx(native);return back.st?.messages.fixture_peer[0].text==='candidate-upgrade-sentinel'&&await store.getBlob('fixture_msg')===btoa('fixture bytes');
 })()`);assert.equal(seeded,true);
 await app.graceful();app=null;
 try {
 // Restart exact old installation as the owner would. Verify the actual UI check and
 // download, including every byte of the official release; do not bypass installer consent.
 app=await launch(exe,profile,1);
 await app.until('!!document.querySelector(".app") && window.__bag?.client?.state?.profile?.id==="fixture_owner"');
 await app.ev('document.querySelector(\'.side-h button[title="Настройки"]\').click()');
 await app.until('[...document.querySelectorAll(".bag-settings button")].some(x=>x.textContent.trim()==="О программе")');
 await app.ev('[...document.querySelectorAll(".bag-settings button")].find(x=>x.textContent.trim()==="О программе").click()');
 await app.until('!!document.querySelector(\'section[aria-label="Обновления BAG"]\')');
 await app.ev('[...document.querySelectorAll(\'section[aria-label="Обновления BAG"] button\')].find(x=>x.textContent==="Проверить обновления").click()');
 for(let i=0;i<150;i++){if(await app.ev('document.querySelector(\'section[aria-label="Обновления BAG"]\')?.innerText.includes("Доступна версия 0.8.1")'))break;await sleep(500);}
 assert(await app.ev('document.querySelector(\'section[aria-label="Обновления BAG"]\')?.innerText.includes("Доступна версия 0.8.1")'),'old public UI must find exact stable release');
 await app.ev('[...document.querySelectorAll(\'section[aria-label="Обновления BAG"] button\')].find(x=>x.textContent==="Скачать обновление").click()');
 let downloaded=false;for(let i=0;i<600;i++){const pane=await app.ev('document.querySelector(\'section[aria-label="Обновления BAG"]\')?.innerText');if(pane?.includes('Не удалось скачать')||pane?.includes('Не удалось подтвердить')||pane?.includes('Не удалось сохранить отметку'))throw Error(pane);if(await app.ev('[...document.querySelectorAll(\'section[aria-label="Обновления BAG"] button\')].some(x=>x.textContent==="Установить обновление"&&!x.disabled)')){downloaded=true;break;}await sleep(500);}
 assert(downloaded,await app.ev('document.querySelector(\'section[aria-label="Обновления BAG"]\')?.innerText'));
 await app.screenshot('old-in-app-update-ready');console.log('Exact published 0.8.0 in-app UI confirmed 0.8.1 and downloaded ready for installation');
 const dl=readFileSync(join(process.env.RUNNER_TEMP,'bag-downloads-path.txt'),'utf8').trim();
 const dirs=readdirSync(dl).filter(x=>x.startsWith('BAG-update-'));
 let found=false;for(const d of dirs){const f=join(dl,d,'BAG-Setup-0.8.1.exe');if(existsSync(f)&&await sha(f)===expected.Setup[1]){assert.equal(statSync(f).size,expected.Setup[0]);assert.match(readFileSync(f+':Zone.Identifier','utf8'),/ZoneId=3/);found=true;}}
 assert(found,'UI download must be exact published asset with ZoneId=3');
 }catch(error){updateFailure=error;console.error('PACKAGED 0.8.0 UI UPDATE FAIL:',error.message);if(app)await app.screenshot('old-in-app-update-failure').catch(()=>{});}
 if(app)await app.graceful();app=null;assert(existsSync(join(profile,'secret.bin')));assert(existsSync(join(profile,'IndexedDB')));
 const samePath=await installVersion(targetVersion);assert.equal(samePath,exe);assert(existsSync(join(profile,'IndexedDB')));
 for(const [dpr,label] of [[1.25,'upgraded-125'],[1,'restarted-100']]){
   app=await launch(exe,profile,dpr);await app.until('!!document.querySelector(".app") && window.__bag?.client?.state?.profile?.id==="fixture_owner"');await uiChecks(app,targetVersion,dpr,false,label);
   const verified=await app.ev(`(async()=>{const store=await import('app://bag/ui/store.js'),st=window.__bag.client.state;
   const names=(await indexedDB.databases()).map(x=>x.name);return st.serverUrl==='ws://127.0.0.1:1'&&st.messages.fixture_peer[0].text==='candidate-upgrade-sentinel'&&await store.getBlob('fixture_msg')===btoa('fixture bytes')&&st.messages.fixture_peer.some(x=>x.id==='fixture_queued'&&x.status==='sending'&&x.text==='offline-outbox-sentinel')&&names.includes('bag-desktop-encrypted-v1')&&!names.includes('bag-desktop')})()`);
   assert.equal(verified,true,'Account, encrypted history, attachment, outbox must survive');
   assert.equal(await app.ev("document.documentElement.dataset.layout==='classic'&&document.documentElement.dataset.theme==='dark'"),true,'Explicit classic preference should survive upgrade and restart');
   assert.equal(readFileSync(join(profile,'secret.bin')).subarray(0,2).toString(),'E2');
   assert.equal(readFileSync(join(profile,'secret.rec')).subarray(0,2).toString(),'R2');
   await app.graceful();app=null;
 }
 app=await launch(assetPath(targetVersion,'Portable'),portableProfile,1.25);
 await app.until('!!document.querySelector(".onb")');await uiChecks(app,targetVersion,1.25,true,'portable-125');await app.stop();app=null;
 console.log('PASS: exact released Setup upgrade from published 0.8.0 and released Portable startup, encrypted profile/history/attachment/outbox and captions verified.');
 if(updateFailure)throw updateFailure;
}finally{await app?.stop();}

