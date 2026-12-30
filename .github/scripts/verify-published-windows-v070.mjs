// Only runs on disposable GitHub-hosted Windows runner. Exact public 0.6.3 and 0.7.0 release bytes, no rebuild.
import assert from 'node:assert/strict';
import {spawn,spawnSync} from 'node:child_process';
import {mkdirSync,statSync,createReadStream,writeFileSync,existsSync,readFileSync,readdirSync} from 'node:fs';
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
for(const k of ['BAG_SETUP_SHA','BAG_PORTABLE_SHA'])assert.match(process.env[k]||'',/^[a-f0-9]{64}$/);
for(const k of ['BAG_SETUP_SIZE','BAG_PORTABLE_SIZE'])assert(Number.isSafeInteger(Number(process.env[k]))&&Number(process.env[k])>0);
assert.match(process.env.BAG_RELEASE_COMMIT||'',/^[a-f0-9]{40}$/);
const root=join(process.env.RUNNER_TEMP,'bag-published-070-fixture');
mkdirSync(root,{recursive:true});const install=join(root,'installed'), profile=join(root,'upgrade-profile'), portableProfile=join(root,'portable-profile');
mkdirSync(profile,{recursive:true});mkdirSync(portableProfile,{recursive:true});
const assets=[['0.6.3','Setup',126881775,'8b7352a8ac10c83c530053e1f0ee9bee864124bd277514902cbad525969f15b4'],['0.7.0','Setup',Number(process.env.BAG_SETUP_SIZE),process.env.BAG_SETUP_SHA],['0.7.0','Portable',Number(process.env.BAG_PORTABLE_SIZE),process.env.BAG_PORTABLE_SHA]];
const tagResponse=await fetch('https://api.github.com/repos/borizzzru-dot/BAG/git/ref/tags/win-v0.7.0',{headers:{'User-Agent':'BAG-published-install-verification'}});assert(tagResponse.ok);const tag=await tagResponse.json();assert.equal(tag.object.type,'commit');assert.equal(tag.object.sha,process.env.BAG_RELEASE_COMMIT);console.log('Verified public stable release ref',tag.object.sha);
const assetPath=(version,kind)=>join(root,`BAG-${kind}-${version}.exe`);
async function sha(file){const h=createHash('sha256');for await(const b of createReadStream(file))h.update(b);return h.digest('hex');}
for(const [version,kind,size,digest] of assets){
 const name=`BAG-${kind}-${version}.exe`,url=`https://github.com/borizzzru-dot/BAG/releases/download/win-v${version}/${name}`;
 const release=await fetch(`https://api.github.com/repos/borizzzru-dot/BAG/releases/tags/win-v${version}`,{headers:{'User-Agent':'BAG-published-install-verification'}});
 assert(release.ok,'GitHub release metadata unavailable');const metadata=await release.json();
 if(version==='0.7.0'){assert.equal(metadata.tag_name,'win-v0.7.0');assert.equal(metadata.target_commitish,process.env.BAG_RELEASE_COMMIT);assert.equal(metadata.draft,false);assert.equal(metadata.prerelease,false);}
 const a=metadata.assets.find(x=>x.name===name);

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
  return {ev,until,screenshot,stop,graceful,pid:p.pid};
 }catch(e){await stop();throw e;}
}
async function uiChecks(a,version,dpr,isPortable,label){
 await a.until('!!document.querySelector(".onb") || !!document.querySelector(".app")');
 const info=await a.ev('native.info()');assert.equal(info.version,version);assert.equal(info.platform,'win32');assert.equal(info.portable,isPortable);
 await a.until('document.fonts.status==="loaded"');
 if(version==='0.7.0'){
   try{const audio=await a.ev(`(async()=>{try{const d=await navigator.mediaDevices.enumerateDevices();return {rendererAudioOutput:d.filter(x=>x.kind==='audiooutput').length,rendererAudioInput:d.filter(x=>x.kind==='audioinput').length,displayMediaAPI:typeof navigator.mediaDevices.getDisplayMedia==='function'};}catch(_){return {unavailable:true};}})()`);
   console.log('Renderer audio endpoint visibility (no capture requested)',JSON.stringify(audio));}catch(_){console.log('Renderer audio endpoint visibility unavailable');}
 }
 const layout=await a.ev(`({dpr:devicePixelRatio, width:innerWidth, scroll:document.documentElement.scrollWidth, fonts:document.fonts.status, visible:document.body.innerText.includes('BAG')})`);
 assert(Math.abs(layout.dpr-dpr)<0.02,'Forced Chromium scale factor mismatch');assert(layout.scroll<=layout.width+1,'Unexpected horizontal body overflow');assert.equal(layout.fonts,'loaded');
 if(version==='0.7.0'){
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

function downloadsPath(){
 const ps=spawnSync('powershell.exe',['-NoProfile','-Command',"$shell=New-Object -ComObject Shell.Application;$shell.NameSpace('shell:Downloads').Self.Path"],{encoding:'utf8',timeout:10000});
 const dir=ps.status===0&&ps.stdout.trim()?ps.stdout.trim():join(process.env.USERPROFILE,'Downloads');
 assert(existsSync(dir),'Runner Downloads directory unavailable');return dir;
}
function updateDirs(dir){return readdirSync(dir,{withFileTypes:true}).filter(x=>x.isDirectory()&&x.name.startsWith('BAG-update-')).map(x=>x.name);}
const setupVersion='0.7.0', setupName='BAG-Setup-0.7.0.exe', setupSize=Number(process.env.BAG_SETUP_SIZE),setupSha=process.env.BAG_SETUP_SHA;
function peVersion(exe){
 const p=spawnSync('powershell.exe',['-NoProfile','-Command',"(Get-Item -LiteralPath $env:BAG_CHECK_EXE).VersionInfo.ProductVersion"],{env:{...process.env,BAG_CHECK_EXE:exe},encoding:'utf8',timeout:10000});return p.status===0?p.stdout.trim():'';
}
// UI Automation operates only the exact BAG process and BAG's own named
// confirmation. It does NOT click SmartScreen, UAC, Defender or OS dialogs.
function confirmBagUpdate(pid) {
 const script = [
 'Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes',
 '$root=[Windows.Automation.AutomationElement]::RootElement',
 '$scope=[Windows.Automation.TreeScope]::Descendants',
 '$prop=[Windows.Automation.AutomationElement]::NameProperty',
 '$owner=[Windows.Automation.AutomationElement]::ProcessIdProperty',
 '$condition=[Windows.Automation.AndCondition]::new([Windows.Automation.PropertyCondition]::new($owner,[int]$env:BAG_OWNER_PID),[Windows.Automation.PropertyCondition]::new($prop,"Обновление BAG"))',
 'for($i=0;$i -lt 35;$i++){',
 ' $dlg=$root.FindFirst($scope,$condition);if($dlg){',
 ' $expected=$dlg.FindFirst($scope,([Windows.Automation.PropertyCondition]::new($prop,"Открыть установщик BAG 0.7.0?")))',
 ' $button=$dlg.FindFirst($scope,([Windows.Automation.PropertyCondition]::new($prop,"Открыть установщик")))',
 ' if($expected -and $button -and $button.Current.IsEnabled -and $button.Current.ControlType.ProgrammaticName -eq "ControlType.Button"){',
 '  $inv=$button.GetCurrentPattern([Windows.Automation.InvokePattern]::Pattern);$inv.Invoke();Write-Output "BAG_CONFIRM_INVOKED";exit 0',
 ' }',
 ' }',
 ' Start-Sleep -Milliseconds 500',
 '}',
 'Write-Output "BAG_CONFIRM_NOT_ACCESSIBLE"'
 ].join(';');
 const p=spawnSync('powershell.exe',['-NoProfile','-EncodedCommand',Buffer.from(script,'utf16le').toString('base64')],{env:{...process.env,BAG_OWNER_PID:String(pid)},encoding:'utf8',timeout:25000,windowsHide:true});
 return p.status===0&&p.stdout.includes('BAG_CONFIRM_INVOKED');
}
function pollInstaller(marked,installedExe){
 // Locate only exact downloaded installer by executable image path. Never
 // operate unrelated UI or prompts. UIA inspection may be unavailable on CI.
 const script=[
 'Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes',
 '$root=[Windows.Automation.AutomationElement]::RootElement',
 '$scope=[Windows.Automation.TreeScope]::Descendants',
 '$child=[Windows.Automation.TreeScope]::Children',
 '$name=[Windows.Automation.AutomationElement]::NameProperty',
 '$pidProp=[Windows.Automation.AutomationElement]::ProcessIdProperty',
 '$ui=[Windows.Automation.Condition]::TrueCondition',
 '$blocked=$false;$seen=$false;$invoked=0',
 'for($i=0;$i -lt 90;$i++){',
 ' $v=(Get-Item -LiteralPath $env:BAG_INSTALL_EXE -ErrorAction SilentlyContinue).VersionInfo.ProductVersion',
 ' if($v -match "^0\\.7\\.0(\\.0)?$"){Write-Output "INSTALLED_BY_SHELL";exit 0}',
 ' $top=@($root.FindAll($child,$ui));foreach($w in $top){',
 '   $title=$w.Current.Name;if($title -match "(?i)SmartScreen|Windows protected your PC|Система Windows защитила ваш компьютер|Вредоносное приложение|threat found"){ $blocked=$true }',
 ' }',
 ' if($blocked){Write-Output "SECURITY_PROMPT_OBSERVED";exit 0}',
 ' $procs=@(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue|Where-Object {$_.ExecutablePath -and $_.ExecutablePath -ieq $env:BAG_MARKED_INSTALLER})',
 ' foreach($p in $procs){$seen=$true;',
 '   foreach($w in $top){if($w.Current.ProcessId -ne $p.ProcessId -or $w.Current.Name -notmatch "(?i)^BAG.*(Setup|Установка)|^(Setup|Установка).*BAG"){continue}',
 '     foreach($label in @("Далее >","Далее","Установить","Готово","Next >","Install","Finish")){',
 '       $button=$w.FindFirst($scope,([Windows.Automation.PropertyCondition]::new($name,$label)))',
 '       if($button -and $button.Current.IsEnabled -and $button.Current.ControlType.ProgrammaticName -eq "ControlType.Button"){',
 '         try{$pattern=$button.GetCurrentPattern([Windows.Automation.InvokePattern]::Pattern);$pattern.Invoke();$invoked++;break}catch{}',
 '       }',
 '     }',
 '   }',
 ' }',
 ' Start-Sleep -Milliseconds 500',
 '}',
 'if($seen){Write-Output ("INSTALLER_SEEN_UI_STEPS_"+$invoked)}else{Write-Output "INSTALLER_NOT_OBSERVED"}'
 ].join(';');
 const p=spawnSync('powershell.exe',['-NoProfile','-EncodedCommand',Buffer.from(script,'utf16le').toString('base64')],{env:{...process.env,BAG_MARKED_INSTALLER:marked,BAG_INSTALL_EXE:installedExe},encoding:'utf8',timeout:75000,windowsHide:true});
 return p.status===0?p.stdout.trim():'INSTALLER_UI_UNAVAILABLE';
}
async function waitForGui(a,expr,seconds=180){const expires=Date.now()+seconds*1000;while(Date.now()<expires){try{if(await a.ev(expr))return;}catch{}await sleep(500);}throw Error('In-app update UI timeout: '+expr);}
async function actualUpdate(a,exe){
 const dir=downloadsPath(),before=new Set(updateDirs(dir));
 await a.ev("document.querySelector('.side-h button[title=\"Настройки\"]').click()");
 await a.until("!!document.querySelector('.set nav button[data-t=\"about\"]')");
 await a.ev("document.querySelector('.set nav button[data-t=\"about\"]').click()");
 await a.until("!!document.querySelector('section[aria-label=\"Обновления BAG\"]')");
 const section="document.querySelector('section[aria-label=\"Обновления BAG\"]')";
 const click=async(label)=>await a.ev("[..."+section+".querySelectorAll('button')].find(x=>x.textContent==="+JSON.stringify(label)+"&&!x.disabled).click()");
 await click('Проверить обновления');
 await waitForGui(a,section+".innerText.includes('Доступна версия 0.7.0')",60);
 const selected=await a.ev('native.checkUpdate()');assert.equal(selected.version,setupVersion);assert.equal(selected.sha256,setupSha);assert.equal(selected.size,setupSize);
 await click('Скачать обновление');
 await waitForGui(a,"[..."+section+".querySelectorAll('button')].some(x=>x.textContent==='Установить обновление'&&!x.disabled)",300);
 assert.match(await a.ev(section+'.innerText'),/размер и SHA-256 проверены/);
 const newDirs=updateDirs(dir).filter(x=>!before.has(x));
 const marked=newDirs.map(x=>join(dir,x,setupName)).filter(existsSync);assert.equal(marked.length,1,'Exactly one genuine update download expected');
 const file=marked[0],canonical='https://github.com/borizzzru-dot/BAG/releases/download/win-v0.7.0/'+setupName;
 assert.equal(statSync(file).size,setupSize);assert.equal(await sha(file),setupSha);
 assert.equal(readFileSync(file+':Zone.Identifier','utf8'),'[ZoneTransfer]\r\nZoneId=3\r\nHostUrl='+canonical+'\r\n');
 await a.screenshot('actual-063-downloaded-070');
 console.log('PASS: real published 0.6.3 About UI discovered and downloaded exact published 0.7.0 via trusted redirect, independently verified size/SHA-256/Zone.Identifier.');
 await click('Установить обновление');
 const confirmed=confirmBagUpdate(a.pid);
 if(!confirmed){console.log('BAG own native confirmation unavailable to CI UI automation; shell launch not verified. No security prompt interaction.');return {ok:false,blocked:false,confirmed:false};}
 console.log('Exact BAG application-owned native confirmation invoked; no OS security controls touched.');
 const shellState=await a.ev(section+'.innerText').catch(()=>'app closed or UI unavailable');
 console.log('Post-confirm app status',shellState.slice(0,400));
 await a.graceful().catch(()=>a.stop());
 const observation=pollInstaller(file,exe);console.log('Ordinary Windows shell installer observation',observation);
 if(observation==='SECURITY_PROMPT_OBSERVED')return {ok:false,blocked:true,confirmed:true};
 const ok=/^0\.7\.0(?:\.0)?$/.test(peVersion(exe));
 return {ok,blocked:false,confirmed:true,observation,file};
}
async function presentationCheck(a){
 const names=['bag-cam-remote','bag-cam-local','bag-cam-screen','bag-cam-localScreen','bag-chat'];
 assert.equal(await a.ev("window.open('about:blank','bag-chat')===null"),true);
 await a.ev('native.callFocusActive(true)');
 try{
  for(const name of names){assert.equal(await a.ev("window.open('about:blank',"+JSON.stringify(name)+")!==null"),true);if(name!=='bag-chat'){const ready=await a.ev('native.callWindowReady('+JSON.stringify(name)+',false)');assert(ready.ready);}}
  await a.until('native.callWindowsState().then(w=>w.length===5&&w.every(x=>x.visible&&!x.top))');
  await a.ev("native.popTop('bag-cam-screen',true)");
  await a.until("native.callWindowsState().then(w=>w.filter(x=>x.top).map(x=>x.name).join('|')==='bag-cam-screen')");
  assert.equal(await a.ev("window.open('about:blank','bag-chat')===window.open('','bag-chat')"),true);
  assert.equal(await a.ev("window.open('','bag-chat').open('about:blank','untrusted')===null"),true);
  await a.ev("window.open('','bag-cam-local').close()");
  await a.until('native.callWindowsState().then(w=>w.length===4)');
  console.log('Published executable real native child registry/window bounds/pin/close/singleton checked with synthetic eligibility only; no physical call.');
 }finally{await a.ev('native.callFocusActive(false)');await a.until('native.callWindowsState().then(w=>w.length===0)');}
}
let a,securityBlocked=false;const failures=[];
try{
 const exe=await installVersion('0.6.3');
 a=await launch(exe,profile,1);
 await uiChecks(a,'0.6.3',1,false,'old-onboarding-100');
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
 assert.equal(seeded,true,'Published 0.6.3 did not persist synthetic history');
 await a.screenshot('old-history-seeded');await a.graceful();a=null;
 assert(existsSync(join(profile,'secret.bin')),'Old encrypted test profile missing its credential file');
 assert(existsSync(join(profile,'IndexedDB')),'Legacy test profile missing IndexedDB');
 a=await launch(exe,profile,1);
 await a.until('!!document.querySelector(".app") && window.__bag?.client?.state?.profile?.id==="fixture_owner"');
 assert.equal(await a.ev("native.info().then(x=>x.version)"),'0.6.3');
 assert.equal(await a.ev(`(async()=>{const store=await import('app://bag/ui/store.js');return await store.saveState(native,window.__bag.client.state)===true;})()`),true);
 let updateOutcome;
 try{updateOutcome=await actualUpdate(a,exe);}
 catch(e){failures.push(e);console.log('Actual in-app update regression:',e.message);}
 finally{await a?.stop();a=null;}
 securityBlocked=updateOutcome?.blocked===true;assert(!securityBlocked,'Windows security prompt observed; no fallback installation after an OS security block');
 let updated=exe;
 if(updateOutcome?.ok)console.log('PASS: in-app updater opened normal Windows installer; published 0.7.0 actually installed.');
 else {
   console.log('Separate diagnostic NSIS installation: real in-app download/launch outcome recorded separately; not a claim that normal shell upgrade completed.');
   if(updateOutcome?.file){const cmd='Get-CimInstance Win32_Process | Where-Object {$_.ExecutablePath -and $_.ExecutablePath -ieq $env:BAG_TEST_INSTALLER} | ForEach-Object {Stop-Process -Id $_.ProcessId -ErrorAction SilentlyContinue}';spawnSync('powershell.exe',['-NoProfile','-Command',cmd],{env:{...process.env,BAG_TEST_INSTALLER:updateOutcome.file},encoding:'utf8',timeout:10000});}
   updated=await installVersion('0.7.0');
 }
 assert.equal(updated,exe);
 assert(existsSync(join(profile,'IndexedDB')),'Installer deleted fixture profile before migration');
 a=await launch(updated,profile,1.25);
 await a.until('!!document.querySelector(".app") && window.__bag?.client?.state?.profile?.id==="fixture_owner"');
 await uiChecks(a,'0.7.0',1.25,false,'upgraded-125');
 const verified=await a.ev(`(async()=>{
   const store=await import('app://bag/ui/store.js'),state=window.__bag.client.state;
   if(state.serverUrl!=='ws://127.0.0.1:1'||state.messages.fixture_peer[0].text!=='published-upgrade-sentinel')return false;
   if(await store.getBlob('fixture_msg')!==btoa('fixture bytes'))return false;
   if(!state.messages.fixture_peer.some(m=>m.id==='fixture_queued'&&m.text==='offline-outbox-sentinel'&&m.status==='sending'))return false;
   const names=(await indexedDB.databases()).map(d=>d.name);
   return names.includes('bag-desktop-encrypted-v1')&&!names.includes('bag-desktop');
 })()`);
 assert.equal(verified,true,'Published 0.7.0 did not retain history, attachment and outbox');
 assert.equal(readFileSync(join(profile,'secret.bin')).subarray(0,2).toString(),'E2');
 assert.equal(readFileSync(join(profile,'secret.rec')).subarray(0,2).toString(),'R2');
 console.log('Actual installed 0.6.3 → 0.7.0, no explicit uninstall: synthetic encrypted history, attachment, outbox and OS-protected credentials preserved');
 const persisted=await a.ev(`(async()=>{const store=await import('app://bag/ui/store.js');const st=window.__bag.client.state;return await store.saveState(native,st)===true;})()`);
 assert.equal(persisted,true,'Explicit strict persisted state acknowledgement');
 await a.graceful();a=null;
 const verifyRestart=async(label)=>{
   a=await launch(updated,profile,1);
   await a.until('!!document.querySelector(".app") || !!document.querySelector(".onb")');
   const diagnostic=await a.ev(`(async()=>{const store=await import('app://bag/ui/store.js');const r=await store.loadStateEx(native);return {onboarding:!!document.querySelector('.onb'),message:document.querySelector('.onb .err')?.textContent||'',profileMatches:r.st?.profile.id==='fixture_owner',problem:r.problem||'',detail:r.detail||'',mirror:!!r.mirror,historyMatches:r.st?.messages?.fixture_peer?.[0]?.text==='published-upgrade-sentinel',blobMatches:await store.getBlob('fixture_msg')===btoa('fixture bytes'),outboxMatches:!!r.st?.messages?.fixture_peer?.some(m=>m.id==='fixture_queued'&&m.text==='offline-outbox-sentinel'&&m.status==='sending'),dbs:(await indexedDB.databases()).map(x=>x.name)};})()`);
   console.log(label,JSON.stringify(diagnostic));await a.screenshot(label);
   assert(diagnostic.profileMatches&&diagnostic.historyMatches&&diagnostic.blobMatches&&diagnostic.outboxMatches,label+' persisted data must survive');
   await uiChecks(a,'0.7.0',1,false,label);
 };
 await verifyRestart('graceful-restart-100');
 assert.equal(await a.ev(`(async()=>{const store=await import('app://bag/ui/store.js');return await store.saveState(native,window.__bag.client.state)===true;})()`),true);
 await a.stop();a=null;
 await verifyRestart('abrupt-after-ack-restart-100');await a.graceful();a=null;
}catch(e){failures.push(e);console.log('Upgrade verification failure:',e.message);await a?.stop();a=null;}
if(!securityBlocked)for(const maximized of [false,true])try{
 const focusProfile=join(root,'fullscreen-profile-'+maximized);mkdirSync(focusProfile,{recursive:true});
 writeFileSync(join(focusProfile,'shell-prefs.json'),JSON.stringify({maximized,bounds:{x:40,y:40,width:940,height:620}}));
 a=await launch(join(install,'BAG.exe'),focusProfile,1);
 await a.until(`!!document.querySelector('.onb')&&native.callFocusState().then(s=>s.maximized===${maximized})`);await uiChecks(a,'0.7.0',1,false,'installed-fullscreen-onboarding-'+maximized);
 await installedFullscreenCheck(a,maximized);if(!maximized)await presentationCheck(a);await a.graceful();a=null;
}catch(e){failures.push(e);console.log('Native fullscreen verification failure:',e.message);await a?.stop();a=null;}
if(!securityBlocked)try{
 a=await launch(assetPath('0.7.0','Portable'),portableProfile,1.25);
 await a.until('!!document.querySelector(".onb")');await uiChecks(a,'0.7.0',1.25,true,'portable-125');await a.stop();a=null;
}catch(e){failures.push(e);console.log('Portable verification failure:',e.message);await a?.stop();a=null;}
if(!securityBlocked)try{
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
