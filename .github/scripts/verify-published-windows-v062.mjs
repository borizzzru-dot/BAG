// Only runs on disposable GitHub-hosted Windows runner. Exact public 0.6.1 and 0.6.2 release bytes, no rebuild.
import assert from 'node:assert/strict';
import {spawn,spawnSync} from 'node:child_process';
import {mkdirSync,statSync,createReadStream,writeFileSync,existsSync,readFileSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {createServer} from 'node:net';
import {join} from 'node:path';
import {setTimeout as sleep} from 'node:timers/promises';
import {pipeline} from 'node:stream/promises';
import {createWriteStream} from 'node:fs';
import {Readable} from 'node:stream';
assert.equal(process.platform,'win32');
assert.equal(process.env.GITHUB_ACTIONS,'true');
assert.equal(process.env.RUNNER_ENVIRONMENT,'github-hosted');
const root=join(process.env.RUNNER_TEMP,'bag-published-062-fixture');
mkdirSync(root,{recursive:true});const install=join(root,'installed'), profile=join(root,'upgrade-profile'), portableProfile=join(root,'portable-profile');
mkdirSync(profile,{recursive:true});mkdirSync(portableProfile,{recursive:true});
const assets=[['0.6.1','Setup',126871315,'6a58dbbf65592a90e3009b12b130f5e2ebcb79b2744aa74a9d82090a7dcf192e'],['0.6.2','Setup',126872035,'6feab5f2dcb297b80d9f7a68e5a707366fb0ae2c02b24c723e8ea0d7e0b2d888'],['0.6.2','Portable',115615506,'579fc3ac52f26da9e7b8a800035e07e4783c3eb7b5ad3663ed8945fc89140aa6']];
const tagResponse=await fetch('https://api.github.com/repos/borizzzru-dot/BAG/git/ref/tags/win-v0.6.2',{headers:{'User-Agent':'BAG-published-install-verification'}});assert(tagResponse.ok);const tag=await tagResponse.json();assert.equal(tag.object.type,'commit');assert.equal(tag.object.sha,'500e9292e74a546eb88861eaef78688e11770f1f');console.log('Verified public stable release ref',tag.object.sha);
const assetPath=(version,kind)=>join(root,`BAG-${kind}-${version}.exe`);
async function sha(file){const h=createHash('sha256');for await(const b of createReadStream(file))h.update(b);return h.digest('hex');}
for(const [version,kind,size,digest] of assets){
 const name=`BAG-${kind}-${version}.exe`,url=`https://github.com/borizzzru-dot/BAG/releases/download/win-v${version}/${name}`;
 const release=await fetch(`https://api.github.com/repos/borizzzru-dot/BAG/releases/tags/win-v${version}`,{headers:{'User-Agent':'BAG-published-install-verification'}});
 assert(release.ok,'GitHub release metadata unavailable');const metadata=await release.json();
 if(version==='0.6.2'){assert.equal(metadata.tag_name,'win-v0.6.2');assert.equal(metadata.target_commitish,'500e9292e74a546eb88861eaef78688e11770f1f');assert.equal(metadata.draft,false);assert.equal(metadata.prerelease,false);}
 const a=metadata.assets.find(x=>x.name===name);
 if(version==='0.6.2')assert.equal(a?.id,kind==='Setup'?967159599:967159600);
 assert.equal(a?.digest,'sha256:'+digest);assert.equal(a.size,size);assert.equal(a.browser_download_url,url);
 const r=await fetch(url,{signal:AbortSignal.timeout(300000)});assert(r.ok,'Published asset unavailable');
 await pipeline(Readable.fromWeb(r.body),createWriteStream(assetPath(version,kind),{flags:'wx'}));
 assert.equal(statSync(assetPath(version,kind)).size,size);assert.equal(await sha(assetPath(version,kind)),digest);
 console.log(name,'published size and SHA-256 verified');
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
  return {ev,until,screenshot,stop,graceful};
 }catch(e){await stop();throw e;}
}
async function uiChecks(a,version,dpr,isPortable,label){
 await a.until('!!document.querySelector(".onb") || !!document.querySelector(".app")');
 const info=await a.ev('native.info()');assert.equal(info.version,version);assert.equal(info.platform,'win32');assert.equal(info.portable,isPortable);
 await a.until('document.fonts.status==="loaded"');
 if(version==='0.6.2'){
   try{const audio=await a.ev(`(async()=>{try{const d=await navigator.mediaDevices.enumerateDevices();return {rendererAudioOutput:d.filter(x=>x.kind==='audiooutput').length,rendererAudioInput:d.filter(x=>x.kind==='audioinput').length,displayMediaAPI:typeof navigator.mediaDevices.getDisplayMedia==='function'};}catch(_){return {unavailable:true};}})()`);
   console.log('Renderer audio endpoint visibility (no capture requested)',JSON.stringify(audio));}catch(_){console.log('Renderer audio endpoint visibility unavailable');}
 }
 const layout=await a.ev(`({dpr:devicePixelRatio, width:innerWidth, scroll:document.documentElement.scrollWidth, fonts:document.fonts.status, visible:document.body.innerText.includes('BAG')})`);
 assert(Math.abs(layout.dpr-dpr)<0.02,'Forced Chromium scale factor mismatch');assert(layout.scroll<=layout.width+1,'Unexpected horizontal body overflow');assert.equal(layout.fonts,'loaded');
 if(version==='0.6.2'){
   await a.until("document.documentElement.dataset.captionOverlay==='on'&&document.documentElement.dataset.captionApplied==='on'");
   const g=await a.ev(`(()=>{const o=navigator.windowControlsOverlay,r=o.getTitlebarAreaRect(),c=document.querySelector('#bag-caption').getBoundingClientRect(),d=document.querySelector('.bag-caption-drag').getBoundingClientRect(),root=document.querySelector('#root').getBoundingClientRect();return {visible:o.visible,caption:c.height,areaHeight:r.height,dragX:d.x,areaX:r.x,dragWidth:d.width,areaWidth:r.width,rootTop:root.top,rootBottom:root.bottom,viewport:innerHeight,label:document.querySelector('#bag-caption span').textContent,icon:document.querySelector('#bag-caption img').naturalWidth,drag:(getComputedStyle(document.querySelector('.bag-caption-drag')).getPropertyValue('app-region')||getComputedStyle(document.querySelector('.bag-caption-drag')).getPropertyValue('-webkit-app-region')).trim()};})()`);
   assert(g.visible&&g.areaHeight>0&&g.areaWidth>0,JSON.stringify(g));assert(Math.abs(g.caption-g.areaHeight)<=1&&Math.abs(g.dragX-g.areaX)<=1&&Math.abs(g.dragWidth-g.areaWidth)<=1,JSON.stringify(g));
   assert(g.rootTop>=g.caption-1&&g.rootBottom<=g.viewport+1,JSON.stringify(g));assert.equal(g.drag,'drag');assert.equal(g.label,'BAG');assert(g.icon>0);
   console.log('Native caption geometry',JSON.stringify(g));
 }
 await a.screenshot(label);
 console.log(label,'real renderer ready at Chromium scale',layout.dpr);
}
async function installedFullscreenCheck(a,maximized){
 // Test native window behavior with synthetic active-call eligibility only.
 // No peer call, camera, microphone, or device capture is created.
 const before=await a.ev('native.callFocusState()');
 assert(before&&!before.fullscreen&&!before.engaged,'Unexpected initial fullscreen state');assert.equal(before.maximized,maximized);
 const denied=await a.ev('native.callFocusSet(true)');assert.equal(denied.engaged,false);assert.equal(denied.fullscreen,false);
 try{
  await a.ev('native.callFocusActive(true)');await a.ev('native.callFocusSet(true)');
  await a.until('native.callFocusState().then(s=>s.engaged&&s.fullscreen&&Math.abs(s.bounds.height-screen.height)<=2&&Math.abs(s.bounds.width-screen.width)<=2)');
  await a.until('document.documentElement.dataset.captionOverlay==="off"&&document.querySelector("#bag-caption").getBoundingClientRect().height===0&&native.callFocusState().then(s=>s.captionHeight===0&&!s.maximized)');
  console.log('Raw WCO diagnostic (metadata may be stale)',await a.ev('(()=>{const o=navigator.windowControlsOverlay,r=o.getTitlebarAreaRect();return {visible:o.visible,height:r.height,caption:document.querySelector("#bag-caption").getBoundingClientRect().height};})()'));
  await a.screenshot('installed-native-fullscreen-'+maximized);
  await a.ev('native.callFocusSet(false)');
  await a.until(`native.callFocusState().then(s=>!s.engaged&&!s.fullscreen&&!s.restoring&&s.maximized===${maximized})`);
  const restored=await a.ev('native.callFocusState()');assert.deepEqual(restored.bounds,before.bounds);assert.deepEqual(restored.normalBounds,before.normalBounds);assert.equal(restored.maximized,before.maximized);assert.equal(restored.captionHeight,36);
  await a.until('navigator.windowControlsOverlay.visible&&document.documentElement.dataset.captionOverlay==="on"');
  // Synthetic loss of active-call eligibility must leave fullscreen as well.
  await a.ev('native.callFocusSet(true)');await a.until('native.callFocusState().then(s=>s.engaged&&s.fullscreen)');
  await a.ev('native.callFocusActive(false)');await a.until('native.callFocusState().then(s=>!s.fullscreen&&!s.engaged&&!s.restoring)');
  const after=await a.ev('native.callFocusState()');assert.deepEqual(after.bounds,before.bounds);assert.deepEqual(after.normalBounds,before.normalBounds);assert.equal(after.captionHeight,36);
  await a.until('navigator.windowControlsOverlay.visible&&document.documentElement.dataset.captionOverlay==="on"');
  await a.screenshot('installed-fullscreen-restored-'+maximized);
  console.log('Installed native fullscreen and exact bounds/caption restored with synthetic eligibility and no physical call, initial maximized=',maximized);
 }finally{await a.ev('native.callFocusActive(false)').catch(()=>{});}
}
let a;const failures=[];
try{
 const exe=await installVersion('0.6.1');
 a=await launch(exe,profile,1);
 await uiChecks(a,'0.6.1',1,false,'old-onboarding-100');
 // Existing 0.6.1 may have its known redirect issue. Observe the real installed
 // native updater, without invoking launch or weakening any OS protections.
 try{
   const selected=await a.ev('native.checkUpdate()');
   if(selected?.version==='0.6.2'){
     assert.equal(selected.sha256,'6feab5f2dcb297b80d9f7a68e5a707366fb0ae2c02b24c723e8ea0d7e0b2d888');assert.equal(selected.size,126872035);
     console.log('Earlier installed app recognizes exact stable 0.6.2 update metadata');
     // Observe the earlier downloader; this is not the fixed 0.6.2 downloader.
     const transfer=await a.ev("native.downloadUpdate('0.6.2')");
     console.log('Earlier 0.6.1 native download result (no launch)',JSON.stringify({ok:transfer?.ok,ready:transfer?.ready,message:transfer?.message}));
   }else console.log('Earlier 0.6.1 update metadata unavailable or newer release present; independent install continues');
 }catch(e){console.log('Earlier installed updater observation incomplete:',e.message);await a.ev('native.cancelUpdate()').catch(()=>{});}
 const seeded=await a.ev(`(async()=>{
   const {emptyState}=await import('app://bag/core/client.js');
   const store=await import('app://bag/ui/store.js');
   const st=emptyState();st.serverUrl='ws://127.0.0.1:1';
   st.profile={id:'fixture_owner',name:'Fixture owner',pub:'fixture-public',priv:'fixture-private',token:'fixture-token'};
   st.chats.fixture_peer={unread:0,lastTime:0};st.contacts.push({id:'fixture_peer',name:'Fixture peer',pub:'',pendingPub:'',fav:false,keyChanged:false});
   st.messages.fixture_peer=[{id:'fixture_msg',text:'published-upgrade-sentinel',fromMe:false,status:'delivered',time:Date.now(),att:{kind:'file',name:'fixture.bin',mime:'application/octet-stream',size:13,data:btoa('fixture bytes')}}];
   st.messages.fixture_peer.push({id:'fixture_queued',text:'offline-outbox-sentinel',fromMe:true,status:'sending',time:Date.now()});
   if(await store.saveState(native,st)!==true)return false;
   const back=await store.loadStateEx(native);
   return back.st?.messages.fixture_peer[0].text==='published-upgrade-sentinel'&&back.st.messages.fixture_peer[1]?.text==='offline-outbox-sentinel'&&back.st.messages.fixture_peer[1]?.status==='sending'&&await store.getBlob('fixture_msg')===btoa('fixture bytes');
 })()`);
 assert.equal(seeded,true,'Published 0.6.1 did not persist synthetic history');
 await a.screenshot('old-history-seeded');await a.graceful();a=null;
 assert(existsSync(join(profile,'secret.bin')),'Old encrypted test profile missing its credential file');
 assert(existsSync(join(profile,'IndexedDB')),'Legacy test profile missing IndexedDB');
 const updated=await installVersion('0.6.2');assert.equal(updated,exe);
 assert(existsSync(join(profile,'IndexedDB')),'Installer deleted fixture profile before migration');
 a=await launch(updated,profile,1.25);
 await a.until('!!document.querySelector(".app") && window.__bag?.client?.state?.profile?.id==="fixture_owner"');
 await uiChecks(a,'0.6.2',1.25,false,'upgraded-125');
 try{
  const selected=await a.ev('native.checkUpdate()');
  if(selected?.version==='0.6.2'){assert.equal(selected.sha256,'6feab5f2dcb297b80d9f7a68e5a707366fb0ae2c02b24c723e8ea0d7e0b2d888');assert.equal(selected.size,126872035);console.log('Installed 0.6.2 native metadata verified exact current stable release');}
  else console.log('Installed 0.6.2 native metadata observation unavailable or newer release present');
 }catch(e){console.log('Installed updater metadata observation incomplete:',e.message);}
 const verified=await a.ev(`(async()=>{
   const store=await import('app://bag/ui/store.js'),state=window.__bag.client.state;
   if(state.serverUrl!=='ws://127.0.0.1:1'||state.messages.fixture_peer[0].text!=='published-upgrade-sentinel')return false;
   if(await store.getBlob('fixture_msg')!==btoa('fixture bytes'))return false;
   if(!state.messages.fixture_peer.some(m=>m.id==='fixture_queued'&&m.text==='offline-outbox-sentinel'&&m.status==='sending'))return false;
   const names=(await indexedDB.databases()).map(d=>d.name);
   return names.includes('bag-desktop-encrypted-v1')&&!names.includes('bag-desktop');
 })()`);
 assert.equal(verified,true,'Published 0.6.2 did not retain history, attachment and outbox');
 assert.equal(readFileSync(join(profile,'secret.bin')).subarray(0,2).toString(),'E2');
 assert.equal(readFileSync(join(profile,'secret.rec')).subarray(0,2).toString(),'R2');
 console.log('Actual NSIS 0.6.1 → 0.6.2 upgrade, no explicit uninstall: synthetic encrypted history, attachment, outbox and OS-protected credentials preserved');
 const persisted=await a.ev(`(async()=>{const store=await import('app://bag/ui/store.js');const st=window.__bag.client.state;return await store.saveState(native,st)===true;})()`);
 assert.equal(persisted,true,'Explicit strict persisted state acknowledgement');
 await a.graceful();a=null;
 const verifyRestart=async(label)=>{
   a=await launch(updated,profile,1);
   await a.until('!!document.querySelector(".app") || !!document.querySelector(".onb")');
   const diagnostic=await a.ev(`(async()=>{const store=await import('app://bag/ui/store.js');const r=await store.loadStateEx(native);return {onboarding:!!document.querySelector('.onb'),message:document.querySelector('.onb .err')?.textContent||'',profileMatches:r.st?.profile.id==='fixture_owner',problem:r.problem||'',detail:r.detail||'',mirror:!!r.mirror,historyMatches:r.st?.messages?.fixture_peer?.[0]?.text==='published-upgrade-sentinel',blobMatches:await store.getBlob('fixture_msg')===btoa('fixture bytes'),outboxMatches:!!r.st?.messages?.fixture_peer?.some(m=>m.id==='fixture_queued'&&m.text==='offline-outbox-sentinel'&&m.status==='sending'),dbs:(await indexedDB.databases()).map(x=>x.name)};})()`);
   console.log(label,JSON.stringify(diagnostic));await a.screenshot(label);
   assert(diagnostic.profileMatches&&diagnostic.historyMatches&&diagnostic.blobMatches&&diagnostic.outboxMatches,label+' persisted data must survive');
   await uiChecks(a,'0.6.2',1,false,label);
 };
 await verifyRestart('graceful-restart-100');
 assert.equal(await a.ev(`(async()=>{const store=await import('app://bag/ui/store.js');return await store.saveState(native,window.__bag.client.state)===true;})()`),true);
 await a.stop();a=null;
 await verifyRestart('abrupt-after-ack-restart-100');await a.graceful();a=null;
}catch(e){failures.push(e);console.log('Upgrade verification failure:',e.message);await a?.stop();a=null;}
for(const maximized of [false,true])try{
 const focusProfile=join(root,'fullscreen-profile-'+maximized);mkdirSync(focusProfile,{recursive:true});
 writeFileSync(join(focusProfile,'shell-prefs.json'),JSON.stringify({maximized,bounds:{x:40,y:40,width:940,height:620}}));
 a=await launch(join(install,'BAG.exe'),focusProfile,1);
 await a.until(`!!document.querySelector('.onb')&&native.callFocusState().then(s=>s.maximized===${maximized})`);await uiChecks(a,'0.6.2',1,false,'installed-fullscreen-onboarding-'+maximized);
 await installedFullscreenCheck(a,maximized);await a.graceful();a=null;
}catch(e){failures.push(e);console.log('Native fullscreen verification failure:',e.message);await a?.stop();a=null;}
try{
 a=await launch(assetPath('0.6.2','Portable'),portableProfile,1.25);
 await a.until('!!document.querySelector(".onb")');await uiChecks(a,'0.6.2',1.25,true,'portable-125');await a.stop();a=null;
}catch(e){failures.push(e);console.log('Portable verification failure:',e.message);await a?.stop();a=null;}
try{
 const updated=join(install,'BAG.exe');
 // Read-only OS audio endpoint census; no audio setting/service changes.
 const audioOS=spawnSync('powershell.exe',['-NoProfile','-Command',`$s=@(Get-Service Audiosrv,AudioEndpointBuilder -ErrorAction SilentlyContinue|Select-Object Name,@{n='Status';e={$_.Status.ToString()}});$base='HKLM:\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\MMDevices\\Audio';$r=@(Get-ChildItem "$base\\Render" -ErrorAction SilentlyContinue|ForEach-Object{Get-ItemProperty -LiteralPath $_.PSPath -Name DeviceState -ErrorAction SilentlyContinue});$c=@(Get-ChildItem "$base\\Capture" -ErrorAction SilentlyContinue|ForEach-Object{Get-ItemProperty -LiteralPath $_.PSPath -Name DeviceState -ErrorAction SilentlyContinue});[pscustomobject]@{services=$s;renderEndpoints=$r.Count;activeRender=@($r|Where-Object {$_.DeviceState -band 1}).Count;captureEndpoints=$c.Count;activeCapture=@($c|Where-Object {$_.DeviceState -band 1}).Count}|ConvertTo-Json -Compress`],{encoding:'utf8'});
 if(audioOS.status===0&&audioOS.stdout.trim())console.log('Windows audio endpoint census (no WASAPI capture test)',audioOS.stdout.trim());else console.log('Windows audio endpoint census unavailable');
 // Observe actual Windows shortcuts and PE icon without touching desktop layout.
 const ps=spawnSync('powershell.exe',['-NoProfile','-Command',`$desktop=[Environment]::GetFolderPath('Desktop');$start=[Environment]::GetFolderPath('Programs');$w=New-Object -ComObject WScript.Shell;$links=@(Get-ChildItem -LiteralPath $desktop,$start -Filter 'BAG.lnk' -Recurse -ErrorAction SilentlyContinue|ForEach-Object{$s=$w.CreateShortcut($_.FullName);[pscustomobject]@{Target=$s.TargetPath;Icon=$s.IconLocation}});$links|ConvertTo-Json -Compress`],{encoding:'utf8'});
 if(ps.status===0&&ps.stdout.trim()){
   const links=[JSON.parse(ps.stdout.trim())].flat();assert(links.some(x=>x.Target.toLowerCase()===updated.toLowerCase()),'BAG shortcut does not target installed exe');console.log('Observed',links.length,'BAG shortcut(s); at least one targets installed exe');
 }else console.log('Shortcut metadata unavailable on runner; not verified');
 const icon=spawnSync('powershell.exe',['-NoProfile','-Command',`Add-Type -AssemblyName System.Drawing;$i=[Drawing.Icon]::ExtractAssociatedIcon($env:BAG_CHECK_EXE);if($null -eq $i){exit 1};Write-Output ('{0}x{1}' -f $i.Width,$i.Height);$i.Dispose()`],{env:{...process.env,BAG_CHECK_EXE:updated},encoding:'utf8'});
 assert.equal(icon.status,0,'Installed PE associated icon not extractable');assert.match(icon.stdout.trim(),/^\d+x\d+$/);console.log('Extracted installed associated icon',icon.stdout.trim());
}catch(e){failures.push(e);console.log('Shortcut/icon verification failure:',e.message);}finally{await a?.stop();}
if(failures.length)throw new AggregateError(failures,'Independent published Windows checks failed');
