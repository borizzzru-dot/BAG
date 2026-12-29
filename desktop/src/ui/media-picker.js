import { uiDocument,onUiDocumentClose } from './detached-chat.js';
import {h,clear} from './util.js';
import {EMOJI_GROUPS,ANIM_EMOJIS,GIF_SIDE,encodeLocalGif} from '../core/local-art.js';
import {safeImage} from '../core/klipy.js';
import {klipyPanel,klipySession} from './klipy-ui.js';
const ART_PATH='../assets/bag_media/';
const GIFS=[['laugh','До слёз'],['rofl','Смешно'],['love','С любовью'],['wink','Подмигивание'],['cool','Круто'],['cry','Грустно'],['kiss','Поцелуй'],['mindblown','Вот это да'],['party','Праздник'],['thumb','Молодец'],['clap','Аплодисменты'],['fire','Огонь'],['heart','Сердце'],['wave','Привет'],['think','Хм'],['confetti','Конфетти'],['rocket','Ракета'],['sparkles','Звёзды']];
const STICKERS=[['smile','С улыбкой'],['laugh','До слёз'],['love','С любовью'],['wink','Подмигивание'],['cool','Круто'],['plead','Ну пожалуйста'],['cry','Грустно'],['mindblown','Вот это да'],['party','Праздник'],['think','Хм'],['thumb','Молодец'],['clap','Аплодисменты'],['fire','Огонь'],['rose','Роза'],['gift','Подарок'],['cake','Тортик'],['dog','Пёсик'],['panda','Панда'],['bear','Мишка'],['rabbit','Зайка'],['frog','Лягушонок'],['owl','Сова'],['butterfly','Бабочка']];
function bundled(kind){return (kind==='gif'?GIFS:kind==='sticker'?STICKERS:[]).map(([id,label])=>{
  const name=(kind==='gif'?'gif_':'sticker_')+id+(kind==='gif'?'.gif':'.png');return {key:'builtin:'+name,label,kind,src:ART_PATH+name,name};
})}
function db(){return new Promise((res,rej)=>{const r=indexedDB.open('bag-local-art',1);r.onupgradeneeded=()=>{const t=r.result.createObjectStore('items',{keyPath:'key'});t.createIndex('owner','owner')};r.onsuccess=()=>res(r.result);r.onerror=()=>rej(Error('art-db'))})}
async function dbOp(mode,fn){const d=await db();try{return await new Promise((res,rej)=>{const t=d.transaction('items',mode),req=fn(t.objectStore('items'));t.oncomplete=()=>res(req?.result);t.onerror=()=>rej(Error('art-db'));t.onabort=t.onerror})}finally{d.close()}}
const listArt=owner=>dbOp('readonly',t=>t.index('owner').getAll(owner));
async function storeArt(owner,item){const existing=await listArt(owner);if(existing.length>=64||existing.reduce((n,x)=>n+x.blob.size,0)+item.blob.size>24*1024*1024)throw Error('Библиотека заполнена');return dbOp('readwrite',t=>t.add({...item,owner,key:owner+':'+crypto.randomUUID(),created:Date.now()}))}
const delArt=key=>dbOp('readwrite',t=>t.delete(key));
const objectUrl=blob=>URL.createObjectURL(blob);
async function imageBlob(file){
  if(!file||file.size>12*1024*1024)throw Error('Выберите изображение до 12 МБ');
  const bytes=new Uint8Array(await file.arrayBuffer());const inf=safeImage(bytes,['image/jpeg','image/png','image/webp','image/gif'],8192);
  if(inf.width*inf.height>24000000)throw Error('Слишком большое изображение');
  return new Blob([bytes],{type:inf.mime});
}
function crop(ctx,img,w,h,scale=1){
  const s=Math.max(w/img.width,h/img.height)*scale;const iw=img.width*s,ih=img.height*s;ctx.drawImage(img,(w-iw)/2,(h-ih)/2,iw,ih);
}
const canvasBlob=c=>new Promise((res,rej)=>c.toBlob(b=>b?res(b):rej(Error('Не удалось создать изображение')),'image/png'));
function drawText(ctx,txt,w,h){
  if(!txt.trim())return;
  ctx.save();ctx.font='bold '+Math.round(w*.17)+'px sans-serif';ctx.textAlign='center';ctx.textBaseline='middle';ctx.strokeStyle='#242424';ctx.lineWidth=Math.max(2,w/70);ctx.fillStyle='#fff';ctx.strokeText(txt,w/2,h*.82,w*.94);ctx.fillText(txt,w/2,h*.82,w*.94);ctx.restore();
}
function gifImport(bytes){
  const info=safeImage(bytes,['image/gif'],512);const v=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);let p=13,frames=0,pixels=0;
  if(bytes[10]&128)p+=3*(1<<((bytes[10]&7)+1));
  const skipBlocks=()=>{while(p<bytes.length){const n=bytes[p++];if(!n)return;if(p+n>bytes.length)throw Error('Повреждённый GIF');p+=n}throw Error('Повреждённый GIF')};
  while(p<bytes.length){
    const t=bytes[p++];if(t===0x3b){if(frames<2||p!==bytes.length)throw Error('Нужен анимированный GIF');return info}
    if(t===0x21){if(p>=bytes.length)throw Error('Повреждённый GIF');p++;skipBlocks();continue}
    if(t!==0x2c||p+9>bytes.length)throw Error('Повреждённый GIF');
    const l=v.getUint16(p,true),top=v.getUint16(p+2,true),w=v.getUint16(p+4,true),h=v.getUint16(p+6,true),flags=bytes[p+8];p+=9;
    if(w<1||h<1||l+w>info.width||top+h>info.height||++frames>200||(pixels+=w*h)>30000000)throw Error('Слишком большой GIF');
    if(flags&128)p+=3*(1<<((flags&7)+1));if(p>=bytes.length||bytes[p++]>8)throw Error('Повреждённый GIF');skipBlocks();
  }throw Error('Повреждённый GIF');
}
function creator(kind,owner,onDone,toast){
  const dlg=h('dialog',{class:'bag-art-creator'}),name=h('input',{class:'inp',placeholder:'Название в коллекции',maxlength:40});
  const text=h('input',{class:'inp',placeholder:'Текст на картинке',maxlength:35}),file=h('input',{type:'file',accept:kind==='gif'?'image/*':'image/png,image/jpeg,image/webp',multiple:kind==='gif'});
  const c=h('canvas',{width:256,height:256,class:'art-canvas'}),preview=h('img',{class:'art-preview',alt:'Предпросмотр'}),status=h('p',{class:'hint'}),zoom=h('input',{type:'range',min:100,max:250,value:100}),color=h('input',{type:'color',value:'#32af9b'});
  const doc=uiDocument();let off=()=>{};
  let source=null,pictures=[],strokes=[],previewUrl=null,prepared=null,busy=false,closed=false,epoch=0;
  const ctx=c.getContext('2d');
  const revoke=()=>{if(previewUrl)URL.revokeObjectURL(previewUrl);previewUrl=null;preview.removeAttribute('src')};
  function paint(){ctx.clearRect(0,0,c.width,c.height);if(source)crop(ctx,source,c.width,c.height,Number(zoom.value)/100);
    for(const st of strokes){ctx.strokeStyle=st.color;ctx.lineWidth=9;ctx.lineCap='round';ctx.lineJoin='round';ctx.beginPath();ctx.moveTo(st.points[0][0],st.points[0][1]);for(const [x,y] of st.points)ctx.lineTo(x,y);ctx.stroke()}
    drawText(ctx,text.value,c.width,c.height);
  }
  let stroke=null;const pt=e=>{const r=c.getBoundingClientRect();return[(e.clientX-r.left)*c.width/r.width,(e.clientY-r.top)*c.height/r.height]};
  c.onpointerdown=e=>{if(kind==='gif')return;c.setPointerCapture(e.pointerId);stroke={color:color.value,points:[pt(e)]};strokes.push(stroke);paint()};
  c.onpointermove=e=>{if(stroke){stroke.points.push(pt(e));paint()}};
  c.onpointerup=c.onpointercancel=()=>{stroke=null};
  text.oninput=()=>{prepared=null;revoke();if(kind!=='gif')paint()};zoom.oninput=()=>{prepared=null;revoke();paint()};
  function releasePictures(){source?.close();source=null;for(const p of pictures)p.close();pictures=[]}
  file.onchange=async()=>{
    if(busy)return;busy=true;const id=++epoch;prepared=null;revoke();releasePictures();strokes=[];
    try{
      const files=[...file.files];if(!files.length)return;
      if(kind==='gif'&&files.length===1){
        if(files[0].size>2*1024*1024)throw Error('GIF должен быть до 2 МБ');
        const bytes=new Uint8Array(await files[0].arrayBuffer());if(bytes.length>2*1024*1024)throw Error('GIF должен быть до 2 МБ');
        gifImport(bytes);if(closed||id!==epoch)return;prepared=new Blob([bytes],{type:'image/gif'});previewUrl=objectUrl(prepared);preview.src=previewUrl;status.textContent='GIF готов к сохранению';
      }else{
        if(kind==='gif'&&(files.length<2||files.length>8))throw Error('Выберите от 2 до 8 фотографий');
        for(const f of files){const img=await createImageBitmap(await imageBlob(f));if(closed||id!==epoch){img.close();return}pictures.push(img)}
        if(kind!=='gif'){source=pictures.shift();paint()}
        status.textContent=kind==='gif'?'Фотографии выбраны, создайте GIF для предпросмотра':'Изображение готово к обработке';
      }
    }catch(e){status.textContent=e.message||'Не удалось открыть изображение';releasePictures()}finally{busy=false}
  };
  async function generate(){
    if(busy||closed)return null;busy=true;
    try{
      if(kind!=='gif'){
        if(!source&&!strokes.length&&!text.value.trim())throw Error('Добавьте фото, текст или рисунок');
        paint();prepared=await canvasBlob(c);
      }else if(!prepared){
        if(pictures.length<2)throw Error('Выберите GIF или несколько фотографий');
        const fc=document.createElement('canvas');fc.width=fc.height=GIF_SIDE;const fctx=fc.getContext('2d',{willReadFrequently:true});
        const frames=pictures.map(img=>{fctx.clearRect(0,0,GIF_SIDE,GIF_SIDE);crop(fctx,img,GIF_SIDE,GIF_SIDE);drawText(fctx,text.value,GIF_SIDE,GIF_SIDE);return fctx.getImageData(0,0,GIF_SIDE,GIF_SIDE).data});
        prepared=new Blob([encodeLocalGif(GIF_SIDE,GIF_SIDE,frames,30)],{type:'image/gif'});
      }
      if(closed)return null;revoke();previewUrl=objectUrl(prepared);preview.src=previewUrl;status.textContent='Предпросмотр готов';return prepared;
    }catch(e){status.textContent=e.message||'Не удалось создать';return null}finally{busy=false}
  }
  const finish=()=>{if(closed)return;closed=true;off();epoch++;releasePictures();revoke();dlg.close();dlg.remove()};
  dlg.append(h('h3',null,'Создать '+({emoji:'эмодзи',gif:'GIF',sticker:'стикер'}[kind])),name,h('label',null,kind==='gif'?'Импорт GIF или 2–8 фотографий':'Фото (по желанию)',file),
    kind!=='gif'?h('div',{class:'art-editor-tools'},h('label',null,'Масштаб ',zoom),h('label',null,'Цвет кисти ',color),h('button',{class:'btn',onclick:()=>{strokes=[];paint()}},'Стереть рисунок')):null,
    text,kind!=='gif'?c:null,preview,status,h('div',{class:'klipy-row'},h('button',{class:'btn',onclick:finish},'Отмена'),h('button',{class:'btn',onclick:generate},'Предпросмотр'),
      h('button',{class:'btn primary',onclick:async()=>{const b=await generate();if(!b||closed)return;try{await storeArt(owner,{kind,label:name.value.trim().slice(0,40)||({emoji:'Мой эмодзи',gif:'Мой GIF',sticker:'Мой стикер'}[kind]),blob:b});finish();onDone();toast('Добавлено в коллекцию')}catch(e){status.textContent=e.message||'Не удалось сохранить'}}},'Сохранить')));
  dlg.addEventListener('cancel',e=>{e.preventDefault();finish()});off=onUiDocumentClose(doc,finish);doc.body.append(dlg);dlg.showModal();
}
export function mediaPicker({client,native,confirmBox,toast,onEmoji,onMedia,onKlipy,onClose}){
  const owner=client.me,session=klipySession(client,native,confirmBox,toast);
  let tab='emoji',source='klipy',filter='Все',local=[],urls=[],sub=null,disposed=false,sending=false,loadEpoch=0;
  const prefs=client.state.settings ||= {},memory=prefs.mediaArt ||= {recent:[],favorites:[]};
  if(!Array.isArray(memory.recent))memory.recent=[];if(!Array.isArray(memory.favorites))memory.favorites=[];
  const panel=h('div',{class:'bag-media-picker','aria-label':'Эмодзи GIF Стикеры'}),top=h('div',{class:'art-tabs'}),tools=h('div',{class:'art-tools'}),body=h('div',{class:'art-body'});
  const search=h('input',{class:'inp',placeholder:'Найти в коллекции'});panel.append(top,tools,body);
  function remember(key){memory.recent=[key,...memory.recent.filter(x=>x!==key)].slice(0,60);client.changed()}
  function favorite(key){memory.favorites=memory.favorites.includes(key)?memory.favorites.filter(x=>x!==key):[key,...memory.favorites].slice(0,100);client.changed();render()}
  function clearMedia(){sub?.dispose();sub=null;for(const u of urls)URL.revokeObjectURL(u);urls=[];clear(body);clear(tools)}
  async function refresh(){const e=++loadEpoch;try{const items=await listArt(owner);if(!disposed&&e===loadEpoch){local=items;if(tab!=='gif'||source!=='klipy'||!sub)render()}}catch{toast('Не удалось открыть свою коллекцию')}}
  async function sendArt(item){
    if(sending||disposed)return;sending=true;
    try{const b=item.blob||await fetch(item.src).then(r=>{if(!r.ok)throw Error();return r.blob()});
      const mime=item.kind==='gif'?'image/gif':'image/png';const name='bag-'+item.kind+'_'+crypto.randomUUID()+(item.kind==='gif'?'.gif':'.png');
      const sent=await onMedia({kind:'file',name,mime,blob:new Blob([b],{type:mime})});
      if(sent!==false&&!disposed){remember(item.key);onClose()}
      }catch{toast('Не удалось отправить')}finally{sending=false}
  }
  function choose(t){tab=t;filter='Все';search.value='';render()}
  function render(){
    if(disposed)return;clearMedia();clear(top);
    for(const [id,label] of [['emoji','Эмодзи'],['gif','GIF'],['sticker','Стикеры']])top.append(h('button',{class:'btn'+(tab===id?' active':''),'aria-pressed':tab===id,onclick:()=>choose(id)},label));
    top.append(h('button',{class:'btn',onclick:onClose,'aria-label':'Закрыть панель'},'×'));
    if(tab==='gif'){
      tools.append(h('button',{class:'btn'+(source==='klipy'?' active':''),onclick:()=>{source='klipy';render()}},'KLIPY'),h('button',{class:'btn'+(source==='local'?' active':''),onclick:()=>{source='local';render()}},'На устройстве'));
      if(source==='klipy'){sub=klipyPanel(session,ref=>{onKlipy(ref);onClose()},toast);body.append(sub.element);return}
    }
    search.placeholder=tab==='emoji'?'Поиск категории или эмодзи':'Поиск по названию';search.oninput=renderItems;
    tools.append(search,h('button',{class:'btn',onclick:()=>creator(tab,owner,()=>{filter='Мои';refresh()},toast)},'Создать'));
    const filters=h('div',{class:'art-filters'});for(const title of ['Все','Мои','Недавние','Избранные',...(tab==='emoji'?['Живые эмодзи',...Object.keys(EMOJI_GROUPS)]:[])])filters.append(h('button',{class:'btn'+(filter===title?' active':''),onclick:()=>{filter=title;render()}},title));
    tools.append(filters);renderItems();
  }
  function renderItems(){
    clear(body);for(const u of urls)URL.revokeObjectURL(u);urls=[];
    const q=search.value.trim().toLocaleLowerCase(),grid=h('div',{class:'art-grid'});body.append(grid);
    let unicode=tab==='emoji'?Object.entries(EMOJI_GROUPS).flatMap(([group,emojis])=>emojis.map(e=>({key:'unicode:'+e,label:e,emoji:e,group}))):[];
    let entries=[...unicode,...bundled(tab),...local.filter(x=>x.kind===tab)];
    if(filter==='Мои')entries=entries.filter(x=>x.blob);
    else if(filter==='Недавние')entries=memory.recent.map(k=>entries.find(x=>x.key===k)).filter(Boolean);
    else if(filter==='Избранные')entries=entries.filter(x=>memory.favorites.includes(x.key));
    else if(filter==='Живые эмодзи')entries=entries.filter(x=>ANIM_EMOJIS.has(x.emoji));
    else if(filter!=='Все')entries=entries.filter(x=>x.group===filter);
    if(q)entries=entries.filter(x=>x.label.toLocaleLowerCase().includes(q)||x.group?.toLocaleLowerCase().includes(q));
    for(const item of entries){
      const b=h('button',{class:'art-tile','aria-label':item.label,title:item.label,onclick:()=>{if(item.emoji){onEmoji(item.emoji);remember(item.key);const glyph=b.querySelector('.emoji-glyph');if(glyph&&ANIM_EMOJIS.has(item.emoji)){glyph.classList.remove('play');void glyph.offsetWidth;glyph.classList.add('play')}}else sendArt(item)}});
      const star=h('span',{class:'art-favorite',title:'Избранное'},memory.favorites.includes(item.key)?'★':'');b.append(star);
      if(item.emoji)b.append(h('span',{class:'emoji-glyph'+(ANIM_EMOJIS.has(item.emoji)?' animated':'')},item.emoji));
      else{const src=item.src||objectUrl(item.blob);if(!item.src)urls.push(src);b.append(h('img',{src,alt:item.label,loading:'lazy'}))}
      b.oncontextmenu=async e=>{e.preventDefault();if(item.blob&&e.shiftKey&&await confirmBox('Удалить из коллекции?',item.label,'Удалить')){await delArt(item.key);refresh()}else favorite(item.key)};
      grid.append(b);
    }
    if(!entries.length)body.append(h('p',{class:'hint'},'Пока пусто.'));
    body.append(h('p',{class:'hint art-hint'},'Правая кнопка — избранное. Shift + правая кнопка на своей работе — удалить.'));
    if(tab!=='emoji')body.append(h('details',null,h('summary',null,'Авторы и лицензии коллекции'),
      h('p',{class:'hint'},'Стикеры: Microsoft Fluent Emoji (MIT). GIF: Google Animated Noto Emoji (CC BY 4.0, уменьшены и преобразованы для BAG). Лицензии и сведения об авторах включены в приложение.')));
  }
  render();refresh();
  return {element:panel,dispose(){disposed=true;clearMedia()},back(){return sub?.back()||false}};
}
