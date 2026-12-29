import {h,clear} from './util.js';
import {ctx,toast,open as openUrl} from './ctx.js';
import {modal,confirmBox} from './dialogs.js';
import {createPoll,readPoll,pollPhoto,displayOptions,pollConfig,closed,ballot,results,getOptions,isExtended,MAX_OPTIONS} from '../core/polls.js';
import {locationPoint,locationMessage,mapUrl,viewport,articleMessage,taskMessage} from '../core/richchat.js';

const input=(placeholder,maxLength)=>h('input',{class:'inp',placeholder,maxLength});
const area=(placeholder,maxLength)=>h('textarea',{class:'inp',placeholder,maxLength,rows:4});
const label=(name,content)=>h('label',{class:'field'},h('span',null,name),content);
const checkbox=(name,checked=false)=>{const el=h('input',{type:'checkbox',checked});return {el,row:h('label',{class:'rich-check'},el,h('span',null,name))};};
const stop=e=>e.stopPropagation();
const button=(name,fn,cls='btn')=>h('button',{class:cls,onclick:e=>{stop(e);fn(e);}},name);
function picture(data){const v=pollPhoto(data);return v?.startsWith('/9j/')?h('img',{class:'rich-poll-photo',src:'data:image/jpeg;base64,'+v,alt:'Фото опроса'}):null;}
async function compactJpeg(file){
 if(!file||!/^image\/(jpeg|png|webp|gif|bmp)$/i.test(file.type)||file.size>20*1024*1024)return null;
 let bmp;try{bmp=await createImageBitmap(file);if(!bmp.width||!bmp.height)return null;const cv=document.createElement('canvas'),c=cv.getContext('2d');let size=420;
 for(let i=0;i<5;i++,size=Math.floor(size*.75)){const scale=Math.min(1,size/Math.max(bmp.width,bmp.height));cv.width=Math.max(1,Math.round(bmp.width*scale));cv.height=Math.max(1,Math.round(bmp.height*scale));c.fillStyle='white';c.fillRect(0,0,cv.width,cv.height);c.drawImage(bmp,0,0,cv.width,cv.height);const b=cv.toDataURL('image/jpeg',.74).split(',')[1];if(pollPhoto(b))return b;}return null;
 }catch{return null;}finally{bmp?.close();}
}
function photoSlot(name){
 let data=null,busy=false;const view=h('div'),file=h('input',{type:'file',accept:'image/jpeg,image/png,image/webp,image/gif,image/bmp',style:{display:'none'}});
 const draw=()=>{clear(view);if(data)view.append(picture(data),button('Убрать фото',()=>{data=null;draw();}));};
 file.addEventListener('change',async()=>{busy=true;const result=await compactJpeg(file.files?.[0]);file.value='';busy=false;if(!result){toast('Не удалось подготовить фото до 60 КБ');return;}data=result;draw();});
 return {el:h('div',{class:'rich-photo-slot'},file,button(name,()=>{if(!busy)file.click();}),view),get data(){return data;},get busy(){return busy;}};
}
export function openRichPoll(peer){
 const q=input('Текст вопроса',120),desc=area('Описание (необязательно)',500),qphoto=photoSlot('Добавить фото к вопросу'),rows=h('div'),correct=h('select',{class:'inp'});
 const choices=[];const refresh=()=>{const value=correct.value;clear(correct).append(h('option',{value:''},'Не выбран'),...choices.map((x,i)=>h('option',{value:String(i)},x.text.value.trim()||'Вариант '+(i+1))));if([...correct.options].some(x=>x.value===value))correct.value=value;};
 const add=()=>{if(choices.length>=MAX_OPTIONS)return;const text=input('Вариант ответа',60),photo=photoSlot('Фото варианта'),item={text,photo},row=h('div',{class:'rich-option'},text,photo,button('Убрать вариант',()=>{if(choices.length<=2){toast('Нужно минимум два варианта');return;}choices.splice(choices.indexOf(item),1);row.remove();refresh();}));choices.push(item);rows.append(row);text.addEventListener('input',refresh);refresh();};
 add();add();const names=checkbox('Имена участников'),multiple=checkbox('Несколько ответов'),adding=checkbox('Добавление вариантов'),changing=checkbox('Изменение ответа',true),shuffle=checkbox('Случайный порядок'),limit=checkbox('Ограничение срока');
 const when=h('input',{class:'inp',type:'datetime-local',disabled:true});limit.el.addEventListener('change',()=>when.disabled=!limit.el.checked);
 modal('Новый опрос',h('div',{class:'rich-form'},label('Вопрос',q),label('Описание',desc),qphoto.el,h('h3',null,'Варианты (до 12)'),rows,button('+ Добавить вариант',add),h('h3',null,'Настройки'),... [names,multiple,adding,changing,shuffle].map(x=>x.row),label('Правильный ответ (необязательно)',correct),limit.row,when,h('p',{class:'hint'},'Фото сжимаются и передаются внутри зашифрованного опроса. Расширенные настройки требуют обновлённого BAG.')),{
 buttons:[{label:'Отмена'},{label:'Создать',cls:'primary',onclick:()=>{
 if(qphoto.busy||choices.some(x=>x.photo.busy)){toast('Подождите загрузки фото');return false;}
 const cfg={names:names.el.checked,multiple:multiple.el.checked,adding:adding.el.checked,changing:changing.el.checked,shuffle:shuffle.el.checked,correct:correct.value===''?null:Number(correct.value),deadline:limit.el.checked?new Date(when.value).getTime():null};
 const o=createPoll(q.value,desc.value,choices.map(x=>({label:x.text.value,photo:x.photo.data})),cfg,qphoto.data);
 if(!o){toast('Нужен вопрос, 2–12 уникальных вариантов и корректный срок');return false;}
 if(!ctx.client.sendMessage(peer,'',{att:{kind:'poll',extra:JSON.stringify(o)}})){toast('Не удалось поставить опрос в очередь');return false;}
 }}]});
}
export function pollCard(m,peer,c){
 const o=readPoll(m);if(!o)return h('div',null,'Опрос недоступен');
 const card=h('div',{class:'poll rich-poll'}),options=h('div'),cfg=pollConfig(o),initial=ballot(o,c.me),selected=new Set(initial),votes=results(o),total=votes.size;
 const locked=()=>closed(o)||!cfg.changing&&initial.size>0;
 card.append(h('b',null,'📊 '+o.q));if(o.desc)card.append(h('div',{class:'hint'},String(o.desc).slice(0,500)));const qp=picture(o.questionPhoto);if(qp)card.append(qp);card.append(options);
 const controls=h('div',{class:'rich-actions'});card.append(controls);
 const count=h('div',{class:'hint'},total?'Проголосовало: '+total:'Голосов пока нет');card.append(count);
 if(cfg.deadline)card.append(h('div',{class:'hint'},'До '+new Date(cfg.deadline).toLocaleString('ru-RU')));
 let list=[];const draw=()=>{clear(options);for(const opt of list){
   const who=[...votes].filter(([,ids])=>ids.has(opt.id)).map(([id])=>id===c.me?'Вы':c.nameOf(id));
   const row=h('button',{class:'opt rich-opt'+(selected.has(opt.id)?' mine':''),disabled:locked(),onclick:e=>{stop(e);if(locked())return;if(cfg.multiple){if(selected.has(opt.id))selected.delete(opt.id);else selected.add(opt.id);draw();}else{if(!c.votePoll(peer,m.id,[opt.id]))toast('Голос не изменён');}}},h('i',{style:{width:(total?who.length/total*100:0)+'%'}}),h('span',null,opt.label),h('span',null,String(who.length)));
   row.setAttribute('aria-pressed',String(selected.has(opt.id)));
   const reveal=cfg.correct===opt.id&&(initial.size||closed(o));options.append(row);const ph=picture(opt.photo);if(ph)options.append(ph);if(reveal)options.append(h('div',{class:'hint rich-correct'},'✓ Правильный ответ'));if(cfg.names&&who.length)options.append(h('div',{class:'hint'},who.join(', ')));
 }};
 displayOptions(o,m.id,c.me).then(v=>{list=v;draw();}).catch(()=>{list=getOptions(o);draw();});
 if(cfg.multiple)controls.append(button('Проголосовать',()=>{if(locked()||!c.votePoll(peer,m.id,[...selected]))toast('Голос не изменён');},'btn primary'));
 if(isExtended(o)&&cfg.changing&&!cfg.multiple&&initial.size)controls.append(button('Снять голос',()=>{if(locked()||!c.votePoll(peer,m.id,[]))toast('Голос не изменён');}));
 if(cfg.adding&&getOptions(o).length<MAX_OPTIONS)controls.append(button('+ Вариант',()=>{
  if(closed(o)){toast('Опрос завершён');return;}const inp=input('Новый вариант',60);modal('Предложить вариант',inp,{cls:'sm',buttons:[{label:'Отмена'},{label:'Добавить',cls:'primary',onclick:()=>{if(!c.proposePollOption(peer,m.id,inp.value)){toast('Вариант не добавлен');return false;}}}]});
 }));
 if(closed(o))card.append(h('div',{class:'hint'},'Опрос завершён'));
 if(cfg.deadline&&!closed(o)){const timer=setTimeout(()=>{for(const el of card.querySelectorAll('button'))el.disabled=true;card.append(h('div',{class:'hint'},'Опрос завершён'));},Math.min(cfg.deadline-Date.now(),2147483647));if(cfg.deadline-Date.now()>2147483647)clearTimeout(timer);}
 return card;
}
function pin(c,x,y){c.fillStyle='#e94853';c.beginPath();c.arc(x,y-11,9,0,2*Math.PI);c.fill();c.beginPath();c.moveTo(x-7,y-7);c.lineTo(x,y+4);c.lineTo(x+7,y-7);c.fill();c.fillStyle='white';c.beginPath();c.arc(x,y-11,3,0,2*Math.PI);c.fill();}
function localMap(p){const cv=h('canvas',{width:320,height:210,class:'rich-map'});const c=cv.getContext('2d');c.fillStyle='#e1e7e5';c.fillRect(0,0,320,210);c.strokeStyle='#c6d2d1';for(let x=0;x<320;x+=32){c.beginPath();c.moveTo(x,0);c.lineTo(x,210);c.stroke();}for(let y=0;y<210;y+=30){c.beginPath();c.moveTo(0,y);c.lineTo(320,y);c.stroke();}pin(c,160,96);c.fillStyle='#354746';c.font='13px sans-serif';c.textAlign='center';c.fillText('Карта ещё не загружена',160,136);return cv;}
async function fetchMap(p){
 const v=viewport(p);if(!v||typeof ctx.native.mapTiles!=='function')return null;
 let data;try{data=await ctx.native.mapTiles(v.tiles.map(({x,y})=>({x,y})));}catch{return null;}if(!Array.isArray(data)||data.length!==v.tiles.length)return null;
 const canvas=h('canvas',{width:v.width,height:v.height,class:'rich-map'}),c=canvas.getContext('2d');
 try{await Promise.all(data.map(async (url,i)=>{if(typeof url!=='string'||!url.startsWith('data:image/png;base64,'))throw Error();const img=new Image();img.src=url;await img.decode();const tile=v.tiles[i];c.drawImage(img,tile.left,tile.top,256,256);}));pin(c,v.pinX,v.pinY);c.fillStyle='rgba(255,255,255,.9)';c.fillRect(0,191,320,19);c.font='11px sans-serif';c.fillStyle='#222';c.fillText('© OpenStreetMap contributors • openstreetmap.org/copyright',3,204);return canvas;}catch{return null;}
}
const consent=()=>confirmBox('Загрузить карту?','OpenStreetMap получит IP-адрес и номера квадратиков местности (примерный район). Точные координаты останутся в приложении.','Загрузить');
export function locationCard(p,media=null){
 const box=h('div',{class:'rich-location'},h('b',null,'📍 Геопозиция')),map=h('div',{class:'rich-map-box'},media||localMap(p));
 const load=button('Загрузить карту',async()=>{if(!await consent())return;load.disabled=true;try{const cv=await fetchMap(p);if(cv){clear(map).append(cv);load.remove();}else toast('Карта недоступна; можно открыть её в браузере');}finally{load.disabled=false;}});
 box.append(map);if(!media)box.append(load);box.append(button('Открыть карту',async()=>{if(await confirmBox('Открыть OpenStreetMap?','Карта откроется в браузере; сервис получит точные координаты этой точки.','Открыть'))openUrl(mapUrl(p));}));return box;
}
export function openLocation(peer){
 const lat=input('Широта (например 55,75)',24),lon=input('Долгота (например 37,62)',24),preview=h('div'),hint=h('p',{class:'hint'},'Введите точку вручную. Геолокация на ПК не запрашивается автоматически.'),status=h('div',{class:'hint'});let point=null,cv=null,revision=0;
 function draw(){revision++;point=locationPoint(lat.value,lon.value);cv=null;status.textContent='';clear(preview);if(point)preview.append(localMap(point));}
 lat.addEventListener('input',draw);lon.addEventListener('input',draw);
 const load=button('Загрузить карту',async()=>{if(!point){toast('Введите корректные координаты');return;}const token=revision,p=point;if(!await consent()||revision!==token)return;load.disabled=true;try{const canvas=await fetchMap(p);if(token!==revision)return;if(canvas){cv=canvas;clear(preview).append(cv);status.textContent='Карта будет прикреплена к сообщению.';}else{status.textContent='Карта недоступна. Можно отправить точку без изображения.';}}finally{load.disabled=false;}});
 modal('Отправка геопозиции',h('div',{class:'rich-form'},hint,label('Широта',lat),label('Долгота',lon),preview,load,status),{buttons:[{label:'Отмена'},{label:'Отправить точку',cls:'primary',onclick:async()=>{if(!point){toast('Введите координаты');return false;}const p=point,image=cv;let att=null;if(image){const b=image.toDataURL('image/png').split(',')[1];att={kind:'photo',name:'location-map.png',mime:'image/png',data:b};}if(!ctx.client.sendMessage(peer,locationMessage(p),{att})){toast('Не удалось отправить');return false;}}}]});
}
export function openArticle(peer){
 const title=input('Заголовок',160),body=area('Текст статьи',3400),link=input('Ссылка (необязательно)',400);
 modal('Статья',h('div',{class:'rich-form'},label('Заголовок',title),label('Текст',body),label('Ссылка',link)),{buttons:[{label:'Отмена'},{label:'Отправить',cls:'primary',onclick:()=>{const text=articleMessage(title.value,body.value,link.value);if(!text){toast('Введите заголовок, текст или действительную ссылку');return false;}return !!ctx.client.sendMessage(peer,text);}}]});
}
export function openTasks(peer){
 const title=input('Название списка',120),body=area('Одна задача в строке',3300);
 modal('Список задач',h('div',{class:'rich-form'},label('Название (необязательно)',title),label('Задачи',body),h('p',{class:'hint'},'Отправляется как текстовый список, как на Android. Чекбоксы не синхронизируются.')), {buttons:[{label:'Отмена'},{label:'Отправить',cls:'primary',onclick:()=>{const text=taskMessage(title.value,body.value);if(!text){toast('Добавьте хотя бы одну задачу');return false;}return !!ctx.client.sendMessage(peer,text);}}]});
}
