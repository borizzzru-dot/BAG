// Real BAG application + production signaling on a disposable Linux CI host.
// The ONLY media substitution is two synthetic display sources (canvas frames
// + distinct WebAudio tones) and real Chromium fake webcam/mic. No desktop,
// user account, production server, real microphone, or real hardware is used.
// Electron CDP E2E: https://www.electronjs.org/docs/latest/tutorial/automated-testing
// RTP frame evidence: https://www.w3.org/TR/webrtc-stats/
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdtempSync,mkdirSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import net from 'node:net';
import {createRequire} from 'node:module';
const {launch}=createRequire(import.meta.url)('./smoke.cjs');
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const Q=JSON.stringify;
const skip=process.platform!=='linux'; // Production SQLite directory fsync is Linux-specific.
async function boundPort(){return new Promise((resolve,reject)=>{const s=net.createServer();s.on('error',reject);s.listen(0,'127.0.0.1',()=>{const port=s.address().port;s.close(()=>resolve(port));});});}
async function waitHealth(port,server,log){for(let i=0;i<100;i++){if(server.exitCode!==null)throw Error('Signaling exited: '+log());try{if((await fetch(`http://127.0.0.1:${port}/health`)).ok)return;}catch{}await sleep(100);}throw Error('Loopback signaling unavailable: '+log());}
async function account(dir,port,debug,name,id){
 mkdirSync(dir,{recursive:true});const app=await launch(debug,dir,['--bag-pip-test','--bag-focus-test']);
 try{
  await app.until("!!document.querySelector('.onb')",30000);
  await app.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${port}';i[1].value=${Q(name)};i[2].value=${Q(id)};document.querySelector('.onb .btn.primary').click();})()`);
  await app.until("document.querySelector('.conn')?.textContent==='в сети'&&!!window.__bag?.calls",30000);
  // Only LAN host candidates: this test does not contact public STUN/TURN endpoints.
  await app.ev(`(()=>{const env=__bag.calls.env,PC=env.RTCPeerConnection;env.RTCPeerConnection=class LocalPeer extends PC{constructor(config){super({...config,iceServers:[]});}};})()`);
  return app;
 }catch(err){app.kill();throw err;}
}
async function click(a,selector){await a.until(`!!document.querySelector(${Q(selector)})`);await a.ev(`document.querySelector(${Q(selector)}).click()`);}
async function chat(a,b,bId,bName){
 await a.ev(`(()=>{const s=document.querySelector('.search input');s.value=${Q(bId)};s.dispatchEvent(new Event('input',{bubbles:true}));})()`);
 await a.until(`!![...document.querySelectorAll('.chat-i')].find(x=>x.textContent.includes(${Q(bId)})||x.textContent.includes(${Q(bName)}))`);
 await a.ev(`[...document.querySelectorAll('.chat-i')].find(x=>x.textContent.includes(${Q(bId)})||x.textContent.includes(${Q(bName)})).click()`);
 await a.until(`document.querySelector('.chat-h b')?.textContent===${Q(bName)}`);
 await a.ev(`(()=>{const t=document.querySelector('.composer textarea');t.value='dual-share-private-sentinel';t.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`);
 await b.until(`[...document.querySelectorAll('.chat-i .prev')].some(x=>x.textContent.includes('dual-share-private-sentinel'))`,30000);
 await b.ev(`[...document.querySelectorAll('.chat-i')].find(x=>x.textContent.includes('dual-share-private-sentinel')).click()`);
 await b.until(`[...document.querySelectorAll('.msg .txt')].some(x=>x.textContent==='dual-share-private-sentinel')`);
}
async function setupDisplay(a,rgb,hz){
 await a.ev(`(()=>{
  const calls=__bag.calls,env=calls.env;
  const oldNative=env.native,oldMedia=env.mediaDevices;
  const F=window.__dualFixture={oldNative,oldMedia,rgb:${Q(rgb)},hz:${hz},safe:true,sources:[],probes:[],windows:[],pc:calls.pc,client:__bag.client,camera:calls.cameraTx.sender.track,mic:calls.mic};
  // Grant describes a synthetic application window chosen by the test only;
  // actual capture privacy preflight and actual native call windows remain intact.
  env.native={...oldNative,screenAudioCapability:async()=>({mode:'process'}),chooseScreen:async()=>({audioAllowed:true,excluded:F.safe,endpoint:false})};
  env.mediaDevices={getUserMedia:oldMedia.getUserMedia.bind(oldMedia),enumerateDevices:oldMedia.enumerateDevices.bind(oldMedia),getDisplayMedia:async c=>{
   const canvas=document.createElement('canvas');canvas.width=320;canvas.height=180;
   const g=canvas.getContext('2d');let frame=0;const paint=()=>{g.fillStyle='rgb('+F.rgb.join(',')+')';g.fillRect(0,0,canvas.width,canvas.height);g.fillStyle='white';g.fillRect(frame++%Math.max(1,canvas.width-10),canvas.height-30,10,10);};paint();
   const timer=setInterval(paint,50),st=canvas.captureStream(20),source={timer,st,canvas};F.sources.push(source);
   if(c.audio){const ac=source.ac=new AudioContext();const osc=source.osc=ac.createOscillator(),gain=ac.createGain(),dst=ac.createMediaStreamDestination();osc.frequency.value=F.hz;gain.gain.value=.5;osc.connect(gain).connect(dst);source.an=ac.createAnalyser();gain.connect(source.an);osc.start();ac.resume();const t=dst.stream.getAudioTracks()[0],old=t.getSettings.bind(t);t.getSettings=()=>({...old(),restrictOwnAudio:F.safe});st.addTrack(t);}
   return st;
  }};
  F.audioSnapshot=()=>{const remote=new Set(calls.remote.getAudioTracks().map(t=>t.id));const out=[...document.querySelectorAll('audio')].flatMap(el=>(el.srcObject?.getAudioTracks()||[]).filter(t=>remote.has(t.id)).map(t=>({id:t.id,role:calls.remoteAudioRole(t),muted:el.muted,paused:el.paused})));return {out,unique:new Set(out.map(x=>x.id)).size===out.length};};
  F.media=()=>({samePc:calls.pc===F.pc,sameClient:__bag.client===F.client,camera:calls.cameraTx?.sender.track===F.camera,mic:calls.mic===F.mic,localShare:!!calls.s?.sharing,peerShare:!!calls.s?.peerSharing,shareAudio:!!calls.s?.shareAudio,encrypted:!!calls.s?.enc,peerCam:!!calls.s?.peerCamOn,remote:calls.remote.getTracks().map(t=>({id:t.id,kind:t.kind,role:t.kind==='video'?calls.remoteVideoRole(t):calls.remoteAudioRole(t),muted:t.muted,live:t.readyState==='live'})),audio:F.audioSnapshot()});
  F.measure=async()=>{
   const frames={};
   // Use the exact current inbound role tracks, not every transceiver. Offer
   // glare can leave a live-but-unused receiver whose zero counter otherwise
   // overwrites the active role's counter.
   for(const role of ['camera','screen']){
    const t=calls.remoteVideoStream(role)?.getVideoTracks()[0],r=calls.pc.getReceivers().find(x=>x.track===t);
    let decoded=0,bytes=0; if(r){const report=await r.getStats();report.forEach(v=>{if(v.type==='inbound-rtp'){decoded+=v.framesDecoded||0;bytes+=v.bytesReceived||0;}});}
    frames[role]=decoded;frames[role+'Bytes']=bytes;
   }
   return frames;
  };
  // Keep the exact already-decoding camera continuously subscribed in this
  // private, synthetic-only fixture. The Linux product UI deliberately
  // removes its previews before screen capture, so creating a new sink
  // only after renegotiation risks Chromium's idle decoder/keyframe gap.
  F.startCameraProbe=()=>{
   const camera=calls.remoteVideoStream('camera')?.getVideoTracks()[0];
   if(!camera)throw Error('Missing actual inbound camera track');
   const box=document.createElement('div');box.dataset.qaSyntheticVideo='1';
   box.style.cssText='position:fixed;left:0;bottom:0;z-index:2147483647;display:flex;width:320px;height:90px;pointer-events:none;background:black';
   const shown=track=>{const el=document.createElement('video');el.muted=true;el.defaultMuted=true;el.playsInline=true;el.autoplay=true;el.style.cssText='width:160px;height:90px;object-fit:contain';el.srcObject=new MediaStream([track]);box.append(el);return el;};
   const camProbe=shown(camera);document.body.append(box);camProbe.play().catch(()=>{});
   F.cameraProbe={camera,camProbe,box,shown};
  };
  F.cameraInfo=()=>({trackId:F.cameraProbe?.camera.id,width:F.cameraProbe?.camProbe.videoWidth,frames:F.cameraProbe?.camProbe.getVideoPlaybackQuality().totalVideoFrames});
  F.startProbe=()=>{const video=calls.remoteVideoStream('screen')?.getVideoTracks()[0],camera=calls.remoteVideoStream('camera')?.getVideoTracks()[0],audio=calls.remote.getAudioTracks().find(t=>calls.remoteAudioRole(t)==='sys'&&!t.muted);if(!video||!camera||!audio)throw Error('Missing actual inbound camera/screen/desktop-audio tracks');
   if(F.cameraProbe?.camera!==camera)throw Error('Camera receiver changed during simultaneous sharing');
   const {box,shown,camProbe}=F.cameraProbe;
   const v=shown(video);v.play().catch(()=>{});
   const ac=new AudioContext(),an=ac.createAnalyser();an.fftSize=4096;ac.createMediaStreamSource(new MediaStream([audio])).connect(an);ac.resume();
   const cv=document.createElement('canvas');cv.width=cv.height=8;const g=cv.getContext('2d',{willReadFrequently:true});F.probe={v,camProbe,box,ac,an,cv,g};F.probes.push(F.probe);};
  F.readProbe=()=>{const {v,ac,an,g}=F.probe;let rgb=null;if(v.videoWidth&&v.readyState>=2&&v.srcObject){g.drawImage(v,0,0,8,8);rgb=[...g.getImageData(4,4,1,1).data.slice(0,3)]}const x=new Float32Array(an.frequencyBinCount);an.getFloatFrequencyData(x);let peak=1;for(let i=2;i<x.length;i++)if(x[i]>x[peak])peak=i;const td=new Float32Array(an.fftSize);an.getFloatTimeDomainData(td);return {rgb,audioState:ac.state,cameraWidth:F.probe.camProbe.videoWidth,screenWidth:v.videoWidth,cameraFrames:F.probe.camProbe.getVideoPlaybackQuality().totalVideoFrames,screenFrames:v.getVideoPlaybackQuality().totalVideoFrames,hz:peak*ac.sampleRate/an.fftSize,db:x[peak],rms:Math.sqrt(td.reduce((n,z)=>n+z*z,0)/td.length)};};
  F.detachProbeVideo=()=>{for(const p of F.probes){p.v.pause();p.v.srcObject=null;}const c=F.cameraProbe;if(c){c.camProbe.pause();c.camProbe.srcObject=null;c.box.remove();}};
  F.audioRtp=async()=>{
   const take=async endpoint=>{if(!endpoint)return null;try{const result=[];const report=await endpoint.getStats();report.forEach(v=>{if(v.type==='inbound-rtp'||v.type==='outbound-rtp'||v.type==='media-source')result.push({type:v.type,ssrc:v.ssrc,mid:v.mid,kind:v.kind,trackIdentifier:v.trackIdentifier,packetsSent:v.packetsSent,bytesSent:v.bytesSent,packetsReceived:v.packetsReceived,bytesReceived:v.bytesReceived,totalSamplesReceived:v.totalSamplesReceived,audioLevel:v.audioLevel,totalAudioEnergy:v.totalAudioEnergy,totalSamplesDuration:v.totalSamplesDuration});});return result}catch(e){return {error:String(e)}}};
   const remote=calls.remote.getAudioTracks().find(t=>calls.remoteAudioRole(t)==='sys');
   const sink=calls.pc?.getReceivers().find(r=>r.track===remote);
   const source=F.sources.map(s=>{let rms=null;if(s.an){const z=new Float32Array(s.an.fftSize);s.an.getFloatTimeDomainData(z);rms=Math.sqrt(z.reduce((n,v)=>n+v*v,0)/z.length)}return {state:s.ac?.state||null,rms,tracks:s.st.getAudioTracks().map(t=>({id:t.id,enabled:t.enabled,state:t.readyState,muted:t.muted,settings:t.getSettings()}))}});
   return {source,outbound:await take(calls.sysSender),inbound:await take(sink)};
  };
  F.videoRtp=async()=>{
   const fields=['type','ssrc','mid','kind','trackIdentifier','packetsSent','packetsReceived','packetsLost','bytesSent','bytesReceived','framesReceived','framesDecoded','framesEncoded','framesDropped','framesSent','keyFramesDecoded','keyFramesEncoded','pliCount','firCount','nackCount','frameWidth','frameHeight','framesPerSecond','totalDecodeTime','jitterBufferEmittedCount','totalEncodeTime','decoderImplementation','encoderImplementation','qualityLimitationReason','codecId','mimeType'];
   const stats=async endpoint=>{if(!endpoint)return null;try{const report=await endpoint.getStats(),out=[];report.forEach(v=>{if(['inbound-rtp','outbound-rtp','codec','media-source'].includes(v.type))out.push(Object.fromEntries(fields.filter(k=>v[k]!==undefined).map(k=>[k,v[k]])));});return out}catch(e){return {error:String(e)}}};
   const get=role=>{const track=calls.remoteVideoStream(role)?.getVideoTracks()[0];return calls.pc?.getReceivers().find(r=>r.track===track)};
   return {cameraIn:await stats(get('camera')),screenIn:await stats(get('screen')),cameraOut:await stats(calls.cameraTx?.sender),screenOut:await stats(calls.shareTx?.sender)};
  };
  F.diag=async()=>({measure:await F.measure(),videoRtp:await F.videoRtp(),audioRtp:await F.audioRtp(),cameraBefore:F.beforeShare,cameraNow:F.cameraInfo(),probe:F.probe?F.readProbe():null,tracks:calls.pc.getTransceivers().map(t=>({mid:t.mid,direction:t.direction,current:t.currentDirection,receiver:{id:t.receiver?.track?.id,kind:t.receiver?.track?.kind,muted:t.receiver?.track?.muted,live:t.receiver?.track?.readyState,role:t.receiver?.track?.kind==='video'?calls.remoteVideoRole(t.receiver.track):calls.remoteAudioRole(t.receiver.track)},sender:{kind:t.sender?.track?.kind,id:t.sender?.track?.id,live:t.sender?.track?.readyState}})),xStats:calls.xStats()});
  F.cleanup=()=>{F.detachProbeVideo();for(const p of F.probes){p.ac.close().catch(()=>{})}for(const s of F.sources){clearInterval(s.timer);s.st.getTracks().forEach(t=>t.stop());try{s.osc?.stop();}catch{}s.ac?.close().catch(()=>{});}env.native=oldNative;env.mediaDevices=oldMedia;};
 })()`);
}
async function requireMedia(a,expectedScreen,expectedHz){
 const pred=`(()=>{const m=__dualFixture.media();return m.samePc&&m.sameClient&&m.camera&&m.mic&&m.localShare&&m.peerShare&&m.shareAudio&&m.encrypted&&m.remote.filter(t=>t.live&&!t.muted&&t.kind==='video').map(t=>t.role).sort().join('|')==='camera|screen'&&m.remote.filter(t=>t.live&&!t.muted&&t.kind==='audio').map(t=>t.role).sort().join('|')==='sys|voice'})()`;
 await a.until(pred,40000);
 await a.ev('__dualFixture.startProbe()');
 await a.until(`(async()=>{const s=await __dualFixture.measure();const p=__dualFixture.readProbe();const b=__dualFixture.beforeShare;return s.camera>b.measure.camera&&s.screen>0&&p.cameraFrames>b.camera.frames&&p.cameraWidth>0&&p.screenWidth>0})()`,30000);
 const before=await a.ev('__dualFixture.measure()');
 await a.until(`(async()=>{const n=await __dualFixture.measure();return n.camera>${before.camera}&&n.screen>${before.screen}})()`,25000);
 await a.until(`(()=>{const p=__dualFixture.readProbe();return p.rgb&&p.rgb.every((v,i)=>Math.abs(v-${Q(expectedScreen)}[i])<55)&&Math.abs(p.hz-${expectedHz})<30&&p.db>-55&&p.rms>.03})()`,25000);
 const evidence=await a.ev(`(async()=>({media:__dualFixture.media(),frames:await __dualFixture.measure(),videoRtp:await __dualFixture.videoRtp(),cameraBefore:__dualFixture.beforeShare,audioRtp:await __dualFixture.audioRtp(),probe:__dualFixture.readProbe()}))()`);
 assert.equal(evidence.media.audio.unique,true,'No inbound track duplicated in the call audio owner');
 assert.equal(evidence.media.audio.out.length,2,'Exactly voice + computer audio');
 assert.deepEqual(evidence.media.audio.out.map(x=>x.role).sort(),['sys','voice']);
 console.log('Simultaneous-share evidence',JSON.stringify({frames:evidence.frames,videoRtp:evidence.videoRtp,cameraBefore:evidence.cameraBefore,probe:evidence.probe,audioRtp:evidence.audioRtp,roles:evidence.media.remote.map(t=>t.role),audio:evidence.media.audio}));
 await a.ev('__dualFixture.detachProbeVideo()');
}
async function roleFocus(a,role){await click(a,`.workspace-feed[data-feed-role="${role}"] [data-feed-focus]`);}
async function assertChildrenVideoOnly(a,names){
 const result=await a.ev(`(()=>${Q(names)}.map(name=>{const w=window.open('',name),v=w?.document.querySelector('video');return {name,video:!!v,width:v?.videoWidth||0,muted:v?.muted,tracks:(v?.srcObject?.getTracks()||[]).map(t=>t.kind),audio:w?.document.querySelectorAll('audio').length}}))()`);
 for(const w of result){assert.equal(w.video,true,JSON.stringify(w));assert.ok(w.width>0,JSON.stringify(w));assert.equal(w.muted,true);assert.deepEqual(w.tracks,['video']);assert.equal(w.audio,0);}
}

test('BAG Workspace: two actual encrypted Electron peers share camera and screen/audio in both directions; native windows and cleanup',{skip,timeout:300000},async()=>{
 const root=mkdtempSync(join(tmpdir(),'bag-dual-workspace-')),port=await boundPort();
 let server,log='',a,b;
 try{
  server=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,HOST:'127.0.0.1',PORT:String(port),USERS_FILE:join(root,'users.json')},stdio:['ignore','pipe','pipe']});
  server.stdout.on('data',d=>{log+=d});server.stderr.on('data',d=>{log+=d});await waitHealth(port,server,()=>log.slice(-1500));
  a=await account(join(root,'a'),port,0,'Dual Alice','dual_alice');b=await account(join(root,'b'),port,0,'Dual Bob','dual_bob');
  await chat(a,b,'dual_bob','Dual Bob');
  await click(a,'.chat-h .ibtn[title="Видеозвонок"]');await b.until('!!document.querySelector(".incoming")',30000);
  await b.ev(`[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()`);
  for(const x of [a,b])await x.until(`__bag.calls.s?.phase==='active'&&__bag.calls.s.dualVideo&&__bag.calls.s.enc&&__bag.calls.s.peerCamOn&&!!__bag.calls.cameraTx.sender.track&&__bag.calls.remoteVideoStream('camera')?.getVideoTracks()?.some(t=>!t.muted)`,40000);
  for(const x of [a,b])await x.until(`document.documentElement.dataset.layout==='workspace'&&!!document.querySelector('.call .call-workspace-stage')`);
  // Workspace sharing never starts on a default screen: explicit source selection,
  // profile choices and cancellation do not capture.
  await click(a,'.workspace-share');
  await a.until("!!document.querySelector('.share-picker-tabs')&&document.querySelector('.dlg-f .primary').disabled");
  await a.ev("[...document.querySelectorAll('.share-picker-tabs button')].find(x=>x.textContent==='Экраны').click()");
  await a.until("!!document.querySelector('.shot')&&document.querySelector('.dlg-f .primary').disabled");
  await a.ev("document.querySelector('.shot').click()");
  await a.until("!document.querySelector('.dlg-f .primary').disabled");
  await a.ev("(()=>{const q=document.querySelector('[aria-label=\"Режим трансляции\"]');q.value='game';q.dispatchEvent(new Event('change',{bubbles:true}));document.querySelector('.dlg-f .btn:not(.primary)').click()})()");
  await a.until("!document.querySelector('.share-picker-tabs')&&!__bag.calls.s.sharing");
  await setupDisplay(a,[210,45,32],523);await setupDisplay(b,[30,70,218],997);
  // Establish actual decoded camera video on both peers before beginning
  // concurrent display capture, then leave that same test-only sink active.
  for(const x of [a,b]){
   await x.ev('__dualFixture.startCameraProbe()');
   await x.until(`(async()=>{const s=await __dualFixture.measure();const p=__dualFixture.cameraInfo();return s.camera>0&&p.width>0&&p.frames>0})()`,30000);
   await x.ev(`(async()=>__dualFixture.beforeShare={measure:await __dualFixture.measure(),camera:__dualFixture.cameraInfo(),videoRtp:await __dualFixture.videoRtp()})()`);
  }
  // Simultaneous offers stress perfect negotiation / screen MID mapping. Capture
  // data is deliberately different so a camera or local-preview mixup is visible.
  const started=await Promise.all([a.ev(`__bag.calls.startShare({id:'window:fixture-a',audio:true})`),b.ev(`__bag.calls.startShare({id:'window:fixture-b',audio:true})`)]);
  assert.deepEqual(started,[true,true]);
  await Promise.all([requireMedia(a,[30,70,218],997),requireMedia(b,[210,45,32],523)]);
  await a.ev("window.__priorScreen=__bag.calls.screen;document.querySelector('.call .more').click()");
  await a.ev("[...document.querySelectorAll('.moremenu button')].find(x=>x.textContent.includes('Сменить окно или качество')).click()");
  await a.until("document.querySelector('#toasts')?.textContent.includes('Сначала остановите текущий показ')");
  assert.equal(await a.ev("__bag.calls.s.sharing&&__bag.calls.screen===window.__priorScreen&&!document.querySelector('.share-picker-tabs')"),true);
  // The shortcut must share the exact same gate, and must not expose a picker.
  await a.ev("document.dispatchEvent(new KeyboardEvent('keydown',{code:'KeyS',key:'S',ctrlKey:true,shiftKey:true,bubbles:true}))");
  await sleep(250);
  assert.equal(await a.ev("__bag.calls.s.sharing&&__bag.calls.screen===window.__priorScreen&&!document.querySelector('.share-picker-tabs')"),true);
  // Unprotected disposable Linux fixture must not leak the other participant
  // visually during its own capture. This does not prove Windows affinity.
  for(const x of [a,b]){
   await x.until(`['remote','screen','local','localScreen'].every(role=>!!document.querySelector('.workspace-feed[data-feed-role="'+role+'"]'))`);
   const privacy=await x.ev(`(async()=>{const s=await native.callWindowState();const live=[...document.querySelectorAll('.workspace-feed video')].filter(v=>v.srcObject&&v.getClientRects().length&&getComputedStyle(v).visibility!=='hidden'&&getComputedStyle(v).display!=='none');return {mainProtected:!!s.mainProtected,visible:live.map(v=>v.closest('[data-feed-role]')?.dataset.feedRole),children:await native.callWindowsState()}})()`);
   assert.equal(privacy.mainProtected,false);assert.ok(!privacy.visible.includes('remote')&&!privacy.visible.includes('screen'),'Unprotected own-share must not show peer video: '+JSON.stringify(privacy));
   assert.ok(privacy.children.every(w=>w.protected||!w.visible),'Unprotected popout leaked');
  }
  // Send gain affects desktop audio only; other peer's share and mic remain.
  await a.ev('__bag.calls.setShareAudioVolume(0)');await b.until('__dualFixture.readProbe().rms<.005',20000);
  assert.equal(await a.ev('__bag.calls.mic===__dualFixture.mic&&__bag.calls.mic.enabled'),true);
  await a.ev('__bag.calls.setShareAudioVolume(100)');await b.until('__dualFixture.readProbe().rms>.03',20000);
  assert.equal(await a.ev('__dualFixture.readProbe().rms>.03'),true);
  await a.ev('__bag.calls.stopShare()');await b.until('!__bag.calls.s.peerSharing&&__bag.calls.s.sharing&&__bag.calls.s.shareAudio',25000);
  await a.until(`!__bag.calls.s.sharing&&__bag.calls.s.peerSharing&&__bag.calls.remoteVideoStream('screen')?.getVideoTracks()[0].readyState==='live'`);
  // Alice is no longer capturing, so both remote streams can be shown/popped.
  // The workspace's screen and camera tiles must render the distinct role tracks.
  for(const [role,coreRole] of [['remote','camera'],['screen','screen']])await a.until(`(()=>{const v=document.querySelector('.workspace-feed[data-feed-role="${role}"] video'),t=__bag.calls.remoteVideoStream('${coreRole}')?.getVideoTracks()[0];return v?.videoWidth>0&&v.muted&&v.srcObject?.getVideoTracks()[0]===t})()`,25000);
  await roleFocus(a,'screen');
  // Sender changes from portrait mobile capture to landscape without a second call.
  await b.ev("(()=>{const c=__dualFixture.sources.at(-1).canvas;c.width=180;c.height=400})()");
  await a.until("(()=>{const v=document.querySelector('[data-feed-role=screen] video');return v.videoHeight>v.videoWidth&&getComputedStyle(v).objectFit==='contain'})()",25000);

  const strip=await a.ev("(()=>{const r=document.querySelector('[data-feed-role=remote]').getBoundingClientRect(),l=document.querySelector('[data-feed-role=local]').getBoundingClientRect();return Math.min(Math.abs(r.right-l.left),Math.abs(l.right-r.left))})()");
  assert.ok(strip<=12,'Centered participant strip gap: '+strip);
  const point=await a.ev("(()=>{const r=document.querySelector('[data-feed-role=screen]').getBoundingClientRect();return {x:Math.round(r.right-25),y:Math.round(r.top+20)}})()");
  await a.cdp('Input.dispatchMouseEvent',{type:'mouseMoved',...point});
  await a.until("(()=>{const f=document.querySelector('[data-feed-role=screen]');return f.matches(':hover')&&f.querySelector('.stream-metrics').getBoundingClientRect().top>=f.querySelector('.tile-tools').getBoundingClientRect().bottom-1})()");
  if(process.env.BAG_TEST_SCREENSHOT_DIR){mkdirSync(process.env.BAG_TEST_SCREENSHOT_DIR,{recursive:true});await a.until("!document.querySelector('#toasts').textContent.includes('Сначала остановите текущий показ')",12000);await a.until("document.querySelector('[data-feed-role=screen] .stream-metrics').textContent.startsWith('180 × 400')",10000);await a.cdp('Input.dispatchMouseEvent',{type:'mouseMoved',...point});const shot=await a.cdp('Page.captureScreenshot',{format:'png'});writeFileSync(join(process.env.BAG_TEST_SCREENSHOT_DIR,'call-focus-v081.png'),Buffer.from(shot.result.data,'base64'));}
  // The stream context menu is operational with a separate audio sink.
  const voiceVol=await a.ev("document.querySelector('audio[data-k=voice]').volume");
  const screenVol=await a.ev("document.querySelector('audio[data-k=sys]').volume");
  const context=()=>a.ev("document.querySelector('[data-feed-role=screen]').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,clientX:320,clientY:180}))");
  await context();await a.ev("[...document.querySelectorAll('.cm button')].find(x=>x.textContent.includes('Отключить звук экрана')).click()");
  assert.equal(await a.ev("document.querySelector('audio[data-k=sys]').volume"),0);
  assert.equal(await a.ev("document.querySelector('audio[data-k=voice]').volume"),voiceVol);
  await context();await a.ev("[...document.querySelectorAll('.cm button')].find(x=>x.textContent.includes('Отключить звук экрана')).click()");
  assert.equal(await a.ev("document.querySelector('audio[data-k=sys]').volume"),screenVol);
  await a.until("document.querySelector('[data-feed-role=screen] .stream-metrics').textContent.includes('×')");
  await context();await a.ev("(()=>{const c=[...document.querySelectorAll('.cm .sl')].find(x=>x.textContent.includes('Приближение'));const r=c.querySelector('input');r.value='150';r.dispatchEvent(new Event('input',{bubbles:true}))})()");
  assert.equal(await a.ev("document.querySelector('[data-feed-role=screen] video').style.transform"),'scale(1.5)');
  await a.ev("document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))");
  await context();await a.ev("[...document.querySelectorAll('.cm button')].find(x=>x.textContent.includes('Сбросить приближение')).click()");
  assert.equal(await a.ev("document.querySelector('[data-feed-role=screen] video').style.transform"),'none');
  // Focus hides the strip independently of track modes and Grid restores it.
  await click(a,'.call .workspace-members');await a.until(`document.querySelector('.call-workspace-stage').dataset.count==='1'`);
  assert.equal(await a.ev(`!document.querySelector('.workspace-feed[data-feed-role="screen"]').hidden&&document.querySelector('.workspace-feed[data-feed-role="remote"]').hidden`),true);
  assert.equal(await a.ev("!!document.querySelector('.workspace-feed[data-feed-role=local].compact-self:not([hidden])')"),true);
  await click(a,'.call .workspace-members');await a.until(`!document.querySelector('.workspace-feed[data-feed-role="remote"]').hidden`);
  await click(a,'.call .more');await a.until("!!document.querySelector('[role=menuitemcheckbox]')");
  await a.ev("[...document.querySelectorAll('[role=menuitemcheckbox]')].find(x=>x.textContent.includes('мою камеру')).click()");
  await a.until("document.querySelector('[data-feed-role=local]').hidden");
  await click(a,'.call .more');await a.ev("[...document.querySelectorAll('[role=menuitemcheckbox]')].find(x=>x.textContent.includes('мою камеру')).click()");
  await a.until("!document.querySelector('[data-feed-role=local]').hidden");
  await click(a,'.call .workspace-popout');
  await a.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-call-stage'&&w.ready&&w.visible))`);
  await a.until(`(()=>{const w=window.open('','bag-call-stage'),doc=w?.document;return ['remote','screen'].every(role=>{const v=doc?.querySelector('[data-stage-role="'+role+'"] video');return v?.videoWidth>0&&v.muted&&v.srcObject?.getVideoTracks()[0]===__bag.calls.remoteVideoStream(role==='remote'?'camera':'screen')?.getVideoTracks()[0]})})()`,25000);
  assert.equal(await a.ev(`(()=>{const doc=window.open('','bag-call-stage').document;return doc.querySelectorAll('audio').length===0&&[...doc.querySelectorAll('video')].every(v=>!v.srcObject||v.muted&&v.srcObject.getTracks().every(t=>t.kind==='video'))&&[...document.querySelectorAll('.workspace-feed video,.workspace-callbar video')].every(v=>!v.srcObject)&&__dualFixture.media().samePc&&__dualFixture.audioSnapshot().unique})()`),true);
  assert.equal(await a.ev("(()=>{const w=window.open('','bag-call-stage');const v=w.document.querySelector('[data-stage-role=screen] video');return v.videoHeight>v.videoWidth&&w.getComputedStyle(v).objectFit==='contain'})()"),true);
  await b.ev("(()=>{const c=__dualFixture.sources.at(-1).canvas;c.width=320;c.height=180})()");
  await a.until("(()=>{const w=window.open('','bag-call-stage');const v=w.document.querySelector('[data-stage-role=screen] video');return v.videoWidth>v.videoHeight&&w.getComputedStyle(v).objectFit==='contain'})()",25000);
  // Native separate call can pin and open/return a role, without duplicate playback.
  await a.ev(`window.open('','bag-call-stage').document.querySelector('[data-stage-action="pin"]').click()`);
  await a.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-call-stage'&&w.top))`);
  await a.ev(`window.open('','bag-call-stage').document.querySelector('[data-stage-role="screen"] [data-stage-action="pop"]').click()`);
  await a.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-cam-screen'&&w.ready&&w.visible))`);
  await a.until(`!!window.open('','bag-call-stage').document.querySelector('[data-return-role="screen"]')`);
  await a.ev(`window.open('','bag-call-stage').document.querySelector('[data-return-role="screen"]').click()`);
  await a.until(`native.callWindowsState().then(ws=>!ws.some(w=>w.name==='bag-cam-screen'))`);
  // Main minimized while the full call is already detached must not create yet
  // another automatic PiP. Return to main via native stage X, then reopen.
  await a.ev('native.minimizeCallWindow()');await a.until(`native.callWindowState().then(s=>s.hidden)`);
  assert.equal(await a.ev(`native.callPipState().then(s=>!s.open)`),true);
  await a.ev(`window.open('','bag-call-stage').close()`);
  await a.until(`native.callWindowsState().then(ws=>!ws.some(w=>w.name==='bag-call-stage'))`);
  await a.until(`!document.querySelector('.call').classList.contains('min')`);
  await a.until(`document.querySelector('.workspace-feed[data-feed-role="screen"] video')?.videoWidth>0`);
  await a.until(`native.callWindowState().then(s=>!s.hidden)`);
  await click(a,'.call .workspace-popout');await a.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-call-stage'&&w.visible))`);
  await a.ev(`window.open('','bag-call-stage').document.querySelector('[data-stage-action="dock"]').click()`);
  await a.until(`native.callWindowsState().then(ws=>!ws.some(w=>w.name==='bag-call-stage'))`);
  assert.equal(await a.ev(`__dualFixture.media().samePc&&__dualFixture.media().sameClient&&__dualFixture.audioSnapshot().unique`),true);
  // Pop both tiles via real UI controls; child windows are actual BrowserWindows.
  for(const role of ['remote','screen']){await click(a,`.workspace-feed[data-feed-role="${role}"] [data-window-action="pop"]`);await a.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-cam-${role}'&&w.visible))`);}
  await a.until(`['remote','screen'].every(role=>{const w=window.open('','bag-cam-'+role);return w?.document.querySelector('video')?.videoWidth>0})`,25000);
  await assertChildrenVideoOnly(a,['bag-cam-remote','bag-cam-screen']);
  await a.ev(`window.open('','bag-cam-screen').document.querySelector('button[aria-label="Поверх окон"]').click()`);
  await a.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-cam-screen'&&w.top))`);
  // A brief RTP mute notification is not an ended/removed track. Inject only
  // this observable track state (no fake signaling or fake native window),
  // verify the existing pinned window and stream identity, then clear it.
  await a.ev(`(()=>{const t=__bag.calls.remoteVideoStream('screen').getVideoTracks()[0];__dualFixture.muting=t;__dualFixture.pinned=window.open('','bag-cam-screen');Object.defineProperty(t,'muted',{value:true,configurable:true});t.dispatchEvent(new Event('mute'));})()`);
  await sleep(650);
  assert.equal(await a.ev(`(async()=>{const f=__dualFixture,w=f.pinned,ws=await native.callWindowsState();return !w.closed&&ws.some(x=>x.name==='bag-cam-screen'&&x.top)&&__bag.calls.remoteVideoStream('screen')?.getVideoTracks()[0]===f.muting&&w.document.querySelector('video')?.srcObject?.getVideoTracks()[0]?.id===f.muting.id})()`),true,'Temporary remote RTP mute must not destroy the pinned screen');
  await a.ev(`(()=>{const t=__dualFixture.muting;delete t.muted;t.dispatchEvent(new Event('unmute'))})()`);
  assert.equal(await a.ev('__dualFixture.media().samePc&&__dualFixture.media().sameClient&&__dualFixture.audioSnapshot().unique'),true);
  for(const role of ['remote','screen']){await click(a,`.call [data-return-role="${role}"]`);await a.until(`native.callWindowsState().then(ws=>!ws.some(w=>w.name==='bag-cam-${role}'))`);}
  // Camera turned OFF remotely while its screen continues: automatic PiP must
  // fall back to the actual screen track, not black video or local screen.
  await b.ev('__bag.calls.toggleCam()');await a.until('!__bag.calls.s.peerCamOn&&__bag.calls.s.peerSharing',15000);
  await a.ev('native.minimizeCallWindow()');await a.until(`native.callWindowState().then(s=>s.enabled&&s.hidden)`);
  await a.until(`native.callPipState().then(s=>s.open&&s.visible&&s.top)`,15000);
  await a.until(`(()=>{const w=window.open('','bag-cam-auto'),v=w?.document.querySelector('video');return v?.videoWidth>0&&v.muted&&v.srcObject?.getVideoTracks()[0]?.id===__bag.calls.remoteVideoStream('screen')?.getVideoTracks()[0]?.id})()`,25000);
  await assertChildrenVideoOnly(a,['bag-cam-auto']);
  await a.ev('native.show()');await a.until(`native.callPipState().then(s=>!s.open)`);
  await b.ev('__bag.calls.toggleCam()');await a.until('__bag.calls.s.peerCamOn');
  assert.equal(await a.ev('__dualFixture.media().samePc&&__dualFixture.media().sameClient&&__dualFixture.audioSnapshot().unique'),true);
  // A new share while Bob shares, but platform reports capture includes BAG
  // audio; do not send the unsafe loopback track (would return peer voice).
  await a.ev('__dualFixture.safe=false');assert.equal(await a.ev(`__bag.calls.startShare({id:'window:unsafe-audio',audio:true})`),true);
  await a.until(`__bag.calls.s.sharing&&!__bag.calls.s.shareAudio&&!__bag.calls.sysSender?.track`);
  assert.equal(await b.ev('__bag.calls.s.sharing&&__bag.calls.s.shareAudio'),true);
  // The test-only camera subscribers were removed before privacy checks.
  // Ending BOTH screens must resume the real application camera tiles on
  // the SAME call, with decoded frames growing again after the no-sink gap.
  await Promise.all([a.ev('__bag.calls.stopShare()'),b.ev('__bag.calls.stopShare()')]);
  for(const x of [a,b]){
   await x.until(`!__bag.calls.s.sharing&&!__bag.calls.s.peerSharing`,25000);
   await x.until(`(()=>{const v=document.querySelector('.workspace-feed[data-feed-role="remote"] video'),t=__bag.calls.remoteVideoStream('camera')?.getVideoTracks()[0];return v?.videoWidth>0&&v.muted&&v.srcObject?.getVideoTracks()[0]===t})()`,30000);
   const resumed=await x.ev(`(async()=>({frames:(await __dualFixture.measure()).camera,playback:document.querySelector('.workspace-feed[data-feed-role="remote"] video').getVideoPlaybackQuality().totalVideoFrames}))()`);
   await x.until(`(async()=>{const v=document.querySelector('.workspace-feed[data-feed-role="remote"] video'),n=await __dualFixture.measure();return n.camera>${resumed.frames}&&v?.getVideoPlaybackQuality().totalVideoFrames>${resumed.playback}&&__dualFixture.media().samePc&&__dualFixture.media().sameClient})()`,25000);
   console.log('Production camera resumed after capture',JSON.stringify(await x.ev('__dualFixture.videoRtp()')));
  }
  // Actual E2EE still processing throughout the session.
  for(const x of [a,b])await x.until(`__bag.calls.xStats()?.enc>0&&__bag.calls.xStats()?.dec>0`);
  // Finish both sides and ensure no child windows, audio sink, tracks leak.
  await click(a,'.call .workspace-popout');await a.until(`native.callWindowsState().then(ws=>ws.some(w=>w.name==='bag-call-stage'&&w.visible))`);
  await a.ev(`window.open('','bag-call-stage').document.querySelector('[data-stage-action="end"]').click()`);
  for(const x of [a,b])await x.until(`(async()=>!__bag.calls.busy&&(await native.callWindowsState()).length===0&&!document.querySelector('.call'))()`);
  for(const x of [a,b])assert.equal(await x.ev(`!__bag.calls.pc&&!__bag.calls.screen&&[...document.querySelectorAll('audio')].every(el=>!el.srcObject)`),true);
  console.log('Dual-share, echo guard, native pop/dock/pin/minimize, hang-up cleanup passed.');
  // Storage regression: same account and actual encrypted IndexedDB survive
  // reload (not a claim that this is an installer upgrade; native upgrade CI separate).
  assert.equal(await b.ev(`(async()=>{const s=await import('app://bag/ui/store.js');return s.saveState(native,__bag.client.state)})()`),true);
  await b.cdp('Page.reload',{ignoreCache:true});
  await b.until(`document.querySelector('.conn')?.textContent==='в сети'&&__bag.client.state.profile.id==='dual_bob'&&__bag.client.state.messages.dual_alice?.some(m=>m.text==='dual-share-private-sentinel')`,30000);
 }catch(err){for(const [name,x] of [['Alice',a],['Bob',b]])if(x)console.log(name,JSON.stringify(await x.ev(`(async()=>({state:window.__bag?.calls?.s,fixture:window.__dualFixture?.media(),diagnostic:await window.__dualFixture?.diag?.(),windows:await native.callWindowsState(),pc:__bag?.calls?.pc?.signalingState}))()`).catch(e=>({diagnosticError:String(e)}))),x.log().slice(-1800));throw err;}
 finally{for(const x of [a,b])if(x){await x.ev('window.__dualFixture?.cleanup()').catch(()=>{});x.kill();}server?.kill();await sleep(300);rmSync(root,{recursive:true,force:true,maxRetries:5,retryDelay:100});}
});

test('BAG repeated calls: same Electron process, three sessions, capture end and late capture response, safe hotkeys and PiP cleanup',{skip,timeout:240000},async()=>{
 const root=mkdtempSync(join(tmpdir(),'bag-repeat-call-')),port=await boundPort();
 let server,log='',a,b;
 const key=(app,code,target='document')=>app.ev(`${target}.dispatchEvent(new KeyboardEvent('keydown',{code:${Q(code)},ctrlKey:true,shiftKey:true,bubbles:true,cancelable:true}))`);
 const ready=async()=>{
   await click(a,'.chat-h .ibtn[title="Видеозвонок"]');
   await b.until('!!document.querySelector(".incoming")',30000);
   await b.ev(`[...document.querySelectorAll('.incoming .btn')].find(x=>x.textContent.startsWith('Ответить')).click()`);
   for(const x of [a,b]){
     await x.until(`__bag.calls.s?.phase==='active'&&__bag.calls.s.dualVideo&&__bag.calls.s.enc&&__bag.calls.remoteVideoStream('camera')?.getVideoTracks().some(t=>!t.muted)`,40000);
     await x.until("document.querySelector('[data-feed-role=remote] video')?.videoWidth>0",25000);
   }
 };
 const ended=async()=>{for(const x of [a,b])await x.until(`(async()=>!__bag.calls.pc&&!__bag.calls.screen&&!__bag.calls.mic&&!__bag.calls.cam&&!document.querySelector('.call,.callbar,.incoming')&&(await native.callWindowsState()).length===0&&[...document.querySelectorAll('audio')].every(v=>!v.srcObject))()`,25000);};
 try{
   server=spawn(process.execPath,['server.js'],{cwd:new URL('../../server/',import.meta.url),env:{...process.env,HOST:'127.0.0.1',PORT:String(port),USERS_FILE:join(root,'users.json')},stdio:['ignore','pipe','pipe']});
   server.stdout.on('data',d=>{log+=d});server.stderr.on('data',d=>{log+=d});await waitHealth(port,server,()=>log.slice(-1500));
   a=await account(join(root,'a'),port,0,'Repeat Alice','repeat_alice');b=await account(join(root,'b'),port,0,'Repeat Bob','repeat_bob');
   await chat(a,b,'repeat_bob','Repeat Bob');
   for(let round=0;round<3;round++){
     await ready();
     for(const x of [a,b]){
       await x.ev("window.__cyclePc=__bag.calls.pc;window.__cycleClient=__bag.client;window.__cycleMic=__bag.calls.mic;window.__cycleCam=__bag.calls.cameraTx.sender.track;void 0");
       assert.equal(await x.ev("window.__lastPc?window.__lastPc!==__cyclePc&&window.__lastPc.connectionState==='closed':true"),true);
       await x.ev("window.__lastPc=__cyclePc;void 0");
     }
     // Native PiP actual window toggles two times each round; no duplicate audio.
     for(let cycle=0;cycle<2;cycle++){
       await a.ev("native.minimizeCallWindow()");
       await a.until("native.callWindowState().then(s=>s.hidden)");
       const state=await a.until(`(async()=>{const one=await native.callPipState();if(!one.open||!one.visible||!one.top)return false;await new Promise(r=>setTimeout(r,200));const two=await native.callPipState();return two.open&&two.visible&&two.top?two:false})()`,15000);
       assert.equal(state.top,true);
       await a.until(`(()=>{const w=window.open('','bag-cam-auto'),v=w?.document.querySelector('video');return v?.videoWidth>0&&v.muted&&v.srcObject.getTracks().length===1})()`,25000);
       if(cycle===0){await a.ev(`window.open('','bag-cam-auto').close()`);await a.until("native.callPipState().then(s=>!s.open)");await sleep(450);assert.equal(await a.ev("native.callPipState().then(s=>!s.open)"),true);}
       await a.ev("native.show()");await a.until("native.callWindowState().then(s=>!s.hidden)");
       await a.until("native.callPipState().then(s=>!s.open)");
       assert.equal(await a.ev("(()=>{const tracks=[...document.querySelectorAll('audio')].flatMap(v=>v.srcObject?.getAudioTracks()||[]).map(t=>t.id);return __bag.calls.pc===__cyclePc&&__bag.client===__cycleClient&&new Set(tracks).size===tracks.length})()"),true);
     }
     if(round===0){
       // Text entry must not toggle the microphone; modal selection must not
       // open another capture. Normal shortcut works and restores mic.
       const mic=await a.ev('__bag.calls.s.micOn');
       await click(a,'.call .chatb');
       await a.until("document.querySelector('.composer textarea')===document.activeElement");
       await key(a,'KeyM','document.activeElement');assert.equal(await a.ev('__bag.calls.s.micOn'),mic);
       await click(a,'.call .chatb');await a.until("!document.querySelector('.call').classList.contains('with-chat')");
       await a.ev("document.activeElement?.blur()");
       await key(a,'KeyM');await a.until(`__bag.calls.s.micOn===${!mic}`);
       await key(a,'KeyM');await a.until(`__bag.calls.s.micOn===${mic}`);
       await key(a,'KeyS');await a.until("!!document.querySelector('.share-picker-tabs')");
       await a.ev("document.querySelector('.dlg select').focus()");
       await key(a,'KeyM','document.activeElement');assert.equal(await a.ev('__bag.calls.s.micOn'),mic);
       await key(a,'KeyS','document.activeElement');assert.equal(await a.ev("document.querySelectorAll('.share-picker-tabs').length===1"),true);
       await a.ev("document.querySelector('.dlg-f .btn:not(.primary)').click()");
       await a.until("!document.querySelector('.share-picker-tabs')");
       // Real Chromium synthetic capture for a game window ending unexpectedly.
       await setupDisplay(a,[30,140,230],631);
       assert.equal(await a.ev("__bag.calls.startShare({id:'window:game-a',audio:true})"),true);
       await b.until("__bag.calls.s.peerSharing&&__bag.calls.remoteVideoStream('screen')?.getVideoTracks()[0]?.readyState==='live'",25000);
       const oldSrc=await a.ev("__bag.calls.screen.getVideoTracks()[0].id");
       await a.ev("(()=>{const t=__bag.calls.screen.getVideoTracks()[0];Object.defineProperty(t,'muted',{value:true,configurable:true});t.dispatchEvent(new Event('mute'))})()");
       await sleep(350);
       assert.equal(await a.ev(`__bag.calls.s.sharing&&__bag.calls.screen.getVideoTracks()[0].id===${Q(oldSrc)}&&__bag.calls.pc===__cyclePc&&__cycleMic.readyState==='live'`),true);
       await a.ev("(()=>{const t=__bag.calls.screen.getVideoTracks()[0];delete t.muted;t.dispatchEvent(new Event('unmute'))})()");
       // stop() deliberately does not dispatch 'ended' per WebRTC spec;
       // fixture explicitly mirrors the browser event emitted when window exits.
       await a.ev("(()=>{const t=__bag.calls.screen.getVideoTracks()[0];t.stop();t.dispatchEvent(new Event('ended'));})()");
       await a.until("!__bag.calls.s.sharing&&!__bag.calls.screen&&!__bag.calls.sysSender?.track");
       await b.until("!__bag.calls.s.peerSharing");
       assert.equal(await a.ev("__bag.calls.pc===__cyclePc&&__bag.calls.mic===__cycleMic&&__bag.calls.cameraTx.sender.track===__cycleCam&&__cycleMic.readyState==='live'&&__cycleCam.readyState==='live'"),true);
       // Explicit second source uses existing call owner, not a second peer or mic.
       assert.equal(await a.ev("__bag.calls.startShare({id:'window:game-b',audio:false})"),true);
       await b.until("__bag.calls.s.peerSharing",25000);
       assert.equal(await a.ev("__dualFixture.sources.length===2&&__dualFixture.sources[0].st.getTracks().every(t=>t.readyState==='ended')&&__bag.calls.screen===__dualFixture.sources[1].st&&__bag.calls.pc===__cyclePc"),true);
       await a.ev("__bag.calls.stopShare()");await b.until("!__bag.calls.s.peerSharing");
       await a.ev("__dualFixture.cleanup()");
     }else if(round===1){
       // Delayed getDisplayMedia result belonging to the ending call. Keep
       // the source promise pending, end the call, and resolve it after the
       // following session becomes active. Original tracks must be stopped.
       await a.ev(`(()=>{const e=__bag.calls.env;window.__lateOriginal=e.mediaDevices;window.__lateNative=e.native;const canvas=document.createElement('canvas');canvas.width=180;canvas.height=100;const ctx=canvas.getContext('2d');ctx.fillRect(0,0,180,100);window.__lateStream=canvas.captureStream(10);window.__lateResolve=null;window.__lateResult=null;e.native={...e.native,screenAudioCapability:async()=>({mode:'none'}),chooseScreen:async()=>({audioAllowed:false})};e.mediaDevices={getUserMedia:__lateOriginal.getUserMedia.bind(__lateOriginal),enumerateDevices:__lateOriginal.enumerateDevices.bind(__lateOriginal),getDisplayMedia:()=>new Promise(r=>{window.__lateResolve=r;})};void __bag.calls.startShare({id:'window:late-game',audio:false}).then(v=>window.__lateResult=v);})()`);
       await a.until("typeof window.__lateResolve==='function'&&!!__bag.calls.sharePreparing");
     }else{
       await a.ev("window.__lateResolve(window.__lateStream);void 0");
       await a.until("__lateResult===false&&__lateStream.getTracks().every(t=>t.readyState==='ended')");
       assert.equal(await a.ev("__bag.calls.pc===__cyclePc&&__bag.calls.mic===__cycleMic&&__bag.calls.cameraTx.sender.track===__cycleCam&&!__bag.calls.s.sharing"),true);
       await a.ev("__bag.calls.env.mediaDevices=window.__lateOriginal;__bag.calls.env.native=window.__lateNative;void 0");
     }
     await a.ev("__bag.calls.hangUp()");await ended();
   }
 }catch(error){
   for(const x of [a,b])if(x)console.log('Repeat fixture',x.log().slice(-1500),await x.ev(`({phase:__bag?.calls?.s?.phase,sharing:__bag?.calls?.s?.sharing,peerSharing:__bag?.calls?.s?.peerSharing,windows:document.querySelectorAll('.call,.callbar,.incoming').length})`).catch(()=>null));
   throw error;
 }finally{
   for(const x of [a,b])if(x){await x.ev("window.__lateStream?.getTracks().forEach(t=>t.stop());window.__dualFixture?.cleanup()").catch(()=>{});x.kill();}
   server?.kill();await sleep(300);rmSync(root,{recursive:true,force:true,maxRetries:5,retryDelay:100});
 }
});
