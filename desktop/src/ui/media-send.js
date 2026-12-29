import {h,clear,fmtSize} from './util.js';
import {ctx,toast} from './ctx.js';
import {openMediaOverlay, mediaButton} from './media-ui.js';
import {MEDIA_LIMIT,PHOTO_INLINE_LIMIT,CIRCLE_MAX_BYTES,inspectMediaBlob,safeMediaName,permitsMediaExtension,baseMime} from '../core/media-policy.js';

const MAX_BATCH=12;
function compressPhoto(entry){
  if(entry.compressed)return Promise.resolve(entry.compressed);
  if(entry.compressing)return entry.compressing;
  entry.compressing=compressPhotoOnce(entry).finally(()=>{entry.compressing=null;});
  return entry.compressing;
}
async function compressPhotoOnce(entry){
  if(!entry.media||entry.media.kind!=='image')throw new Error('Файл не является поддерживаемым изображением');
  // Animated GIF/WebP stay original; don't silently discard their animation.
  if(['image/gif','image/webp'].includes(entry.media.mime))throw new Error('Анимация отправляется в оригинале');
  let bitmap;
  try{
    bitmap=await createImageBitmap(entry.file,{imageOrientation:'from-image'});
    if(!bitmap.width||!bitmap.height||bitmap.width*bitmap.height>80_000_000)throw new Error('Изображение слишком большое для обработки');
    const ratio=Math.min(1,1280/Math.max(bitmap.width,bitmap.height));
    const canvas=h('canvas',{width:Math.max(1,Math.round(bitmap.width*ratio)),height:Math.max(1,Math.round(bitmap.height*ratio))});
    const g=canvas.getContext('2d',{alpha:false});if(!g)throw new Error('Нет декодера изображения');
    g.fillStyle='#fff';g.fillRect(0,0,canvas.width,canvas.height);g.drawImage(bitmap,0,0,canvas.width,canvas.height);
    const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/jpeg',.82));
    if(!blob||blob.size>PHOTO_INLINE_LIMIT||blob.type!=='image/jpeg')throw new Error('Не удалось сжать фото');
    entry.compressed={kind:'photo',name:safeMediaName(entry.file.name,{ext:'jpg'}),mime:'image/jpeg',blob};
    canvas.width=1;canvas.height=1;
    return entry.compressed;
  } finally{bitmap?.close?.();}
}
export async function prepareAttachment(entry){
  if(entry.choice==='compressed')return compressPhoto(entry);
  let kind=entry.hint||'file';
  const mime=entry.media?.mime||baseMime(entry.file.type)||'application/octet-stream';
  if(entry.hint==='vnote'){
    if(entry.media?.kind!=='video'||entry.file.size>CIRCLE_MAX_BYTES)throw new Error('Видеокружок не соответствует допустимому формату или размеру');
    kind='vnote';
  }
  else if(entry.media?.kind==='image'){
    // Large photos must use file metadata for Android's compatible deferred
    // path, while still displaying as image in both clients.
    kind=entry.file.size<=PHOTO_INLINE_LIMIT&&entry.hint!=='file'?'photo':'file';
  }else if(!entry.media&&mime.startsWith('audio/')&&entry.hint!=='file')kind='music';
  else kind='file';
  const name=entry.media?(permitsMediaExtension(entry.file.name,entry.media)?entry.file.name:safeMediaName(entry.file.name,entry.media)):(entry.file.name||'file');
  return {kind,name,mime,blob:entry.file};
}
/** Explicit preview for chooser, paste, drop and camera. A cancellation leaves
 * no queued attachment; send uses the same encrypted Blob staging path. */
export async function stageMediaFiles(files,{peer,kindHint='',reply='',caption='',onSent=()=>{}}={}){
  const client=ctx.client;
  if(!client||!peer||ctx.openChat!==peer)return false;
  const incoming=[...files].filter(f=>f&&Number.isSafeInteger(f.size)&&f.size>0);
  if(!incoming.length)return false;
  if(incoming.length>MAX_BATCH){toast('Выберите не более '+MAX_BATCH+' файлов за один раз');return false;}
  if(incoming.some(f=>f.size>MEDIA_LIMIT)){toast('Файл превышает лимит 100 МБ');return false;}
  let closing=false, busy=false, seq=0, currentURL=null, video=null, current=0;
  const items=incoming.map((file,i)=>({file,hint:kindHint,media:null,choice:'original',canCompress:false,caption:i===0?String(caption||'').slice(0,4000):'',sent:false,error:''}));
  const stage=h('div',{class:'bag-stage-preview'},h('p',{role:'status'},'Проверяю вложения…'));
  const list=h('div',{class:'bag-stage-items'});
  const format=h('div',{class:'bag-stage-formats'});
  const info=h('div',{class:'bag-stage-info',role:'status'});
  const status=h('div',{class:'bag-stage-status',role:'status'});
  const input=h('textarea',{class:'bag-stage-caption',rows:2,maxLength:4000,placeholder:'Подпись (необязательно)','aria-label':'Подпись',oninput:e=>{items[current].caption=e.target.value;}});
  const label=h('b',null,'Предпросмотр');
  const cancel=mediaButton('Отменить отправку','Отмена',()=>overlay.close('cancel'));
  const send=mediaButton('Отправить медиа','Отправить',()=>sendAll(),'primary');
  // The async file signature check must finish before a real click can send.
  send.disabled=true;input.disabled=true;
  const close=mediaButton('Закрыть предпросмотр','×',()=>overlay.close('close'));
  // Keep the confirmation controls in the viewport; only the media,
  // caption and format area scroll on short desktop/split-call windows.
  const scroll=h('div',{class:'bag-stage-scroll'},list,stage,info,format,input);
  const content=h('div',{class:'bag-stage-content'},h('header',{class:'bag-stage-header'},label,close),scroll,status,h('footer',null,cancel,send));
  const overlay=openMediaOverlay('stage','Предпросмотр медиа',content,{
    className:'bag-stage-shell',canClose:()=>!busy,
    onClose:()=>{closing=true;seq++;clean();},
  });
  if(!overlay)return false;
  function clean(){
    if(video){try{video.pause();video.removeAttribute('src');video.load();}catch{}video=null;}
    if(currentURL){URL.revokeObjectURL(currentURL);currentURL=null;}
  }
  function drawList(){
    clear(list);
    items.forEach((entry,i)=>list.append(h('button',{type:'button',class:'bag-stage-item'+(i===current?' selected':'')+(entry.sent?' sent':''),
      title:entry.file.name||'Вложение','aria-pressed':i===current,disabled:busy||entry.sent,
      onclick:()=>{current=i;draw();}},entry.sent?'✓ ':String(i+1)+'. ',entry.file.name||'Вложение')));
  }
  function draw(){
    if(closing)return;seq++;clean();clear(stage);clear(format);drawList();
    const entry=items[current];
    input.value=entry.caption;input.disabled=busy||entry.sent;
    label.textContent='Предпросмотр '+(current+1)+' / '+items.length;
    info.textContent=(entry.file.name||'Вложение')+' · '+fmtSize(entry.file.size);
    if(entry.media){
      currentURL=URL.createObjectURL(entry.file.slice(0,entry.file.size,entry.media.mime));
      const el=entry.media.kind==='image'?h('img',{src:currentURL,alt:entry.file.name||'Фото',draggable:false}):
        h('video',{src:currentURL,controls:true,preload:'metadata',muted:true,playsInline:true,class:entry.hint==='vnote'?'round':''});
      if(entry.media.kind==='video'){
        video=el;
        el.addEventListener('volumechange',()=>{if(ctx.calls?.busy&&!el.muted)el.muted=true;});
        el.addEventListener('play',()=>{if(ctx.calls?.busy)el.muted=true;});
      }
      stage.append(el);
      const stamp=seq;
      el.addEventListener('error',()=>{if(stamp===seq&&!closing){clear(stage).append(h('p',null,'Предпросмотр формата недоступен. Можно отправить оригинальный файл.'));}});
    }else stage.append(h('div',{class:'bag-stage-generic'},h('span',null,'📎'),h('p',null,'Файл будет отправлен без открытия')));
    if(entry.canCompress){
      const choice=(value,title,sub)=>h('button',{type:'button',class:'bag-stage-choice'+(entry.choice===value?' selected':''),'aria-pressed':entry.choice===value,
        disabled:busy||entry.sent,onclick:()=>{entry.choice=value;draw();}},h('b',null,title),h('small',null,sub));
      format.append(choice('compressed','Сжатое фото','1280 px · JPEG, экономия трафика'),
        choice('original','HD / оригинал','Без изменения исходного файла'));
      if(entry.choice==='compressed'){
        const stamp=seq;
        compressPhoto(entry).then(att=>{if(!closing&&stamp===seq)info.textContent=(entry.file.name||'Фото')+' · '+fmtSize(entry.file.size)+' → '+fmtSize(att.blob.size);})
          .catch(e=>{if(!closing&&stamp===seq){entry.canCompress=false;entry.choice='original';status.textContent='Сжатие недоступно: '+e.message+'. Проверьте оригинал перед отправкой.';draw();}});
      }
    }else format.append(h('small',null,entry.hint==='vnote'?'Видеокружок · до 5 МБ':entry.media?.kind==='video'?'Оригинальное видео · до 100 МБ':entry.media?'Оригинал · анимация или выбранный режим':'Оригинальный файл'));
    send.disabled=busy||items.every(x=>x.sent)||entry.sent;
    send.textContent=items.some(x=>x.sent)?'Повторить оставшиеся':'Отправить'+(items.length>1?' · '+items.length:'');
  }
  async function sendAll(){
    if(busy||closing||ctx.client!==client||ctx.openChat!==peer)return;
    busy=true;send.disabled=true;cancel.disabled=true;close.disabled=true;input.disabled=true;
    drawList();for(const x of format.querySelectorAll('button'))x.disabled=true;
    try{
      for(let i=0;i<items.length;i++){
        const entry=items[i];if(entry.sent)continue;
        status.textContent='Подготовка '+(i+1)+' / '+items.length+'…';
        const att=await prepareAttachment(entry);
        if(ctx.client!==client||ctx.openChat!==peer)throw new Error('Чат изменился. Отправка остановлена');
        if(!client.sendAttachment)throw new Error('Новый транспорт вложений недоступен');
        await client.sendAttachment(peer,att,{text:entry.caption,reply:i===0?reply:''});
        entry.sent=true;entry.error='';drawList();onSent(i,entry);
      }
      status.textContent='Вложения поставлены в очередь отправки';
      busy=false;overlay.close('sent');
    }catch(e){
      status.textContent='Отправка остановлена: '+String(e?.message||e)+'. Уже поставленные в очередь файлы повторно не отправятся.';
      busy=false;cancel.disabled=false;close.disabled=false;
      current=Math.max(0,items.findIndex(x=>!x.sent));draw();
    }
  }
  try{
    for(const entry of items){
      entry.media=await inspectMediaBlob(entry.file,entry.file.name,entry.file.type);
      if(closing)return false;
      entry.canCompress=!!entry.media&&entry.media.kind==='image'&&!['image/gif','image/webp'].includes(entry.media.mime);
      entry.choice=entry.canCompress&&kindHint!=='file'?'compressed':'original';
    }
    draw();
    return true;
  }catch(e){status.textContent='Не удалось проверить выбранные файлы: '+String(e?.message||e);return false;}
}
