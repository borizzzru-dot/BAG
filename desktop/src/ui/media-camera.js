import {h,clear} from './util.js';
import {ctx,toast} from './ctx.js';
import {openMediaOverlay,mediaButton} from './media-ui.js';
import {stageMediaFiles} from './media-send.js';
import {squareCrop,recorderMime,CIRCLE_MAX_SECONDS,CIRCLE_MAX_BYTES} from '../core/media-policy.js';

const stopTracks=stream=>stream?.getTracks().forEach(t=>{try{t.stop();}catch{}});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
export function paintFrame(canvas,video,{square=false,mirror=false}={}){
  if(!video.videoWidth||!video.videoHeight)return false;
  const crop=square?squareCrop(video.videoWidth,video.videoHeight):{sx:0,sy:0,sw:video.videoWidth,sh:video.videoHeight};
  if(!crop)return false;
  const g=canvas.getContext('2d',{alpha:false});
  if(!g)return false;
  g.save();g.setTransform(1,0,0,1,0,0);g.clearRect(0,0,canvas.width,canvas.height);
  if(mirror){g.translate(canvas.width,0);g.scale(-1,1);}
  g.drawImage(video,crop.sx,crop.sy,crop.sw,crop.sh,0,0,canvas.width,canvas.height);g.restore();
  return true;
}
/** Camera starts only from explicit user's camera action. Video circle uses
 * a square canvas for both seen frame and recorded output, no extra mirror
 * in playback, so a mirror preference can't invert the sent result twice. */
export function captureDesktopMedia({peer,kind='photo',reply='',onSent=()=>{}}={}){
  const client=ctx.client;
  if(!client||ctx.openChat!==peer)return;
  if(ctx.calls?.busy){toast('Во время звонка запись недоступна');return;}
  if(!navigator.mediaDevices?.getUserMedia){toast('Камера недоступна в этой версии');return;}
  const circle=kind==='vnote';
  let stopped=false, generation=0, camera=null, mic=null, canvasStream=null, recorder=null, animation=0, tick=0, mirror=false;
  let chunks=[],bytes=0,recordStart=0,phase='loading',locked=false,holdId=null,holdY=0,pendingFinish=false,discard=false;
  const source=h('video',{muted:true,autoplay:true,playsInline:true,class:'bag-camera-source'});
  const canvas=h('canvas',{width:circle?360:640,height:circle?360:480,class:'bag-camera-canvas'+(circle?' round':'')});
  const stage=h('div',{class:'bag-camera-stage'+(circle?' round':'')},circle?canvas:source);
  // Camera source remains attached while the canvas paints, but not visible
  // and never audibly monitors the microphone.
  if(circle)stage.append(source);
  const select=h('select',{'aria-label':'Камера',disabled:true,onchange:()=>openCamera(select.value)});
  const mirrorSwitch=h('input',{type:'checkbox',onchange:()=>{mirror=mirrorSwitch.checked;if(!circle)source.style.transform=mirror?'scaleX(-1)':'';}});
  const mirrorLabel=h('label',{class:'bag-camera-mirror'},mirrorSwitch,' Зеркальное отображение');
  const status=h('p',{class:'bag-camera-status',role:'status'},'Открываю камеру…');
  const timer=h('b',{class:'bag-camera-timer'},'0:00');
  const cancel=mediaButton('Отменить запись','Отмена',()=>overlay.close('cancel'));
  const snap=mediaButton('Сделать фото','Сделать фото',takePhoto,'primary');
  const start=mediaButton('Начать запись без удержания','Начать запись',()=>startRecord(true),'primary');
  const hold=mediaButton('Удерживать для записи','Удерживать',()=>{},'');
  const lock=mediaButton('Закрепить запись','Закрепить',()=>{locked=true;refresh();});
  const done=mediaButton('Готово','Готово',()=>finishRecord(false),'primary');
  const header=h('header',{class:'bag-stage-header'},h('b',null,circle?'Видеокружок':'Камера'),mediaButton('Закрыть камеру','×',()=>overlay.close('close')));
  const body=h('div',{class:'bag-camera-content'},header,h('div',{class:'bag-camera-options'},select,mirrorLabel),stage,h('div',{class:'bag-camera-indicator'},timer,status),h('footer',null,cancel,circle?[hold,start,lock,done]:snap));
  const overlay=openMediaOverlay('camera',circle?'Запись видеокружка':'Сделать фото',body,{
    className:'bag-camera-shell',
    onClose:()=>{stopped=true;generation++;discard=true;cleanup();document.removeEventListener('visibilitychange',visibility);},
  });
  if(!overlay)return;
  function visibility(){if(document.hidden)overlay.close('hidden');}
  document.addEventListener('visibilitychange',visibility);
  function cleanup(){
    clearInterval(tick);tick=0;cancelAnimationFrame(animation);animation=0;
    if(recorder&&recorder.state!=='inactive'){try{recorder.stop();}catch{}}
    recorder=null;stopTracks(mic);mic=null;stopTracks(canvasStream);canvasStream=null;stopTracks(camera);camera=null;
    source.pause();source.srcObject=null;chunks=[];bytes=0;
  }
  function refresh(){
    const ready=phase==='ready',starting=phase==='starting',recording=phase==='recording',finishing=phase==='finishing';
    select.disabled=!ready;mirrorSwitch.disabled=!ready;
    timer.hidden=!circle||(!recording&&!finishing);
    snap.disabled=!ready;start.hidden=recording||finishing;start.disabled=!ready;
    hold.hidden=finishing||(recording&&locked&&holdId===null);hold.disabled=!ready&&holdId===null;
    lock.hidden=!recording||locked;done.hidden=!recording||!locked;
    cancel.disabled=false;
    if(ready)status.textContent=circle?'Запись до 60 секунд. Камера и микрофон отключатся при отмене.':'Проверьте кадр перед снимком';
    if(starting)status.textContent='Подключаю микрофон…';
    if(recording)status.textContent=locked?'Запись закреплена':'Отпустите для просмотра или смахните вверх для закрепления';
    if(finishing)status.textContent='Подготавливаю видеокружок…';
  }
  async function openCamera(deviceId=''){
    const stamp=++generation;phase='loading';refresh();status.textContent='Открываю камеру…';
    stopTracks(camera);camera=null;source.srcObject=null;cancelAnimationFrame(animation);
    try{
      const stream=await navigator.mediaDevices.getUserMedia({video:{deviceId:deviceId?{exact:deviceId}:ctx.prefs?.cam?{ideal:ctx.prefs.cam}:undefined,
        width:{ideal:circle?640:1280,max:1920},height:{ideal:circle?480:720,max:1080},frameRate:{ideal:24,max:30}},audio:false});
      if(stopped||stamp!==generation||ctx.client!==client||ctx.calls?.busy){stopTracks(stream);if(!stopped)overlay.close('call');return;}
      camera=stream;source.srcObject=stream;source.muted=true;
      for(const t of stream.getVideoTracks())t.addEventListener('ended',()=>{if(!stopped&&camera===stream){status.textContent='Камера отключена';overlay.close('camera-ended');}});
      await source.play();
      for(let i=0;i<40&&!source.videoWidth;i++)await sleep(50);
      if(stopped||stamp!==generation)return;
      if(!source.videoWidth)throw new Error('Нет изображения с камеры');
      if(circle){const loop=()=>{if(stopped||stamp!==generation)return;paintFrame(canvas,source,{square:true,mirror});animation=requestAnimationFrame(loop);};loop();}
      try{
        const devices=(await navigator.mediaDevices.enumerateDevices()).filter(d=>d.kind==='videoinput');
        if(stopped||stamp!==generation)return;
        const actual=stream.getVideoTracks()[0]?.getSettings()?.deviceId;
        clear(select);devices.forEach((d,i)=>select.append(h('option',{value:d.deviceId},d.label||'Камера '+(i+1))));
        if(actual)select.value=actual;
      }catch{}
      phase='ready';refresh();
    }catch(e){
      if(stopped||stamp!==generation)return;
      stopTracks(camera);camera=null;source.srcObject=null;phase='error';refresh();
      status.textContent='Камера недоступна. Проверьте разрешения Windows и подключение устройства.';
    }
  }
  async function takePhoto(){
    if(stopped||phase!=='ready'||ctx.calls?.busy)return;
    phase='finishing';refresh();
    const c=h('canvas',{width:source.videoWidth,height:source.videoHeight});
    if(!paintFrame(c,source,{mirror})){phase='ready';refresh();toast('Кадр недоступен');return;}
    const blob=await new Promise(r=>c.toBlob(r,'image/jpeg',.94));c.width=1;c.height=1;
    if(stopped)return;
    if(!blob){phase='ready';refresh();toast('Не удалось сделать фото');return;}
    overlay.close('captured');
    stageMediaFiles([new File([blob],'camera-'+Date.now()+'.jpg',{type:'image/jpeg'})],{peer,kindHint:'photo',reply,onSent});
  }
  async function startRecord(wantsLock){
    if(stopped||phase!=='ready'||ctx.calls?.busy)return;
    phase='starting';locked=wantsLock;pendingFinish=false;discard=false;chunks=[];bytes=0;refresh();
    const stamp=generation;
    try{
      const audio=await navigator.mediaDevices.getUserMedia({audio:{deviceId:ctx.prefs?.mic?{exact:ctx.prefs.mic}:undefined,
        echoCancellation:ctx.prefs?.aec!==false,noiseSuppression:ctx.prefs?.ns!==false,autoGainControl:ctx.prefs?.agc!==false},video:false});
      if(stopped||stamp!==generation||ctx.client!==client||ctx.calls?.busy){stopTracks(audio);if(!stopped)overlay.close('call');return;}
      mic=audio;
      if(pendingFinish&&!locked){stopTracks(mic);mic=null;phase='ready';refresh();return;}
      if(!canvas.captureStream||typeof MediaRecorder==='undefined')throw new Error('Запись видеокружка не поддерживается');
      canvasStream=canvas.captureStream(24);
      const combined=new MediaStream([...canvasStream.getVideoTracks(),...mic.getAudioTracks()]);
      const tried=new Set();let mime='',r=null;
      while((mime=recorderMime(t=>!tried.has(t)&&MediaRecorder.isTypeSupported(t)))){
        tried.add(mime);
        try{r=new MediaRecorder(combined,{mimeType:mime,videoBitsPerSecond:480_000,audioBitsPerSecond:48_000});break;}catch{}
      }
      if(!r)throw new Error('Нет совместимого кодека');
      recorder=r;
      r.ondataavailable=e=>{
        if(stopped||discard||!e.data.size)return;
        bytes+=e.data.size;
        if(bytes>CIRCLE_MAX_BYTES){discard=true;chunks=[];finishRecord(true);toast('Размер видеокружка превысил 5 МБ');return;}
        chunks.push(e.data);
      };
      r.onerror=()=>{discard=true;finishRecord(true);toast('Не удалось записать видеокружок');};
      r.onstop=()=>{
        clearInterval(tick);tick=0;stopTracks(mic);mic=null;stopTracks(canvasStream);canvasStream=null;
        if(stopped)return;
        const elapsed=Date.now()-recordStart;
        const type=(r.mimeType||mime).split(';')[0];
        const data=new Blob(chunks,{type});chunks=[];bytes=0;recorder=null;
        if(discard||elapsed<700||!data.size||data.size>CIRCLE_MAX_BYTES){phase='ready';refresh();if(!discard)toast('Запись слишком короткая или пустая');return;}
        overlay.close('recorded');
        stageMediaFiles([new File([data],'circle-'+Date.now()+(type==='video/mp4'?'.mp4':'.webm'),{type})],{peer,kindHint:'vnote',reply,onSent});
      };
      for(const t of mic.getAudioTracks())t.addEventListener('ended',()=>{if(!stopped&&phase==='recording'){discard=true;finishRecord(true);toast('Микрофон отключён');}});
      recordStart=Date.now();r.start(400);phase='recording';refresh();
      tick=setInterval(()=>{const sec=Math.floor((Date.now()-recordStart)/1000);timer.textContent=Math.floor(sec/60)+':'+String(sec%60).padStart(2,'0');if(sec>=CIRCLE_MAX_SECONDS)finishRecord(false);},150);
      if(pendingFinish&&!locked)finishRecord(false);
    }catch(e){
      if(stopped)return;stopTracks(mic);mic=null;stopTracks(canvasStream);canvasStream=null;recorder=null;phase='ready';refresh();
      toast('Не удалось начать запись. Проверьте микрофон и кодеки Windows.');
    }
  }
  function finishRecord(cancelled){
    if(phase==='starting'){pendingFinish=true;discard=cancelled;return;}
    if(phase!=='recording')return;
    discard=discard||cancelled;phase='finishing';refresh();clearInterval(tick);
    try{recorder.stop();}catch{stopTracks(mic);stopTracks(canvasStream);mic=null;canvasStream=null;recorder=null;phase='ready';refresh();}
  }
  hold.addEventListener('pointerdown',e=>{
    if(e.button!==0||phase!=='ready')return;
    e.preventDefault();holdId=e.pointerId;holdY=e.clientY;hold.setPointerCapture?.(e.pointerId);startRecord(false);
  });
  hold.addEventListener('pointermove',e=>{
    if(holdId===e.pointerId&&holdY-e.clientY>65){locked=true;refresh();}
  });
  for(const ev of ['pointerup','pointercancel','lostpointercapture'])hold.addEventListener(ev,e=>{
    if(holdId!==e.pointerId)return;holdId=null;if(!locked)finishRecord(ev!=='pointerup');else refresh();
  });
  // Keyboard/screen-reader click is a legitimate hands-free action.
  hold.addEventListener('click',e=>{if(e.detail===0&&phase==='ready')startRecord(true);});
  refresh();openCamera();
}
