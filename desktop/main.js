'use strict';
const { app, BrowserWindow, Tray, Menu, Notification, ipcMain, protocol, session, desktopCapturer, safeStorage, shell, dialog, nativeImage, net } = require('electron');
const path = require('path');
const fs = require('fs');

const APP_ID = 'app.bag.desktop';
const STT_URL = 'https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip';
app.setAppUserModelId(APP_ID);
protocol.registerSchemesAsPrivileged([{ scheme: 'app', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true, corsEnabled: true } }]);

if (!app.requestSingleInstanceLock()) { app.quit(); process.exit(0); }

let win = null, tray = null, quitting = false;
let pendingShare = null; // {id, audio} — выбор источника для показа экрана (делает наш собственный диалог)

// ---------- настройки оболочки ----------
const prefsFile = () => path.join(app.getPath('userData'), 'shell-prefs.json');
let prefs = { closeToTray: true, autostart: false, bounds: null, maximized: false };
function loadPrefs() { try { prefs = { ...prefs, ...JSON.parse(fs.readFileSync(prefsFile(), 'utf8')) }; } catch {} }
function savePrefs() { try { fs.writeFileSync(prefsFile(), JSON.stringify(prefs)); } catch {} }

// ---------- секреты (закрытый ключ и токен устройства): защита Windows + резервная копия, см. vault.js ----------
const { createVault, createMainLog } = require('./vault.js');
let vault = null, mlog = null;
const mainLog = (t) => { try { mlog?.write(t); } catch {} };
function initVault() {
  const dir = app.getPath('userData');
  try { fs.mkdirSync(dir, { recursive: true }); } catch {}
  mlog = createMainLog(path.join(dir, 'bag-main.log'));
  vault = createVault({ dir, safeStorage, log: mainLog });
  let osKey = 'нет файла';
  try { osKey = JSON.parse(fs.readFileSync(path.join(dir, 'Local State'), 'utf8'))?.os_crypt?.encrypted_key ? 'есть' : 'нет в файле'; } catch {}
  let sec = 'нет';
  try { sec = ['secret.bin', 'secret.rec'].filter((f) => fs.existsSync(path.join(dir, f))).join('+') || 'нет'; } catch {}
  mainLog(`запуск ${app.getVersion()}; Electron ${process.versions.electron}; ${process.platform}; данные: ${dir}; ${process.env.PORTABLE_EXECUTABLE_DIR ? 'портативная; ' : ''}защита ОС: ${safeStorage.isEncryptionAvailable() ? 'доступна' : 'нет'}; ключ защиты в Local State: ${osKey}; файлы секрета: ${sec}`);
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

const camWins = new Map();
function createWindow() {
  const b = prefs.bounds || {};
  win = new BrowserWindow({
    width: b.width || 1120, height: b.height || 740, x: b.x, y: b.y, minWidth: 780, minHeight: 520,
    show: false, backgroundColor: '#0f1419', title: 'BAG', autoHideMenuBar: true,
    icon: path.join(__dirname, 'assets', 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true, spellcheck: true, backgroundThrottling: false },
  });
  Menu.setApplicationMenu(null);
  if (prefs.maximized) win.maximize();
  win.once('ready-to-show', () => { if (!process.argv.includes('--hidden')) win.show(); });
  win.loadURL('app://bag/ui/index.html');
  win.on('close', (e) => {
    if (!quitting && prefs.closeToTray) { e.preventDefault(); win.hide(); return; }
    prefs.maximized = win.isMaximized(); if (!prefs.maximized) prefs.bounds = win.getBounds(); savePrefs();
  });
  win.on('focus', () => send('focus', true));
  win.on('blur', () => send('focus', false));
  // отдельные окна камер: по умолчанию поверх всех окон, переключается из их меню (правая кнопка)
  win.webContents.on('did-create-window', (w, details) => {
    const name = details.frameName;
    if (!/^bag-cam-(remote|local)$/.test(name)) return;
    camWins.set(name, w);
    w.setAlwaysOnTop(true, 'screen-saver');
    w.on('closed', () => camWins.delete(name));
  });
  win.webContents.setWindowOpenHandler(({ url, frameName }) => {
    // отдельные окна камер во время звонка
    if (url === 'about:blank' && /^bag-cam-(remote|local)$/.test(frameName)) return { action: 'allow', overrideBrowserWindowOptions: { autoHideMenuBar: true, backgroundColor: '#000000', width: 520, height: 340, minWidth: 240, minHeight: 160, title: 'BAG — камера' } };
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('app://bag/')) { e.preventDefault(); if (/^https?:\/\//i.test(url)) shell.openExternal(url); } });
  win.webContents.on('render-process-gone', (_e, d) => { mainLog('окно аварийно закрылось: ' + JSON.stringify(d)); if (!quitting) { console.error('renderer gone', d); win.reload(); } });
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
  ses.setPermissionRequestHandler((wc, perm, cb) => cb(ours(wc) && ['media', 'notifications', 'display-capture', 'clipboard-sanitized-write', 'fullscreen', 'audioCapture', 'videoCapture'].includes(perm)));
  ses.setPermissionCheckHandler((wc, perm) => ['media', 'notifications', 'clipboard-sanitized-write', 'fullscreen', 'audioCapture', 'videoCapture'].includes(perm) && (!wc || ours(wc)));
  // показ экрана: источник выбрал пользователь в нашем диалоге; звук системы — через loopback (WASAPI).
  // Окно просит getDisplayMedia с restrictOwnAudio:true — Electron 43.4+ тогда подставляет «loopback без звука приложения»,
  // и голос собеседника из самого звонка не попадает в показ (на Windows 11+); проверка — в core/shareaudio.js
  ses.setDisplayMediaRequestHandler(async (_req, callback) => {
    try {
      const want = pendingShare; pendingShare = null;
      if (!want) { callback({}); return; }
      const sources = await desktopCapturer.getSources({ types: ['screen', 'window'], thumbnailSize: { width: 0, height: 0 } });
      const src = sources.find((s) => s.id === want.id);
      if (!src) { callback({}); return; }
      callback(want.audio ? { video: src, audio: 'loopback' } : { video: src });
    } catch (e) { console.error('display-media', e); callback({}); }
  }, { useSystemPicker: false });
}

// ---------- IPC ----------
function setupIpc() {
  // Only the local BAG window may request a bounded viewport after its consent dialog.
  ipcMain.handle('map:tiles', (e, tiles) => {
    if (!win || e.sender !== win.webContents || e.senderFrame !== win.webContents.mainFrame) return null;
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
  ipcMain.handle('secret:get', () => { const r = vault.get(); mainLog('чтение секрета: ' + (r.value ? 'прочитан (' + r.source + ')' : 'нет данных')); return r.value; });
  ipcMain.handle('secret:set', (_e, o) => vault.set(o));
  ipcMain.handle('secret:clear', () => { mainLog('секрет удалён (выход из аккаунта)'); return vault.clear(); });
  ipcMain.handle('secret:protected', () => safeStorage.isEncryptionAvailable());
  ipcMain.handle('secret:info', () => vault.info());
  ipcMain.handle('mainlog:read', () => mlog?.read() || '');
  ipcMain.on('mainlog:write', (_e, t) => mainLog('окно: ' + String(t).slice(0, 300)));

  ipcMain.handle('screens:list', async () => {
    const list = await desktopCapturer.getSources({ types: ['screen', 'window'], thumbnailSize: { width: 320, height: 200 }, fetchWindowIcons: true });
    return list.map((s) => ({ id: s.id, name: s.name, screen: s.id.startsWith('screen:'), thumb: s.thumbnail.isEmpty() ? '' : s.thumbnail.toDataURL(), icon: s.appIcon && !s.appIcon.isEmpty() ? s.appIcon.toDataURL() : '' }));
  });
  ipcMain.handle('screens:choose', (_e, id, audio) => { pendingShare = { id: String(id), audio: !!audio }; return true; });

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
  ipcMain.on('pop:top', (_e, name, on) => { const w = camWins.get(String(name)); if (w && !w.isDestroyed()) w.setAlwaysOnTop(!!on, 'screen-saver'); });
  ipcMain.handle('prefs:get', () => ({ closeToTray: prefs.closeToTray, autostart: app.getLoginItemSettings().openAtLogin }));
  ipcMain.handle('prefs:set', (_e, p) => {
    if (typeof p.closeToTray === 'boolean') prefs.closeToTray = p.closeToTray;
    if (typeof p.autostart === 'boolean') { prefs.autostart = p.autostart; app.setLoginItemSettings({ openAtLogin: p.autostart, args: p.autostart ? ['--hidden'] : [] }); }
    savePrefs(); return true;
  });
  ipcMain.handle('file:save', async (_e, name, bytes) => {
    const r = await dialog.showSaveDialog(win, { defaultPath: path.basename(String(name || 'file')) });
    if (r.canceled || !r.filePath) return false;
    await fs.promises.writeFile(r.filePath, Buffer.from(bytes)); return true;
  });
  // Open only a verified passive media container from the trusted main frame,
  // after a native Save dialog. No arbitrary path IPC or silent temp export.
  ipcMain.handle('file:save-open-media', async (e, name, bytes, mime) => {
    try {
      if(!win||win.isDestroyed()||e.sender!==win.webContents||!e.senderFrame||e.senderFrame.routingId!==win.webContents.mainFrame.routingId||
          e.senderFrame.processId!==win.webContents.mainFrame.processId||!e.senderFrame.url.startsWith('app://bag/ui/')) return {ok:false,error:'Недопустимый источник запроса'};
      const policy=await import('./src/core/media-policy.js');
      if(!(bytes instanceof ArrayBuffer)&&!ArrayBuffer.isView(bytes))return {ok:false,error:'Некорректный файл'};
      const raw=Buffer.from(bytes instanceof ArrayBuffer?bytes:bytes.buffer,bytes.byteOffset||0,bytes.byteLength);
      if(raw.length<=0||raw.length>policy.MEDIA_LIMIT)return {ok:false,error:'Недопустимый размер файла'};
      const media=policy.sniffMedia(raw.subarray(0,4096),name,mime);
      if(!media)return {ok:false,error:'Формат не разрешён для открытия в другой программе'};
      const r=await dialog.showSaveDialog(win,{title:'Сохранить и открыть медиа',defaultPath:policy.safeMediaName(name,media),
        filters:[{name:media.kind==='image'?'Изображение':'Видео',extensions:media.extensions}]});
      if(r.canceled||!r.filePath)return {ok:false,canceled:true};
      if(!policy.permitsMediaExtension(path.basename(r.filePath),media))return {ok:false,error:'Укажите безопасное расширение файла: '+media.extensions.join(', ')};
      // The native dialog is the user's chosen destination, not a peer path.
      await fs.promises.writeFile(r.filePath,raw);
      const failure=await shell.openPath(r.filePath);
      return failure?{ok:false,error:'Файл сохранён, но открыть его не удалось'}:{ok:true};
    }catch{return {ok:false,error:'Не удалось сохранить и открыть файл'};}
  });
  ipcMain.handle('file:open', async (_e, opts) => {
    const r = await dialog.showOpenDialog(win, { properties: ['openFile'], filters: opts?.filters });
    if (r.canceled || !r.filePaths[0]) return null;
    const p = r.filePaths[0]; const st = await fs.promises.stat(p);
    if (st.size > (opts?.maxBytes || 3 * 1024 * 1024)) return { tooBig: true, name: path.basename(p), size: st.size };
    return { name: path.basename(p), size: st.size, bytes: await fs.promises.readFile(p) };
  });
  ipcMain.on('open-external', (_e, url) => { if (/^https?:\/\//i.test(String(url))) shell.openExternal(String(url)); });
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
  ipcMain.handle('update:check', async () => {
    try {
      const r = await net.fetch('https://api.github.com/repos/borizzzru-dot/BAG/releases?per_page=30', { headers: { 'User-Agent': 'BAG-Desktop', Accept: 'application/vnd.github+json' } });
      if (!r.ok) return null;
      const list = await r.json();
      const rel = list.find((x) => /^win-v\d/.test(x.tag_name) && !x.draft);
      return rel ? { version: rel.tag_name.replace(/^win-v/, ''), url: rel.html_url, notes: String(rel.body || '').slice(0, 600) } : null;
    } catch { return null; }
  });
}

app.on('second-instance', showWin);
let flushed = false;
app.on('before-quit', (e) => {
  quitting = true; if (!flushed) mainLog('выход: before-quit');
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
});
