'use strict';
const { app, BrowserWindow, Tray, Menu, Notification, ipcMain, protocol, session, desktopCapturer, safeStorage, shell, dialog, nativeImage, net, nativeTheme, systemPreferences, screen } = require('electron');
const path = require('path');
const fs = require('fs');

const APP_ID = 'app.bag.desktop';
const STT_URL = 'https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip';
app.setAppUserModelId(APP_ID);
protocol.registerSchemesAsPrivileged([{ scheme: 'app', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true, corsEnabled: true } }]);

if (!app.requestSingleInstanceLock()) { app.quit(); process.exit(0); }

let win = null, tray = null, quitting = false;
let pendingShare = null,shareGrantEpoch=0,callWindowEpoch=0; // scoped native source grant and presentation lifecycle

// ---------- настройки оболочки ----------
const prefsFile = () => path.join(app.getPath('userData'), 'shell-prefs.json');
let prefs = { closeToTray: true, autostart: false, bounds: null, maximized: false };
function loadPrefs() { try { prefs = { ...prefs, ...JSON.parse(fs.readFileSync(prefsFile(), 'utf8')) }; } catch {} }
function savePrefs() { try { fs.writeFileSync(prefsFile(), JSON.stringify(prefs)); } catch {} }

// ---------- секреты (закрытый ключ и токен устройства): защита Windows + резервная копия, см. vault.js ----------
const { createVault, createMainLog } = require('./vault.js');
const { createDataVault, createHashSessions, protectedStorage } = require('./data-vault.js');
const { electronAssetFetch, selectRelease, releases, downloadVerified, verifyLocal, pinUpdateDirectory, cmp } = require('./verified-update.js');
let vault = null, dataVault = null, hashSessions = null, mlog = null;
const mainLog = (t) => { try { mlog?.write(t); } catch {} };
function initVault() {
  const dir = app.getPath('userData');
  try { fs.mkdirSync(dir, { recursive: true }); } catch {}
  mlog = createMainLog(path.join(dir, 'bag-main.log'));
  vault = createVault({ dir, safeStorage, log: mainLog });
  dataVault = createDataVault({ dir, safeStorage });
  hashSessions = createHashSessions();
  mainLog('запуск '+app.getVersion()+'; Electron '+process.versions.electron+'; '+process.platform+'; защита ОС: '+(protectedStorage(safeStorage)?'доступна':'нет'));
}

// ---------- окно ----------
const SRC = path.join(__dirname, 'src');
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.json': 'application/json', '.svg': 'image/svg+xml', '.png': 'image/png', '.gif': 'image/gif', '.txt': 'text/plain; charset=utf-8', '.wasm': 'application/wasm', '.mp3': 'audio/mpeg', '.ogg': 'audio/ogg', '.wav': 'audio/wav' };

const sttFile = () => path.join(app.getPath('userData'), 'stt', 'vosk-ru-0.22.tar.gz');

function registerProtocol() {
  protocol.handle('app', async (req) => {
    try {
      const u = new URL(req.url);
      let rel = decodeURIComponent(u.pathname);
      if (rel === '/stt/model.tar.gz') { // языковая модель расшифровки лежит в данных пользователя, а не в программе
        const f = sttFile();
        if (!fs.existsSync(f)) return new Response('not found', { status: 404 });
        return new Response(await fs.promises.readFile(f), { headers: { 'Content-Type': 'application/gzip', 'Cache-Control': 'no-store' } });
      }
      if (rel === '/' || rel === '') rel = '/ui/index.html';
      const file = path.normalize(path.join(SRC, rel));
      if (!file.startsWith(SRC + path.sep)) return new Response('forbidden', { status: 403 });
      const data = await fs.promises.readFile(file);
      return new Response(data, { headers: { 'Content-Type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream', 'Cache-Control': 'no-store' } });
    } catch { return new Response('not found', { status: 404 }); }
  });
}

// Single native presentation registry. Only the main trusted owner opens these
// windows; geometry is remembered, not whether a window was open.
const camWins = new Map();
const presentationReady=new WeakSet();
const MANUAL_WINDOWS=new Map([
 ['bag-cam-remote',{title:'BAG — камера собеседника',width:450,height:290,minWidth:200,minHeight:140}],
 ['bag-cam-local',{title:'BAG — моя камера',width:320,height:220,minWidth:200,minHeight:140}],
 ['bag-cam-screen',{title:'BAG — экран собеседника',width:760,height:480,minWidth:240,minHeight:160}],
 ['bag-cam-localScreen',{title:'BAG — мой экран',width:760,height:480,minWidth:240,minHeight:160}],
 ['bag-call-stage',{title:'BAG — звонок',width:1000,height:650,minWidth:440,minHeight:320}],
 ['bag-chat',{title:'BAG — чат',width:440,height:660,minWidth:340,minHeight:400}]
]);
const {fitPresentationBounds}=require('./window-bounds');
function restorePresentationBounds(w,name){
 const min=MANUAL_WINDOWS.get(name);if(!min||w.isMaximized()||w.isFullScreen()||w.isMinimized())return;
 const b=w.getBounds(), area=screen.getDisplayMatching(b).workArea;
 const next=fitPresentationBounds(b,area,min);
 if(!sameBounds(next,b))w.setBounds(next);
}
function rememberPresentation(w,name){
 if(w.isDestroyed()||!MANUAL_WINDOWS.has(name)||w.isMinimized())return;
 const b=w.getNormalBounds();
 if(Object.values(b).every(Number.isFinite)){prefs.presentationBounds={...prefs.presentationBounds,[name]:b};savePrefs();}
}
function activeDialogParent(){
 const chat=camWins.get('bag-chat');
 return chat&&!chat.isDestroyed()&&chat.isFocused()?chat:win;
}
function closePresentationWindows(){for(const w of camWins.values())if(!w.isDestroyed())w.close();}
function presentationState(){
 return [...camWins].filter(([,w])=>!w.isDestroyed()).map(([name,w])=>({name,ready:presentationReady.has(w),top:w.isAlwaysOnTop(),visible:w.isVisible(),minimized:w.isMinimized(),fullscreen:w.isFullScreen(),focused:w.isFocused(),bounds:w.getBounds(),protected:w.isContentProtected?.()===true}));
}
function reconcileDisplays(){
 for(const [name,w] of camWins)if(!w.isDestroyed()){
   if(name==='bag-cam-auto'&&!w.isMinimized()){const b=w.getBounds(),next=fitPipBounds(b,screen.getDisplayMatching(b).workArea);if(!sameBounds(next,b))w.setBounds(next);}
   else restorePresentationBounds(w,name);
 }
}
let autoPipBounds = null, autoPipFit = 'contain', callCaptureActive = false;
const autoPipEnabled = () => process.platform === 'win32' || (!app.isPackaged && process.argv.includes('--bag-pip-test'));
const shareAudioCapability=()=>{
  const build=Number(require('os').release().split('.')[2]);const [major,minor]=process.versions.electron.split('.').map(Number);
  if(process.platform!=='win32')return {mode:'none'};
  if(build>=20348&&(major>43||major===43&&minor>=4))return {mode:'process'};
  if(build>=19041&&build<20348)return {mode:'endpoint'};
  return {mode:'none'};
};
const captureExcludeSupported = () => process.platform === 'win32' && Number(require('os').release().split('.')[2]) >= 19041;
const mainHidden = () => !!win && !win.isDestroyed() && (win.isMinimized() || !win.isVisible());
const callWindowState = () => ({enabled:autoPipEnabled(),hidden:mainHidden(),exclude:captureExcludeSupported(),
  mainProtected:callCaptureActive&&!!win&&!win.isDestroyed()&&captureExcludeSupported()&&win.isContentProtected?.()===true});
function syncMainCaptureProtection(){
  if(!win||win.isDestroyed())return false;
  if(!captureExcludeSupported())return false;
  try{win.setContentProtection(callCaptureActive);return win.isContentProtected()===callCaptureActive;}catch{return false;}
}
function presentationResult(w){
  return w&&!w.isDestroyed()?{ready:presentationReady.has(w),top:w.isAlwaysOnTop(),protected:w.isContentProtected?.()===true}: {ready:false,top:false,protected:false};
}
async function findPresentation(name){
  const epoch=callWindowEpoch;
  if(name!=='bag-cam-auto'&&!MANUAL_WINDOWS.has(name))return null;
  // The renderer's window.open and native did-create-window use different
  // event queues. Never silently drop the first pin request.
  for(let i=0;i<40&&focusCallActive&&!quitting&&epoch===callWindowEpoch;i++){
    const w=camWins.get(name);if(w&&!w.isDestroyed())return w;
    await new Promise(r=>setTimeout(r,15));
  }
  return null;
}
// Native mapping can transiently drop the always-on-top hint (notably
// X11 during fullscreen -> hide -> child show). Auto PiP has no unpin
// action: reassert only while this exact owned, visible, ready PiP is
// eligible. No activation, no polling other applications, bounded retries.
const autoPipReassert=new WeakMap();
function scheduleAutoPipTop(w){
  if(!w||w.isDestroyed()||camWins.get('bag-cam-auto')!==w)return;
  if(autoPipReassert.has(w))return;
  const entry={timer:null,attempts:0};autoPipReassert.set(w,entry);
  const retry=()=>{
    entry.timer=null;
    if(w.isDestroyed()||camWins.get('bag-cam-auto')!==w||!focusCallActive||quitting||!mainHidden()||!presentationReady.has(w)||!w.isVisible()){autoPipReassert.delete(w);return;}
    if(callCaptureActive&&(!captureExcludeSupported()||!w.isContentProtected?.())){autoPipReassert.delete(w);return;}
    try{if(!w.isAlwaysOnTop())w.setAlwaysOnTop(true,'floating');}catch{}
    if(++entry.attempts<3){entry.timer=setTimeout(retry,100);entry.timer.unref?.();}
    else autoPipReassert.delete(w);
  };
  entry.timer=setTimeout(retry,30);entry.timer.unref?.();
}
async function readyPresentation(name,top){
  const epoch=callWindowEpoch,w=await findPresentation(name);
  if(epoch!==callWindowEpoch||!w||!focusCallActive||quitting||name==='bag-cam-auto'&&!mainHidden())return presentationResult(null);
  if(callCaptureActive&&(!captureExcludeSupported()||!w.isContentProtected?.())){w.hide();w.close();return presentationResult(null);}
  try{
    w.setAlwaysOnTop(name==='bag-cam-auto'||top===true,'floating');
    if(!presentationReady.has(w)){
      presentationReady.add(w);
      if(name==='bag-cam-auto'){w.showInactive();w.setAlwaysOnTop(true,'floating');scheduleAutoPipTop(w);}else w.show();
    }
    return presentationResult(w);
  }catch{return presentationResult(null);}
}
function closeAutomaticPip() { const w = camWins.get('bag-cam-auto'); if (w && !w.isDestroyed()) w.close(); }
function pipArea(w) { return screen.getDisplayMatching(w.getBounds()).workArea; }
function fitPipBounds(bounds, area) {
  const width=Math.min(area.width,Math.max(220,bounds.width)),height=Math.min(area.height,Math.max(132,bounds.height));
  return {x:Math.max(area.x,Math.min(area.x+area.width-width,bounds.x)),y:Math.max(area.y,Math.min(area.y+area.height-height,bounds.y)),width,height};
}
function positionPip(w, corner = 'br', size = null) {
  const a=pipArea(w), b=w.getBounds(), width=size?.[0]||b.width,height=size?.[1]||b.height;
  w.setBounds(fitPipBounds({x:corner.endsWith('l')?a.x+16:a.x+a.width-width-16,y:corner.startsWith('t')?a.y+16:a.y+a.height-height-16,width,height},a));
}
function protectedCameraWindow(w) {
  if (!captureExcludeSupported()) return false;
  try { w.setContentProtection(true);return w.isContentProtected(); } catch { return false; }
}
function automaticPipMenu(w) {
  const fit = v => { autoPipFit=v;send('call-pip:fit',v); };
  return Menu.buildFromTemplate([
    {label:'Размер окна',submenu:[[260,164,'Маленькое'],[360,226,'Среднее'],[520,326,'Большое']].map(([width,height,label])=>({label,click:()=>{const b=w.getBounds();w.setBounds(fitPipBounds({...b,width,height},pipArea(w)));}}))},
    {label:'Положение',submenu:[['tl','Слева сверху'],['tr','Справа сверху'],['bl','Слева снизу'],['br','Справа снизу']].map(([v,label])=>({label,click:()=>positionPip(w,v)}))},
    {label:'Вписать целиком',type:'radio',checked:autoPipFit==='contain',click:()=>fit('contain')},
    {label:'Заполнить окно',type:'radio',checked:autoPipFit==='cover',click:()=>fit('cover')},
    {type:'separator'},{label:'Вернуться в BAG',click:showWin}
  ]);
}

// Use Electron's real caption buttons rather than HTML button simulations.
// This keeps Windows hit testing, system menus, Snap Layouts, DPI scaling,
// maximize/restore and the existing minimize/close-to-tray behavior.
const CAPTION_HEIGHT=36;
let captionOverlayEnabled=false,captionLast=null,captionSaveTimer=null,captionNativeHeight=CAPTION_HEIGHT;
const captionHex=v=>typeof v==='string'&&/^#[0-9a-f]{6}$/i.test(v);
function captionColors(v){
  if(!v||!captionHex(v.color)||!captionHex(v.symbolColor))return null;
  return {color:v.color.toUpperCase(),symbolColor:v.symbolColor.toUpperCase()};
}
function nativeCaptionSystem(){
  if(process.platform!=='win32'||(!nativeTheme.inForcedColorsMode&&!nativeTheme.shouldUseHighContrastColors))return null;
  try{
    const actual=captionColors({color:systemPreferences.getColor('window'),symbolColor:systemPreferences.getColor('window-text')});
    if(actual)return {...actual,system:true};
  }catch{}
  return nativeTheme.shouldUseDarkColors?{color:'#000000',symbolColor:'#FFFFFF',system:true}:{color:'#FFFFFF',symbolColor:'#000000',system:true};
}
function captionInitial(){
  return nativeCaptionSystem()||captionColors(prefs.captionPalette)||(nativeTheme.shouldUseDarkColors?
    {color:'#172336',symbolColor:'#F7F9FD'}:{color:'#F2F6FD',symbolColor:'#142337'});
}
function applyWindowCaption(value){
  if(!captionOverlayEnabled||!win||win.isDestroyed())return null;
  const requested=captionColors(value);if(!requested)return null;
  const actual=nativeCaptionSystem()||requested;
  if(!captionLast||captionLast.color!==actual.color||captionLast.symbolColor!==actual.symbolColor){
    try{win.setTitleBarOverlay({color:actual.color,symbolColor:actual.symbolColor,height:captionNativeHeight});captionLast=actual;}
    catch{return null}
  }
  if(!actual.system&&(prefs.captionPalette?.color!==requested.color||prefs.captionPalette?.symbolColor!==requested.symbolColor)){
    prefs.captionPalette=requested;clearTimeout(captionSaveTimer);captionSaveTimer=setTimeout(savePrefs,300);
  }
  return actual;
}
// Electron 45.8.2 WinFrameView::TitlebarHeight is zero for fullscreen && !maximized,
 // but LayoutWindowControlsOverlay reports the custom height independently (stale 36px).
 // Temporarily use the system height calculation, preserving the actual theme colors.
function setFullscreenCaption(on){
  if(process.platform!=='win32'||!captionOverlayEnabled||!win||win.isDestroyed())return true;
  const height=on?0:CAPTION_HEIGHT;
  if(captionNativeHeight===height)return true;
  const colors=captionLast||captionInitial();
  try{win.setTitleBarOverlay({color:colors.color,symbolColor:colors.symbolColor,height});captionNativeHeight=height;return true;}
  catch(e){mainLog('fullscreen caption geometry: '+String(e?.message||e));return false;}
}
// Native immersive call view. This state belongs only to the trusted main call UI;
// it is not browser HTML fullscreen or a fake enlarged window.
let focusCallActive=false,focusBefore=null,focusRestore=null,focusGeometryBusy=false,focusSeq=0,focusAwaitLeave=false,focusCancel=null;
const alive=()=>!!win&&!win.isDestroyed();
const sameBounds=(a,b)=>!!a&&!!b&&['x','y','width','height'].every(k=>a[k]===b[k]);
function callFocusState(){
  const w=alive()?win:null;
  return {active:focusCallActive,engaged:!!focusBefore&&!!w?.isFullScreen(),fullscreen:!!w?.isFullScreen(),maximized:!!w?.isMaximized(),bounds:w?.getBounds()||null,normalBounds:w?.getNormalBounds()||null,restoring:!!focusRestore,captionHeight:captionOverlayEnabled?captionNativeHeight:null};
}
function reportCallFocus(){send('call-focus:state',callFocusState());}
function restoreCallFocusBounds(){
  const before=focusRestore,w=alive()?win:null;
  if(!before||!w||focusGeometryBusy||focusAwaitLeave||w.isFullScreen()||w.isMinimized()||!w.isVisible())return;
  focusGeometryBusy=true;
  try{
    const desired=before.maximized?before.normalBounds:before.bounds;
    if(before.maximized){
      if(!w.isMaximized()||!sameBounds(w.getNormalBounds(),before.normalBounds)){
        if(w.isMaximized())w.unmaximize();
        if(w.isMaximized())return;
        if(!sameBounds(w.getBounds(),desired))w.setBounds(desired);
        w.maximize();
      }
      if(!w.isMaximized())return;
    }else{
      if(w.isMaximized())w.unmaximize();
      if(w.isMaximized())return;
      if(!sameBounds(w.getBounds(),desired))w.setBounds(desired);
    }
    focusRestore=null;
  }finally{focusGeometryBusy=false;}
}
function leaveCallFocus(force=false){
  const snap=focusBefore,w=alive()?win:null;
  focusBefore=null;focusSeq++;
  if(snap&&w){
    if(!snap.fullscreen||force){
      focusRestore=snap.fullscreen?{...snap,fullscreen:false,bounds:snap.normalBounds}:snap;
      const wasFull=w.isFullScreen();
      focusAwaitLeave=wasFull;
      if(!wasFull&&!snap.fullscreen)focusCancel={until:Date.now()+3000,snapshot:focusRestore};
      // Also request false if enter is still in flight.
      if(wasFull||!snap.fullscreen)w.setFullScreen(false);
      if(!wasFull)setFullscreenCaption(false);
      restoreCallFocusBounds();
      if(wasFull)setTimeout(()=>{if(alive()&&!win.isFullScreen()&&focusAwaitLeave){focusAwaitLeave=false;setFullscreenCaption(false);restoreCallFocusBounds();reportCallFocus();}},500);
    }
  }else restoreCallFocusBounds();
  reportCallFocus();
}
async function changeCallFocus(on){
  const w=alive()?win:null;
  if(!w)return callFocusState();
  if(on===true){
    if(!focusCallActive||mainHidden()||quitting||focusRestore)return callFocusState();
    if(!focusBefore){
      const token=++focusSeq;focusCancel=null;
      const snap={fullscreen:w.isFullScreen(),maximized:w.isMaximized(),bounds:w.getBounds(),normalBounds:w.getNormalBounds()};
      focusBefore=snap;
      try{
        // On Windows the native WCO frame view only collapses its caption controls
        // for non-maximized fullscreen. Snapshot the maximized state first and
        // leave maximization before entering fullscreen, then restore it on exit.
        if(process.platform==='win32'&&captionOverlayEnabled&&!snap.fullscreen&&w.isMaximized()){
          w.unmaximize();
          for(let i=0;i<80&&alive()&&focusBefore===snap&&w.isMaximized();i++)await new Promise(r=>setTimeout(r,25));
          if(focusBefore!==snap||!alive())return callFocusState();
          if(w.isMaximized()){leaveCallFocus();return callFocusState();}
        }
        if(!setFullscreenCaption(true)){leaveCallFocus();return callFocusState();}
        if(!w.isFullScreen())w.setFullScreen(true);
      }catch{leaveCallFocus();return callFocusState();}
      for(let i=0;i<80&&alive()&&focusBefore===snap&&focusSeq===token&&!w.isFullScreen();i++)await new Promise(r=>setTimeout(r,25));
      if(focusBefore===snap&&!w.isFullScreen())leaveCallFocus();
    }
  }else{
    const priorFull=focusBefore?.fullscreen;
    leaveCallFocus();
    if(!priorFull)for(let i=0;i<80&&alive()&&focusRestore;i++){
      restoreCallFocusBounds();if(!focusRestore)break;await new Promise(r=>setTimeout(r,25));
    }
  }
  reportCallFocus();return callFocusState();
}
function createWindow() {
  const b = prefs.bounds || {};
  const options = {
    width: b.width || 1120, height: b.height || 740, x: b.x, y: b.y, minWidth: 780, minHeight: 520,
    show: false, backgroundColor: '#0f1419', title: 'BAG', autoHideMenuBar: true,
    icon: path.join(__dirname, 'assets', 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true, spellcheck: true, backgroundThrottling: false },
  };
  captionNativeHeight=CAPTION_HEIGHT;
  captionOverlayEnabled=process.platform==='win32'||(process.platform==='linux'&&!app.isPackaged&&process.argv.includes('--bag-caption-test'));
  if(captionOverlayEnabled){
    const initial=captionInitial();captionLast=initial;
    try{win=new BrowserWindow({...options,backgroundColor:initial.color,titleBarStyle:'hidden',
      titleBarOverlay:{color:initial.color,symbolColor:initial.symbolColor,height:CAPTION_HEIGHT}});}
    catch{captionOverlayEnabled=false;captionLast=null;win=new BrowserWindow(options);}
  }else win=new BrowserWindow(options);
  Menu.setApplicationMenu(null);
  if (prefs.maximized) win.maximize();
  win.once('ready-to-show', () => { if (!process.argv.includes('--hidden')) win.show(); });
  win.loadURL('app://bag/ui/index.html');
  win.on('close', (e) => {
    const before=focusBefore||focusRestore;
    if (!quitting && prefs.closeToTray) { e.preventDefault(); leaveCallFocus(true);win.hide(); return; }
    leaveCallFocus(true);closePresentationWindows();
    prefs.maximized=before?.maximized??win.isMaximized();
    if(before)prefs.bounds=before.maximized?before.normalBounds:before.bounds;
    else if(!prefs.maximized)prefs.bounds=win.getBounds();
    savePrefs();
  });
  win.on('focus', () => send('focus', true));
  win.on('blur', () => send('focus', false));
  for(const name of ['minimize','hide','restore','show']) win.on(name,()=>{
    if(name==='minimize'||name==='hide')leaveCallFocus(true);
    else restoreCallFocusBounds();
    if(!mainHidden())closeAutomaticPip();send('call-window:state',callWindowState());
  });
  win.on('enter-full-screen',()=>{setFullscreenCaption(true);if(!focusBefore&&(focusRestore||focusCancel&&Date.now()<focusCancel.until)){focusRestore ||= focusCancel?.snapshot;focusAwaitLeave=true;win.setFullScreen(false);}reportCallFocus();});
  win.on('leave-full-screen',()=>{
    focusAwaitLeave=false;setFullscreenCaption(false);
    if(focusBefore){const snap=focusBefore;focusRestore=snap.fullscreen?{...snap,bounds:snap.normalBounds,fullscreen:false}:snap;focusBefore=null;focusSeq++;}
    restoreCallFocusBounds();reportCallFocus();
  });
  win.on('unmaximize',()=>{if(focusRestore)setTimeout(()=>{restoreCallFocusBounds();reportCallFocus();},0);});
  win.on('maximize',()=>{if(focusRestore)setTimeout(()=>{restoreCallFocusBounds();reportCallFocus();},0);});
  // отдельные окна камер: по умолчанию поверх всех окон, переключается из их меню (правая кнопка)
  win.webContents.on('did-create-window', (w, details) => {
    const name = details.frameName;
    if(name!=='bag-cam-auto'&&!MANUAL_WINDOWS.has(name))return;
    if(camWins.has(name)&&!camWins.get(name).isDestroyed()){w.destroy();return;}
    if(!focusCallActive||quitting){w.destroy();return;}
    camWins.set(name,w);
    w.webContents.on('will-navigate',e=>e.preventDefault());
    w.webContents.setWindowOpenHandler(()=>({action:'deny'}));
    w.on('closed',()=>{if(camWins.get(name)===w){camWins.delete(name);send('call-window:closed',name);}});
    const protectedCapture = protectedCameraWindow(w);
    if(callCaptureActive&&!protectedCapture){send('call-pip:protection',name,false);w.close();return;}
    w.setAlwaysOnTop(name==='bag-cam-auto','floating');
    if(name==='bag-cam-auto'){
      if(!mainHidden()){w.close();return;}
      if(autoPipBounds)w.setBounds(fitPipBounds(autoPipBounds,screen.getDisplayMatching(autoPipBounds).workArea));else positionPip(w);
      w.on('always-on-top-changed',(_event,on)=>{if(on===false)scheduleAutoPipTop(w);});
      w.on('show',()=>scheduleAutoPipTop(w));
      w.on('move',()=>{if(!w.isDestroyed())autoPipBounds=w.getBounds();});
      w.on('resize',()=>{if(!w.isDestroyed())autoPipBounds=w.getBounds();});
      w.webContents.on('context-menu',()=>{if(!w.isDestroyed())automaticPipMenu(w).popup({window:w});});
      // Showing is deferred until the trusted renderer acknowledges its media element.
    }else {
      const min=MANUAL_WINDOWS.get(name),saved=prefs.presentationBounds?.[name];
      const savedOk=saved&&['x','y','width','height'].every(k=>Number.isFinite(saved[k])&&Math.abs(saved[k])<1e5)&&saved.width>0&&saved.height>0;
      if(savedOk){w.setBounds(fitPresentationBounds(saved,screen.getDisplayMatching(saved).workArea,min));}
      else restorePresentationBounds(w,name);
      let saveTimer=null;
      const remember=()=>{clearTimeout(saveTimer);saveTimer=setTimeout(()=>rememberPresentation(w,name),250);};
      w.on('move',remember);w.on('resize',remember);w.on('restore',()=>restorePresentationBounds(w,name));
      w.on('close',()=>{clearTimeout(saveTimer);rememberPresentation(w,name);});
      // Explicit open: keep native frame, resize, Snap and taskbar switching.
      // Chat retains its old docking handshake; media mirrors are explicitly
      // acknowledged only after their visible contents have been created.
      if(name==='bag-chat'){presentationReady.add(w);w.show();}
    }
    if(name!=='bag-chat')setTimeout(()=>{
      if(!w.isDestroyed()&&!presentationReady.has(w)){w.hide();w.close();}
    },5000).unref?.();
    send('call-pip:protection',name,protectedCapture);
  });
  win.webContents.setWindowOpenHandler(({ url, frameName }) => {
    // отдельные окна камер во время звонка
    if(url==='about:blank'&&(frameName==='bag-cam-auto'||MANUAL_WINDOWS.has(frameName))&&(!focusCallActive||quitting||(callCaptureActive&&!captureExcludeSupported())))return {action:'deny'};
    if(url==='about:blank'&&frameName==='bag-cam-auto'&&autoPipEnabled()&&mainHidden())return {action:'allow',overrideBrowserWindowOptions:{show:false,frame:false,alwaysOnTop:true,skipTaskbar:true,resizable:true,minimizable:false,maximizable:false,fullscreenable:false,backgroundColor:'#000000',autoHideMenuBar:true,width:360,height:226,minWidth:220,minHeight:132,title:'BAG — видео собеседника'}};
    if(url==='about:blank'&&MANUAL_WINDOWS.has(frameName)&&focusCallActive&&!quitting)
      return {action:'allow',overrideBrowserWindowOptions:{...MANUAL_WINDOWS.get(frameName),show:false,frame:true,alwaysOnTop:false,resizable:true,autoHideMenuBar:true,backgroundColor:'#10151c',webPreferences:{contextIsolation:true,sandbox:true,nodeIntegration:false,backgroundThrottling:false}}};
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('app://bag/')) { e.preventDefault(); if (/^https?:\/\//i.test(url)) shell.openExternal(url); } });
  win.webContents.on('render-process-gone', (_e, d) => { hashSessions?.clear();callCaptureActive=false;pendingShare=null;shareGrantEpoch++;callWindowEpoch++;syncMainCaptureProtection();focusCallActive=false;leaveCallFocus(true);closePresentationWindows();mainLog('окно аварийно закрылось: ' + String(d.reason||'unknown')); if (!quitting) win.reload(); });
  win.on('session-end', () => mainLog('завершение сеанса Windows'));
}
function send(ch, ...a) { if (win && !win.isDestroyed()) win.webContents.send(ch, ...a); }
function showWin() { if (!win) return; if (win.isMinimized()) win.restore(); win.show(); win.focus(); }

function createTray() {
  const img = nativeImage.createFromPath(path.join(__dirname, 'assets', 'icon.png')).resize({ width: 16, height: 16 });
  tray = new Tray(img);
  tray.setToolTip('BAG');
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Открыть BAG', click: showWin },
    { type: 'separator' },
    { label: 'Выйти', click: () => { quitting = true; app.quit(); } },
  ]));
  tray.on('click', showWin);
}

// ---------- разрешения: только наше окно ----------
function setupSession() {
  const ses = session.defaultSession;
  const ours = (wc) => wc && win && wc === win.webContents;
  ses.setPermissionRequestHandler((wc, perm, cb) => cb(ours(wc) && ['media', 'notifications', 'display-capture', 'clipboard-sanitized-write', 'fullscreen', 'audioCapture', 'videoCapture', 'speaker-selection'].includes(perm)));
  ses.setPermissionCheckHandler((wc, perm) => perm==='speaker-selection' ? !!ours(wc) : ['media', 'notifications', 'clipboard-sanitized-write', 'fullscreen', 'audioCapture', 'videoCapture'].includes(perm) && (!wc || ours(wc)));
  // показ экрана: источник выбрал пользователь в нашем диалоге; звук системы — через loopback (WASAPI).
  // Окно просит getDisplayMedia с restrictOwnAudio:true — Electron 43.4+ тогда подставляет «loopback без звука приложения»,
  // и голос собеседника из самого звонка не попадает в показ (на Windows 11+); проверка — в core/shareaudio.js
  ses.setDisplayMediaRequestHandler(async (req, callback) => {
    try {
      const want = pendingShare; pendingShare = null;
      if (!want || want.epoch!==shareGrantEpoch || Date.now() > want.until || !win || req.frame !== win.webContents.mainFrame || !req.videoRequested) { callback({}); return; }
      const sources = await desktopCapturer.getSources({ types: ['screen', 'window'], thumbnailSize: { width: 0, height: 0 } });
      const src = sources.find((s) => s.id === want.id);
      if (want.epoch!==shareGrantEpoch || Date.now()>want.until || !win||win.isDestroyed()||req.frame!==win.webContents.mainFrame || !src || src.id===win.getMediaSourceId?.() || [...camWins.values()].some(w=>!w.isDestroyed()&&w.getMediaSourceId?.()===src.id)) { callback({}); return; }
      callback(want.audio && req.audioRequested ? { video: src, audio: 'loopback' } : { video: src });
    } catch (e) { console.error('display-media', e); callback({}); }
  }, { useSystemPicker: false });
}

// ---------- IPC ----------
function appearanceState() {
  let softwareGpu=false;try{const gpu=app.getGPUFeatureStatus();softwareGpu=/disabled|unavailable|software|readback/i.test(gpu.gpu_compositing||'');}catch{}
  return {reducedTransparency:nativeTheme.prefersReducedTransparency===true,highContrast:nativeTheme.shouldUseHighContrastColors===true,forcedColors:nativeTheme.inForcedColorsMode===true,softwareGpu};
}
function setupIpc() {
  const trusted=e=>{
    if(!win||win.isDestroyed()||e.sender!==win.webContents||e.senderFrame!==win.webContents.mainFrame)throw Error('Untrusted IPC sender');
    const u=new URL(e.senderFrame.url);
    if(u.protocol!=='app:'||u.hostname!=='bag'||u.pathname!=='/ui/index.html')throw Error('Untrusted IPC origin');
  };
  const sensitive=(channel,fn)=>ipcMain.handle(channel,(e,...args)=>{trusted(e);return fn(...args);});
  sensitive('secret:get', () => { const r = vault.get(); mainLog('чтение секрета: ' + (r.value ? 'прочитан' : 'нет данных')); return r.value; });
  sensitive('secret:set', o => vault.set(o));
  sensitive('secret:clear', () => { mainLog('секрет удалён'); return vault.clear(); });
  sensitive('secret:protected', () => protectedStorage(safeStorage));
  sensitive('secret:info', () => vault.info());
  sensitive('data:init', allowCreate=>dataVault.ensure(allowCreate===true));
  sensitive('data:token', key=>dataVault.token(key));
  sensitive('data:seal', (key,bytes)=>dataVault.seal(key,bytes));
  sensitive('data:open', (key,bytes)=>dataVault.open(key,bytes));
  sensitive('data:clear', ()=>{hashSessions.clear();return dataVault.clear();});
  sensitive('data:hash-start', ()=>hashSessions.start());
  sensitive('data:hash-update', (id,bytes)=>hashSessions.update(id,bytes));
  sensitive('data:hash-finish', id=>hashSessions.finish(id));
  sensitive('data:hash-cancel', id=>hashSessions.cancel(id));
  sensitive('mainlog:read', () => mlog?.read() || '');
  // Never accept arbitrary renderer text as a persistent log line (it may
  // contain account IDs, message text, URLs, stack traces or credentials).
  ipcMain.on('mainlog:write', e=>{try{trusted(e);mainLog('диагностическое событие окна');}catch(_){}});

  // Only the local BAG window may request a bounded viewport after its consent dialog.
  ipcMain.handle('map:tiles', (e, tiles) => {
    try{trusted(e);}catch{return null;}
    return require('./src/core/map-tiles.cjs').loadTiles(session.defaultSession, tiles);
  });
  // Tightly scoped client-direct provider service. No renderer HTTP proxy,
  // persisted provider key, media cache or relaxation of the existing CSP.
  let klipyService,klipyOwnerId=null;
  const klipyOwner=e=>win&&!win.isDestroyed()&&e.sender===win.webContents&&
    e.senderFrame?.routingId===win.webContents.mainFrame.routingId&&e.senderFrame?.processId===win.webContents.mainFrame.processId&&e.senderFrame?.url==='app://bag/ui/index.html';
  const klipy=()=>klipyService ||= import('./src/core/klipy.js').then(({createKlipyService})=>{
    // The synthetic transport exists only in the source test directory,
    // excluded from installers by electron-builder's files allowlist.
    const fetcher=!app.isPackaged&&process.argv.includes('--bag-klipy-test-fixture')?require('./test/klipy-fixture.cjs').fetcher:(url,opts)=>net.fetch(url,opts);
    return createKlipyService(fetcher);
  });
  ipcMain.handle('klipy:consent',async(e,v)=>{if(!klipyOwner(e))return false;klipyOwnerId=e.sender.id;(await klipy()).setConsent(v===true);return true});
  ipcMain.handle('klipy:key',async(e,v)=>klipyOwner(e)?(await klipy()).setKey(v):false);
  ipcMain.handle('klipy:clear-key',async(e)=>{if(klipyOwner(e))(await klipy()).clearKey()});
  ipcMain.handle('klipy:request',async(e,o)=>klipyOwner(e)?(await klipy()).request(o):{ok:false});
  ipcMain.on('klipy:cancel',async(e,id)=>{if(klipyOwner(e))(await klipy()).cancel(id)});
  app.on('web-contents-created',(_e,wc)=>{
    const id=wc.id;const reset=()=>{if(id===klipyOwnerId){klipyOwnerId=null;klipyService?.then(s=>s.setConsent(false))}};
    wc.on('render-process-gone',reset);wc.on('did-start-navigation',(_event,details)=>{if(typeof details==='object'?details.isMainFrame:true)reset()});
    wc.on('destroyed',reset);
  });
  sensitive('caption:theme',applyWindowCaption);
  sensitive('appearance:get',appearanceState);
  nativeTheme.on('updated',()=>send('appearance:changed',appearanceState()));
  app.on('gpu-info-update',()=>send('appearance:changed',appearanceState()));

  ipcMain.handle('screens:list', async () => {
    const excludedIds=new Set([win,...camWins.values()].filter(w=>w&&!w.isDestroyed()).map(w=>w.getMediaSourceId?.()).filter(Boolean));
    const list = (await desktopCapturer.getSources({ types: ['screen', 'window'], thumbnailSize: { width: 320, height: 200 }, fetchWindowIcons: true })).filter(src => !excludedIds.has(src.id)&& !(['BAG — видео собеседника',...Array.from(MANUAL_WINDOWS.values(),v=>v.title)]).includes(src.name));
    return list.map((s) => ({ id: s.id, name: s.name, screen: s.id.startsWith('screen:'), thumb: s.thumbnail.isEmpty() ? '' : s.thumbnail.toDataURL(), icon: s.appIcon && !s.appIcon.isEmpty() ? s.appIcon.toDataURL() : '' }));
  });
  sensitive('screens:audio-capability',()=>shareAudioCapability());
  ipcMain.handle('screens:choose', (e, id, audio, separateVerified) => {
    trusted(e);const capability=shareAudioCapability();
    const excluded = capability.mode === 'process';
    const endpoint = capability.mode === 'endpoint' && separateVerified === true;
    pendingShare = { epoch:++shareGrantEpoch,id: String(id), audio: audio===true && (excluded||endpoint), until: Date.now() + 15000 };
    return { audioAllowed: pendingShare.audio, excluded: pendingShare.audio&&excluded, endpoint:pendingShare.audio&&endpoint };
  });

  ipcMain.on('notify', (_e, o) => {
    if (!Notification.isSupported()) return;
    const n = new Notification({ title: String(o.title || 'BAG').slice(0, 80), body: String(o.body || '').slice(0, 240), silent: !!o.silent, icon: path.join(__dirname, 'assets', 'icon.png') });
    n.on('click', () => { showWin(); if (o.chat) send('open-chat', o.chat); if (o.call) send('open-call'); });
    n.show();
  });
  ipcMain.on('attention', (_e, on) => { if (win && !win.isFocused()) win.flashFrame(!!on); else if (win) win.flashFrame(false); });
  ipcMain.on('badge', (_e, count, dataUrl) => {
    if (!win) return;
    try { win.setOverlayIcon(count > 0 && dataUrl ? nativeImage.createFromDataURL(dataUrl) : null, count > 0 ? `Непрочитанных: ${count}` : ''); } catch {}
    tray?.setToolTip(count > 0 ? `BAG — непрочитанных: ${count}` : 'BAG');
  });
  ipcMain.on('show', showWin);
  sensitive('call-pip:capture-state',active=>{
    callCaptureActive=active===true;
    if(!callCaptureActive){pendingShare=null;shareGrantEpoch++;}
    // Windows 10 2004+ WDA_EXCLUDEFROMCAPTURE: exclude all of BAG
    // while sharing user-selected desktop/window, not merely floating cameras.
    syncMainCaptureProtection();
    if(callCaptureActive)for(const w of camWins.values()){
      if(w.isDestroyed()||captureExcludeSupported()&&w.isContentProtected())continue;
      // Native hide is synchronous and not vetoable by beforeunload. A
      // pending close must never leave an unprotected camera/chat visible.
      try{w.hide();if(w.isVisible())throw Error('presentation hide failed');w.close();}
      catch(e){callCaptureActive=false;syncMainCaptureProtection();send('call-window:state',callWindowState());throw e;}
    }
    send('call-window:state',callWindowState());return true;
  });
  sensitive('call-focus:active',active=>{const next=active===true;if(next!==focusCallActive)callWindowEpoch++;focusCallActive=next;if(!focusCallActive){callCaptureActive=false;pendingShare=null;shareGrantEpoch++;syncMainCaptureProtection();leaveCallFocus(true);closePresentationWindows();send('call-window:state',callWindowState());}return callFocusState();});
  sensitive('call-focus:set',want=>changeCallFocus(want===true));
  sensitive('call-focus:state',()=>callFocusState());
  sensitive('call-window:state',()=>callWindowState());
  sensitive('call-window:minimize',()=>{
    if(win&&!win.isDestroyed()){
      leaveCallFocus(true);
      // Bare Xvfb has no window manager/EWMH minimize support. The source-
      // only Linux fixture exercises the actual hide/restore event instead,
      // identical to closing BAG into its tray. Packaged Windows always
      // invokes the normal native minimize operation.
      if(process.platform==='linux'&&!app.isPackaged&&process.argv.includes('--bag-pip-test'))win.hide();
      else win.minimize();
    }
    return true;
  });
  sensitive('call-pip:move',(x,y)=>{const w=camWins.get('bag-cam-auto');if(!w||w.isDestroyed()||!mainHidden()||!Number.isFinite(x)||!Number.isFinite(y))return false;const b=w.getBounds();w.setBounds(fitPipBounds({...b,x:Math.round(x),y:Math.round(y)},screen.getDisplayNearestPoint({x:Math.round(x),y:Math.round(y)}).workArea));return true;});
  sensitive('call-pip:fit',(v)=>{autoPipFit=v==='cover'?'cover':'contain';return true;});
  sensitive('call-pip:state',()=>{const w=camWins.get('bag-cam-auto');return w&&!w.isDestroyed()?{open:true,visible:w.isVisible(),top:w.isAlwaysOnTop(),bounds:w.getBounds(),protected:!!w.isContentProtected?.(),focused:w.isFocused()}: {open:false};});
  sensitive('call-windows:state',()=>presentationState());
  sensitive('call-window:focus',name=>{
    if(!focusCallActive||quitting||!MANUAL_WINDOWS.has(name))return false;
    const w=camWins.get(name);
    if(!w||w.isDestroyed()||!presentationReady.has(w)||callCaptureActive&&(!captureExcludeSupported()||!w.isContentProtected()))return false;
    if(w.isMinimized())w.restore();
    w.show();w.focus();return true;
  });
  sensitive('call-window:ready',(name,on)=>readyPresentation(name,on));
  // Window controls from the trusted call owner; child presentation windows
  // cannot request IPC themselves and never acquire media permissions.
  sensitive('call-stage:fullscreen',want=>{
    const w=camWins.get('bag-call-stage');
    if(!focusCallActive||!w||w.isDestroyed()||!presentationReady.has(w))return false;
    try{w.setFullScreen(want===true);return true;}catch{return false;}
  });
  sensitive('pop:top',async(name,on)=>{
    if(!MANUAL_WINDOWS.has(name)||!focusCallActive)return presentationResult(null);
    const epoch=callWindowEpoch,w=await findPresentation(name);if(epoch!==callWindowEpoch||!w)return presentationResult(null);
    // Setting top does not implicitly show a not-yet-ready window.
    try{w.setAlwaysOnTop(on===true,'floating');}catch{return presentationResult(null);}
    return presentationResult(w);
  });
  ipcMain.handle('prefs:get', () => ({ closeToTray: prefs.closeToTray, autostart: app.getLoginItemSettings().openAtLogin }));
  ipcMain.handle('prefs:set', (_e, p) => {
    if (typeof p.closeToTray === 'boolean') prefs.closeToTray = p.closeToTray;
    if (typeof p.autostart === 'boolean') { prefs.autostart = p.autostart; app.setLoginItemSettings({ openAtLogin: p.autostart, args: p.autostart ? ['--hidden'] : [] }); }
    savePrefs(); return true;
  });
  sensitive('file:save', async (name, bytes) => {
    if(!(bytes instanceof Uint8Array)&&!(bytes instanceof ArrayBuffer))return false;
    const data=Buffer.from(bytes);if(data.length>100*1024*1024)return false;
    const r = await dialog.showSaveDialog(activeDialogParent(), { defaultPath: path.basename(String(name || 'file').slice(0,240)) });
    if (r.canceled || !r.filePath) return false;
    // Explicit export is intentionally plaintext at the owner's destination.
    await fs.promises.writeFile(r.filePath, data); return true;
  });
  // Open only a verified passive media container from the trusted main frame,
  // after a native Save dialog. No arbitrary path IPC or silent temp export.
  ipcMain.handle('file:save-open-media', async (e, name, bytes, mime) => {
    try {
      trusted(e);
      const policy=await import('./src/core/media-policy.js');
      if(!(bytes instanceof ArrayBuffer)&&!ArrayBuffer.isView(bytes))return {ok:false,error:'Некорректный файл'};
      const raw=Buffer.from(bytes instanceof ArrayBuffer?bytes:bytes.buffer,bytes.byteOffset||0,bytes.byteLength);
      if(raw.length<=0||raw.length>policy.MEDIA_LIMIT)return {ok:false,error:'Недопустимый размер файла'};
      const media=policy.sniffMedia(raw.subarray(0,4096),name,mime);
      if(!media)return {ok:false,error:'Формат не разрешён для открытия в другой программе'};
      const r=await dialog.showSaveDialog(activeDialogParent(),{title:'Сохранить и открыть медиа',defaultPath:policy.safeMediaName(name,media),
        filters:[{name:media.kind==='image'?'Изображение':'Видео',extensions:media.extensions}]});
      if(r.canceled||!r.filePath)return {ok:false,canceled:true};
      if(!policy.permitsMediaExtension(path.basename(r.filePath),media))return {ok:false,error:'Укажите безопасное расширение файла: '+media.extensions.join(', ')};
      // The native dialog is the user's chosen destination, not a peer path.
      await fs.promises.writeFile(r.filePath,raw);
      const failure=await shell.openPath(r.filePath);
      return failure?{ok:false,error:'Файл сохранён, но открыть его не удалось'}:{ok:true};
    }catch{return {ok:false,error:'Не удалось сохранить и открыть файл'};}
  });
  sensitive('file:open', async opts => {
    const r = await dialog.showOpenDialog(activeDialogParent(), { properties: ['openFile'], filters: opts?.filters });
    if (r.canceled || !r.filePaths[0]) return null;
    const p = r.filePaths[0]; const st = await fs.promises.stat(p);
    const limit=Number.isSafeInteger(opts?.maxBytes)?Math.min(100*1024*1024,Math.max(1,opts.maxBytes)):3*1024*1024;
    if (!st.isFile()||st.size > limit) return { tooBig: true, name: path.basename(p), size: st.size };
    const bytes=await fs.promises.readFile(p);
    if(bytes.length>limit)return {tooBig:true,name:path.basename(p),size:bytes.length};
    return { name: path.basename(p), size: bytes.length, bytes };
  });
  ipcMain.on('open-external', (e, url) => { try{trusted(e);if (/^https?:\/\//i.test(String(url))) shell.openExternal(String(url));}catch(_){} });
  // ---------- расшифровка голосовых: языковая модель Vosk скачивается один раз и хранится на этом компьютере ----------
  let sttBusy = null;
  ipcMain.handle('stt:reset', () => { try { fs.rmSync(sttFile(), { force: true }); } catch {} return true; }); // повреждённую модель удаляем — при следующей попытке скачается заново
  ipcMain.handle('stt:has', () => fs.existsSync(sttFile()));
  ipcMain.handle('stt:model', async () => {
    if (!fs.existsSync(sttFile())) {
      sttBusy ||= (async () => {
        const r = await net.fetch(STT_URL);
        if (!r.ok) throw new Error('модель не скачалась (HTTP ' + r.status + ')');
        const total = Number(r.headers.get('content-length')) || 0, chunks = [];
        let got = 0, last = -1;
        for await (const c of r.body) {
          chunks.push(Buffer.from(c)); got += c.length;
          const pct = total ? Math.min(99, Math.floor(got * 100 / total)) : -1;
          if (pct !== last) { last = pct; try { win?.webContents.send('stt:progress', pct); } catch {} }
        }
        const gz = require('./stt-model.js').zipToTarGz(Buffer.concat(chunks));
        fs.mkdirSync(path.dirname(sttFile()), { recursive: true });
        fs.writeFileSync(sttFile() + '.tmp', gz); fs.renameSync(sttFile() + '.tmp', sttFile());
      })().finally(() => { sttBusy = null; });
      await sttBusy;
    }
    return true;
  });
  ipcMain.handle('app:info', () => ({ version: app.getVersion(), electron: process.versions.electron, chrome: process.versions.chrome, platform: process.platform, portable: !!process.env.PORTABLE_EXECUTABLE_DIR }));
  let updateBusy=false, updateAbort=null, stagedUpdate=null, callBusy=true, pendingPrepare=null;
  const portable=()=>!!process.env.PORTABLE_EXECUTABLE_DIR;
  const fetcher=net.fetch.bind(net);
  const result=(ok,message,extra={})=>({ok,message,...extra});
  const progress=(state,received=0,total=0)=>send('update:progress',{state,received,total});
  // Only the authenticated main renderer, not chat content, may report its
  // call state. Start blocked and reset on navigation/crash.
  sensitive('update:call-state',busy=>{callBusy=busy!==false;return true;});
  const resetUpdateCall=()=>{callBusy=true;pendingPrepare?.finish(false);};
  ipcMain.on('update:prepared',(e,id,ok)=>{
    try{trusted(e);if(pendingPrepare?.id===id)pendingPrepare.finish(ok===true);}catch{}
  });
  const prepareConfirmedUpdate=()=>new Promise(resolve=>{
    const id=require('node:crypto').randomUUID();
    const finish=ok=>{if(pendingPrepare?.id!==id)return;clearTimeout(timer);pendingPrepare=null;resolve(ok);};
    const timer=setTimeout(()=>finish(false),15000);
    pendingPrepare={id,finish};send('update:prepare',id);
  });
  app.on('web-contents-created',(_e,wc)=>{
    wc.on('render-process-gone',()=>{if(win&&wc===win.webContents)resetUpdateCall();});
    wc.on('did-start-navigation',(_e,d)=>{if(win&&wc===win.webContents&&(typeof d!=='object'||d.isMainFrame))resetUpdateCall();});
  });
  sensitive('update:check',async()=>{
    try{return selectRelease(await releases(fetcher),portable());}catch(_){return null;}
  });
  sensitive('update:cancel',()=>{updateAbort?.abort();return true;});
  sensitive('update:download',async version=>{
    if(updateBusy)return result(false,'Обновление уже скачивается');
    if(process.platform!=='win32')return result(false,'Обновления доступны только в Windows');
    updateBusy=true;updateAbort=new AbortController();let dir=null;
    try{
      if(typeof version!=='string'||version.length>20)return result(false,'Некорректная версия');
      progress('checking');
      const found=selectRelease(await releases(fetcher),portable(),version);
      if(!found||cmp(found.version,app.getVersion())<=0)return result(false,'Не удалось подтвердить новую версию и SHA-256');
      // Fresh directory controlled by this process, no user/renderer path or
      // overwrite of an existing executable; portable is saved side by side.
      if(stagedUpdate?.asset.version===version){
        try{await verifyLocal(stagedUpdate.file,found,{directory:stagedUpdate.directory});return result(true,'Файл уже скачан и проверен',{ready:true,portable:portable()});}catch{stagedUpdate=null;}
      }
      dir=await fs.promises.mkdtemp(path.join(await fs.promises.realpath(app.getPath('downloads')),'BAG-update-'));
      const directory=await pinUpdateDirectory(dir);const file=path.join(directory.canonical,found.name);
      await downloadVerified({fetch:(url,opts)=>electronAssetFetch(net,url,opts),asset:found,dest:file,signal:AbortSignal.any([updateAbort.signal,AbortSignal.timeout(30*60*1000)]),markInternet:true,onProgress:({received,total})=>progress('downloading',received,total)});
      progress('verifying',found.size,found.size);
      await verifyLocal(file,found,{directory});updateAbort.signal.throwIfAborted();
      stagedUpdate={asset:found,file,directory};dir=null;
      return result(true,'Файл скачан, размер и SHA-256 проверены.',{ready:true,portable:portable()});
    }catch(error){
      return result(false,updateAbort.signal.aborted?'Скачивание отменено':error?.message==='Windows security zone unavailable'?'Не удалось сохранить отметку безопасности Windows. Файл не будет запущен.':'Не удалось скачать или подтвердить целостность обновления');
    }finally{
      if(dir)await fs.promises.rm(dir,{recursive:true,force:true}).catch(()=>{});
      updateAbort=null;updateBusy=false;progress('idle');
    }
  });
  // The portable executable is never replaced while it is running. The
  // user receives the verified new version alongside the old one.
  sensitive('update:folder',async version=>{
    if(updateBusy||!stagedUpdate||version!==stagedUpdate.asset.version)return result(false,'Сначала скачайте обновление');
    try{await verifyLocal(stagedUpdate.file,stagedUpdate.asset,{directory:stagedUpdate.directory});shell.showItemInFolder(stagedUpdate.file);return result(true,'Закройте старую портативную версию BAG и откройте скачанный файл.');}
    catch{return result(false,'Не удалось подтвердить скачанный файл. Скачайте заново.');}
  });
  sensitive('update:launch',async version=>{
    if(process.platform!=='win32'||portable())return result(false,'Портативную версию откройте из папки после завершения старой версии.');
    if(updateBusy||!stagedUpdate||version!==stagedUpdate.asset.version)return result(false,'Сначала скачайте обновление');
    if(callBusy)return result(false,'Сначала завершите звонок');
    updateBusy=true;
    try{
      const pending=stagedUpdate;
      const found=selectRelease(await releases(fetcher),false,version);
      if(!found||cmp(found.version,app.getVersion())<=0||found.sha256!==pending.asset.sha256||found.size!==pending.asset.size)throw Error('release changed');
      await verifyLocal(pending.file,found,{directory:pending.directory});
      if(callBusy)return result(false,'Сначала завершите звонок');
      const answer=await dialog.showMessageBox(win,{type:'warning',title:'Обновление BAG',message:'Открыть установщик BAG '+found.version+'?',detail:'Файл проверен по SHA-256. Проверка не подтверждает цифровую подпись издателя. Не отключайте защиту Windows. Если система заблокирует файл, отмените установку.',buttons:['Отмена','Открыть установщик'],defaultId:0,cancelId:0,noLink:true});
      if(answer.response!==1)return result(false,'Установка отменена');
      if(callBusy||!await prepareConfirmedUpdate())return result(false,'Не удалось сохранить данные или идёт звонок. Обновление не запущено.');
      await verifyLocal(pending.file,found,{directory:pending.directory});
      if(callBusy)return result(false,'Сначала завершите звонок');
      // Called only after an explicit in-app confirmation and durable state
      // flush. No child_process, no silent options, no elevation or disabling
      // OS security; open the marked file using Windows' regular shell.
      const error=await shell.openPath(pending.file);
      return error?result(false,'Windows не открыла установщик. Обновление не установлено.'):result(true,'Окно установки открыто. Завершите установку в Windows.');
    }catch{return result(false,'Не удалось повторно подтвердить обновление. Скачайте заново.');}
    finally{updateBusy=false;}
  });
}

app.on('second-instance', showWin);
app.on('will-quit',()=>{hashSessions?.clear();dataVault?.close();});
let flushed = false;
app.on('before-quit', (e) => {
  quitting = true; focusCallActive=false;leaveCallFocus(true);closePresentationWindows(); if (!flushed) mainLog('выход: before-quit');
  // перед выходом даём окну дописать данные на диск (иначе обновление/выход могут оборвать запись)
  if (!flushed && win && !win.isDestroyed()) {
    e.preventDefault(); flushed = true;
    const done = () => app.quit();
    ipcMain.once('app:flushed', done); setTimeout(done, 2000);
    try { win.webContents.send('app:flush'); } catch { done(); }
  }
});
app.on('window-all-closed', () => { if (quitting) app.quit(); });
app.whenReady().then(() => {
  loadPrefs(); initVault(); registerProtocol(); setupSession(); setupIpc(); createWindow(); createTray();
  screen.on('display-removed',reconcileDisplays);screen.on('display-metrics-changed',reconcileDisplays);
});
