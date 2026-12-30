// Real BAG application + production signaling on a disposable Linux CI host.
// The ONLY media substitution is two synthetic display sources (canvas frames
// + distinct WebAudio tones) and real Chromium fake webcam/mic. No desktop,
// user account, production server, real microphone, or real hardware is used.
// Electron CDP E2E: https://www.electronjs.org/docs/latest/tutorial/automated-testing
// RTP frame evidence: https://www.w3.org/TR/webrtc-stats/
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdtempSync,mkdirSync,rmSync} from 'node:fs';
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
   const g=canvas.getContext('2d');let frame=0;const paint=()=>{g.fillStyle='rgb('+F.rgb.join(',')+')';g.fillRect(0,0,320,180);g.fillStyle='white';g.fillRect(frame++%290,150,10,10);};paint();
   const timer=setInterval(paint,50),st=canvas.captureStream(20),source={timer,st};F.sources.push(source);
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
 await a.ev('if(!__dualFixture.probe)__dualFixture.startProbe()');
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

test('DIAGNOSTIC ONLY: serialized encrypted screen shares with sustained camera checkpoints',{skip,timeout:300000},async()=>{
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
  await setupDisplay(a,[210,45,32],523);await setupDisplay(b,[30,70,218],997);
  // Establish actual decoded camera video on both peers before beginning
  // concurrent display capture, then leave that same test-only sink active.
  for(const x of [a,b]){
   await x.ev('__dualFixture.startCameraProbe()');
   await x.until(`(async()=>{const s=await __dualFixture.measure();const p=__dualFixture.cameraInfo();return s.camera>0&&p.width>0&&p.frames>0})()`,30000);
   await x.ev(`(async()=>__dualFixture.beforeShare={measure:await __dualFixture.measure(),camera:__dualFixture.cameraInfo(),videoRtp:await __dualFixture.videoRtp()})()`);
  }
  // DIAGNOSTIC ONLY: sustain existing cameras, then serialize the two
  // shares. No E2EE bypass, no other media or negotiation substitution.
  // The mandatory concurrent test is unchanged in its separate file.
  for(const x of [a,b]){
    await x.until(`(async()=>{const s=await __dualFixture.measure();const p=__dualFixture.cameraInfo();return s.camera>__dualFixture.beforeShare.measure.camera+30&&p.frames>__dualFixture.beforeShare.camera.frames+30&&p.width>0})()`,30000);
    await x.ev(`(()=>{const pc=__bag.calls.pc;window.__dualFixture.signals=[];pc.addEventListener('signalingstatechange',()=>__dualFixture.signals.push({state:pc.signalingState,at:performance.now()}));})()`);
    console.log('Sustained camera before sharing',JSON.stringify(await x.ev('__dualFixture.diag()')));
  }
  assert.equal(await a.ev(`__bag.calls.startShare({id:'window:fixture-a',audio:true})`),true);
  await a.until(`__bag.calls.pc.signalingState==='stable'&&__bag.calls.s.sharing&&__bag.calls.s.shareAudio`,30000);
  await b.until(`(async()=>{const c=__bag.calls,m=__dualFixture.media();return c.pc.signalingState==='stable'&&c.s.peerSharing&&!c.s.sharing&&m.samePc&&m.encrypted&&m.remote.filter(t=>t.live&&!t.muted&&t.kind==='video').map(t=>t.role).sort().join('|')==='camera|screen'&&m.remote.filter(t=>t.live&&!t.muted&&t.kind==='audio').map(t=>t.role).sort().join('|')==='sys|voice'})()`,30000);
  await b.ev('__dualFixture.startProbe()');
  await b.until(`(()=>{const p=__dualFixture.readProbe();return p.cameraWidth>0&&p.screenWidth>0&&p.rgb?.every((v,i)=>Math.abs(v-[210,45,32][i])<55)&&Math.abs(p.hz-523)<30&&p.rms>.03})()`,30000);
  for(const x of [a,b]){
    await x.ev(`(async()=>__dualFixture.stageOne={measure:await __dualFixture.measure(),camera:__dualFixture.cameraInfo()})()`);
    await x.until(`(async()=>{const s=await __dualFixture.measure(),p=__dualFixture.cameraInfo(),b=__dualFixture.stageOne;return s.camera>b.measure.camera+20&&p.frames>b.camera.frames+20})()`,30000);
    console.log('Alice-only share sustained',JSON.stringify(await x.ev(`(async()=>({diag:await __dualFixture.diag(),signals:__dualFixture.signals}))()`)));
    await x.ev(`(async()=>__dualFixture.beforeShare={measure:await __dualFixture.measure(),camera:__dualFixture.cameraInfo(),videoRtp:await __dualFixture.videoRtp()})()`);
  }
  assert.equal(await b.ev(`__bag.calls.startShare({id:'window:fixture-b',audio:true})`),true);
  await Promise.all([requireMedia(a,[30,70,218],997),requireMedia(b,[210,45,32],523)]);
  for(const x of [a,b])console.log('Sequential offers decoded BOTH directions',JSON.stringify(await x.ev(`(async()=>({diag:await __dualFixture.diag(),signals:__dualFixture.signals}))()`)));
  await a.ev('__bag.calls.hangUp()');
  for(const x of [a,b])await x.until(`!__bag.calls.busy`);
 }catch(err){for(const [name,x] of [['Alice',a],['Bob',b]])if(x)console.log(name,JSON.stringify(await x.ev(`(async()=>({state:window.__bag?.calls?.s,fixture:window.__dualFixture?.media(),diagnostic:await window.__dualFixture?.diag?.(),windows:await native.callWindowsState(),signals:window.__dualFixture?.signals,pc:__bag?.calls?.pc?.signalingState}))()`).catch(e=>({diagnosticError:String(e)}))),x.log().slice(-1800));throw err;}
 finally{for(const x of [a,b])if(x){await x.ev('window.__dualFixture?.cleanup()').catch(()=>{});x.kill();}server?.kill();await sleep(300);rmSync(root,{recursive:true,force:true,maxRetries:5,retryDelay:100});}
});
