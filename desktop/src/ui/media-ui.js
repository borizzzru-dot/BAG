import { uiDocument,uiDocuments,onUiDocumentClose } from './detached-chat.js';
import { h, clear, fmtSize } from './util.js';
import { ctx, toast } from './ctx.js';
import { inspectMediaBlob, declaredMediaKind, localGallery, safeMediaName, MEDIA_LIMIT } from '../core/media-policy.js';

let active = null;
let hoverPreview = null;
const disposers = new WeakMap();
const stopVideo = v => { try { v.pause(); v.removeAttribute('src'); v.srcObject=null; v.load(); } catch {} };
export function stopInlinePreview() {
  if(hoverPreview) { try{hoverPreview.pause();hoverPreview.currentTime=0;}catch{} hoverPreview=null; }
}
export function registerMediaCleanup(el,cleanup) { disposers.set(el,cleanup); return el; }
export function disposeMediaWithin(root) {
  if(!root) return;
  for(const el of [root,...root.querySelectorAll('[data-media-bound]')]) { disposers.get(el)?.(); disposers.delete(el); }
}
export function closeActiveMedia(reason='navigate') {
  if(!active) return true;
  return active.close(reason);
}
export function suspendDesktopMedia(){
  stopInlinePreview();
  uiDocuments().flatMap(doc=>[...doc.querySelectorAll('.bag-media-viewer video,.bag-media-stage video')]).forEach(v=>v.pause());
  if(active?.kind==='camera')active.close('hidden');
}
export function yieldDesktopMedia() {
  stopInlinePreview();
  uiDocuments().flatMap(doc=>[...doc.querySelectorAll('.bag-media-viewer video,.bag-media-stage video')]).forEach(v=>{v.muted=true;v.pause();});
  if(active?.kind==='camera'||(active?.kind==='viewer'&&ctx.calls?.busy&&!ctx.callChat)) active.close('call');
}
export function openMediaOverlay(kind, title, body, {canClose=()=>true,onClose=()=>{},onKey=()=>{},className=''}={}) {
  if(active&&!active.close('replace')) return null;
  const doc=uiDocument(),before=doc.activeElement;
  const panel=h('section',{class:'bag-media-panel '+className,role:'dialog','aria-modal':'true','aria-label':title,tabIndex:-1},body);
  const overlay=h('div',{class:'bag-media-overlay bag-media-'+kind},panel);
  let closed=false,off=()=>{};
  const close=(reason='close')=>{
    if(closed) return true;
    if(reason!=='window-close'&&!canClose(reason)) return false;
    closed=true;off();
    doc.removeEventListener('keydown',key,true);
    if(doc.fullscreenElement===overlay) doc.exitFullscreen().catch(()=>{});
    try{onClose(reason);}finally{overlay.remove();if(active?.overlay===overlay) active=null;if(before?.isConnected)before.focus();}
    return true;
  };
  const key=e=>{
    if(e.key==='Escape') {e.preventDefault();e.stopImmediatePropagation();close('escape');return;}
    if(e.key==='Tab'){
      const focusable=[...panel.querySelectorAll('button:not([disabled]),input:not([disabled]),textarea:not([disabled]),select:not([disabled]),[tabindex="0"]')].filter(el=>el.getClientRects().length);
      if(!focusable.length){e.preventDefault();panel.focus();return;}
      const i=focusable.indexOf(doc.activeElement);
      if(e.shiftKey&&i<=0){e.preventDefault();focusable.at(-1).focus();}
      else if(!e.shiftKey&&(i<0||i===focusable.length-1)){e.preventDefault();focusable[0].focus();}
      return;
    }
    onKey(e);
  };
  overlay.addEventListener('mousedown',e=>{if(e.target===overlay)close('outside');});
  off=onUiDocumentClose(doc,()=>close('window-close'));doc.body.append(overlay);
  doc.addEventListener('keydown',key,true);
  panel.focus();
  active={kind,overlay,panel,close};
  return active;
}
export function mediaButton(label, text, fn, cls='') {
  return h('button',{type:'button',class:'bag-media-button '+cls,title:label,'aria-label':label,onclick:fn},text);
}
const mediaTime = sec => {
  const t=Math.max(0,Math.floor(Number.isFinite(sec)?sec:0));
  return t>=3600?Math.floor(t/3600)+':'+String(Math.floor(t/60)%60).padStart(2,'0')+':'+String(t%60).padStart(2,'0'):Math.floor(t/60)+':'+String(t%60).padStart(2,'0');
};
const getMsg=(peer,id)=>ctx.client?.state.messages[peer]?.find(m=>m.id===id);
export async function readLocalAttachment(peer,id) {
  if(!ctx.client?.attachmentBlob) return null;
  return ctx.client.attachmentBlob(peer,id);
}
export async function saveLocalAttachment(peer,id,open=false) {
  const m=getMsg(peer,id);
  if(!m) return toast('Сообщение недоступно');
  try{
    const blob=await readLocalAttachment(peer,id);
    if(!blob) return toast('Сначала загрузите файл');
    if(blob.size>MEDIA_LIMIT) return toast('Размер файла превышает лимит');
    if(open){
      const safe=await inspectMediaBlob(blob,m.att.name,m.att.mime);
      if(!safe||!ctx.native.openSavedMedia) return toast('Для этого формата доступно только сохранение');
      const res=await ctx.native.openSavedMedia(safeMediaName(m.att.name,safe),await blob.arrayBuffer(),safe.mime);
      if(res?.ok) toast('Файл сохранён и открыт');
      else if(res?.error) toast(res.error);
    }else{
      const ok=await ctx.native.saveFile(m.att.name||'file',await blob.arrayBuffer());
      if(ok)toast('Сохранено');
    }
  }catch(e){toast('Не удалось сохранить файл: '+String(e?.message||e));}
}

function progressText(e, fallback=0){
  if(e?.status==='downloading') return e.total>0?'Загрузка '+Math.min(100,Math.floor(100*e.received/e.total))+'%':'Загрузка…';
  if(e?.status==='failed') return 'Не удалось загрузить. Повторить';
  return fallback>0?fmtSize(fallback)+' · Загрузить':'Загрузить';
}
function downloadControl(peer, id, onReady){
  const c=ctx.client;
  const button=mediaButton('Загрузить файл','Загрузить',async()=>{
    if(button.disabled)return;
    button.disabled=true;button.textContent='Загрузка…';
    try{if(await c.downloadAttachment(peer,id)) onReady?.();else{button.disabled=false;button.textContent='Повторить загрузку';}}
    catch{button.disabled=false;button.textContent='Повторить загрузку';}
  });
  const off=c.on('attachment-download',e=>{
    if(e.peer!==peer||e.id!==id)return;
    button.textContent=progressText(e);
    button.disabled=e.status==='downloading';
  });
  button.dataset.mediaBound='1';
  registerMediaCleanup(button,off);
  return button;
}

/** Full-window gallery. Neighbor selection is local-only; selected deferred
 * media has an explicit download button, never a network request on navigation. */
export function openMediaViewer(peer,selectedId) {
  const client=ctx.client;
  if(!client||!getMsg(peer,selectedId))return;
  stopInlinePreview();
  let id=selectedId, token=0, url=null, video=null, currentMedia=null, localAvailable=false, zoom=1, pan={x:0,y:0}, closed=false, saving=false;
  let cleanPage=()=>{}, offState=()=>{}, offCall=()=>{}, offGroup=()=>{};
  const stage=h('div',{class:'bag-view-stage'});
  const title=h('b'), subtitle=h('small'), counter=h('span',{class:'bag-view-counter'});
  const prev=mediaButton('Предыдущее медиа','‹',()=>navigate(-1),'nav');
  const next=mediaButton('Следующее медиа','›',()=>navigate(1),'nav');
  const save=mediaButton('Сохранить как…','Сохранить',()=>exportFile(false));
  const external=mediaButton('Сохранить и открыть в другом приложении','Открыть…',()=>exportFile(true));
  const plus=mediaButton('Увеличить фото','＋',()=>setZoom(zoom+.5));
  const minus=mediaButton('Уменьшить фото','−',()=>setZoom(zoom-.5));
  const reset=mediaButton('Исходный масштаб','100%',()=>setZoom(1));
  const full=mediaButton('Полный экран','⛶',()=>toggleFullscreen());
  const close=mediaButton('Закрыть просмотр','×',()=>overlay.close());
  const head=h('header',{class:'bag-view-header'},close,h('div',{class:'bag-view-identity'},title,subtitle),counter,save,external,full);
  const seek=h('input',{type:'range',min:0,max:1,step:.1,value:0,'aria-label':'Позиция видео',disabled:true});
  const timer=h('span',{class:'bag-view-time',role:'status'},'0:00 / 0:00');
  const play=mediaButton('Воспроизвести','▶',()=>toggleVideo());
  const mute=mediaButton('Выключить звук','🔊',()=>toggleMute());
  const zoomTools=h('div',{class:'bag-view-zoom'},minus,reset,plus);
  const controls=h('div',{class:'bag-view-controls'},play,seek,timer,mute);
  const caption=h('div',{class:'bag-view-caption'});
  const footer=h('footer',{class:'bag-view-footer'},caption,controls,zoomTools);
  const content=h('div',{class:'bag-view-content'},head,h('div',{class:'bag-view-middle'},prev,stage,next),footer);
  const overlay=openMediaOverlay('viewer','Просмотр медиа',content,{
    className:'bag-view-shell',canClose:()=>!saving,
    onClose:()=>{closed=true;token++;clearCurrent();offState();offCall();offGroup();},
    onKey:e=>{
      if(e.target?.matches?.('input,textarea,select'))return;
      if(e.key==='ArrowLeft'){e.preventDefault();navigate(-1);}
      if(e.key==='ArrowRight'){e.preventDefault();navigate(1);}
      if(e.code==='Space'&&video&&e.target.tagName!=='BUTTON'){e.preventDefault();toggleVideo();}
      if(e.key==='+'||e.key==='='){e.preventDefault();setZoom(zoom+.5);}
      if(e.key==='-'){e.preventDefault();setZoom(zoom-.5);}
      if(e.key.toLowerCase()==='f'){e.preventDefault();toggleFullscreen();}
    },
  });
  if(!overlay)return;
  function gallery(){return localGallery(client.state.messages[peer]||[],id);}
  function updateHeader(){
    const m=getMsg(peer,id);if(!m){overlay.close('gone');return false;}
    const list=gallery(),index=list.findIndex(x=>x.id===id);
    title.textContent=m.fromMe?'Вы':client.nameOf(m.from||peer);
    subtitle.textContent=client.nameOf(peer)+' · '+new Date(m.time).toLocaleString('ru-RU');
    counter.textContent=(index+1)+' / '+list.length;
    prev.disabled=index<=0;next.disabled=index<0||index>=list.length-1;
    caption.textContent=m.text||'';caption.hidden=!m.text;
    return true;
  }
  offState=client.on('state',updateHeader);
  offCall=ctx.calls?.on?.('session',()=>{if(ctx.calls?.busy&&video){video.muted=true;video.pause();updateVideo();}})||(()=>{});
  offGroup=ctx.group?.on?.('state',()=>{if(ctx.calls?.busy&&video){video.muted=true;video.pause();updateVideo();}})||(()=>{});
  function clearCurrent(){
    cleanPage();cleanPage=()=>{};
    if(video){stopVideo(video);video=null;}
    if(url){URL.revokeObjectURL(url);url=null;}
    disposeMediaWithin(stage);clear(stage);
    currentMedia=null;localAvailable=false;zoom=1;pan={x:0,y:0};seek.value=0;seek.disabled=true;
    play.disabled=true;mute.disabled=true;timer.textContent='0:00 / 0:00';
    controls.hidden=true;zoomTools.hidden=true;
    save.disabled=true;external.disabled=true;content.classList.remove('bag-view-chrome-hidden');
  }
  function navigate(delta){
    if(saving)return;
    const list=gallery(),at=list.findIndex(x=>x.id===id),m=list[at+delta];
    if(!m)return;id=m.id;load();
  }
  async function exportFile(open){
    if(saving)return;
    saving=true;save.disabled=true;external.disabled=true;
    try{await saveLocalAttachment(peer,id,open);}finally{
      saving=false;
      if(!closed){save.disabled=!localAvailable;external.disabled=!currentMedia;}
    }
  }
  function toggleFullscreen(){
    const doc=overlay.overlay.ownerDocument;if(doc.fullscreenElement===overlay.overlay)doc.exitFullscreen().catch(()=>{});
    else overlay.overlay.requestFullscreen?.().catch(()=>toast('Полноэкранный режим недоступен'));
  }
  function toggleChrome(){content.classList.toggle('bag-view-chrome-hidden');}
  let pic=null;
  function applyTransform(){
    if(!pic)return;
    const r=stage.getBoundingClientRect();
    const fit=Math.min(r.width/(pic.naturalWidth||1),r.height/(pic.naturalHeight||1),1e6);
    const w=(pic.naturalWidth||1)*fit,h0=(pic.naturalHeight||1)*fit;
    const maxX=Math.max(0,(w*zoom-r.width)/2),maxY=Math.max(0,(h0*zoom-r.height)/2);
    pan.x=Math.max(-maxX,Math.min(maxX,pan.x));pan.y=Math.max(-maxY,Math.min(maxY,pan.y));
    pic.style.transform='translate('+pan.x+'px,'+pan.y+'px) scale('+zoom+')';
    reset.textContent=Math.round(zoom*100)+'%';minus.disabled=zoom<=1;plus.disabled=zoom>=5;
  }
  function setZoom(v){if(!pic)return;zoom=Math.max(1,Math.min(5,v));if(zoom===1)pan={x:0,y:0};applyTransform();}
  function showImage(media,blob,seq){
    pic=h('img',{class:'bag-view-image',src:url,alt:getMsg(peer,id)?.att.name||'Фото',draggable:false});
    stage.append(pic);zoomTools.hidden=false;
    plus.disabled=false;minus.disabled=true;
    pic.addEventListener('load',applyTransform);
    pic.addEventListener('error',()=>{if(seq===token){clear(stage);stage.append(h('p',{class:'bag-media-error'},'Формат изображения не поддерживается или файл повреждён. Сохраните его или откройте в другой программе.'));zoomTools.hidden=true;}});
    let drag=null;
    const wheel=e=>{e.preventDefault();setZoom(zoom+(e.deltaY<0?.25:-.25));};
    const down=e=>{if(e.button!==0)return;drag={x:e.clientX,y:e.clientY,pan:{...pan},moved:false};pic.setPointerCapture?.(e.pointerId);};
    const move=e=>{if(!drag)return;let dx=e.clientX-drag.x,dy=e.clientY-drag.y;if(Math.abs(dx)+Math.abs(dy)>6)drag.moved=true;if(zoom>1){pan={x:drag.pan.x+dx,y:drag.pan.y+dy};applyTransform();}};
    const up=e=>{if(!drag)return;let dx=e.clientX-drag.x;const moved=drag.moved;drag=null;if(zoom===1&&Math.abs(dx)>70)navigate(dx<0?1:-1);else if(!moved)toggleChrome();};
    stage.addEventListener('wheel',wheel,{passive:false});pic.addEventListener('pointerdown',down);pic.addEventListener('pointermove',move);pic.addEventListener('pointerup',up);
    pic.addEventListener('pointercancel',()=>{drag=null;});
    const resize=new ResizeObserver(applyTransform);resize.observe(stage);
    cleanPage=()=>{resize.disconnect();stage.removeEventListener('wheel',wheel);pic=null;};
  }
  function updateVideo(){
    if(!video)return;
    const d=video.duration,p=video.currentTime;
    const bounded=Number.isFinite(d)&&d>0;seek.disabled=!bounded;
    if(bounded){seek.max=d;seek.value=Math.min(d,p);}
    timer.textContent=mediaTime(p)+' / '+(bounded?mediaTime(d):'—');
    play.textContent=video.paused||video.ended?'▶':'❚❚';play.title=video.paused?'Воспроизвести':'Пауза';play.setAttribute('aria-label',play.title);
    mute.textContent=video.muted?'🔇':'🔊';mute.title=video.muted?'Включить звук':'Выключить звук';mute.setAttribute('aria-label',mute.title);
  }
  async function toggleVideo(){
    if(!video)return;
    if(video.paused||video.ended){if(video.ended)video.currentTime=0;if(ctx.calls?.busy)video.muted=true;try{await video.play();}catch{toast('Не удалось воспроизвести видео');}}
    else video.pause();
    updateVideo();
  }
  function toggleMute(){
    if(!video)return;if(ctx.calls?.busy){video.muted=true;toast('Звук медиа доступен после звонка');}else video.muted=!video.muted;updateVideo();
  }
  seek.addEventListener('input',()=>{if(video&&Number.isFinite(video.duration)){video.currentTime=Number(seek.value);updateVideo();}});
  function showVideo(seq,m){
    video=h('video',{class:'bag-view-video'+(m.att.kind==='vnote'?' round':''),src:url,preload:'metadata',playsInline:true,muted:!!ctx.calls?.busy});
    stage.append(video);controls.hidden=false;play.disabled=false;mute.disabled=false;
    for(const ev of ['loadedmetadata','durationchange','timeupdate','play','pause','ended','volumechange']) video.addEventListener(ev,updateVideo);
    video.addEventListener('click',toggleChrome);
    video.addEventListener('dblclick',e=>{e.preventDefault();toggleFullscreen();});
    video.addEventListener('error',()=>{if(seq===token){stopVideo(video);video=null;clear(stage).append(h('p',{class:'bag-media-error'},'Кодек видео не поддерживается на этом компьютере или файл повреждён. Сохраните или откройте его в другой программе.'));play.disabled=true;seek.disabled=true;mute.disabled=true;}});
    video.play().catch(()=>updateVideo());
  }
  async function load(){
    const seq=++token;clearCurrent();pic=null;
    if(!updateHeader())return;
    const m=getMsg(peer,id), selectedId=id;
    stage.append(h('p',{class:'bag-media-status',role:'status'},'Открываю вложение…'));
    try{
      const blob=await readLocalAttachment(peer,selectedId);
      if(closed||seq!==token)return;
      clear(stage);
      if(!blob){
        stage.append(h('p',{class:'bag-media-status'},m.att.name||'Файл',m.att.size?' · '+fmtSize(m.att.size):''));
        if(m.att.remoteSha256)stage.append(downloadControl(peer,id,()=>{if(id===selectedId&&!closed)load();}));
        else stage.append(h('p',null,'Файл недоступен'));
        return;
      }
      const verifiedMedia=await inspectMediaBlob(blob,m.att.name,m.att.mime);
      if(closed||seq!==token)return;
      currentMedia=verifiedMedia;
      localAvailable=true;save.disabled=false;
      if(!currentMedia){
        stage.append(h('p',{class:'bag-media-error'},'Этот файл нельзя безопасно просмотреть как изображение или видео. Доступно сохранение.'));
        // Sentinel URL is never created for an untrusted type.
        return;
      }
      url=URL.createObjectURL(blob.slice(0,blob.size,currentMedia.mime));
      external.disabled=false;
      if(currentMedia.kind==='image')showImage(currentMedia,blob,seq);
      else showVideo(seq,m);
    }catch(e){if(!closed&&seq===token){clear(stage);stage.append(h('p',{class:'bag-media-error'},'Не удалось открыть вложение'));}}
  }
  stage.addEventListener('click',e=>{if(e.target===stage&&url)toggleChrome();});
  load();
}

/** Thumbnail only when visible; no remote fetch. A bounded muted preview on
 * hover is explicit mouse interaction and at most one decoder plays. */
export function renderMediaBubble(peer,m) {
  const a=m.att, kind=declaredMediaKind(a);
  const sticker=/^bag-sticker_/.test(a.name||''), emoji=/^bag-emoji_/.test(a.name||'');
  const box=h('div',{class:'bag-media-bubble'+(a.kind==='vnote'?' round':'')+(sticker?' sticker':emoji?' emoji':''),dataset:{mediaBound:'1'}});
  let url=null, v=null, timer=null, observer=null, disposed=false;
  const thumb=h('button',{class:'bag-media-thumb',type:'button',title:kind==='video'?'Открыть видео':'Открыть фото',
    'aria-label':(sticker?'Стикер: ':emoji?'Авторский эмодзи: ':kind==='video'?'Открыть видео: ':'Открыть фото: ')+(a.name||''),onclick:()=>openMediaViewer(peer,m.id)});
  const meta=h('span',{class:'bag-media-meta'},kind==='video'?'▶ Видео':'Фото');
  thumb.append(h('span',{class:'bag-media-placeholder'},kind==='video'?'▶':'▧'),meta);
  box.append(thumb);
  let loaded=false;
  async function load(){
    if(loaded||disposed)return;loaded=true;
    try{
      const blob=await readLocalAttachment(peer,m.id);
      if(disposed)return;
      if(!blob){meta.textContent=a.remoteSha256?'Загрузить · '+fmtSize(a.size||0):'Файл недоступен';return;}
      const media=await inspectMediaBlob(blob,a.name,a.mime);
      if(disposed)return;
      if(!media){meta.textContent='Открыть файл';return;}
      url=URL.createObjectURL(blob.slice(0,blob.size,media.mime));
      const part=media.kind==='image'?h('img',{src:url,alt:a.name||'Фото',draggable:false}):
        h('video',{src:url,muted:true,preload:'metadata',playsInline:true});
      thumb.replaceChildren(part,meta);
      if(media.kind==='image'){
        meta.hidden=true;
        part.addEventListener('error',()=>{if(!disposed){thumb.replaceChildren(h('span',null,'Фото недоступно'),meta);meta.hidden=false;}});
      }else{
        v=part;meta.textContent='▶ Без звука';
        const duration=()=>{if(Number.isFinite(v.duration))meta.textContent='▶ '+mediaTime(v.duration)+' · 🔇';};
        v.addEventListener('loadedmetadata',duration);
        v.addEventListener('error',()=>{if(!disposed){thumb.replaceChildren(h('span',null,'▶ Видео'),meta);meta.textContent='Открыть видео';}});
        // Load a frame without running sound. Mouse hover preview is limited
        // to 8 seconds and 12 MiB; never start on background or during calls.
        thumb.addEventListener('mouseenter',()=>{
          if(disposed||!v||ctx.calls?.busy||thumb.ownerDocument.hidden||blob.size>12*1024*1024||!Number.isFinite(v.duration)||v.duration>120)return;
          const rect=thumb.getBoundingClientRect(), visible=Math.max(0,Math.min(rect.bottom,thumb.ownerDocument.defaultView?.innerHeight||0)-Math.max(0,rect.top));
          if(visible<rect.height*.75)return;
          stopInlinePreview();v.muted=true;hoverPreview=v;v.play().catch(()=>{});clearTimeout(timer);timer=setTimeout(()=>{if(hoverPreview===v)stopInlinePreview();},8000);
        });
        thumb.addEventListener('mouseleave',()=>{clearTimeout(timer);if(hoverPreview===v)stopInlinePreview();});
      }
    }catch{if(!disposed)meta.textContent='Файл недоступен';}
  }
  if('IntersectionObserver' in window){
    observer=new IntersectionObserver(entries=>{
      for(const e of entries)if(e.isIntersecting){load();}else if(v&&hoverPreview===v)stopInlinePreview();
    },{root:null,threshold:[0,.75]});
    observer.observe(box);
  }else load();
  registerMediaCleanup(box,()=>{
    disposed=true;observer?.disconnect();clearTimeout(timer);
    if(v){if(hoverPreview===v)stopInlinePreview();stopVideo(v);}
    if(url)URL.revokeObjectURL(url);url=null;
  });
  return box;
}
export function renderFileCard(peer,m) {
  const a=m.att;
  const box=h('div',{class:'file bag-file-card',dataset:{mediaBound:'1'}},
    h('div',{class:'ic'},'⬇'),h('div',{class:'grow'},h('b',null,a.name||'Файл'),h('small',null,a.size>0?fmtSize(a.size):'')));
  let disposed=false;
  const action=h('div',{class:'bag-file-action'});
  box.append(action);
  async function refresh(){
    disposeMediaWithin(action);clear(action);
    // For large local files avoid reading/decrypting whole Blob just to draw
    // a card; persisted has/storage metadata is authoritative until explicit save.
    if(a.has||a.data){action.append(mediaButton('Сохранить файл','Сохранить',()=>saveLocalAttachment(peer,m.id)));return;}
    if(a.remoteSha256)action.append(downloadControl(peer,m.id,()=>{if(!disposed){disposeMediaWithin(action);clear(action).append(mediaButton('Сохранить файл','Сохранить',()=>saveLocalAttachment(peer,m.id)));}}));
    else action.append(h('small',null,'Файл недоступен'));
  }
  refresh();
  registerMediaCleanup(box,()=>{disposed=true;disposeMediaWithin(action);});
  return box;
}
/** Audio URLs are created lazily, owned by the bubble, and never leak across
 * chats or message replacements. */
export function bindAudioAttachment(audio,peer,m){
  let url=null,disposed=false;
  audio.dataset.mediaBound='1';
  const cleanup=()=>{
    disposed=true;try{audio.pause();audio.removeAttribute('src');audio.load();}catch{}
    if(url)URL.revokeObjectURL(url);url=null;
  };
  registerMediaCleanup(audio,cleanup);
  let observer=null,started=false;
  const load=()=>{if(started||disposed)return;started=true;observer?.disconnect();
    readLocalAttachment(peer,m.id).then(blob=>{
      if(disposed||!blob)return;
      url=URL.createObjectURL(blob);audio.src=url;
    }).catch(()=>{});
  };
  if('IntersectionObserver' in window){observer=new IntersectionObserver(es=>{if(es.some(e=>e.isIntersecting))load();});observer.observe(audio);}
  else load();
  registerMediaCleanup(audio,()=>{observer?.disconnect();cleanup();});
  return audio;
}
