import { h, clear, avatar, fmtDur, fmtClock } from './util.js';
import { ico } from './icons.js';
import { ctx, toast, savePrefs } from './ctx.js';
import { pickScreen } from './dialogs.js';
import { dlog } from './diag.js';
import { fmtWhen } from './later.js';
import { callVideoTransform } from './video-orientation.js';
import {playOnSink} from '../core/audio-route.js';
import {openEndpointOutput} from '../core/endpoint-route.js';
import { captionInset } from './caption-style.js';
import {newWindowLayout,changeMode,WINDOW_ROLES,ROLE_LABELS,windowRole,normalizeFloat,placeFloat,videoOnlyStream,selectWorkspaceFeeds,visibleWorkspaceFeeds,compactSelfRole,presentationGain,measuredVideoLabel,canSwitchShare,selectAutoRole} from './call-window-layout.js';

let overlay = null, incoming = null, timer = null, popEl = null;
let focusEngaged=false,focusPending=false,focusActiveSent=false,focusChatRestore=false,focusEpoch=0,selfHidden=false,selfTrack=null,selfStream=null;
const WHOLE_STAGE_NAME='bag-call-stage';
let stagePop=null,speechPollPending=false,speechTimer=null,voiceActivity={remote:false,local:false},voiceHold={remote:0,local:0},sharePickerOpen=false;
let nativeWindow = {enabled:false,hidden:false,exclude:false,mainProtected:false}, autoPop = null, autoTrack = null, autoStream = null;
let prepareTicket=null,nativeCapture=false,autoDenied=false,captureRequest=Promise.resolve(),captureEpoch=0;
const popupProtection = new Map();
const workspaceLayout=()=>document.documentElement.dataset.layout==='workspace';
let windowLayout=newWindowLayout(),floatObserver=null,callUiAbort=null,inputAbort=null;const mode=who=>windowLayout.modes[who]||'show';
function sharingVisuals(){return !!(prepareTicket||ctx.calls.s?.sharing);}
function maintainCaptureState(){
  const active=sharingVisuals();
  if(active===nativeCapture)return captureRequest;
  nativeCapture=active;const epoch=++captureEpoch;
  nativeWindow={...nativeWindow,mainProtected:false};
  const request=captureRequest.catch(()=>{}).then(async()=>{
    await ctx.native.callPipCaptureState?.(active);
    const state=await ctx.native.callWindowState?.();
    if(epoch===captureEpoch&&state){nativeWindow=state;refreshVideos();}
  }).catch(e=>{if(epoch===captureEpoch){nativeCapture=!active;if(active)throw e;}});
  captureRequest=request;return request;
}
function allowedInline(){return !sharingVisuals()||nativeCapture&&nativeWindow.mainProtected===true;}
function displayVideo(){if(!workspaceLayout())return els.remote;const role=selectWorkspaceFeeds(windowLayout,presentationSources(),focusEngaged).focus;return els.workspaceFeeds?.[role]?.video;}


const els = {};

export function initCallUI() {
  const calls = ctx.calls, c = ctx.client;
  inputAbort?.abort();inputAbort=new AbortController();const inputSignal=inputAbort.signal;
  const releaseTalk=()=>{calls.setTalking(false);els.ptt?.classList.remove('talk');};
  window.addEventListener('blur',releaseTalk,{signal:inputSignal});
  document.addEventListener('visibilitychange',()=>{if(document.hidden)releaseTalk();},{signal:inputSignal});
  // каждая входящая звуковая дорожка (голос, звук компьютера собеседника) играет в своём элементе — Chromium иначе воспроизводит только первую
  const auds = new Map();
  let isolated=null;
  const routeVol=t=>presentationGain(calls.remoteAudioRole(t),calls.remoteAudioRole(t)==='sys'?ctx.prefs.volSys:ctx.prefs.vol,windowLayout,voiceActivity.remote||voiceActivity.local);
  const volOf = a=>presentationGain(a.dataset.k,a.dataset.k==='sys'?ctx.prefs.volSys:ctx.prefs.vol,windowLayout,voiceActivity.remote||voiceActivity.local);
  els.setVolume = () => { auds.forEach((a) => { a.volume = volOf(a); });isolated?.sync(calls.remote.getAudioTracks(),routeVol); };
  window.addEventListener('bag-prefs', () => { els.setVolume(); if (overlay) refreshVideos(); },{signal:inputSignal});
  window.addEventListener('bag-layout-change',()=>{if(overlay){closeFocusChrome();if(overlay.classList.contains('min'))minimize(true);else refreshVideos();}},{signal:inputSignal});
  const applySink = () => {
    if(isolated){calls.stopSystemShareAudio('Устройство вывода изменено — передача звука экрана остановлена');}
    const id=calls.audioSink; auds.forEach(a=>{void playOnSink(a,id);});
  };
  calls.on('audio-route',applySink);
  window.addEventListener('bag-sink',()=>{
    // Explicit changes fail closed for isolated Windows 10 audio before
    // selecting another sink. Automatic devicechange has the same guard.
    if(isolated)calls.stopSystemShareAudio('Устройство вывода изменено — передача звука экрана остановлена');
    void calls.refreshAudioRoute();
  });
  const syncAudio = (st) => {
    const live = st.getAudioTracks();
    for (const t of live) if (!auds.has(t.id)) {
      const a = h('audio', { autoplay: false, muted: true }); a.dataset.k = calls.remoteAudioRole(t); a.srcObject = new MediaStream([t]); document.body.append(a); auds.set(t.id, a);
      a.volume=volOf(a);a._bagRouteReady=false;
      void playOnSink(a,calls.audioSink).finally(()=>{
        if(auds.get(t.id)!==a)return;
        a._bagRouteReady=true;if(!isolated){a.muted=false;a.autoplay=true;a.play().catch(()=>{});}
      });
      dlog('звонок', 'входящая звуковая дорожка ' + (auds.size));
    }
    for (const t of live) { const a = auds.get(t.id); if(!a)continue;
      if(isolated){a.muted=true;a.autoplay=false;a.pause();}
      else if(a._bagRouteReady){a.muted=false;a.autoplay=true;if(a.paused&&!t.muted)a.play().catch(()=>{});}
    }
    if(isolated)isolated.sync(live,routeVol);
    for (const [id, a] of auds) if (!live.some((t) => t.id === id)) { a.pause(); a.srcObject = null; a.remove(); auds.delete(id); }
  };
  calls.prepareShareAudioRoute=async (selected,ticket)=>{
    const pc=calls.pc;let raw,borrowed;const current=()=>calls.pc===pc&&calls.sharePreparing===ticket&&!!calls.s;
    try{
      raw=await openEndpointOutput({AC:window.AudioContext,mediaDevices:navigator.mediaDevices,selected,
        beforeResume:out=>{if(!current())throw Error('Звонок завершён');borrowed=out;isolated=out;syncAudio(calls.remote);},
        onLost:()=>{if(calls.pc===pc&&isolated===borrowed&&(current()||calls.s?.sharing))calls.stopSystemShareAudio('Изменились аудиоустройства — передача звука экрана остановлена во избежание эха');}
      });
      return {
        valid:raw.valid,
        close(){raw.close();if(isolated===raw){isolated=null;syncAudio(calls.remote);}}
      };
    }catch(e){
      if(borrowed&&isolated===borrowed){borrowed.close();isolated=null;syncAudio(calls.remote);}
      throw e;
    }
  };
  els.audio = { get volume() { return 1; }, set volume(v) { auds.forEach((a) => { if (a.dataset.k !== 'sys') a.volume = v; }); } };

  calls.on('log', (t) => dlog('звонок', t));
  c.on('message',from=>{if(overlay&&ctx.calls.s?.peer===from&&!chatOn&&!ctx.isDetachedCallChatFocused?.(from)){chatUnread++;updateChatBadge();}});
  window.addEventListener('bag-detached-chat-read',e=>{if(overlay&&ctx.calls.s?.peer===e.detail){chatUnread=0;updateChatBadge();}},{signal:inputSignal});
  calls.on('remote', (st) => { syncAudio(st); refreshVideos(); });
  calls.on('local', () => refreshVideos());
  calls.on('screen', () => { void maintainCaptureState().catch(()=>{});refreshVideos(); });
  ctx.native.callWindowState?.().then(state=>{nativeWindow=state;refreshVideos();}).catch(()=>{});
  ctx.native.onCallWindowState?.(state=>{const changed=state.hidden!==nativeWindow.hidden;nativeWindow=state;if(state.hidden)releaseTalk();if(changed)autoDenied=false;refreshVideos();});
  ctx.native.onCallPipProtection?.((name,protectedCapture)=>{popupProtection.set(name,protectedCapture);if(sharingVisuals()&&!protectedCapture){if(name==='bag-cam-auto')autoDenied=true;refreshVideos();}});
  ctx.native.onCallWindowClosed?.(name=>{
    if(name===WHOLE_STAGE_NAME){if(stagePop&&stagePop.closed)returnWholeStage(stagePop,true);return;}
    if(name==='bag-cam-auto'){if(nativeWindow.hidden)autoDenied=true;return;}
    const who=name.replace(/^bag-cam-/,'');if(!WINDOW_ROLES.includes(who))return;
    const w=pops[who];if(w&&!w.closed)return; // stale close event after an explicit reopen
    if(w)delete pops[who];
    if(mode(who)==='pop'){changeMode(windowLayout,who,'show');refreshVideos();}
  });
  ctx.native.onCallPipFit?.(fit=>{ctx.prefs.autoPipFit=fit==='cover'?'cover':'contain';savePrefs();refreshVideos();});
  ctx.native.callPipFit?.(ctx.prefs.autoPipFit||'contain')?.catch(()=>{});
  calls.prepareShareVisuals=async ticket=>{
    // A detached chat may veto a normal close while a media save is pending.
    // Do not start capture until it redocks, or its native exclusion is verified.
    const windows=await ctx.native.callWindowsState();
    if(windows.some(w=>w.name==='bag-chat'&&!w.protected)){
      if(ctx.prepareDetachedChatForShare?.()!==true){
        toast('Завершите отправку файла в отдельном чате перед показом экрана');throw Error('detached chat not ready');
      }
    }
    prepareTicket=ticket;refreshVideos();await maintainCaptureState();
    let remaining=[];
    for(let i=0;i<30;i++){
      remaining=(await ctx.native.callWindowsState()).filter(w=>!w.protected);
      if(!remaining.length)break;
      if(remaining.some(w=>w.visible))throw Error('unprotected presentation visible');
      await new Promise(r=>setTimeout(r,25));
    }
    // A hidden window which vetoed closure could be reactivated during
    // capture. Fail closed rather than treating a hidden orphan as safe.
    if(remaining.length)throw Error('unprotected presentation did not close');
    // Скрываем кадр собеседника ДО захвата, а не после отправки первых кадров.
    await new Promise(resolve=>{let done=false;const finish=()=>{if(!done){done=true;resolve();}};requestAnimationFrame(()=>requestAnimationFrame(finish));setTimeout(finish,100);});
  };
  calls.on('share-prepared',ticket=>{if(prepareTicket===ticket){prepareTicket=null;void maintainCaptureState().catch(()=>{});refreshVideos();}});
  calls.on('notice', (t) => { dlog('уведомление', t); toast(t, 4500); });
  calls.on('taken', () => toast('Звонок принят на другом устройстве'));
  calls.on('incoming', (from, video) => {
    const name = c.nameOf(from);
    if (c.state.settings.notify) ctx.native.notify({ title: name, body: video ? 'Входящий видеозвонок' : 'Входящий звонок', call: true, silent: true });
    if (ctx.prefs.front !== false) ctx.native.show();
    ctx.native.attention(true);
    // автоответ контактам (без включения камеры)
    if (ctx.prefs.autoAnswer && c.state.contacts.some((x) => x.id === from)) setTimeout(() => { if (calls.s?.incoming && calls.s.phase === 'ringing') calls.accept(false); }, 1200);
  });
  calls.on('ended', (note, result, s, dur) => {
    if (note) toast(note, 4000);
    if (s && result === 'missed' && s.incoming) { c.state.chats[s.peer] ||= { unread: 0, lastTime: 0 }; toast('Пропущенный звонок: ' + c.nameOf(s.peer), 5000); if (c.state.settings.notify) ctx.native.notify({ title: c.nameOf(s.peer), body: 'Пропущенный звонок', chat: s.peer }); }
    ctx.native.attention(false);
  });
  calls.on('session',s=>{if(s?.phase!=='active')releaseTalk();if(!s&&isolated){isolated.close();isolated=null;syncAudio(calls.remote);}render(s);});
  ctx.native.onCallFocusState?.(applyFocusState);
  window.addEventListener('keydown', (e) => {
    if(e.key==='Escape'&&focusEngaged){e.preventDefault();e.stopPropagation();toggleVideoFocus(false);return;}
    if (e.key === 'Escape' && overlay && !popEl && !moreBox && !openMenu && !document.fullscreenElement && !(chatOn && e.target?.closest?.('.app'))) minimize(true); },{signal:inputSignal});
  // «нажми и говори»: пока удерживается пробел (вне полей ввода)
  const typing=e=>e.target?.closest?.('input,textarea,select,[contenteditable=true],.app,.dlg,.bag-media-overlay,[role=dialog]')||document.querySelector('.dlg,dialog[open],.bag-media-overlay,.ov');
  window.addEventListener('keydown',e=>{
    if(e.code==='Space'&&!e.defaultPrevented&&!e.repeat&&overlay&&!overlay.classList.contains('min')&&calls.s?.phase==='active'&&ctx.prefs.ptt&&document.hasFocus()&&!typing(e)&&!e.target?.closest?.('button,a')){
      e.preventDefault();calls.setTalking(true);els.ptt?.classList.add('talk');
    }
  },{signal:inputSignal});
  window.addEventListener('keyup',e=>{if(e.code==='Space')releaseTalk();},{signal:inputSignal});
}

function setFocusCallActive(on){
  on=!!on;if(on===focusActiveSent)return;focusActiveSent=on;
  ctx.native.callFocusActive?.(on)?.catch(()=>{});
}
function closeFocusChrome(){
  closeMore();closeMenu();popEl?.remove();popEl=null;viewBox?.remove();viewBox=null;
  if(statBox){clearInterval(statT);statBox.remove();statBox=null;}volBox?.remove();volBox=null;
}
function applyFocusState(state){
  const on=!!state?.engaged&&!!overlay&&!overlay.classList.contains('min')&&ctx.calls.s?.phase==='active';
  if(focusEngaged===on)return;
  focusEngaged=on;
  document.documentElement.dataset.callFocus=on?'on':'off';
  overlay?.classList.toggle('focus-video',on);
  if(on){closeFocusChrome();displayVideo()?.focus({preventScroll:true});}
  if(!on&&focusChatRestore){
    const restore=!!overlay&&ctx.calls.s?.phase==='active'&&!overlay.classList.contains('min');
    focusChatRestore=false;if(restore)setChat(true);
  }
  refreshVideos();
}
async function toggleVideoFocus(want){
  if(!overlay||ctx.calls.s?.phase!=='active'||focusPending)return;
  const on=typeof want==='boolean'?want:!focusEngaged;
  if(on&&!displayVideo()?.srcObject)return;
  focusPending=true;const epoch=focusEpoch;
  try{
    if(on){if(chatOn){focusChatRestore=true;setChat(false);}closeFocusChrome();await ctx.native.callFocusActive(true);}
    if(epoch!==focusEpoch)return;
    const state=await ctx.native.callFocusSet(on);
    if(epoch!==focusEpoch)return;applyFocusState(state);
    if(on&&!state.engaged){
      if(focusChatRestore){focusChatRestore=false;setChat(true);}
      toast('Не удалось перейти в полноэкранный просмотр');
    }
  }catch(e){if(epoch===focusEpoch){if(on&&focusChatRestore){focusChatRestore=false;setChat(true);}toast('Не удалось изменить режим просмотра');}}
  finally{if(epoch===focusEpoch)focusPending=false;}
}
function exitFocusForTransition(){
  focusChatRestore=false;const epoch=++focusEpoch;
  if(focusEngaged||focusPending)ctx.native.callFocusSet?.(false)?.then(state=>{if(epoch===focusEpoch)applyFocusState(state);}).catch(()=>{});
  focusPending=false;focusEngaged=false;document.documentElement.dataset.callFocus='off';overlay?.classList.remove('focus-video');
}
function toggleSelfPreview(){
  selfHidden=!selfHidden;refreshVideos();
}
function refreshVideos() {
  const calls=ctx.calls;if(!overlay)return;
  const st=calls.remote,s=calls.s;if(!s)return;
  const focus=focusEngaged,rMode=mode('remote'),lMode=mode('local'),sMode=mode('screen');
  const dual=!!(s.dualVideo&&s.peerSharing);
  const legacyVideo=!s.dualVideo&&st.getVideoTracks().some(t=>t.readyState==='live')?calls.remoteVideoStream(s.peerSharing?'screen':'camera'):null;
  const remoteCamera=s.dualVideo?(s.peerCamOn!==false?calls.remoteVideoStream('camera'):null):!s.peerSharing?legacyVideo:null;
  const remoteScreen=dual?calls.remoteVideoStream('screen'):s.peerSharing?legacyVideo:null;
  const local=calls.localStream(),hasLocal=local.getVideoTracks().some(t=>t.readyState==='live')&&s.camOn;
  const localAll=hasLocal?local:null;
  const ownScreen=s.sharing?calls.localScreenStream():null;
  els.srcs={remote:remoteCamera,screen:remoteScreen,local:localAll,localScreen:ownScreen};
  if(workspaceLayout()){renderWorkspaceVideos();updatePops();renderWholeStage();updateAutoPop();updateMiniCall();return;}
  clearWorkspaceVideos();
  if(stagePop?._ready){for(const v of [els.remote,els.local,els.selfVideo])if(v?.srcObject)v.srcObject=null;updatePops();renderWholeStage();updateAutoPop();return;}
  const hideIncomingCamera=sharingVisuals();
  const screenVisible=sMode==='show'&&!sharingVisuals()?remoteScreen:null;
  const cameraVisible=rMode==='show'&&!hideIncomingCamera?remoteCamera:null;
  const localSrc=lMode==='show'&&!sharingVisuals()?localAll:null;
  // While sharing, local/peer cameras are shown only in verified protected
  // native mirrors, never in the inline window that may be captured.
  let bigSrc,smallSrc,bigRole,smallRole;
  const realDual=dual&&!!screenVisible&&!!cameraVisible;
  if(dual){
    if(!screenVisible||!cameraVisible)overlay.classList.remove('peer-swapped');
    const swap=overlay.classList.contains('peer-swapped');
    bigSrc=swap?cameraVisible:(screenVisible||cameraVisible);
    smallSrc=screenVisible&&cameraVisible?(swap?screenVisible:cameraVisible):null;
    bigRole=swap?'camera':screenVisible?'screen':'camera';
    smallRole=smallSrc?(swap?'screen':'camera'):'';
  }else{
    overlay.classList.remove('peer-swapped');
    const swap=!focus&&overlay.classList.contains('swapped');
    // Legacy peers publish one video stream, which is their screen while sharing.
    const remoteSrc=s.peerSharing?screenVisible:cameraVisible;
    bigSrc=swap?localSrc:remoteSrc;smallSrc=focus?null:swap?remoteSrc:localSrc;
    bigRole=swap?'self':s.peerSharing?'screen':'camera';
    smallRole=swap?(s.peerSharing?'screen':'camera'):'self';
  }
  overlay.classList.toggle('dual-peer-share',dual);
  overlay.classList.toggle('sharing-view',bigRole==='screen');
  overlay.dataset.mainRole=bigSrc?bigRole:'';
  overlay.dataset.secondaryRole=smallSrc?smallRole:'';
  overlay.dataset.pip=ctx.prefs.pipSize||'M';overlay.dataset.corner=ctx.prefs.pipCorner||'br';
  overlay.classList.toggle('fit-cover',ctx.prefs.fit==='cover');
  const big=els.remote,small=els.local;
  if(big.srcObject!==bigSrc)big.srcObject=bigSrc;if(small.srcObject!==smallSrc)small.srcObject=smallSrc;
  const mir=ctx.prefs.mirror!==false,fx=vfxCss();
  big.style.filter=fx;small.style.filter=fx;
  fitPip();big.classList.toggle('noflip',bigRole!=='self');big.style.transform=callVideoTransform({localCamera:bigRole==='self',mirrorSelf:mir});
  small.classList.toggle('noflip',smallRole!=='self'||!mir);
  small.style.objectFit=dual?'contain':'';
  els.who.style.display=bigSrc?'none':'grid';
  if(!bigSrc&&els.status&&s.phase==='active')els.status.textContent=hideIncomingCamera&&!s.peerSharing?'Камера скрыта из показа экрана':WINDOW_ROLES.some(k=>els.srcs[k]&&mode(k)!=='show')?'Видео свёрнуто, скрыто или вынесено в окно':dual?'Подключаем показ экрана…':'Нет видео';
  // In dual feed mode the small tile belongs to the peer, never the viewer's own camera.
  els.pip.style.display=(dual?!!smallSrc:!focus&&(smallSrc||s.sharing&&lMode==='show'))?'block':'none';
  els.pipLbl.classList.toggle('dual-label',dual);
  els.pipLbl.textContent=dual?(smallRole==='screen'?'Экран собеседника':'Камера собеседника'):'Вы показываете экран';
  els.pipLbl.style.display=dual&&smallSrc?'grid':!dual&&!smallSrc&&s.sharing?'grid':'none';
  els.mainLbl.textContent=bigRole==='screen'?'Экран собеседника':'Камера собеседника';
  els.mainLbl.style.display=realDual&&bigSrc?'block':'none';
  els.pip.title=dual?'Поменять местами экран и камеру собеседника':'Нажмите, чтобы поменять местами';
  els.pip.setAttribute('aria-label',els.pip.title);
  big.title=focus?'Нажмите, чтобы выйти из полноэкранного режима (Esc)':'Нажмите, чтобы показать только видео во весь экран';
  big.setAttribute('aria-label',big.title);
  const ownTrack=(dual||focus&&s.peerSharing)&&!selfHidden&&lMode==='show'?localSrc?.getVideoTracks().find(t=>t.readyState==='live'):null;
  if(ownTrack&&selfTrack!==ownTrack){selfTrack=ownTrack;selfStream=new MediaStream([ownTrack]);}
  const ownSrc=ownTrack?selfStream:null;
  if(els.selfVideo.srcObject!==ownSrc){els.selfVideo.srcObject=ownSrc;if(ownSrc)els.selfVideo.play().catch(()=>{});}
  els.selfVideo.style.transform=mir?'scaleX(-1)':'none';els.selfPip.style.display=ownSrc?'block':'none';
  renderWindowLayout(bigRole,bigSrc,smallRole,smallSrc,ownSrc);
  if(focus&&!bigSrc&&!focusPending)toggleVideoFocus(false);
  [big,small].forEach(v=>v.srcObject&&v.play().catch(()=>{}));
  updatePops();updateAutoPop();
}
function clearWorkspaceVideos(){
  if(!els.workspaceStage)return;els.workspaceStage.hidden=true;
  for(const item of Object.values(els.workspaceFeeds||{}))if(item.video.srcObject)item.video.srcObject=null;
}
function setWorkspaceFocus(role){
  if(!WINDOW_ROLES.includes(role)||!presentationSources()?.[role])return;
  windowLayout.focused=role;windowLayout.workspaceGrid=false;refreshVideos();
}
function presentationSources(){
  const s=ctx.calls.s,src={...els.srcs};
  if(s?.phase==='active'&&windowLayout.workspaceNonVideo!==false){
    for(const role of ['remote','local'])if(!src[role])src[role]=true;
  }
  return src;
}
function viewMenuItems(){
  const check=(label,key,fn)=>({label,check:windowLayout[key]!==false,fn});
  return [check('Табличный вид','workspaceGrid',()=>{windowLayout.workspaceGrid=!windowLayout.workspaceGrid;refreshVideos();}),
    check('Показывать мне мою камеру','workspaceSelf',()=>{windowLayout.workspaceSelf=windowLayout.workspaceSelf===false;refreshVideos();}),
    check('Показать участников без видео','workspaceNonVideo',()=>{windowLayout.workspaceNonVideo=windowLayout.workspaceNonVideo===false;refreshVideos();})];
}
function screenMenuItems(){
  return [{head:'Трансляция'},
    {label:'Отключить звук экрана',check:windowLayout.screenMuted,fn:()=>{windowLayout.screenMuted=!windowLayout.screenMuted;els.setVolume();}},
    {label:'Громкость экрана',slider:{min:0,max:100,step:5,get:()=>ctx.prefs.volSys??100,set:v=>setPref('volSys',v),fmt:v=>v+'%'}},
    {label:'Приглушать экран, когда кто-то говорит',check:windowLayout.ducking,fn:()=>{windowLayout.ducking=!windowLayout.ducking;els.setVolume();}},
    {label:'Сила приглушения',slider:{min:0,max:100,step:5,get:()=>windowLayout.duckStrength,set:v=>{windowLayout.duckStrength=v;els.setVolume();},fmt:v=>v+'%'}},
    {label:'Приближение',slider:{min:100,max:300,step:25,get:()=>windowLayout.screenZoom||100,set:v=>{windowLayout.screenZoom=v;if(v<=100)windowLayout.screenPan=null;refreshVideos();},fmt:v=>v+'%'}},
    {label:'Сбросить приближение',fn:()=>{windowLayout.screenZoom=100;windowLayout.screenPan=null;refreshVideos();}}];
}
function setScreenZoom(e,role){
  if(role!=='screen')return;e.preventDefault();windowLayout.screenZoom=Math.min(300,Math.max(100,(windowLayout.screenZoom||100)+(e.deltaY<0?25:-25)));if(windowLayout.screenZoom===100)windowLayout.screenPan=null;refreshVideos();
}
function updateStreamMetrics(item){if(item.metrics){item.metrics.textContent=measuredVideoLabel(item.video,item.measure||={},performance.now());item.metrics.hidden=!item.metrics.textContent;}}
function watchStreamMetrics(item){if(item.metrics)for(const event of ['loadedmetadata','resize','emptied'])item.video.addEventListener(event,()=>updateStreamMetrics(item));}
function applyWorkspaceTransform(item,role){
  const scale=(windowLayout.screenZoom||100)/100,pan=windowLayout.screenPan||{x:0,y:0};
  // Clamp the translation relative to the scaled image so drag cannot lose it.
  // Fit is still contain until the viewer explicitly zooms in.
  const v=item.video,w=v.clientWidth,h=v.clientHeight;
  const srcAspect=v.videoWidth/v.videoHeight,viewAspect=w/h;
  const drawnW=srcAspect>viewAspect?w:h*srcAspect,drawnH=srcAspect>viewAspect?w/srcAspect:h;
  const x=Number.isFinite(drawnW)?Math.max(0,(drawnW*scale-w)/2)*pan.x:0,
    y=Number.isFinite(drawnH)?Math.max(0,(drawnH*scale-h)/2)*pan.y:0;
  item.video.style.transform=role==='local'&&ctx.prefs.mirror!==false?'scaleX(-1)':role==='screen'&&scale>1?(x||y?'translate('+x+'px,'+y+'px) ':'')+'scale('+scale+')':'none';
  item.box.classList.toggle('speaking',role==='remote'?voiceActivity.remote:role==='local'&&voiceActivity.local);
  updateStreamMetrics(item);
}
function installScreenPan(video,role){
 if(role!=='screen')return;
 let start=null,dragged=false;
 video.addEventListener('pointerdown',e=>{if(e.button!==0||!(windowLayout.screenZoom>100))return;const p=windowLayout.screenPan||{x:0,y:0};start={x:e.clientX,y:e.clientY,pan:p};dragged=false;});
 video.addEventListener('pointermove',e=>{if(!start||!(e.buttons&1))return;const dx=e.clientX-start.x,dy=e.clientY-start.y;if(Math.hypot(dx,dy)<5&&!dragged)return;dragged=true;video.setPointerCapture?.(e.pointerId);
   const scale=windowLayout.screenZoom/100,w=video.clientWidth,h=video.clientHeight,ar=video.videoWidth/video.videoHeight;
   const drawnW=ar>w/h?w:h*ar,drawnH=ar>w/h?w/ar:h;
   const clamp=v=>Math.min(1,Math.max(-1,v));
   windowLayout.screenPan={x:clamp(start.pan.x+dx/Math.max(1,(drawnW*scale-w)/2)),y:clamp(start.pan.y+dy/Math.max(1,(drawnH*scale-h)/2))};refreshVideos();});
 const end=()=>{start=null;};video.addEventListener('pointerup',end);video.addEventListener('pointercancel',()=>{end();dragged=false;});
 video.addEventListener('click',e=>{if(dragged){e.stopImmediatePropagation();dragged=false;}},true);
}
async function pollVoiceActivity(){
 const calls=ctx.calls,s=calls.s,pc=calls.pc;if(speechPollPending||!pc||s?.phase!=='active')return;
 speechPollPending=true;
 try{
   const remoteIds=new Set(calls.remote.getAudioTracks().filter(t=>calls.remoteAudioRole(t)==='voice'&&!t.muted).map(t=>t.id));
   const micSender=s.micOn&&pc.getSenders().find(sender=>sender.track===calls.mic);
   const reports=await Promise.all(pc.getReceivers().filter(r=>remoteIds.has(r.track?.id)).map(r=>r.getStats()));
   const report=micSender?await micSender.getStats():new Map();
   if(calls.s?.phase!=='active'||calls.pc!==pc)return;
   let remote=false,local=false,remoteMeasured=false,localMeasured=false;
   for(const stats of reports)stats.forEach(r=>{if(r.type==='inbound-rtp'&&r.kind==='audio'&&Number.isFinite(r.audioLevel)){remoteMeasured=true;if(r.audioLevel>.025)remote=true;}});
   // Only measure existing microphone media-source; never count mixed or
   // screen audio as speech and never request another capture.
   report.forEach(r=>{if(r.type==='media-source'&&r.kind==='audio'&&r.trackIdentifier===calls.mic?.id&&calls.s.micOn&&Number.isFinite(r.audioLevel)){localMeasured=true;if(r.audioLevel>.025)local=true;}});
   const now=performance.now();
   voiceHold.remote=remote?now+650:remoteMeasured?voiceHold.remote:0;
   voiceHold.local=local?now+650:localMeasured&&calls.s.micOn?voiceHold.local:0;
   remote=remoteMeasured&&voiceHold.remote>now;local=localMeasured&&voiceHold.local>now;
   if(remote!==voiceActivity.remote||local!==voiceActivity.local){voiceActivity={remote,local};els.setVolume();}

   for(const [role,item] of Object.entries(els.workspaceFeeds||{}))item.box.classList.toggle('speaking',role==='remote'?remote:role==='local'&&local);
   for(const [role,item] of Object.entries(stagePop?._stage?.feeds||{}))item.box.classList.toggle('speaking',role==='remote'?remote:role==='local'&&local);
 }catch{if(calls.pc===pc){voiceActivity={remote:false,local:false};voiceHold={remote:0,local:0};els.setVolume();}}
 finally{speechPollPending=false;}
}
function callViewItems(role){
  return [{head:ROLE_LABELS[role]},{label:'Крупный план',fn:()=>setWorkspaceFocus(role)},{label:'Убрать фокус',fn:()=>{windowLayout.focused=null;windowLayout.workspaceGrid=true;refreshVideos();}},...tileWindowItems(role),{sep:true},...fitItems(),...(role==='screen'?screenMenuItems():role==='remote'?volItems():[])];
}
function installIdleControls(root,doc=root.ownerDocument){
  let timer;
  const wake=()=>{
    root.classList.remove('idle-controls');clearTimeout(timer);
    timer=setTimeout(()=>{
      if(!root.isConnected||doc.hidden||doc.querySelector('.cm,.moremenu,.pop')||root.querySelector(':focus-visible'))return;
      root.classList.add('idle-controls');
    },4500);
  };
  for(const name of ['pointermove','pointerdown','keydown','focusin','focusout'])root.addEventListener(name,wake);
  wake();
}
function buildWorkspaceStage(){
  els.workspaceFeeds={};
  const stage=h('div',{class:'call-workspace-stage',hidden:true,'aria-label':'Видео и показы экрана'});
  for(const role of WINDOW_ROLES){
    const label=ROLE_LABELS[role],v=h('video',{autoplay:true,playsInline:true,muted:true,tabIndex:0,'aria-label':label});
    v.defaultMuted=true;v.disablePictureInPicture=true;
    const title=h('span',{class:'workspace-feed-title'},role==='remote'?ctx.client.nameOf(ctx.calls.s.peer):role==='local'?'Вы':label),status=h('span',{class:'workspace-feed-status',role:'status'});
    const tools=tileTools(()=>role);
    tools.prepend(h('button',{type:'button',class:'workspace-feed-focus','data-feed-focus':role,title:'Крупный план — '+label,'aria-label':'Крупный план — '+label,onclick:e=>{e.stopPropagation();setWorkspaceFocus(role);}},'◉'));
    const blank=h('div',{class:'workspace-avatar'},avatar(role==='local'?ctx.client.me:ctx.calls.s.peer,role==='local'?'Я':ctx.client.nameOf(ctx.calls.s.peer),76));
    const metrics=role==='screen'||role==='localScreen'?h('span',{class:'stream-metrics',hidden:true}):null;
    const live=metrics?h('span',{class:'stream-live'},'В ЭФИРЕ'):null;
    const box=h('article',{class:'workspace-feed','data-feed-role':role,hidden:true},v,blank,title,status,tools,metrics,live);
    v.addEventListener('wheel',e=>setScreenZoom(e,role),{passive:false});installScreenPan(v,role);
    blank.addEventListener('click',()=>setWorkspaceFocus(role));
    v.addEventListener('click',e=>{if(e.detail>1)return;if(focusEngaged&&selectWorkspaceFeeds(windowLayout,els.srcs,true).focus===role){toggleVideoFocus(false);return;}setWorkspaceFocus(role);});
    v.addEventListener('dblclick',()=>{if(focusEngaged)return;setWorkspaceFocus(role);toggleVideoFocus(true);});
    v.addEventListener('keydown',e=>{if(e.key==='Enter'){e.preventDefault();setWorkspaceFocus(role);}else if(e.key==='f'){e.preventDefault();toggleVideoFocus();}});
    box.addEventListener('contextmenu',e=>{e.preventDefault();e.stopPropagation();cmenu(document,e.clientX,e.clientY,callViewItems(role));});
    stage.append(box);els.workspaceFeeds[role]={box,video:v,blank,status,tools,metrics,cache:{}};watchStreamMetrics(els.workspaceFeeds[role]);
  }
  return stage;
}
function renderWorkspaceVideos(){
  if(!els.workspaceStage)return;
  for(const v of [els.remote,els.local,els.selfVideo])if(v?.srcObject)v.srcObject=null;
  for(const item of [els.pip,els.selfPip,els.mainLbl,els.mainTools])if(item)item.style.display='none';
  const s=ctx.calls.s,layout=selectWorkspaceFeeds(windowLayout,presentationSources(),focusEngaged),safe=allowedInline();
  const available=visibleWorkspaceFeeds(windowLayout,layout,focusEngaged,!!(s.sharing||s.peerSharing));
  const self=compactSelfRole(windowLayout,layout,focusEngaged);
  els.workspaceStage.dataset.grid=layout.grid?'yes':'no';els.workspaceStage.dataset.count=String(available.length);
  overlay.dataset.mainRole=layout.focus==='remote'?'camera':layout.focus==='local'?'self':layout.focus||'';
  overlay.dataset.secondaryRole='';
  overlay.classList.toggle('dual-peer-share',!!(s.dualVideo&&s.peerSharing));
  overlay.classList.toggle('sharing-view',layout.focus==='screen'||layout.focus==='localScreen');
  overlay.classList.remove('grid-view','peer-swapped','swapped');
  const hasVideo=available.length>0;
  els.who.style.display=hasVideo?'none':'grid';els.workspaceStage.hidden=!hasVideo;
  if(!hasVideo&&s.phase==='active')els.status.textContent=WINDOW_ROLES.some(r=>els.srcs[r]&&mode(r)!=='show')?'Видео в отдельном окне или скрыто':'Нет видео';
  for(const [role,item] of Object.entries(els.workspaceFeeds)){
    const src=els.srcs[role],visible=available.includes(role)||self===role,focus=role===layout.focus;
    item.box.hidden=!visible;item.box.classList.toggle('feed-primary',focus);item.box.classList.toggle('compact-self',self===role);item.blank.hidden=!!src;item.box.style.order=String(focus?0:WINDOW_ROLES.indexOf(role)+1);
    const tr=src?.getVideoTracks().find(t=>t.readyState==='live');
    const desired=visible&&safe&&!overlay.classList.contains('min')?videoOnlyStream(src,item.cache):null;
    if(item.video.srcObject!==desired){item.video.srcObject=desired;if(desired)item.video.play().catch(()=>{});}
    applyWorkspaceTransform(item,role);
    item.video.style.objectFit=role==='screen'||role==='localScreen'?'contain':ctx.prefs.fit==='cover'?'cover':'contain';
    item.video.style.filter=vfxCss();item.status.textContent=!safe?'Предпросмотр защищён во время показа':tr?.muted?'Ожидаем видеопоток…':'';item.status.hidden=!item.status.textContent;
    item.tools.style.display=focusEngaged?'none':'flex';item.tools.setAttribute('aria-label',ROLE_LABELS[role]);
    for(const b of item.tools.querySelectorAll('button[data-window-action]'))b.setAttribute('aria-label',b.title+' — '+ROLE_LABELS[role]);
  }
  renderChips();
  els.stageDetached.hidden=!(stagePop?._ready);
  els.gridBtn.disabled=focusEngaged||layout.available.length<2;els.workspaceFull.disabled=!displayVideo()?.srcObject;
  els.gridBtn.title=layout.grid?'Крупный план':'Галерея видео';els.gridBtn.setAttribute('aria-label',els.gridBtn.title);els.gridBtn.setAttribute('aria-pressed',String(layout.grid));
  els.membersBtn.hidden=layout.grid||layout.available.length<2||focusEngaged;
  els.membersBtn.title=windowLayout.workspaceMembers===false?'Показать остальные видео':'Скрыть остальные видео';
  els.membersBtn.setAttribute('aria-label',els.membersBtn.title);els.membersBtn.setAttribute('aria-pressed',String(windowLayout.workspaceMembers!==false));els.membersBtn.textContent=windowLayout.workspaceMembers===false?'⌃ Участники':'⌄ Скрыть';
  if(focusEngaged&&!displayVideo()?.srcObject&&!focusPending)toggleVideoFocus(false);
}
function toggleGrid(){
 if(focusEngaged||els.gridBtn?.disabled)return;if(workspaceLayout())windowLayout.workspaceGrid=!windowLayout.workspaceGrid;else windowLayout.grid=!windowLayout.grid;refreshVideos();
}
function toggleWorkspaceMembers(){
  windowLayout.workspaceGrid=false;windowLayout.workspaceMembers=windowLayout.workspaceMembers===false;refreshVideos();
}
function tileTools(readRole){
 const root=h('div',{class:'tile-tools',role:'group'});
 for(const [action,label,symbol] of [['min','Свернуть в плашку','−'],['pop','Открыть отдельное окно','↗'],['off','Скрыть видео','×']]){
   const b=h('button',{type:'button',title:label,'aria-label':label,'data-window-action':action,
     onclick:e=>{e.stopPropagation();const role=readRole();if(role)setView(role,action);}},symbol);
   root.append(b);
 }
 root.addEventListener('pointerdown',e=>e.stopPropagation());
 return root;
}
function renderWindowLayout(bigRole,bigSrc,smallRole,smallSrc,ownSrc){
 const n=Number(!!bigSrc)+Number(!!smallSrc)+Number(!!ownSrc);
 const canGrid=!focusEngaged&&n>=2&&!!bigSrc;
 const grid=windowLayout.grid&&canGrid;
 overlay.classList.toggle('grid-view',grid);overlay.dataset.gridCount=String(n);
 els.gridBtn?.setAttribute('aria-pressed',String(grid));
 if(els.gridBtn){els.gridBtn.disabled=!canGrid;els.gridBtn.title=grid?'Крупный план':'Сетка видео';els.gridBtn.setAttribute('aria-label',els.gridBtn.title);}
 for(const [tools,role,src] of [[els.mainTools,windowRole(bigRole),bigSrc],[els.pipTools,windowRole(smallRole),smallSrc],[els.selfTools,'local',ownSrc]]){
   if(!tools)continue;
   tools.style.display=src&&role&&!focusEngaged?'flex':'none';
   tools.setAttribute('aria-label',ROLE_LABELS[role]||'Управление видео');
   tools.dataset.role=role||'';
   for(const b of tools.querySelectorAll('button'))b.setAttribute('aria-label',b.title+' — '+ROLE_LABELS[role]);
 }
 renderChips();
 placeFloatingTiles();
}
function renderChips(){
 if(els.windowChips){
   const items=WINDOW_ROLES.filter(k=>els.srcs?.[k]&&mode(k)!=='show');
   const key=items.map(k=>k+':'+mode(k)).join('|');
   if(els.windowChips.dataset.items!==key){
     els.windowChips.dataset.items=key;
     els.windowChips.replaceChildren(...items.map(k=>h('button',{type:'button','data-return-role':k,
       title:ROLE_LABELS[k]+' — вернуть в окно звонка',onclick:()=>setView(k,'show'),onkeydown:e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();e.stopPropagation();setView(k,'show');}}},
       mode(k)==='pop'?'↗ ':mode(k)==='min'?'▢ ':'◌ ',ROLE_LABELS[k]+' — вернуть')));
   }
   els.windowChips.style.display=items.length&&!focusEngaged?'flex':'none';
 }
}
function floatInsets(){return focusEngaged?{left:10,right:10,top:10,bottom:10}:{left:10,right:10,top:65,bottom:104};}
function placeFloatingTiles(){
 if(!overlay)return;const stage=overlay.querySelector('.stage');if(!stage)return;
 const area={width:stage.clientWidth,height:stage.clientHeight};
 for(const [el,role] of [[els.pip,windowRole(overlay.dataset.secondaryRole)],[els.selfPip,'local']]){
  if(!el)continue;
  const p=role&&windowLayout.positions[role];
  if(!p||overlay.classList.contains('grid-view')||el.style.display==='none'||!el.offsetWidth){el.classList.remove('float-moved');el.style.removeProperty('--float-x');el.style.removeProperty('--float-y');continue;}
  const b={width:el.offsetWidth,height:el.offsetHeight},q=placeFloat(area,b,p,floatInsets());
  el.classList.add('float-moved');el.style.setProperty('--float-x',q.x+'px');el.style.setProperty('--float-y',q.y+'px');
 }
}
function installFloatDrag(el,readRole){
 let drag=null,suppress=false;
 el.addEventListener('pointerdown',e=>{
  if(e.button!==0||overlay?.classList.contains('grid-view')||e.target.closest('button'))return;
  const role=readRole();if(!role)return;
  drag={role,id:e.pointerId,x:e.clientX,y:e.clientY,left:el.offsetLeft,top:el.offsetTop,moved:false};
  try{el.setPointerCapture(e.pointerId);}catch{}
 });
 el.addEventListener('pointermove',e=>{
  if(!drag||drag.id!==e.pointerId)return;
  const dx=e.clientX-drag.x,dy=e.clientY-drag.y;
  if(!drag.moved&&Math.hypot(dx,dy)<7)return;
  drag.moved=true;const stage=overlay?.querySelector('.stage');if(!stage)return;
  windowLayout.positions[drag.role]=normalizeFloat({width:stage.clientWidth,height:stage.clientHeight},{width:el.offsetWidth,height:el.offsetHeight},{x:drag.left+dx,y:drag.top+dy},floatInsets());
  placeFloatingTiles();e.preventDefault();
 });
 const stop=e=>{if(!drag||drag.id!==e.pointerId)return;if(drag.moved){suppress=true;setTimeout(()=>suppress=false,250);}drag=null;};
 for(const event of ['pointerup','pointercancel','lostpointercapture'])el.addEventListener(event,stop);
 el.addEventListener('click',e=>{if(suppress){suppress=false;e.preventDefault();e.stopImmediatePropagation();}},true);
 el.addEventListener('dragstart',e=>e.preventDefault());
}
function swapFeeds(){
  if(!overlay)return;
  if(windowLayout.grid&&!focusEngaged)windowLayout.grid=false;
  if(overlay.classList.contains('dual-peer-share')){if(els.local.srcObject&&els.remote.srcObject)overlay.classList.toggle('peer-swapped');}
  else overlay.classList.toggle('swapped');
  refreshVideos();
}

function vfxCss() {
  const v = ctx.prefs.vfx || {}, f = [];
  if (v.b != null && v.b !== 100) f.push(`brightness(${v.b / 100})`);
  if (v.c != null && v.c !== 100) f.push(`contrast(${v.c / 100})`);
  if (v.s != null && v.s !== 100) f.push(`saturate(${v.s / 100})`);
  if (v.sharp) { ensureSharp(); f.push('url(#bag-sharp)'); }
  return f.join(' ');
}
function ensureSharp() {
  if (document.getElementById('bag-sharp')) return;
  const ns = 'http://www.w3.org/2000/svg', s = document.createElementNS(ns, 'svg');
  s.setAttribute('width', '0'); s.setAttribute('height', '0'); s.style.position = 'absolute';
  s.innerHTML = '<filter id="bag-sharp" color-interpolation-filters="sRGB"><feConvolveMatrix order="3" preserveAlpha="true" kernelMatrix="0 -0.5 0 -0.5 3 -0.5 0 -0.5 0"/></filter>';
  document.body.append(s);
}
/** Окошко «себя» повторяет пропорции реального кадра, чтобы ничего не обрезалось. */
function fitPip() {
  const v = els.local; if (!v || !els.pip) return;
  if (v.videoWidth && v.videoHeight) els.pip.style.aspectRatio = v.videoWidth + '/' + v.videoHeight;
}
const setPref = (k, v) => { if(k==='pipCorner')windowLayout.positions={};if(k==='shareRes'||k==='shareFps')ctx.prefs.shareProfile='custom';ctx.prefs[k] = v; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); };
const setFx = (k, v) => { ctx.prefs.vfx = { ...(ctx.prefs.vfx || {}), [k]: v }; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); };

// ---------- контекстное меню (правая кнопка) ----------
const MENU_CSS = `.cm{position:fixed;z-index:2147483000;min-width:250px;max-width:320px;overflow-y:auto;padding:6px;border-radius:14px;background:rgba(18,22,32,.96);color:#fff;border:1px solid rgba(255,255,255,.22);box-shadow:0 14px 40px rgba(0,0,0,.55);font:13px/1.35 "Segoe UI",system-ui,sans-serif;user-select:none}
.cm .h{padding:6px 10px 4px;font-size:11px;letter-spacing:.5px;text-transform:uppercase;opacity:.6}
.cm button{display:flex;align-items:center;gap:8px;width:100%;text-align:left;padding:7px 10px;border:0;border-radius:9px;background:none;color:#fff;font:inherit;cursor:pointer}
.cm button:hover{background:rgba(255,255,255,.14)}
.cm button .ck{width:16px;text-align:center;opacity:.95}
.cm .sl{padding:5px 10px 7px}.cm .sl div{display:flex;justify-content:space-between;margin-bottom:3px}.cm .sl input{width:100%;accent-color:#4f9dff}
.cm hr{border:0;border-top:1px solid rgba(255,255,255,.14);margin:5px 4px}`;
function menuCss(doc) { if (doc.getElementById('bag-cm-css')) return; const s = doc.createElement('style'); s.id = 'bag-cm-css'; s.textContent = MENU_CSS; doc.head.append(s); }
let openMenu = null;
function closeMenu() { if(openMenu){const m=openMenu;openMenu=null;m._dispose?.();m.remove();} }
/** items: {head}|{sep}|{label,check?,fn}|{label,slider:{min,max,step,get,set,fmt}} */
function cmenu(doc, x, y, items) {
  closeMenu(); menuCss(doc);
  const m = doc.createElement('div'); m.className = 'cm';
  const el = (tag, cls, txt) => { const e = doc.createElement(tag); if (cls) e.className = cls; if (txt != null) e.textContent = txt; return e; };
  for (const it of items) {
    if (!it) continue;
    if (it.sep) { m.append(doc.createElement('hr')); continue; }
    if (it.head) { m.append(el('div', 'h', it.head)); continue; }
    if (it.slider) {
      const s = it.slider, box = el('div', 'sl'), top = el('div'), val = el('b', null, s.fmt(s.get()));
      top.append(el('span', null, it.label), val);
      const inp = doc.createElement('input'); inp.type = 'range'; inp.min = s.min; inp.max = s.max; inp.step = s.step; inp.value = s.get();
      inp.addEventListener('input', () => { s.set(Number(inp.value)); val.textContent = s.fmt(Number(inp.value)); });
      box.append(top, inp); m.append(box); continue;
    }
    const b = el('button'); b.append(el('span', 'ck', it.check === undefined ? '' : it.check ? '✓' : ''), el('span', null, it.label));
    b.addEventListener('click', () => { closeMenu(); it.fn?.(); });
    m.append(b);
  }
  doc.body.append(m);
  const W = doc.defaultView.innerWidth, H = doc.defaultView.innerHeight;
  const menuTop=captionInset(doc)+4;
  m.style.maxHeight = Math.max(32,H-menuTop-4) + 'px';
  const mw = m.offsetWidth, mh = m.offsetHeight;
  m.style.left = Math.max(4, Math.min(x, W - mw - 4)) + 'px'; m.style.top = Math.max(menuTop, Math.min(y, H - mh - 4)) + 'px';
  openMenu = m;
  // нажатие внутри меню (например, ползунок) его не закрывает и не расходует обработчик; устаревший обработчик чужое меню не трогает
  const off=e=>{if(openMenu===m&&!m.contains(e.target))closeMenu();};
  const key=e=>{if(openMenu===m&&e.key==='Escape'){e.preventDefault();e.stopPropagation();closeMenu();}};
  const t=setTimeout(()=>{if(openMenu===m){doc.addEventListener('mousedown',off,true);doc.addEventListener('keydown',key,true);}},0);
  m._dispose=()=>{clearTimeout(t);doc.removeEventListener('mousedown',off,true);doc.removeEventListener('keydown',key,true);};
  return m;
}
const fx = (k, label) => ({ label, slider: { min: 50, max: 160, step: 5, get: () => (ctx.prefs.vfx || {})[k] ?? 100, set: (v) => setFx(k, v), fmt: (v) => v + '%' } });
const imageItems = () => [
  { head: 'Изображение' }, fx('b', 'Яркость'), fx('c', 'Контраст'), fx('s', 'Насыщенность'),
  { label: 'Повысить резкость', check: !!(ctx.prefs.vfx || {}).sharp, fn: () => setFx('sharp', !(ctx.prefs.vfx || {}).sharp) },
  { label: 'Сбросить изображение', fn: () => { ctx.prefs.vfx = {}; savePrefs(); window.dispatchEvent(new Event('bag-prefs')); } },
];
const fitItems = () => [
  { label: 'Вписать целиком (без обрезки)', check: ctx.prefs.fit !== 'cover', fn: () => setPref('fit', 'contain') },
  { label: 'Заполнить окно (с обрезкой)', check: ctx.prefs.fit === 'cover', fn: () => setPref('fit', 'cover') },
];
const volItems = () => [
  { head: 'Звук' },
  { label: 'Голос собеседника', slider: { min: 0, max: 100, step: 5, get: () => ctx.prefs.vol ?? 100, set: (v) => setPref('vol', v), fmt: (v) => v + '%' } },
  { label: 'Звук экрана собеседника', slider: { min: 0, max: 100, step: 5, get: () => ctx.prefs.volSys ?? 100, set: (v) => setPref('volSys', v), fmt: (v) => v + '%' } },
];
const remoteMenu = (e) => {
  e.preventDefault();
  const s = ctx.calls.s; if (!s) return;
  cmenu(document, e.clientX, e.clientY, [
    { head: overlay?.dataset.mainRole==='screen' ? 'Экран собеседника' : 'Собеседник' }, ...volItems(), { sep: true },
    { head: 'Масштаб' }, ...fitItems(), { sep: true }, ...imageItems(), { sep: true },
    s.peerSharing&&ctx.calls.s?.camOn&&mode('local')==='show'?{label:selfHidden?'Показать моё видео':'Скрыть моё видео',fn:toggleSelfPreview}:null,
    { label: focusEngaged?'Выйти из полноэкранного просмотра':'Полноэкранный просмотр без управления',fn:()=>toggleVideoFocus() },
    ...tileWindowItems(windowRole(overlay.dataset.mainRole)||'remote'),
    { label: 'Сохранить снимок', fn: snapshot },
  ]);
};
const shareMenu = (e) => {
  e.preventDefault(); e.stopPropagation();
  cmenu(document, e.clientX, e.clientY, [
    { head: 'Мой показ экрана' },
    { label: 'Качество: 720p', check: ctx.prefs.shareRes === '720', fn: () => setPref('shareRes', '720') },
    { label: 'Качество: 1080p', check: (ctx.prefs.shareRes || '1080') === '1080', fn: () => setPref('shareRes', '1080') },
    { label: 'Качество: исходное', check: ctx.prefs.shareRes === 'native', fn: () => setPref('shareRes', 'native') },
    { sep: true },
    ...[15, 30, 60].map((f) => ({ label: f + ' кадров/с', check: Number(ctx.prefs.shareFps || 30) === f, fn: () => setPref('shareFps', f) })),
    { sep: true },
    { label: 'Звук компьютера при следующем показе', check: ctx.prefs.shareAudio !== false, fn: () => setPref('shareAudio', ctx.prefs.shareAudio === false) },
    { label:'Сменить окно или качество трансляции',fn:()=>void onShare(true) },
    { label: 'Остановить показ экрана', fn: () => ctx.calls.stopShare() },
  ]);
};
const localMenu = (e) => {
  e.preventDefault(); e.stopPropagation();
  if(overlay?.classList.contains('dual-peer-share')){cmenu(document,e.clientX,e.clientY,[{head:overlay.dataset.secondaryRole==='screen'?'Экран собеседника':'Камера собеседника'},{label:'Поменять местами',fn:swapFeeds},...tileWindowItems(windowRole(overlay.dataset.secondaryRole)),{sep:true},{head:'Размер окна'},...[[ 'S','Маленькое'],['M','Среднее'],['L','Большое']].map(([v,l])=>({label:l,check:(ctx.prefs.pipSize||'M')===v,fn:()=>setPref('pipSize',v)})),{head:'Положение'},...[['tl','Слева сверху'],['tr','Справа сверху'],['bl','Слева снизу'],['br','Справа снизу']].map(([v,l])=>({label:l,check:(ctx.prefs.pipCorner||'br')===v,fn:()=>setPref('pipCorner',v)}))]);return;}
  cmenu(document, e.clientX, e.clientY, [
    { head: 'Моя камера' },
    { label: 'Отзеркалить своё изображение', check: ctx.prefs.mirror !== false, fn: () => setPref('mirror', ctx.prefs.mirror === false) },
    { label: 'Поменять местами с собеседником', fn: swapFeeds },
    { sep: true }, { head: 'Размер окошка' },
    ...[['S', 'Маленькое'], ['M', 'Среднее'], ['L', 'Большое']].map(([k, l]) => ({ label: l, check: (ctx.prefs.pipSize || 'M') === k, fn: () => setPref('pipSize', k) })),
    { head: 'Положение' },
    ...[['tl', 'Слева вверху'], ['tr', 'Справа вверху'], ['bl', 'Слева внизу'], ['br', 'Справа внизу']].map(([k, l]) => ({ label: l, check: (ctx.prefs.pipCorner || 'br') === k, fn: () => setPref('pipCorner', k) })),
    { sep: true }, ...imageItems(), { sep: true },
    ...tileWindowItems(windowRole(overlay.dataset.secondaryRole)||'local'),
  ]);
};
/** Меню отдельного окна камеры (правая кнопка внутри самого окна). */
function popMenu(who, w) {
  return (e) => {
    e.preventDefault();
    const on = ctx.prefs.popTop?.[who] === true;
    cmenu(w.document, e.clientX, e.clientY, [
      { head: ROLE_LABELS[who] },
      { label: 'Поверх всех окон', check: on, fn: () => setPopTop(who,w,!on) },
      who === 'local' ? { label: 'Отзеркалить', check: ctx.prefs.mirror !== false, fn: () => setPref('mirror', ctx.prefs.mirror === false) } : null,
      { label: 'Вписать целиком', check: ctx.prefs.fit !== 'cover', fn: () => setPref('fit', ctx.prefs.fit === 'cover' ? 'contain' : 'cover') },
      who !== 'local' ? { sep: true } : null,
      ...(who !== 'local' ? volItems() : []),
      { sep: true }, ...imageItems(), { sep: true },
      { head: 'Размер окна' },
      ...[[320, 200, 'Маленькое'], [520, 340, 'Среднее'], [800, 520, 'Большое']].map(([a, b, l]) => ({ label: l, fn: () => { try { w.resizeTo(a, b); } catch {} } })),
      { sep: true },
      { label: 'Вернуть в окно звонка', fn: () => setView(who, 'show') },
      { label: 'Свернуть в плашку', fn: () => setView(who,'min') },
      { label: 'Скрыть видео', fn: () => setView(who,'off') },
    ]);
  };
}

// The whole-call native window is a presentation only. Every button delegates
// to the existing call owner, and every video is a muted single-track mirror.
const STAGE_CSS = `
*{box-sizing:border-box}html,body{width:100%;height:100%;margin:0;color:#f3f5f8;background:#000;font:13px/1.35 "Segoe UI",sans-serif}
body{display:grid;grid-template-rows:auto 1fr auto auto;min-width:0;min-height:0;overflow:hidden}
[hidden]{display:none!important}.stage-head,.stage-controls,.stage-return{display:flex;align-items:center;gap:6px;padding:8px 12px;background:#161619}
.stage-head{flex-wrap:wrap;border-bottom:1px solid #ffffff14}.stage-head strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;min-width:24px;flex:1}.stage-head .stage-meta{font-size:11px;color:#acb6c8}
button{cursor:pointer;background:#27272b;color:inherit;border:1px solid #ffffff16;border-radius:7px;min-height:32px;padding:5px 9px;font:inherit}button:hover:not(:disabled){background:#435273}
button:focus-visible,video:focus-visible{outline:2px solid #a4c7ff;outline-offset:-2px}
button:disabled{opacity:.42;cursor:not-allowed}button[aria-pressed=true]{background:#3b639d}.stage-controls button[data-stage-action="end"]{background:#b33b45}
.stage-gallery{min-height:0;min-width:0;overflow:hidden;display:grid;gap:7px;padding:8px;grid-template-columns:repeat(2,minmax(0,1fr));grid-template-rows:repeat(2,minmax(0,1fr))}
.stage-gallery[data-count="1"]{grid-template:1fr / 1fr}.stage-gallery[data-grid="yes"][data-count="2"]{grid-template-rows:1fr}.stage-gallery[data-grid="yes"][data-count="3"] .stage-primary{grid-row:span 2}
.stage-gallery[data-grid="no"]:not([data-count="1"]){grid-template-columns:repeat(3,minmax(0,1fr));grid-template-rows:minmax(0,1fr) minmax(52px,24%)}.stage-gallery[data-grid="no"] .stage-primary{grid-column:1/-1;grid-row:1}
.stage-feed{position:relative;overflow:hidden;min-height:0;min-width:0;background:#05070b;border:1px solid #ffffff16;border-radius:8px}
.stage-feed video{width:100%;height:100%;display:block;object-fit:contain;cursor:pointer}.stage-feed .stage-label{position:absolute;bottom:6px;left:6px;pointer-events:none;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:11px;padding:5px 7px;border-radius:5px;background:#111827da}
.stage-feed .stage-tools{display:flex;position:absolute;top:5px;right:5px;gap:3px}.stage-feed .stage-tools button{font-size:14px;min-height:25px;min-width:25px;padding:2px 5px;background:#1c2639d9}
.stage-controls{justify-content:center;flex-wrap:wrap;padding:8px;border-top:1px solid #ffffff14}.stage-controls button{font-size:12px}.stage-return{justify-content:flex-start;flex-wrap:wrap;padding:3px 8px}.stage-return button{font-size:11px;min-height:25px;padding:2px 5px}
.stage-empty{grid-column:1/-1;grid-row:1/-1;display:grid;place-items:center;color:#c0cad8;text-align:center;padding:15px}.stage-wait{position:absolute;inset:35% 6px;display:grid;place-items:center;text-align:center;color:#c0cad8;pointer-events:none}
.stage-avatar:not([hidden]){position:absolute;inset:0;display:grid;place-items:center;background:#314253;font-size:40px;cursor:pointer}
.stage-gallery[data-grid=no]:not([data-count="1"]){grid-template-columns:repeat(3,minmax(0,1fr));justify-content:center}.stage-gallery[data-grid=no][data-count="2"]{grid-template-columns:minmax(0,1fr) minmax(0,min(220px,40%)) minmax(0,1fr)}.stage-gallery[data-grid=no][data-count="3"]{grid-template-columns:minmax(0,1fr) repeat(2,minmax(0,min(220px,40%))) minmax(0,1fr)}.stage-gallery[data-grid=no][data-count="4"]{grid-template-columns:minmax(0,1fr) repeat(3,minmax(0,min(220px,28%))) minmax(0,1fr)}.stage-gallery[data-grid=no]:not([data-count="1"])::before{content:"";grid-column:1;grid-row:2}.stage-gallery[data-grid=no]:not([data-count="1"])::after{content:"";grid-column:-2/-1;grid-row:2}.stage-feed:hover>.stream-metrics,.stage-feed:focus-within>.stream-metrics{top:40px}.stage-gallery[data-grid=no] .stage-feed:not(.stage-primary):not(.compact-self){width:min(100%,220px);aspect-ratio:16/9;align-self:center;justify-self:center}
.stage-feed.compact-self{position:absolute;right:10px;bottom:10px;width:clamp(80px,18%,170px);aspect-ratio:16/9;z-index:2}
.stage-gallery{position:relative}.stage-switch-notice{position:absolute;bottom:80px;left:50%;transform:translateX(-50%);max-width:85%;padding:10px 12px;z-index:10;background:#453435;color:white;border-radius:8px;text-align:center}.stage-strip-toggle{position:absolute;left:50%;bottom:26%;transform:translateX(-50%);z-index:5;background:#34343b;border-radius:13px;white-space:nowrap}.stage-strip-toggle[aria-pressed=false]{bottom:8px}
.stage-feed.speaking{outline:2px solid #43ba7b;outline-offset:-2px}.stream-metrics,.stream-live{position:absolute;z-index:1;border-radius:4px;padding:3px 6px;background:#242528cc;color:white;font-size:11px;pointer-events:none}.stream-metrics{top:7px;right:8px}.stream-live{top:7px;left:8px;background:#b63042}.stage-tools{opacity:0;z-index:2}.stage-feed:hover .stage-tools,.stage-feed:focus-within .stage-tools{opacity:1}
.stage-controls button[data-stage-action="end"]{background:#d63b4e;margin-inline:4px 8px}
body.idle-controls:not(:has(:focus-visible)) .stage-head,body.idle-controls:not(:has(:focus-visible)) .stage-controls{opacity:0;pointer-events:none}
body.idle-controls:not(:has(:focus-visible)) .stage-label{opacity:0}
@media(max-width:750px){.stage-gallery[data-grid=yes][data-count="2"]{grid-template-columns:1fr;grid-template-rows:1fr 1fr}}
@media(max-width:580px){.stage-head,.stage-controls{gap:4px;padding:4px}.stage-head button,.stage-controls button{font-size:11px;min-height:27px;padding:3px 5px}.stage-feed .stage-label{padding:2px 4px}}
@media(max-width:460px){.stage-controls button{font-size:10px}.stage-feed .stage-tools{gap:1px;right:2px;top:2px}.stage-feed .stage-tools button{padding:0 3px;min-width:20px;min-height:20px}}
`;
function stageButton(doc,label,action,fn){
  const b=doc.createElement('button');b.type='button';b.textContent=label;b.title=label;b.setAttribute('aria-label',label);b.dataset.stageAction=action;b.addEventListener('click',fn);return b;
}
function changeStageButton(b,label,pressed){
  b.textContent=label;b.title=label;b.setAttribute('aria-label',label);if(pressed!==undefined)b.setAttribute('aria-pressed',String(pressed));
}
function returnWholeStage(w,redock){
  if(stagePop!==w)return;stagePop=null;
  ctx.calls.setTalking(false);
  try{
    if(openMenu?.ownerDocument===w.document)closeMenu();
    for(const entry of Object.values(w._stage?.feeds||{}))entry.video.srcObject=null;
    w._stage=null;if(!w.closed)w.close();
  }catch{}
  popupProtection.delete(WHOLE_STAGE_NAME);
  if(redock&&overlay&&ctx.calls.s?.phase==='active'){ctx.native.show();minimize(false);}
  else if(overlay&&ctx.calls.s)refreshVideos();
}
async function stagePin(w,want){
  try{
    const state=await ctx.native.popTop(WHOLE_STAGE_NAME,want);
    if(stagePop!==w||w.closed||!state?.ready)return;
    ctx.prefs.popTop={...(ctx.prefs.popTop||{}),stage:!!state.top};savePrefs();changeStageButton(w._stage.pin,state.top?'Открепить':'Поверх окон',!!state.top);
  }catch{toast('Не удалось закрепить окно звонка');}
}
async function stageFullscreen(w,want){
  if(stagePop!==w||w.closed)return;
  try{
    const state=(await ctx.native.callWindowsState()).find(x=>x.name===WHOLE_STAGE_NAME);
    if(!state||stagePop!==w)return;
    const on=typeof want==='boolean'?want:!state.fullscreen;
    if(await ctx.native.callStageFullscreen(on)){
      if(stagePop===w&&!w.closed)changeStageButton(w._stage.full,on?'Выйти из полноэкранного режима':'Во весь экран',on);
    }
  }catch{toast('Не удалось изменить размер окна звонка');}
}
async function stageDeviceMenu(w,anchor,section='all'){
  let list;try{list=await navigator.mediaDevices.enumerateDevices();}catch{toast('Не удалось получить список устройств');return;}
  if(w!==window&&(stagePop!==w||w.closed)||w===window&&!overlay)return;
  const defs=[['mic','audioinput','Микрофон',v=>ctx.calls.switchMic(v).catch(()=>toast('Не удалось переключить микрофон'))],
    ['spk','audiooutput','Динамики',()=>window.dispatchEvent(new Event('bag-sink'))],['cam','videoinput','Камера',v=>Promise.resolve(ctx.calls.switchCam(v)).catch(()=>toast('Камера недоступна'))]];
  const r=anchor.getBoundingClientRect(),items=[];
  for(const [key,kind,label,apply] of defs){
    if(section==='audio'&&key==='cam'||section==='cam'&&key!=='cam')continue;
    items.push({head:label});
    const choices=[['',key==='cam'?'По умолчанию':'Автоматически (гарнитура)'],...(key==='cam'?[]:[['default','Системное по умолчанию']]),
      ...list.filter(d=>d.kind===kind&&d.deviceId&&d.deviceId!=='default'&&d.deviceId!=='communications').map((d,i)=>[d.deviceId,d.label||label+' '+(i+1)])];
    for(const [val,title] of choices)items.push({label:title,check:(ctx.prefs[key]||'')===val,fn:()=>{ctx.prefs[key]=val;savePrefs();apply(val);}});
  }
  if(section!=='cam')items.push({sep:true},...volItems(),{head:'Обработка голоса'},...['voice','studio'].map(profile=>({label:profile==='voice'?'Голос (эхо и шумоподавление)':'Студия (без обработки)',check:['aec','ns','agc'].every(k=>ctx.prefs[k]===(profile==='voice')),fn:()=>{for(const k of ['aec','ns','agc'])ctx.prefs[k]=profile==='voice';savePrefs();window.dispatchEvent(new Event('bag-prefs'));}})));
  cmenu(w.document,r.left,r.top-240,items);
}
async function checkShareSwitch(w=null){
  const calls=ctx.calls,pc=calls.pc;if(!calls.s?.sharing)return true;
  let safe=false;
  try{await maintainCaptureState();const state=await ctx.native.callWindowState();safe=calls.pc===pc&&calls.s?.phase==='active'&&canSwitchShare(!!calls.s.sharing,state);}
  catch{}
  if(!safe){
    const note='Сначала остановите текущий показ: защита окна выбора от захвата не подтверждена.';
    if(w&&!w.closed){const el=w.document.createElement('div');el.className='stage-switch-notice';el.setAttribute('role','status');el.textContent=note;w.document.body.append(el);setTimeout(()=>el.remove(),6500);}
    else toast(note,6500);
  }
  return safe;
}
async function stageScreenShare(w,switching=false){
  if(ctx.calls.s?.sharing&&!switching){void ctx.calls.stopShare();return;}
  if(switching&&!await checkShareSwitch(w))return;
  if(stagePop!==w||w.closed||ctx.calls.s?.phase!=='active')return;
  // The trusted picker lives in the main window. Redock before showing it,
  // never create a second getDisplayMedia owner or an invisible prompt.
  returnWholeStage(w,true);void onShare(switching);
}
function openWholeStage(){
  const call=ctx.calls.s;if(!call||call.phase!=='active')return;
  if(stagePop&&!stagePop.closed){void ctx.native.focusCallWindow(WHOLE_STAGE_NAME).catch(()=>{});return;}
  if(sharingVisuals()&&!nativeWindow.exclude){toast('Отдельное окно недоступно при показе: защита от повторного захвата не подтверждена');return;}
  popupProtection.delete(WHOLE_STAGE_NAME);
  const w=window.open('about:blank',WHOLE_STAGE_NAME,'width=1000,height=650');
  if(!w){toast('Не удалось открыть отдельное окно звонка');return;}
  stagePop=w;w._ready=false;
  try{
    const doc=w.document;doc.title='BAG — звонок';
    const make=(tag,cls,text)=>{const e=doc.createElement(tag);e.className=cls;if(text!==undefined)e.textContent=text;return e;};
    const style=make('style','',STAGE_CSS);doc.head.append(style);
    const title=make('strong','stage-title',ctx.client.nameOf(call.peer)),meta=make('span','stage-meta',''),head=make('header','stage-head');
    const grid=stageButton(doc,'Галерея','grid',()=>{windowLayout.workspaceGrid=!windowLayout.workspaceGrid;refreshVideos();});
    const members=stageButton(doc,'Скрыть остальные видео','members',toggleWorkspaceMembers);
    const pin=stageButton(doc,'Поверх окон','pin',()=>{void stagePin(w,pin.getAttribute('aria-pressed')!=='true');});
    pin.setAttribute('aria-pressed','false');
    const full=stageButton(doc,'Во весь экран','full',()=>{void stageFullscreen(w);});
    const dock=stageButton(doc,'В BAG','dock',()=>returnWholeStage(w,true));
    head.append(title,meta,grid);
    const gallery=make('main','stage-gallery'),feeds={};
    const empty=make('p','stage-empty','Нет видео');gallery.append(empty,members);members.classList.add('stage-strip-toggle');
    for(const role of WINDOW_ROLES){
      const box=make('article','stage-feed'),video=make('video',''),caption=make('span','stage-label',ROLE_LABELS[role]),wait=make('span','stage-wait'),tools=make('div','stage-tools');
      const blank=make('div','stage-avatar',role==='local'?'Я':ctx.client.nameOf(call.peer).slice(0,1).toUpperCase());blank.addEventListener('click',()=>setWorkspaceFocus(role));box.dataset.stageRole=role;video.autoplay=true;video.defaultMuted=true;video.muted=true;video.playsInline=true;video.disablePictureInPicture=true;video.tabIndex=0;video.setAttribute('aria-label',ROLE_LABELS[role]);
      const focus=()=>setWorkspaceFocus(role);video.addEventListener('click',focus);
      video.addEventListener('dblclick',()=>{focus();void stageFullscreen(w);});
      video.addEventListener('keydown',e=>{if(e.key==='Enter'){e.preventDefault();focus();}});
      box.addEventListener('contextmenu',e=>{e.preventDefault();cmenu(doc,e.clientX,e.clientY,callViewItems(role));});
      for(const [action,label,symbol] of [['focus','Крупный план','◉'],['pop','Открыть отдельное окно','↗'],['off','Скрыть видео','×']]){
        const b=stageButton(doc,symbol,action,action==='focus'?focus:()=>setView(role,action));b.title=label+' — '+ROLE_LABELS[role];b.setAttribute('aria-label',b.title);tools.append(b);
      }
      const metrics=role==='screen'||role==='localScreen'?make('span','stream-metrics'):null;
      box.append(video,blank,caption,wait,tools);if(metrics){metrics.hidden=true;box.append(metrics,make('span','stream-live','В ЭФИРЕ'));}video.addEventListener('wheel',e=>setScreenZoom(e,role),{passive:false});installScreenPan(video,role);
      gallery.append(box);feeds[role]={box,video,blank,wait,metrics,cache:{}};watchStreamMetrics(feeds[role]);
    }
    const returns=make('div','stage-return'),ctl=make('footer','stage-controls');
    const mic=stageButton(doc,'Микрофон','mic',()=>ctx.calls.toggleMic()),cam=stageButton(doc,'Камера','camera',()=>ctx.calls.toggleCam().catch(()=>toast('Камера недоступна')));
    const share=stageButton(doc,'Показать экран','share',()=>stageScreenShare(w));
    const devices=stageButton(doc,'⌄','devices',e=>void stageDeviceMenu(w,e.currentTarget,'audio'));devices.title='Устройства звука';devices.setAttribute('aria-label',devices.title);
    const camDevices=stageButton(doc,'⌄','camera-devices',e=>void stageDeviceMenu(w,e.currentTarget,'cam'));camDevices.title='Устройства видео';camDevices.setAttribute('aria-label',camDevices.title);
    const more=stageButton(doc,'⋯','more',e=>{const r=e.currentTarget.getBoundingClientRect();cmenu(doc,r.left,r.top-180,[...viewMenuItems(),{head:'Ctrl+Shift+M / G / F / S — микрофон, сетка, экран, выбор окна'},ctx.calls.s?.sharing?{label:'Сменить окно или качество трансляции',fn:()=>stageScreenShare(w,true)}:null]);});more.setAttribute('aria-label','Другие настройки');
    const volume=stageButton(doc,'Громкость','volume',e=>{const r=e.currentTarget.getBoundingClientRect();cmenu(doc,r.left,r.top-190,volItems());});
    const chat=stageButton(doc,'Чат в BAG','chat',()=>{ctx.openChatById?.(ctx.calls.s?.peer);overlay?.classList.remove('stage-detached-main');ctx.native.show();});
    const hang=stageButton(doc,'Завершить','end',()=>ctx.calls.hangUp());
    ctl.append(mic,devices,cam,camDevices,share,chat,more,hang,volume,pin,dock,full);
    doc.body.replaceChildren(head,gallery,returns,ctl);installIdleControls(doc.body,doc);
    w._stage={title,meta,grid,members,pin,full,gallery,empty,feeds,returns,mic,cam,share};
    const release=()=>ctx.calls.setTalking(false);
    w.addEventListener('blur',release);
    doc.addEventListener('visibilitychange',()=>{if(doc.hidden)release();});
    doc.addEventListener('keydown',async e=>{
      callShortcut(e,w);if(e.defaultPrevented)return;
      if(e.key==='Escape'){e.preventDefault();release();if(openMenu){closeMenu();return;}
        const state=(await ctx.native.callWindowsState().catch(()=>[])).find(x=>x.name===WHOLE_STAGE_NAME);
        if(stagePop!==w)return;if(state?.fullscreen)void stageFullscreen(w,false);else returnWholeStage(w,true);return;}
      if(e.code==='Space'&&ctx.prefs.ptt&&ctx.calls.s?.phase==='active'&&!e.repeat&&!e.target.closest?.('input,button,select,textarea,a,[contenteditable]')){e.preventDefault();ctx.calls.setTalking(true);}
    });
    doc.addEventListener('keyup',e=>{if(e.code==='Space')release();});
    w.addEventListener('pagehide',()=>{if(stagePop===w){release();stagePop=null;popupProtection.delete(WHOLE_STAGE_NAME);if(ctx.calls.s?.phase==='active')queueMicrotask(()=>{if(!stagePop&&overlay&&ctx.calls.s?.phase==='active'){ctx.native.show();minimize(false);}});}}, {once:true});
    void ctx.native.callWindowReady(WHOLE_STAGE_NAME,ctx.prefs.popTop?.stage===true).then(state=>{
      if(stagePop!==w||w.closed)return;
      if(!state?.ready||sharingVisuals()&&!state.protected){returnWholeStage(w,false);toast('Не удалось открыть окно звонка');return;}
      w._ready=true;popupProtection.set(WHOLE_STAGE_NAME,!!state.protected);
      changeStageButton(pin,state.top?'Открепить':'Поверх окон',!!state.top);
      closeFocusChrome();minimize(true);renderWholeStage();
    }).catch(()=>{if(stagePop===w){returnWholeStage(w,false);toast('Не удалось открыть окно звонка');}});
  }catch{returnWholeStage(w,false);toast('Не удалось подготовить окно звонка');}
}
function renderWholeStage(){
  const w=stagePop;if(!w)return;
  if(w.closed){returnWholeStage(w,true);return;}
  const p=w._stage,s=ctx.calls.s;if(!w._ready||!p||s?.phase!=='active')return;
  if(sharingVisuals()&&(!nativeWindow.exclude||popupProtection.get(WHOLE_STAGE_NAME)!==true)){returnWholeStage(w,true);return;}
  const layout=selectWorkspaceFeeds(windowLayout,presentationSources()),available=visibleWorkspaceFeeds(windowLayout,layout),self=compactSelfRole(windowLayout,layout);
  p.gallery.dataset.grid=layout.grid?'yes':'no';p.gallery.dataset.count=String(available.length);
  p.title.textContent=ctx.client.nameOf(s.peer);p.meta.textContent=s.startedAt?fmtDur(Date.now()-s.startedAt):'';
  p.empty.hidden=available.length>0;p.empty.textContent=WINDOW_ROLES.some(r=>els.srcs?.[r]&&mode(r)!=='show')?'Видео в отдельных окнах или скрыто':'Нет видео';
  for(const [role,item] of Object.entries(p.feeds)){
    const visible=available.includes(role)||self===role,focused=layout.focus===role,src=els.srcs?.[role];
    item.box.hidden=!visible;item.box.classList.toggle('stage-primary',focused);item.box.classList.toggle('compact-self',self===role);item.blank.hidden=!!src;item.box.style.order=String(focused?0:WINDOW_ROLES.indexOf(role)+1);
    const next=visible?videoOnlyStream(src,item.cache):null;
    if(next!==item.video.srcObject){item.video.srcObject=next;if(next)item.video.play().catch(()=>{});}
    applyWorkspaceTransform(item,role);
    item.video.style.objectFit=role==='screen'||role==='localScreen'?'contain':ctx.prefs.fit==='cover'?'cover':'contain';
    const t=next?.getVideoTracks()[0];item.wait.textContent=t?.muted?'Ожидаем видеопоток…':'';item.wait.hidden=!item.wait.textContent;
  }
  const chips=WINDOW_ROLES.filter(r=>els.srcs?.[r]&&mode(r)!=='show'),key=chips.map(r=>r+':'+mode(r)).join('|');
  if(p.returns.dataset.items!==key){p.returns.dataset.items=key;p.returns.replaceChildren(...chips.map(r=>{const b=stageButton(w.document,ROLE_LABELS[r]+' — вернуть','return',()=>setView(r,'show'));b.dataset.returnRole=r;return b;}));}
  p.returns.hidden=!chips.length;
  p.grid.disabled=layout.available.length<2;changeStageButton(p.grid,layout.grid?'Крупный план':'Галерея',layout.grid);
  p.members.hidden=layout.grid||layout.available.length<2;changeStageButton(p.members,windowLayout.workspaceMembers===false?'⌃ Участники':'⌄ Скрыть',windowLayout.workspaceMembers!==false);p.members.setAttribute('aria-label',windowLayout.workspaceMembers===false?'Показать остальные видео':'Скрыть остальные видео');
  changeStageButton(p.mic,s.micOn?'Микрофон вкл.':'Микрофон выкл.',!!s.micOn);changeStageButton(p.cam,s.camOn?'Камера вкл.':'Камера выкл.',!!s.camOn);
  changeStageButton(p.share,s.sharing?'Остановить показ':'Показать экран',!!s.sharing);p.share.disabled=!!ctx.calls.sharePreparing||!!ctx.calls.shareStopping;
}

// ---------- отдельные окна камер ----------
const pops={};
function tileWindowItems(who){
 if(!WINDOW_ROLES.includes(who)||!els.srcs?.[who])return [];
 return [{sep:true},{head:ROLE_LABELS[who]},
  {label:'В отдельном окне',fn:()=>setView(who,'pop')},
  {label:'Свернуть в плашку',fn:()=>setView(who,'min')},
  {label:'Скрыть видео',fn:()=>setView(who,'off')}];
}
function setView(who,next){
 if(!WINDOW_ROLES.includes(who)||ctx.calls.s?.phase!=='active')return;
 if(next==='pop'){
   if(sharingVisuals()&&(!nativeWindow.exclude||popupProtection.get('bag-cam-'+who)===false)){toast('Отдельное окно недоступно при показе: защита от повторного захвата не подтверждена');return;}
   if(!els.srcs?.[who]){toast('Видео сейчас недоступно');return;}
   if(!openPop(who))return;
 }
 if(!changeMode(windowLayout,who,next))return;
 if(who==='local'&&next==='show')selfHidden=false;
 if(next!=='pop')closePop(who);
 refreshVideos();
}
function openPop(who){
 if(pops[who]&&!pops[who].closed){ctx.native.focusCallWindow('bag-cam-'+who).catch(()=>{});return true;}
 popupProtection.delete('bag-cam-'+who);
 const w=window.open('about:blank','bag-cam-'+who,who==='screen'||who==='localScreen'?'width=760,height=480':'width=450,height=290');
 if(!w){toast('Не удалось открыть отдельное окно');return false;}
 try{
  w.document.title='BAG — '+ROLE_LABELS[who].toLowerCase();
  w.document.body.style.cssText='margin:0;background:#000;overflow:hidden';
  const v=w.document.createElement('video');v.autoplay=true;v.defaultMuted=true;v.muted=true;v.playsInline=true;v.disablePictureInPicture=true;
  v.setAttribute('aria-label',ROLE_LABELS[who]);v.style.cssText='display:block;width:100vw;height:100vh;object-fit:contain;background:#000';
  const toolbar=w.document.createElement('div');
  toolbar.style.cssText='position:fixed;top:8px;right:8px;display:flex;gap:5px;z-index:2;font:12px system-ui';
  const button=(label,fn)=>{const b=w.document.createElement('button');b.textContent=label;b.setAttribute('aria-label',label);b.style.cssText='border:1px solid #ffffff50;border-radius:8px;padding:7px;color:#fff;background:#111d;cursor:pointer';b.onclick=fn;return b;};
  const on=()=>ctx.prefs.popTop?.[who]===true;
  const pin=button(on()?'Открепить':'Поверх окон',()=>void setPopTop(who,w,!on()));w._pin=pin;
  pin.setAttribute('aria-pressed',String(on()));toolbar.append(pin,button('Вернуть',()=>setView(who,'show')));
  w.document.body.append(v,toolbar);w._v=v;w._cache={};pops[who]=w;
  w.document.addEventListener('contextmenu',popMenu(who,w));
  w.document.addEventListener('keydown',e=>{if(e.key==='Escape'){if(openMenu)closeMenu();else setView(who,'show');}});
  w.addEventListener('pagehide',()=>{if(pops[who]===w){delete pops[who];changeMode(windowLayout,who,'show');queueMicrotask(refreshVideos);}}, {once:true});
  w._ready=false;
  void ctx.native.callWindowReady('bag-cam-'+who,on()).then(state=>{
    if(pops[who]!==w||w.closed)return;
    if(!state?.ready){closePop(who);changeMode(windowLayout,who,'show');refreshVideos();toast('Не удалось открыть отдельное окно');return;}
    w._ready=true;popupProtection.set('bag-cam-'+who,!!state.protected);paintPopPin(w,state.top);refreshVideos();
  }).catch(()=>{if(pops[who]===w){closePop(who);changeMode(windowLayout,who,'show');refreshVideos();}});
  return true;
 }catch{try{w.close();}catch{}toast('Не удалось открыть окно видео');return false;}
}
function paintPopPin(w,on){
  if(!w?._pin)return;const label=on?'Открепить':'Поверх окон';
  w._pin.textContent=label;w._pin.setAttribute('aria-label',label);w._pin.setAttribute('aria-pressed',String(!!on));
}
async function setPopTop(who,w,on){
  if(pops[who]!==w||w.closed)return;
  try{const state=await ctx.native.popTop('bag-cam-'+who,!!on);if(pops[who]!==w||w.closed)return;
    if(!state?.ready){toast('Окно ещё открывается');return;}
    ctx.prefs.popTop={...(ctx.prefs.popTop||{}),[who]:!!state.top};savePrefs();paintPopPin(w,state.top);
  }catch{toast('Не удалось закрепить окно');}
}
function closePop(who){
 const w=pops[who];delete pops[who];
 if(w&&!w.closed)try{if(w._v)w._v.srcObject=null;if(openMenu?.ownerDocument===w.document)closeMenu();w.close();}catch{}
}
function updatePops(){
 for(const who of Object.keys(pops)){
   const w=pops[who];
   if(w.closed){delete pops[who];changeMode(windowLayout,who,'show');setTimeout(refreshVideos,0);continue;}
   if(sharingVisuals()&&(!nativeWindow.exclude||popupProtection.get('bag-cam-'+who)===false)){
     closePop(who);changeMode(windowLayout,who,'show');setTimeout(refreshVideos,0);continue;
   }
   // Screen/camera source ended: return the tile. No orphan view and no auto-open
   // on the next track or call. Muting an existing live track does not stop it.
   const src=videoOnlyStream(els.srcs?.[who],w._cache);
   if(!src){closePop(who);changeMode(windowLayout,who,'show');setTimeout(refreshVideos,0);continue;}
   w._v.style.filter=vfxCss();w._v.style.objectFit=who==='screen'||who==='localScreen'?'contain':ctx.prefs.fit==='cover'?'cover':'contain';
   w._v.style.transform=who==='local'&&ctx.prefs.mirror!==false?'scaleX(-1)':'';
   if(w._v.srcObject!==src){w._v.srcObject=src;w._v.play().catch(()=>{});}
 }
}
function closeAutoPop(){
  const w=autoPop;autoPop=null;autoTrack=null;autoStream=null;
  if(w&&!w.closed){try{if(w._v)w._v.srcObject=null;w.close();}catch{}}
}
function updateAutoPop(){
  const s=ctx.calls.s,role=selectAutoRole(windowLayout,els.srcs,pops);
  const track=role?els.srcs[role]?.getVideoTracks().find(t=>t.readyState==='live'):null;
  const show=!stagePop?._ready&&nativeWindow.enabled&&nativeWindow.hidden&&s?.phase==='active'&&track&&(!sharingVisuals()||nativeWindow.exclude);
  if(!show){closeAutoPop();if(!sharingVisuals())autoDenied=false;return;}
  if(autoPop?.closed){autoPop=null;autoTrack=null;autoStream=null;}
  if(!autoPop&&!autoDenied){
    popupProtection.delete('bag-cam-auto');
    const w=window.open('about:blank','bag-cam-auto','width=360,height=226');
    if(!w){autoDenied=true;return;}
    autoPop=w;
    w.document.title='BAG — видео собеседника';
    w.document.body.style.cssText='margin:0;overflow:hidden;background:#000;user-select:none';
    const v=w.document.createElement('video');
    v.autoplay=true;v.muted=true;v.playsInline=true;v.disablePictureInPicture=true;
    v.style.cssText='display:block;width:100vw;height:100vh;object-fit:contain;background:#000;cursor:move';
    v.setAttribute('aria-label','Видео собеседника. Перетащите окно. Настройки по правой кнопке мыши.');
    v.setAttribute('tabindex','0');w.document.body.append(v);w._v=v;
    let drag=null,queued=false,point=null;
    v.addEventListener('pointerdown',e=>{if(e.button!==0)return;drag={x:e.screenX-w.screenX,y:e.screenY-w.screenY};v.setPointerCapture(e.pointerId);});
    v.addEventListener('pointermove',e=>{if(!drag)return;point=[e.screenX-drag.x,e.screenY-drag.y];if(!queued){queued=true;w.requestAnimationFrame(()=>{queued=false;if(point&&autoPop===w)ctx.native.moveCallPip(...point).catch(()=>{});});}});
    void ctx.native.callWindowReady('bag-cam-auto',true).then(state=>{if(autoPop!==w||w.closed)return;if(!state?.ready){autoDenied=true;closeAutoPop();}else popupProtection.set('bag-cam-auto',!!state.protected);}).catch(()=>{if(autoPop===w){autoDenied=true;closeAutoPop();}});
    const stop=()=>{drag=null;};v.addEventListener('pointerup',stop);v.addEventListener('pointercancel',stop);v.addEventListener('lostpointercapture',stop);
  }
  const w=autoPop;if(!w||w.closed)return;
  if(sharingVisuals()&&popupProtection.get('bag-cam-auto')===false){autoDenied=true;closeAutoPop();return;}
  w._v.style.objectFit=ctx.prefs.autoPipFit==='cover'?'cover':'contain';
  if(autoTrack!==track){autoTrack=track;autoStream=new MediaStream([track]);w._v.srcObject=autoStream;w._v.play().catch(()=>{});}
}
function closeAllPops() { Object.keys(pops).forEach(closePop);closeAutoPop(); }

// ---------- вид камер (тонкая настройка) ----------
let viewBox = null;
function toggleViewPanel() {
  if (viewBox) { viewBox.remove(); viewBox = null; return; }
  const vm = windowLayout.modes;
  const sel = (label, opts, cur, fn) => h('label', { class: 'field' }, h('span', null, label), h('select', { class: 'inp', onchange: (e) => fn(e.target.value) }, opts.map(([v, l]) => h('option', { value: v, selected: cur === v }, l))));
  const upd = (k) => (v) => { ctx.prefs[k] = v; savePrefs(); refreshVideos(); };
  viewBox = h('div', { class: 'pop viewpop' }, h('b', null, 'Вид камер'),
    ...WINDOW_ROLES.map(who=>sel(ROLE_LABELS[who],[['show','В окне звонка'],['min','Свернуть в плашку'],['pop','В отдельном окне'],['off','Скрыть']],vm[who],v=>setView(who,v))),
    sel('Размер моего окна', [['S', 'Маленький'], ['M', 'Средний'], ['L', 'Большой']], ctx.prefs.pipSize || 'M', upd('pipSize')),
    sel('Положение моего окна', [['br', 'Справа внизу'], ['bl', 'Слева внизу'], ['tr', 'Справа вверху'], ['tl', 'Слева вверху']], ctx.prefs.pipCorner || 'br', upd('pipCorner')),
    sel('Масштаб видео собеседника', [['cover', 'Заполнить экран'], ['contain', 'Вписать целиком']], ctx.prefs.fit || 'cover', upd('fit')),
    h('p', { class: 'hint' }, 'Двойной щелчок по видео сбрасывает приближение; колесо мыши приближает показ экрана.'));
  overlay.querySelector('.stage').append(viewBox);
}

// ---------- чат во время звонка ----------
// левая колонка (чаты, настройки) сжимается до аватарок, на её месте открывается обычный полноценный чат, звонок уходит вправо
let chatOn = false, chatWasOn = false, chatUnread = 0;
function updateChatBadge() { if (els.chatB) els.chatB.dataset.n = chatUnread ? String(chatUnread) : ''; }
function setChat(on) {
  if(on&&focusEngaged){focusChatRestore=false;if(!focusPending)toggleVideoFocus(false).then(()=>{if(!focusEngaged)setChat(true);});return;}
  on = !!on && !!overlay && !!ctx.calls.s;
  if (on && document.fullscreenElement) document.exitFullscreen().catch(() => {});
  chatOn = on; overlay?.classList.toggle('with-chat', on); els.chatB?.classList.toggle('active', on);
  if (on) { chatUnread = 0; updateChatBadge(); }
  ctx.setCallChat?.(on, ctx.calls.s?.peer);
}
function toggleChat() { if(ctx.focusDetachedCallChat?.(ctx.calls.s?.peer)){chatUnread=0;updateChatBadge();return;}setChat(!chatOn); }

function ctlBtn(name, title, onclick, cls = '') { const b = h('button', { class: 'cbtn ' + cls, title, 'aria-label':title, onclick }, ico(name)); return b; }

function render(s) {
  setFocusCallActive(s?.phase==='active');
  clearInterval(timer);
  if (!s) { cleanupExtras(); overlay?.remove(); overlay = null; incoming?.remove(); incoming = null; popEl = null; document.querySelector('.callbar')?.remove(); return; }
  const c = ctx.client;
  if (s.incoming && s.phase === 'ringing') {
    overlay?.remove(); overlay = null; incoming?.remove();
    const known = c.state.contacts.some((x) => x.id === s.peer);
    const hist = c.state.messages[s.peer] || [];
    const stranger = known ? null : h('div', { class: 'stranger' },
      h('b', null, 'Нет в ваших контактах'), h('div', { class: 'hint sel' }, 'ID: @' + s.peer),
      h('div', { class: 'hint' }, hist.length ? `Раньше: сообщений ${hist.length}, первое — ${fmtWhen(hist[0].time)}` : 'Раньше не писал(а) вам'),
      h('button', { class: 'btn', onclick: () => { c.ensureContact(s.peer, s.peer); c.state.chats[s.peer] ||= { unread: 0, lastTime: 0 }; c.changed(); c.lookup?.(s.peer); toast('Добавлен в контакты'); render(ctx.calls.s); } }, 'Добавить в контакты'));
    incoming = h('div', { class: 'incoming' }, h('div', { class: 'row inc-h' }, avatar(s.peer, c.nameOf(s.peer), 48), h('div', null, h('b', null, c.nameOf(s.peer)), h('div', { class: 'hint' }, s.video ? 'Входящий видеозвонок…' : 'Входящий звонок…'))), stranger,
      h('div', { class: 'row' }, h('button', { class: 'btn danger', onclick: () => ctx.calls.decline() }, 'Отклонить'), h('button', { class: 'btn primary', onclick: () => { ctx.calls.accept(); ctx.native.show(); } }, s.video ? 'Ответить (видео)' : 'Ответить')));
    document.body.append(incoming); return;
  }
  incoming?.remove(); incoming = null;
  if (!overlay) build(s);
  update(s);
  timer = setInterval(() => update(ctx.calls.s), 1000);
}

function callShortcut(e,w=null){
 if(!workspaceLayout()||!ctx.calls.s||ctx.calls.s.phase!=='active'||e.repeat||!e.ctrlKey||!e.shiftKey||e.altKey||e.defaultPrevented)return;
 const doc=w?.document||document;
 if(doc.querySelector('.ov,.cm,.moremenu,.pop')||e.target?.closest?.('input,textarea,select,[contenteditable]')||doc.activeElement?.closest?.('input,textarea,select,[contenteditable]'))return;
 if(!w&&overlay?.classList.contains('min'))return;
 if(e.code==='KeyM')ctx.calls.toggleMic();
 else if(e.code==='KeyG'){windowLayout.workspaceGrid=!windowLayout.workspaceGrid;refreshVideos();}
 else if(e.code==='KeyF'){if(w)void stageFullscreen(w);else void toggleVideoFocus();}
 else if(e.code==='KeyS'){if(w)stageScreenShare(w,!!ctx.calls.s.sharing);else void onShare(!!ctx.calls.s.sharing);}
 else return;
 e.preventDefault();e.stopPropagation();
}
function build(s) {
  const c = ctx.client, calls = ctx.calls;
  const remote = h('video', { class: 'remote', autoplay: true, playsInline: true, muted: true, role:'button',tabIndex:0,'aria-label':'Нажмите для полноэкранного просмотра' });
  const local = h('video', { autoplay: true, playsInline: true, muted: true });
  els.remote = remote; els.local = local;
  els.title = h('b'); els.sub = h('span', { style: { opacity: '.8', marginLeft: '10px' } });
  els.who = h('div', { class: 'who' }, h('div', null, avatar(s.peer, c.nameOf(s.peer), 120), h('h2', null, c.nameOf(s.peer)), els.status = h('p')));
  els.pipLbl = h('div', { class: 'lbl' }, 'Вы показываете экран');
  els.mainLbl=h('div',{class:'feed-label',style:{display:'none'}});
  els.pip = h('div',{class:'pip',title:'Нажмите, чтобы поменять местами',role:'button',tabIndex:0,onclick:swapFeeds,onkeydown:e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();e.stopPropagation();swapFeeds();}}},local,els.pipLbl);
  els.selfVideo=h('video',{autoplay:true,playsInline:true,muted:true,'aria-label':'Моя камера'});
  els.selfPip=h('div',{class:'self-pip',style:{display:'none'}},els.selfVideo,h('span',{class:'self-label'},'Я'),h('button',{class:'self-close',title:'Скрыть своё видео (камера останется включённой)','aria-label':'Скрыть своё видео',onclick:e=>{e.stopPropagation();selfHidden=true;refreshVideos();}},'×'));
  els.mainTools=tileTools(()=>windowRole(overlay?.dataset.mainRole));els.mainTools.classList.add('main-tile-tools');
  els.pipTools=tileTools(()=>windowRole(overlay?.dataset.secondaryRole));els.pip.append(els.pipTools);
  els.selfTools=tileTools(()=> 'local');els.selfPip.append(els.selfTools);
  els.windowChips=h('div',{class:'window-chips','aria-label':'Свёрнутые и отдельные видео',style:{display:'none'}});
  els.workspaceFull=h('button',{class:'ibtn workspace-full',style:{color:'#fff'},title:'Во весь экран','aria-label':'Во весь экран',onclick:()=>toggleVideoFocus()},ico('full'));
  els.membersBtn=h('button',{class:'ibtn workspace-members',type:'button',title:'Скрыть остальные видео','aria-label':'Скрыть остальные видео',hidden:true,onclick:toggleWorkspaceMembers},ico('video'));
  els.wholeStageBtn=h('button',{class:'ibtn workspace-popout',type:'button',title:'Звонок в отдельном окне','aria-label':'Звонок в отдельном окне',onclick:openWholeStage},'↗');
  els.gridBtn=h('button',{class:'ibtn grid-b',style:{color:'#fff'},title:'Сетка видео','aria-label':'Сетка видео','aria-pressed':'false',onclick:toggleGrid},ico('layout'));
  els.workspaceStage=buildWorkspaceStage();
  els.shareStatus = h('div', null, '● Вы показываете экран');
  els.shareLevel = h('span', null, '100%');
  els.shareRange = h('input', { type: 'range', min: 0, max: 100, step: 1, value: ctx.prefs.shareSendVolume ?? 100, 'aria-label': 'Громкость звука экрана', style: { width: '110px', verticalAlign: 'middle' }, oninput: e => {
    const v = Number(e.target.value); ctx.calls.setShareAudioVolume(v); ctx.prefs.shareSendVolume = v; savePrefs(); els.shareLevel.textContent = v + '%';
  }});
  els.shareBadge = h('div', { class: 'share-badge' }, els.shareStatus, h('label', null, 'Громкость звука экрана ', els.shareRange, ' ', els.shareLevel));
  els.mic = ctlBtn('mic', 'Микрофон', () => calls.toggleMic());
  els.cam = ctlBtn('video', 'Камера', () => calls.toggleCam().catch(() => toast('Камера недоступна')));
  els.chatB = h('button', { class: 'cbtn chatb', title: 'Чат', onclick: toggleChat }, ico('chat'));
  els.more = ctlBtn('gear', 'Ещё', toggleMore, 'more');
  els.directShare=ctlBtn('screen','Показать экран',onShare,'workspace-share');els.directShare.setAttribute('aria-label','Показать экран');
  els.directSettings=h('button',{type:'button',class:'cbtn workspace-devices',title:'Настройки микрофона и звука','aria-label':'Настройки микрофона и звука',onclick:e=>void stageDeviceMenu(window,e.currentTarget,'audio')},'⌄');
  els.cameraSettings=h('button',{type:'button',class:'cbtn workspace-camera-devices','aria-label':'Настройки камеры',title:'Настройки камеры',onclick:e=>void stageDeviceMenu(window,e.currentTarget,'cam')},'⌄');
  els.directVolume=ctlBtn('volume','Громкость',e=>{const r=e.currentTarget.getBoundingClientRect();cmenu(document,r.left,r.top-190,volItems());},'workspace-volume');
  els.sidebarCall=h('button',{class:'workspace-call-status',type:'button',title:'Активный звонок — открыть чат',onclick:()=>{if(stagePop?._ready)overlay?.classList.remove('stage-detached-main');else minimize(true);ctx.openChatById?.(ctx.calls.s?.peer);}},h('span',{class:'live-dot'},'●'),h('span',{class:'status-text'},'Звонок подключён'),h('span',{class:'status-duration'},''));
  els.stageDetached=h('div',{class:'stage-detached',hidden:true},'Звонок в отдельном окне',h('button',{onclick:()=>stagePop&&returnWholeStage(stagePop,true)},'Вернуть в BAG'));

  // остальные действия — в меню шестерёнки слева от кнопок
  const mi = (key, icon, label, fn) => { const b = h('button', { class: 'mi', title: label, onclick: () => { closeMore(); fn(); } }, h('span', { class: 'ic' }, ico(icon)), h('span', { class: 'lb' }, label)); els[key] = b; return b; };
  els.menuItems = [
    mi('share', 'screen', 'Показать экран', onShare),
    mi('vol', 'volume', 'Громкость и звук', () => { const r = els.more.getBoundingClientRect(); cmenu(document, r.left, Math.max(8, r.top - 190), volItems()); }),
    mi('rec', 'record', 'Записать звонок', toggleRec),
    mi('snap', 'camera', 'Снимок экрана звонка', snapshot),
    mi('stat', 'signal', 'Качество связи', toggleStats),
    mi('full', 'full', 'Во весь экран', () => { if (document.fullscreenElement) document.exitFullscreen(); else overlay.requestFullscreen().catch(() => {}); }),
    mi('viewB', 'layout', 'Вид камер и окон', toggleViewPanel),
    mi('wholeStage','layout','Звонок в отдельном окне',openWholeStage),
    mi('detachedChat','chat','Чат в отдельном окне',()=>{if(ctx.openDetachedCallChat?.(ctx.calls.s?.peer)){if(chatOn)setChat(false);chatUnread=0;updateChatBadge();}else toast('Не удалось открыть отдельный чат');}),
    mi('settings', 'sliders', 'Устройства (микрофон, динамики, камера)', togglePop),
    mi('imgB', 'sun', 'Изображение: яркость, контраст, масштаб', () => { const r = els.more.getBoundingClientRect(); cmenu(document, r.left, Math.max(8, r.top - 330), [...imageItems(), { sep: true }, { head: 'Масштаб' }, ...fitItems()]); }),
  ];
  els.ptt = h('div', { class: 'pttbadge', style: { display: 'none' } }, 'Удерживайте пробел, чтобы говорить');
  const hang = ctlBtn('hang', 'Завершить', () => calls.hangUp(), 'hang');
  const minb = h('button', { class: 'ibtn', style: { color: '#fff' }, title: 'Свернуть (Esc)', onclick: () => minimize(true) }, ico('min'));
  overlay = h('div', { class: 'call' },
    h('div', { class: 'top' }, h('div', null, els.title, els.sub), h('div',{class:'call-top-actions'},els.gridBtn,els.wholeStageBtn,els.workspaceFull,minb)),
    h('div', { class: 'stage' }, remote, els.who, els.mainLbl, els.mainTools, els.windowChips, els.pip, els.selfPip, els.workspaceStage, els.membersBtn, els.stageDetached, els.shareBadge, els.ptt),
    h('div', { class: 'ctl' }, els.more, els.mic, els.directSettings, els.cam, els.cameraSettings, els.directShare, ctx.prefs.callChat === 'off' ? null : els.chatB, hang, els.directVolume));
  remote.addEventListener('contextmenu', remoteMenu);
  let focusClick=null,focusDown=null,focusDragged=false;
  remote.addEventListener('pointerdown',e=>{if(e.button===0){focusDown=[e.clientX,e.clientY];focusDragged=false;}});
  remote.addEventListener('pointermove',e=>{if(focusDown&&e.buttons&1&&Math.hypot(e.clientX-focusDown[0],e.clientY-focusDown[1])>6)focusDragged=true;});
  remote.addEventListener('click',e=>{clearTimeout(focusClick);if(e.button!==0||e.detail>1||focusDragged)return;focusClick=setTimeout(()=>{if(overlay&&els.remote===remote)toggleVideoFocus();},180);});
  remote.addEventListener('dblclick',()=>clearTimeout(focusClick));
  remote.addEventListener('keydown',e=>{if(e.key===' '&&ctx.prefs.ptt)return;if(e.key==='Enter'||e.key===' '){e.preventDefault();e.stopPropagation();toggleVideoFocus();}});
  els.pip.addEventListener('contextmenu', localMenu);
  els.shareBadge.addEventListener('contextmenu', shareMenu);
  els.who.addEventListener('contextmenu', remoteMenu); els.who.style.pointerEvents = 'auto';
  [remote, local].forEach((v) => { v.addEventListener('loadedmetadata', fitPip); v.addEventListener('resize', fitPip); });
  // приближение чужого экрана колесом, перемещение — перетаскиванием, сброс — двойным щелчком
  let z = 1, ox = 0, oy = 0, drag = null;
  const tf = () => {
    // A double-click used to force reflection of the swapped local camera,
    // even when the user had disabled mirror. Keep zoom limited to a shared screen.
    if (!overlay || els.remote !== remote) return;
    remote.style.transform = callVideoTransform({
      localCamera: overlay.dataset.mainRole==='self',
      mirrorSelf: ctx.prefs.mirror !== false,
      sharing: overlay.classList.contains('sharing-view'),
      zoom: z, x: ox, y: oy,
    });
  };
  remote.addEventListener('wheel', (e) => { if (!overlay.classList.contains('sharing-view')) return; e.preventDefault(); z = Math.min(6, Math.max(1, z * (e.deltaY < 0 ? 1.15 : 1 / 1.15))); if (z === 1) ox = oy = 0; tf(); }, { passive: false });
  remote.addEventListener('dblclick', () => { z = 1; ox = oy = 0; tf(); });
  remote.addEventListener('mousedown', (e) => { if (z > 1&&overlay?.dataset.mainRole==='screen') drag = [e.clientX - ox, e.clientY - oy]; });
  callUiAbort?.abort();callUiAbort=new AbortController();
  document.addEventListener('keydown',callShortcut,{signal:callUiAbort.signal});
  document.addEventListener('click',e=>{if(!workspaceLayout()||!overlay||overlay.classList.contains('focus-video'))return;if(e.target.closest('.side .chat-i,.workspace-rail button')){if(stagePop?._ready)overlay.classList.remove('stage-detached-main');else if(!overlay.classList.contains('min')&&!chatOn)minimize(true);}}, {capture:true,signal:callUiAbort.signal});
  window.addEventListener('mousemove', (e) => { if (drag) { ox = e.clientX - drag[0]; oy = e.clientY - drag[1]; tf(); } },{signal:callUiAbort.signal});
  window.addEventListener('mouseup', () => { drag = null; },{signal:callUiAbort.signal});
  document.body.append(overlay);overlay.append(els.sidebarCall);installIdleControls(overlay);
  installFloatDrag(els.pip,()=>windowRole(overlay?.dataset.secondaryRole));installFloatDrag(els.selfPip,()=> 'local');
  els.selfPip.addEventListener('contextmenu',e=>{e.preventDefault();e.stopPropagation();cmenu(document,e.clientX,e.clientY,tileWindowItems('local'));});
  floatObserver=new ResizeObserver(placeFloatingTiles);floatObserver.observe(overlay.querySelector('.stage'));floatObserver.observe(els.pip);floatObserver.observe(els.selfPip);
  refreshVideos();
}

// ---------- громкость, запись, снимок, качество ----------
let rec = null, statBox = null, statT = null, volBox = null, moreBox = null;
let moreAbort=null;
function closeMore() { moreAbort?.abort();moreAbort=null;moreBox?.remove(); moreBox = null; }
function toggleMore() {
  if (moreBox) { closeMore(); return; }
  const s = ctx.calls.s;
  els.share.style.display = s?.phase === 'active' ? '' : 'none';
  const r = els.more.getBoundingClientRect();
  const checks=workspaceLayout()?[...viewMenuItems(),...(s?.sharing?[{label:'Сменить окно или качество трансляции',fn:()=>void onShare(true)}]:[])].map(it=>h('button',{class:'mi',role:it.check===undefined?'menuitem':'menuitemcheckbox','aria-checked':it.check===undefined?null:String(it.check),onclick:()=>{closeMore();it.fn();}},it.check===undefined?'↗':it.check?'✓':'○',' ',it.label)):[];
  moreBox = h('div', { class: 'moremenu' },checks,workspaceLayout()?h('small',{class:'call-shortcuts'},'Ctrl+Shift: M — микрофон · G — сетка · F — полный экран · S — выбор окна'):null,els.menuItems);
  overlay.append(moreBox);
  // меню растёт вверх от кнопки; в низком окне ограничиваем высоту и прокручиваем, по ширине держим внутри окна
  moreBox.style.maxHeight = Math.max(32,r.top-captionInset()-18) + 'px';
  moreBox.style.left = Math.max(8, Math.min(r.left, innerWidth - moreBox.offsetWidth - 8)) + 'px';
  moreBox.style.bottom = (innerHeight - r.top + 10) + 'px';
  moreAbort=new AbortController();const signal=moreAbort.signal;
  const off=e=>{if(moreBox&&!moreBox.contains(e.target)&&!els.more.contains(e.target))closeMore();};
  setTimeout(()=>{if(!signal.aborted)document.addEventListener('mousedown',off,{capture:true,signal});},0);
}
const stamp = () => new Date().toLocaleString('sv').replace(/[: ]/g, '-');
function toggleRec() {
  const calls = ctx.calls;
  if (rec) { try { rec.mr.stop(); } catch {} return; }
  try {
    const ac = new AudioContext(), dest = ac.createMediaStreamDestination();
    const remoteA = calls.remote.getAudioTracks()[0];
    if (remoteA) ac.createMediaStreamSource(new MediaStream([remoteA])).connect(dest);
    if (calls.mic) ac.createMediaStreamSource(new MediaStream([calls.mic])).connect(dest);
    let vt = calls.recordingVideoTrack(displayVideo()?.srcObject);
    const recordRole=vt&&calls.s?.dualVideo&&calls.s.peerSharing?calls.remoteVideoRole(vt):null;
    const lt = ctx.prefs.recSelf !== false && !calls.s?.sharing ? calls.cam?.readyState === 'live' && calls.cam : null;
    let stopMix = null;
    if (lt) {   // картинка собеседника + своя камера окошком в углу
      const mk = (t) => { const v = document.createElement('video'); v.muted = true; v.playsInline = true; v.srcObject = new MediaStream([t]); v.play().catch(() => {}); return v; };
      const rv = vt ? mk(vt) : null, lv = mk(lt), cv = document.createElement('canvas'); cv.width = 1280; cv.height = 720;
      const g = cv.getContext('2d');
      const fit = (v, x, y, w, hh) => { const r = Math.min(w / (v.videoWidth || w), hh / (v.videoHeight || hh)); const dw = (v.videoWidth || w) * r, dh = (v.videoHeight || hh) * r; g.drawImage(v, x + (w - dw) / 2, y + (hh - dh) / 2, dw, dh); };
      const iv = setInterval(() => {
        g.fillStyle = '#000'; g.fillRect(0, 0, 1280, 720);
        if (rv) { fit(rv, 0, 0, 1280, 720); fit(lv, 1280 - 340, 720 - 200, 320, 180); } else fit(lv, 0, 0, 1280, 720);
      }, 40);
      vt = cv.captureStream(25).getVideoTracks()[0]; stopMix = () => { clearInterval(iv); rv?.pause(); lv.pause(); };
    }
    const stream = new MediaStream([...dest.stream.getAudioTracks(), ...(vt ? [vt] : [])]);
    const mime = ['video/webm;codecs=vp8,opus', 'video/webm'].find((m) => MediaRecorder.isTypeSupported(m));
    const mr = new MediaRecorder(vt ? stream : new MediaStream(dest.stream.getAudioTracks()), vt && mime ? { mimeType: mime } : undefined), chunks = [];
    mr.ondataavailable = (e) => e.data.size && chunks.push(e.data);
    mr.onstop = async () => {
      rec = null; stopMix?.(); ac.close().catch(() => {}); els.rec?.classList.remove('share-on'); els.rec?.querySelector('.lb') && (els.rec.querySelector('.lb').textContent = 'Записать звонок');
      const blob = new Blob(chunks, { type: vt ? 'video/webm' : 'audio/webm' });
      if (blob.size && await ctx.native.saveFile('BAG-звонок-' + stamp() + (vt ? '.webm' : '.weba'), await blob.arrayBuffer())) toast('Запись сохранена');
    };
    mr.start(1000); rec = { mr }; els.rec.classList.add('share-on'); els.rec.querySelector('.lb').textContent = 'Остановить запись'; toast((recordRole?'Запись звонка: '+(recordRole==='screen'?'экран собеседника':'камера собеседника')+'.':'Запись звонка началась.')+' Нажмите ещё раз, чтобы остановить и сохранить');
  } catch (e) { console.error(e); toast('Не удалось начать запись'); }
}
async function snapshot() {
  const v = [displayVideo(),els.remote,els.local,...Object.values(els.workspaceFeeds||{}).map(x=>x.video)].find((x) => x?.srcObject && x.videoWidth);
  if (!v) return toast('Нет видео для снимка');
  const cv = document.createElement('canvas'); cv.width = v.videoWidth; cv.height = v.videoHeight;
  cv.getContext('2d').drawImage(v, 0, 0);
  const blob = await new Promise((r) => cv.toBlob(r, 'image/png'));
  if (blob && await ctx.native.saveFile('BAG-снимок-' + stamp() + '.png', await blob.arrayBuffer())) toast('Снимок сохранён');
}
function toggleStats() {
  if (statBox) { clearInterval(statT); statBox.remove(); statBox = null; return; }
  statBox = h('div', { class: 'pop statpop' }, 'Измеряю…');
  overlay.querySelector('.stage').append(statBox);
  const tick = async () => {
    const st = await ctx.calls.stats().catch(() => null); if (!statBox) return;
    if (!st) { statBox.textContent = 'Соединение не установлено'; return; }
    const q = st.rtt == null ? '' : st.rtt < 80 ? '🟢' : st.rtt < 200 ? '🟡' : '🔴';
    statBox.textContent = `${q} Задержка: ${st.rtt ?? '—'} мс\nПолучаю: ${st.inKbps} кбит/с · Отправляю: ${st.outKbps} кбит/с\nПотери: ${st.loss}%${st.jitter != null ? ' · джиттер ' + st.jitter + ' мс' : ''}${st.res ? '\nВидео: ' + st.res + ' · ' + st.fps + ' к/с' : ''}`;
  };
  tick(); statT = setInterval(tick, 1000);
}
function cleanupExtras() { clearInterval(speechTimer);speechTimer=null;voiceHold={remote:0,local:0};voiceActivity={remote:false,local:false};if(stagePop)returnWholeStage(stagePop,false);ctx.closeDetachedCallChat?.();callUiAbort?.abort();callUiAbort=null;floatObserver?.disconnect();floatObserver=null;windowLayout=newWindowLayout();popupProtection.clear();exitFocusForTransition();selfHidden=false;selfTrack=null;selfStream=null;prepareTicket=null;autoDenied=false;void maintainCaptureState().catch(()=>{});clearWorkspaceVideos();closeMore(); closeMenu(); els.recDone = false; closeAllPops(); chatWasOn = false; if (chatOn) setChat(false); viewBox = null; chatUnread = 0; if (rec) { try { rec.mr.stop(); } catch {} } clearInterval(statT); statBox = null; volBox = null; els.safe = null; }

function updateMiniCall(){
  const bar=document.querySelector('.callbar.workspace-callbar');if(!bar)return;
  const v=bar.querySelector('video'),status=bar.querySelector('.mini-call-status'),s=ctx.calls.s;
  const role=selectAutoRole(windowLayout,els.srcs,pops);
  const src=!stagePop?._ready&&role&&allowedInline()?videoOnlyStream(els.srcs[role],bar._cache):null;
  if(v.srcObject!==src){v.srcObject=src;if(src)v.play().catch(()=>{});}
  v.hidden=!src;
  status.textContent=stagePop?._ready?'Звонок в отдельном окне':role&&!src&&sharingVisuals()?'Предпросмотр защищён':s?.sharing?'Идёт показ экрана':'Идёт звонок';
  const mic=bar.querySelector('.mini-mic');mic.setAttribute('aria-pressed',String(!!s?.micOn));mic.textContent=s?.micOn?'Микрофон вкл.':'Микрофон выкл.';
}
function minimize(on) {
  if(!on&&stagePop){returnWholeStage(stagePop,false);ctx.native.show();}
  if(on&&(focusEngaged||focusPending)){if(focusChatRestore)chatWasOn=true;exitFocusForTransition();}
  if(on&&chatOn){chatWasOn=true;setChat(false);}else if(!on&&chatWasOn){chatWasOn=false;setTimeout(()=>overlay&&setChat(true),0);}
  overlay?.classList.toggle('min',on);
  overlay?.classList.toggle('stage-detached-main',!!(stagePop?._ready)&&on);
  const old=document.querySelector('.callbar');const video=old?.querySelector('video');if(video)video.srcObject=null;old?.remove();
  if(on&&ctx.calls.s){
    let b;
    if(workspaceLayout()){
      const v=h('video',{muted:true,autoplay:true,playsInline:true,hidden:true,'aria-label':'Видео собеседника'});v.defaultMuted=true;
      const button=(label,cls,fn)=>h('button',{type:'button',class:cls,title:label,onclick:e=>{e.stopPropagation();fn();}},label);
      const status=h('span',{class:'mini-call-status'},'Идёт звонок');
      b=h('section',{class:'callbar workspace-callbar','aria-label':'Активный звонок'},
        v,h('div',{class:'mini-call-meta'},h('b',null,ctx.client.nameOf(ctx.calls.s.peer)),status,h('span',{class:'mini-call-duration'},'')),
        h('div',{class:'mini-call-actions'},button('Открыть','mini-open',()=>minimize(false)),button('Микрофон','mini-mic',()=>ctx.calls.toggleMic()),button('Завершить','mini-end',()=>ctx.calls.hangUp())));
      b._cache={};
    }else b=h('div',{class:'callbar',onclick:()=>minimize(false)},h('span',null,'Идёт звонок — нажмите, чтобы вернуться'),h('span',null,''));
    document.body.append(b);b.dataset.t='1';
  }
  refreshVideos();updateMiniCall();
}

function update(s) {
  if (!s || !overlay) return;
  if(s.phase==='active'&&!speechTimer){speechTimer=setInterval(()=>{if(workspaceLayout()||stagePop)void pollVoiceActivity();else if(voiceActivity.remote||voiceActivity.local){voiceActivity={remote:false,local:false};voiceHold={remote:0,local:0};els.setVolume();}},350);}
  void maintainCaptureState().catch(()=>{});
  const c = ctx.client;
  els.title.textContent = c.nameOf(s.peer);
  const dur = s.startedAt ? fmtDur(Date.now() - s.startedAt) : '';
  const route = s.route === 'relay' ? ' · через сервер' : s.route === 'direct' ? ' · напрямую' : '';
  els.sub.textContent = (s.phase === 'ringing' ? 'вызов…' : s.phase === 'connecting' ? 'соединение…' : dur + route) + (s.enc ? ' · кадры зашифрованы' : (ctx.prefs.xenc === 'off' ? '' : (s.phase === 'active' ? ' · кадры не шифруются' : ''))) + (els.safe ? ' · 🔒 ' + els.safe : '');
  if (s.phase === 'active' && els.safe == null) { els.safe='';const pc=ctx.calls.pc;ctx.calls.safetyCode().then(code=>{if(ctx.calls.pc===pc&&overlay)els.safe=code||null;}).catch(()=>{if(ctx.calls.pc===pc&&overlay)els.safe=null;}); }
  if (ctx.prefs.autoRec && s.phase === 'active' && !els.recDone && !rec) { els.recDone = true; toggleRec(); }
  if (els.ptt) els.ptt.style.display = ctx.prefs.ptt && s.phase === 'active' ? 'block' : 'none';
  els.status.textContent = s.phase === 'ringing' ? 'Вызываем…' : s.phase === 'connecting' ? 'Соединяем…' : s.peerSharing ? '' : 'Нет видео';
  els.mic.className = 'cbtn ' + (s.micOn ? 'on' : 'off'); els.mic.replaceChildren(ico(s.micOn ? 'mic' : 'micOff'));els.mic.setAttribute('aria-pressed',String(!!s.micOn));
  els.cam.className = 'cbtn ' + (s.camOn ? 'on' : 'off'); els.cam.replaceChildren(ico(s.camOn ? 'video' : 'videoOff'));els.cam.setAttribute('aria-pressed',String(!!s.camOn));
  els.share.className = 'mi' + (s.sharing ? ' share-on' : ''); els.share.title = s.sharing ? 'Остановить показ экрана' : 'Показать экран';
  els.share.querySelector('.lb').textContent = els.share.title;
  els.share.style.display = s.phase === 'active' ? '' : 'none';
  els.wholeStageBtn.disabled=s.phase!=='active';
  els.directShare.className='cbtn workspace-share'+(s.sharing?' share-on':'');els.directShare.title=s.sharing?'Остановить показ экрана':'Показать экран';
  els.directShare.setAttribute('aria-label',els.directShare.title);els.directShare.setAttribute('aria-pressed',String(!!s.sharing));els.directShare.disabled=s.phase!=='active'||!!ctx.calls.sharePreparing||!!ctx.calls.shareStopping;
  els.shareBadge.style.display = s.sharing ? 'block' : 'none';
  els.shareStatus.textContent = '● Вы показываете экран' + (s.shareAudio ? ' со звуком' : ' без звука');
  els.shareRange.disabled = !s.shareAudio;
  els.shareRange.value = ctx.prefs.shareSendVolume ?? 100;
  els.shareLevel.textContent = s.shareAudio ? els.shareRange.value + '%' : 'недоступно';
  if(els.sidebarCall){els.sidebarCall.hidden=s.phase!=='active';els.sidebarCall.querySelector('.status-duration').textContent=dur;}
  const bar=document.querySelector('.callbar .mini-call-duration,.callbar:not(.workspace-callbar) span:last-child');if(bar)bar.textContent=dur;
  refreshVideos();
}

async function onShare(switching=false) {
  const calls=ctx.calls,pc=calls.pc;switching=switching===true;
  if(calls.s?.sharing&&!switching){await calls.stopShare();return;}
  if(calls.sharePreparing||calls.shareStopping||sharePickerOpen||calls.s?.phase!=='active')return;
  sharePickerOpen=true;
  try{
    if(switching&&!await checkShareSwitch())return;
    if(calls.pc!==pc||calls.s?.phase!=='active')return;
    const pick=await pickScreen({switching,switchGuard:switching?()=>calls.pc===pc&&calls.s?.phase==='active'?checkShareSwitch():false:null});if(!pick||calls.pc!==pc||calls.s?.phase!=='active')return;
    if(switching&&calls.s.sharing)await calls.stopShare();
    if(calls.pc!==pc||calls.s?.phase!=='active'||calls.s.sharing)return;
    if(!await calls.startShare(pick))toast('Не удалось начать показ экрана; звонок продолжается');
  }catch(e){console.error(e);toast('Не удалось начать показ экрана');}
  finally{sharePickerOpen=false;}
}

async function togglePop() {
  if (popEl) { popEl.remove(); popEl = null; return; }
  const list = await navigator.mediaDevices.enumerateDevices();
  const sel = (label, kind, key, fn) => h('label', { class: 'field' }, h('span', null, label), h('select', { class: 'inp', onchange: (e) => { ctx.prefs[key] = e.target.value; savePrefs(); fn?.(e.target.value); } },
    h('option', { value: '' }, key==='cam'?'По умолчанию':'Автоматически (гарнитура)'), key!=='cam'?h('option',{value:'default',selected:ctx.prefs[key]==='default'},'Системное по умолчанию'):null, list.filter((d) => d.kind === kind && d.deviceId && d.deviceId !== 'default' && d.deviceId !== 'communications').map((d, i) => h('option', { value: d.deviceId, selected: ctx.prefs[key] === d.deviceId }, d.label || label + ' ' + (i + 1)))));
  popEl = h('div', { class: 'pop' }, sel('Микрофон', 'audioinput', 'mic', (v) => ctx.calls.switchMic(v).catch(() => toast('Не удалось переключить'))), sel('Динамики', 'audiooutput', 'spk', () => window.dispatchEvent(new Event('bag-sink'))), sel('Камера', 'videoinput', 'cam', (v) => ctx.calls.switchCam(v)));
  overlay.querySelector('.stage').append(popEl);
}
