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
  let log = '', startError = null, exited = false;
  const append=d=>{log=(log+d).slice(-32000);};
  p.stdout.on('data',append); p.stderr.on('data',append);
  p.on('error',e=>{startError=e;});p.on('exit',()=>{exited=true;});
  let ws=null, stopping=false;
  const kill=()=>{if(stopping)return;stopping=true;
    try{ws?.close();}catch{}
    if(!p.pid)return;
    if(windows){try{require('node:child_process').spawnSync('taskkill.exe',['/PID',String(p.pid),'/T','/F'],{timeout:5000,stdio:'ignore'});}catch{}p.kill();}
    else {p.kill('SIGKILL');try{require('node:child_process').spawnSync('pkill',['-9','-f',`remote-debugging-port=${port}`],{timeout:5000,stdio:'ignore'});}catch{}}
  };
  let target;
  try{
    for(let i=0;i<80&&!target;i++){
      if(startError)throw startError;if(exited)throw Error('Electron завершился до запуска интерфейса');
      await sleep(500);try{const l=await(await fetch(`http://127.0.0.1:${port}/json`,{signal:AbortSignal.timeout(1000)})).json();target=l.find(t=>t.type==='page'&&t.url.startsWith('app://'));}catch{}
    }
    if(!target)throw Error('Electron не поднялся: '+log.slice(-2000));
    ws=new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(Error('CDP handshake timeout')),5000);const finish=(fn,v)=>{clearTimeout(timer);fn(v);};ws.onopen=()=>finish(resolve);ws.onerror=()=>finish(reject,Error('CDP handshake failed'));ws.onclose=()=>finish(reject,Error('CDP closed during handshake'));});
  }catch(e){kill();throw Error('Electron startup: '+e.message+'\n'+log.slice(-1800));}
  let id=0;const pend=new Map();
  ws.onmessage=e=>{let m;try{m=JSON.parse(e.data)}catch{return;}const item=pend.get(m.id);if(item){clearTimeout(item.timer);pend.delete(m.id);if(m.error)item.reject(Error('CDP '+item.method+': '+m.error.message));else item.resolve(m);}};
  const rejectAll=()=>{for(const item of pend.values()){clearTimeout(item.timer);item.reject(Error('CDP disconnected: '+item.method));}pend.clear();};
  ws.onclose=rejectAll;ws.onerror=rejectAll;
  const cdp=(method,params={})=>new Promise((resolve,reject)=>{if(ws.readyState!==WebSocket.OPEN){reject(Error('CDP not connected: '+method));return;}const i=++id;const timer=setTimeout(()=>{pend.delete(i);reject(Error('CDP timeout: '+method+'\n'+log.slice(-600)));},20000);pend.set(i,{resolve,reject,timer,method});try{ws.send(JSON.stringify({id:i,method,params}));}catch(e){clearTimeout(timer);pend.delete(i);reject(e);}});
  const ev=async expr=>{const r=await cdp('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)throw Error(JSON.stringify(r.result.exceptionDetails.exception?.description||r.result.exceptionDetails));return r.result?.result?.value;};
  const until=async(expr,ms=15000)=>{const t=Date.now();let last;while(Date.now()-t<ms){if(exited||ws.readyState!==WebSocket.OPEN)throw Error('Electron disconnected while waiting: '+expr+'\n'+log.slice(-1500));try{const v=await ev(expr);if(v)return v;}catch(e){last=e;}await sleep(150);}throw Error('timeout waiting: '+expr+'\n'+(last?.message||'')+'\n'+log.slice(-1500));};
  // Let actual Chromium close its databases, then wait for the launched process
  // (and on Linux xvfb-run wrapper) to exit before removing its profile.
  const closeGracefully=async()=>{
    if(!exited&&ws.readyState===WebSocket.OPEN){try{await cdp('Browser.close');}catch{}}
    for(let i=0;i<100&&!exited;i++)await sleep(100);
    if(!exited){kill();throw Error('Electron did not exit after Browser.close');}
    try{ws.close()}catch{}
  };
  return {cdp,ev,until,kill,closeGracefully,log:()=>log};
};
