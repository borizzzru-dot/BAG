// Запуск настоящего Electron под xvfb и управление им через DevTools-протокол: проверка, что интерфейс поднимается и работает.
const { spawn } = require('node:child_process');
const path = require('node:path');
const net = require('node:net');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
// Порт отладки: берём желаемый, если он свободен, иначе любой свободный (случайные порты разных запусков иногда совпадали → «Address already in use»)
const listenOn = (port) => new Promise((res) => { const s = net.createServer(); s.once('error', () => res(0)); s.listen(port, '127.0.0.1', () => { const p = s.address().port; s.close(() => res(p)); }); });
const freePort = async (want) => (want && (await listenOn(want))) || (await listenOn(0));
module.exports.launch = async function launch(port, dataDir, extra = []) {
  port = await freePort(port);
  const electron = require('electron');
  const windows=process.platform==='win32';
  // Actual X11 fullscreen needs a window manager. Only the fullscreen peer fixture uses one;
  // no app or test shims resize the window or pretend that EWMH fullscreen succeeded.
  const managed=!windows&&extra.includes('--bag-focus-test');
  const prefix=windows?[]:managed?['-a','sh','-c','openbox >/dev/null 2>&1 & wm=$!; trap "kill $wm 2>/dev/null || :" EXIT; sleep 0.5; "$@"','bag-wm',electron,'--no-sandbox']:['-a',electron,'--no-sandbox'];
  const p = spawn(windows?electron:'xvfb-run', [...prefix, '--disable-gpu', `--remote-debugging-port=${port}`, `--user-data-dir=${dataDir}`, '--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream', '--autoplay-policy=no-user-gesture-required', ...(process.env.BAG_TEST_OS_KEYRING==='1' ? ['--password-store=gnome-libsecret'] : []), ...extra, path.join(__dirname, '..')], { stdio: ['ignore', 'pipe', 'pipe'] });
  let log = ''; p.stdout.on('data', (d) => (log += d)); p.stderr.on('data', (d) => (log += d));
  let target;
  for (let i = 0; i < 80 && !target; i++) { await sleep(500); try { const l = await (await fetch(`http://127.0.0.1:${port}/json`)).json(); target = l.find((t) => t.type === 'page' && t.url.startsWith('app://')); } catch {} }
  if (!target) { p.kill(); throw new Error('Electron не поднялся:\n' + log.slice(-2000)); }
  const ws = new WebSocket(target.webSocketDebuggerUrl); await new Promise((r) => (ws.onopen = r));
  let id = 0; const pend = new Map();
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const cdp = (method, params = {}) => new Promise((res) => { const i = ++id; pend.set(i, res); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async (expr) => { const r = await cdp('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails.exception?.description || r.result.exceptionDetails)); return r.result?.result?.value; };
  const until = async (expr, ms = 15000) => { const t = Date.now(); while (Date.now() - t < ms) { try { const v = await ev(expr); if (v) return v; } catch {} await sleep(150); } throw new Error('timeout waiting: ' + expr + '\n' + log.slice(-1500)); };
  return { cdp, ev, until, kill: () => { try { ws.close(); } catch {} if(windows){try{require('node:child_process').spawnSync('taskkill.exe',['/PID',String(p.pid),'/T','/F']);}catch{}p.kill();}else{p.kill('SIGKILL');try{require('node:child_process').spawnSync('pkill',['-9','-f',`remote-debugging-port=${port}`]);}catch{}} }, log: () => log };
};
