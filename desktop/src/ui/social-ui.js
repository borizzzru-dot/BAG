import { uiDocument,onUiDocumentClose } from './detached-chat.js';
import { h, clear, avatar, fmtListTime, fmtDur } from './util.js';
import { ctx, toast } from './ctx.js';
import { validJpeg, jpegDimensions, STORY_IMAGE_LIMIT, AVATAR_IMAGE_LIMIT, storyKey, storyColor } from '../core/social.js';
const btn=(label, fn, cls='')=>h('button',{class:'btn '+cls,type:'button',onclick:fn},label);
const errors={offline:'Нет связи с сервером',timeout:'Сервер не подтвердил действие. Обновите истории перед повтором.', 'unsupported-policy':'Сервер не подтверждает аудиторию безопасно. Обновите сервер.', 'unsupported-or-offline':'Сервер не поддерживает подтверждение этой операции либо недоступен.', 'story-policy-changed':'Аудитория изменилась на другом устройстве. Проверьте настройки и повторите.',limit:'Можно опубликовать не более восьми историй за 24 часа.', 'invalid-media':'Не удалось подготовить фото или текст.',forbidden:'Доступ к истории изменился.',unavailable:'История больше недоступна.',busy:'Дождитесь подтверждения предыдущих действий.'};
const report=r=>{if(!r?.ok)toast(errors[r?.reason]||'Операция не подтверждена сервером.');return !!r?.ok;};
function socialDialog(title,body,onClose=()=>{}) {
  // Native modal dialog: keyboard trap, Escape and inert background are provided by Chromium.
  const doc=uiDocument(),previous=doc.activeElement, heading=h('h2',{id:'social-title-'+crypto.randomUUID()},title);
  const el=h('dialog',{class:'social-dialog','aria-labelledby':heading.id});
  let finished=false;
  const finish=()=>{if(finished)return;finished=true;off();onClose();el.remove();if(previous?.isConnected)previous.focus();};
  const close=()=>{if(el.open)el.close();finish();};
  el.append(h('div',{class:'social-title'},heading,btn('Закрыть',close)),body);
  const off=onUiDocumentClose(doc,close);
  el.addEventListener('close',finish,{once:true});
  doc.body.append(el);el.showModal();return {el,close};
}
function ask(title,message){return new Promise(resolve=>{let chosen=false;const body=h('div',{class:'social-body'},h('p',null,message));const dlg=socialDialog(title,body,()=>resolve(chosen));body.append(h('div',{class:'story-controls'},btn('Отмена',dlg.close),btn('Подтвердить',()=>{chosen=true;dlg.close();},'primary')));});}
function localImageSize(bytes){
  const jpg=jpegDimensions(bytes);if(jpg)return jpg;
  if(bytes.length>=24&&[137,80,78,71,13,10,26,10].every((n,i)=>bytes[i]===n)&&String.fromCharCode(...bytes.slice(12,16))==='IHDR'){
    const v=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);return {width:v.getUint32(16),height:v.getUint32(20)};}
  return null;
}
/** Local JPEG/PNG only, strip EXIF and resize before upload. No URLs accepted. */
export async function encodeSocialImage(file,avatarOnly=false){
  if(!file||file.size<10||file.size>15*1024*1024)throw Error('Выберите JPEG или PNG до 15 МБ');
  const bytes=new Uint8Array(await file.arrayBuffer()),dims=localImageSize(bytes);
  if(!dims||!dims.width||!dims.height||dims.width>8000||dims.height>8000||dims.width*dims.height>20_000_000)throw Error('Неподдерживаемое или слишком большое изображение');
  const bitmap=await createImageBitmap(file);try{
    const canvas=document.createElement('canvas'), limit=avatarOnly?AVATAR_IMAGE_LIMIT:STORY_IMAGE_LIMIT;
    const sx=avatarOnly?Math.max(0,(bitmap.width-Math.min(bitmap.width,bitmap.height))/2):0;
    const sy=avatarOnly?Math.max(0,(bitmap.height-Math.min(bitmap.width,bitmap.height))/2):0;
    const sw=avatarOnly?Math.min(bitmap.width,bitmap.height):bitmap.width, sh=avatarOnly?sw:bitmap.height;
    for(const side of avatarOnly?[192,160,128]:[960,760,600,480]){
      const ratio=Math.min(1,side/Math.max(sw,sh));canvas.width=Math.max(1,Math.round(sw*ratio));canvas.height=Math.max(1,Math.round(sh*ratio));
      const g=canvas.getContext('2d');g.fillStyle='#ffffff';g.fillRect(0,0,canvas.width,canvas.height);g.drawImage(bitmap,sx,sy,sw,sh,0,0,canvas.width,canvas.height);
      for(const q of [.85,.72,.58,.42]){const b64=canvas.toDataURL('image/jpeg',q).split(',')[1];if(validJpeg(b64,limit,avatarOnly?256:2048))return b64;}
    }
    throw Error('Фото не удалось сжать до допустимого размера');
  }finally{bitmap.close();}
}
export function renderProfile(p,reg){
  const c=ctx.client,s=c.social,pr=c.state.profile;
  const photo=h('div',{class:'social-profile-avatar'}), heading=h('b',null,pr.name), name=h('input',{class:'inp',maxlength:40,value:pr.name}), bio=h('textarea',{class:'inp',maxlength:160,rows:3,value:pr.bio||''});
  const status=h('p',{class:'hint','role':'status'}), pick=h('input',{type:'file',accept:'image/jpeg,image/png',hidden:true});
  const drawPhoto=()=>{heading.textContent=pr.name;clear(photo).append(avatar(pr.id,pr.name,92));};drawPhoto();const off=c.on('social',drawPhoto);reg?.(off);
  const choose=btn('Выбрать фото',()=>pick.click());
  pick.onchange=async()=>{choose.disabled=true;try{const data=await encodeSocialImage(pick.files[0],true);if(!s.setAvatar(data))throw Error('Для изменения аватара нужно соединение с сервером');status.textContent='Фото отправлено. Ожидаем изображение с сервера.';if(s.avatars.get(c.me)===data){status.textContent='Аватар обновлён';return;}let timer; const stop=c.on('social',()=>{if(s.avatars.get(c.me)===data){clearTimeout(timer);stop();status.textContent='Аватар обновлён';}});timer=setTimeout(()=>{stop();if(s.avatars.get(c.me)!==data)status.textContent='Сервер не подтвердил аватар. Проверьте соединение.';},8000);}catch(e){status.textContent=e.message;}finally{pick.value='';choose.disabled=false;}};
  p.append(h('div',{class:'social-profile'},photo,h('div',null,heading,h('p',{class:'hint sel'},'BAG ID: @'+pr.id),btn('Копировать BAG ID',async()=>{try{await navigator.clipboard.writeText(pr.id);toast('BAG ID скопирован');}catch{toast('Не удалось скопировать');}}),choose,pick)),
    h('label',{class:'field'},h('span',null,'Имя (видят собеседники)'),name),h('label',{class:'field'},h('span',null,'О себе'),bio),
    btn('Сохранить профиль',()=>{if(!name.value.trim()){toast('Введите имя');return;}if(ctx.calls?.busy||ctx.group?.active){toast('Измените имя после звонка');return;}c.setBio(bio.value);c.setName(name.value);drawPhoto();status.textContent='Профиль сохранён. Имя обновится при соединении; описание остаётся на устройстве и передаётся при привязке нового устройства.';},'primary'),status,
    h('p',{class:'hint'},'Фото и имя обновляются через сервер. Поле «О себе» пока не передаётся собеседникам сервером BAG; оно хранится локально и входит в пакет привязки аккаунта.'));
}
export function renderStoryPrivacy(p,reg){
  const c=ctx.client,s=c.social, box=h('section',{class:'social-privacy'}), select=h('select',{class:'inp'},h('option',{value:'public'},'Все подписчики'),h('option',{value:'contacts'},'Мои контакты')), status=h('p',{class:'hint','role':'status'});
  const views=h('input',{type:'checkbox',checked:c.state.settings.storyViews!==false,onchange:e=>s.setViews(e.target.checked)});
  const listbox=h('div',{class:'social-contact-checks'});const checkTools=h('div',{class:'story-controls'},btn('Отметить всех',()=>{for(const i of listbox.querySelectorAll('input'))i.checked=true;}),btn('Снять все отметки',()=>{for(const i of listbox.querySelectorAll('input'))i.checked=false;}));
  const drawChecks=()=>{clear(listbox);const current=new Set(s.policy?.contacts||[]);for(const ct of c.state.contacts)listbox.append(h('label',{class:'social-check'},h('input',{type:'checkbox',value:ct.id,checked:current.has(ct.id)}),ct.name+' (@'+ct.id+')'));listbox.hidden=select.value!=='contacts';checkTools.hidden=listbox.hidden;};
  select.onchange=drawChecks;
  const save=btn('Подтвердить аудиторию',async()=>{const picked=[...listbox.querySelectorAll('input:checked')].map(x=>x.value);const message=select.value==='contacts'?`Разрешить истории только ${picked.length} выбранным контактам на всех устройствах? Изменение касается уже опубликованных историй.`:'Открыть все действующие и новые истории всем подписчикам? Это изменит аудиторию на всех устройствах.';
    if(!await ask('Изменить аудиторию?',message))return;save.disabled=true;try{const r=await s.setAudience(select.value,picked);status.textContent=r.ok?'Сервер подтвердил аудиторию':(errors[r.reason]||'Сервер не подтвердил аудиторию');}finally{save.disabled=false;}});
  const draw=()=>{save.disabled=!s.policy||!s.guard||c.conn!=='online'||!!s.policyRequest; if(!s.policy||!s.guard)status.textContent='Аудитория не подтверждена безопасным протоколом. Публикация отключена.';else{select.value=s.policy.audience;status.textContent=s.policy.audience==='contacts'?`Сервер: мои контакты (${s.policy.contacts.length})`:'Сервер: все подписчики';} drawChecks();};
  // Do not overwrite in-progress choices on every unrelated status event.
  let last='';const off=c.on('social',()=>{const next=JSON.stringify([s.policy,s.guard,c.conn]);if(next!==last){last=next;draw();}});reg?.(off);draw();last=JSON.stringify([s.policy,s.guard,c.conn]);
  box.append(h('h3',null,'Истории'),h('label',{class:'social-check'},views,'Показывать автору, что я просмотрел историю'),h('label',{class:'field'},h('span',null,'Аудитория всех историй'),select),checkTools,listbox,save,status,h('p',{class:'hint'},'Статусы, фото и комментарии хранятся 24 часа на сервере без сквозного шифрования. Для приватной публикации обязательно серверное подтверждение.'));p.append(box);
}
export function openContacts(){
  const c=ctx.client, q=h('input',{class:'inp',placeholder:'Имя или BAG ID',oninput:draw}),list=h('div',{class:'social-scroll'}),body=h('div',{class:'social-body'},q,list);let dlg;
  function draw(){const term=q.value.trim().toLowerCase();clear(list);for(const ct of [...c.state.contacts].filter(x=>!term||(x.name+' '+x.id).toLowerCase().includes(term)).sort((a,b)=>Number(b.fav)-Number(a.fav)||a.name.localeCompare(b.name,'ru'))){
    list.append(h('div',{class:'social-row'},avatar(ct.id,ct.name,44,c.online.has(ct.id)),h('div',{class:'grow'},h('b',null,ct.name),h('small',null,'@'+ct.id)),btn(ct.fav?'★':'☆',()=>{c.setFavoriteContact(ct.id,!ct.fav);draw();}),btn('Написать',()=>{c.state.chats[ct.id]||={unread:0,lastTime:0};c.changed();dlg.close();ctx.openChatById(ct.id);}),btn('Удалить контакт',async()=>{if(await ask('Удалить контакт?', 'Переписка сохранится. Аудиторию историй изменяйте отдельно.')){c.removeContact(ct.id);draw();}},'danger')));}
    if(!list.children.length)list.append(h('p',{class:'hint'},'Контакты не найдены.'));
    if(/^[a-z0-9_]{4,20}$/.test(term)&&!c.state.contacts.some(x=>x.id===term)&&term!==c.me)list.append(btn('Найти @'+term,async()=>{const r=await c.lookup(term);if(!r?.found){toast(r?'Пользователь не найден':'Сервер не ответил');return;}c.ensureContact(r.id,r.name);c.changed();draw();}));}
  const off=c.on('social',draw);dlg=socialDialog('Контакты',body,off);draw();q.focus();
}
export function openCallHistory(){const c=ctx.client,s=c.social,list=h('div',{class:'social-scroll'});let dlg;
  const draw=()=>{clear(list);for(const e of s.local.calls)list.append(h('div',{class:'social-row'},avatar(e.peer,c.nameOf(e.peer),40),h('div',{class:'grow'},h('b',null,e.group?'Групповой звонок':c.nameOf(e.peer)),h('small',null,`${e.incoming?'Входящий':'Исходящий'} · ${e.video?'Видео':'Аудио'} · ${fmtListTime(e.time)} · ${e.duration?fmtDur(e.duration):({done:'Завершён',missed:'Пропущен',failed:'Не удался',rejected:'Отклонён'}[e.result]||'Не состоялся')}`)),!e.group&&btn('Позвонить',()=>{if(ctx.calls.busy){toast('Уже идёт звонок');return;}dlg.close();ctx.calls.startCall(e.peer,e.video);})));if(!list.children.length)list.append(h('p',{class:'hint'},'На этом устройстве звонков пока нет.'));};
  dlg=socialDialog('История звонков',h('div',{class:'social-body'},btn('Очистить список',async()=>{if(await ask('Очистить историю звонков?', 'История удалится только на этом компьютере.')){s.local.calls=[];s.persistLocal();draw();}},'danger'),list));draw();}
export function openStories(){
  const c=ctx.client,s=c.social,list=h('div',{class:'social-scroll'}),body=h('div',{class:'social-body'});let dlg;
  const draw=()=>{clear(list);const groups=new Map();for(const st of s.list){const l=groups.get(st.author)||[];l.push(st);groups.set(st.author,l);}for(const [author,items] of groups)list.append(btn('',()=>{dlg.close();openStoryViewer(items[0]);},'social-story-entry'));
    [...list.children].forEach((b,i)=>{const [author,items]=[...groups.entries()][i];const unseen=items.filter(x=>!s.local.seen[storyKey(x.author,x.sid)]).length;b.append(avatar(author,author===c.me?c.state.profile.name:c.nameOf(author),44),h('span',null,author===c.me?'Моя история':c.nameOf(author),h('small',null,`${items.length} · ${author===c.me?'свои':unseen+' новых'}`)));});
    if(!list.children.length)list.append(h('p',{class:'hint'},c.conn==='online'?'Нет доступных историй':'Подключитесь к серверу для проверки доступа к историям.'));};
  const off=c.on('social',draw);body.append(btn('Новая история',()=>{dlg.close();openStoryComposer();},'primary'),h('p',{class:'hint'},'Истории доступны 24 часа. Видео публикации текущий протокол BAG не поддерживает. Показываются до 256 свежих историй.'),list);dlg=socialDialog('Истории',body,off);draw();
}
function openStoryComposer(){
  const c=ctx.client,s=c.social, text=h('textarea',{class:'inp',rows:3,maxlength:500,placeholder:'Текст истории'}), color=h('input',{type:'color',value:'#7044ae'}), picture=h('input',{type:'file',accept:'image/jpeg,image/png'}),preview=h('div',{class:'story-preview'}),status=h('p',{class:'hint','role':'status'});let img=null,busy=false,dlg,draftPolicy=s.policy?structuredClone(s.policy):null;
  const samePolicy=()=>JSON.stringify(draftPolicy)===JSON.stringify(s.policy);
  const draw=()=>{clear(preview);preview.style.background=color.value;if(img)preview.append(h('img',{src:'data:image/jpeg;base64,'+img,alt:'Предпросмотр фото'}));if(text.value)preview.append(h('div',{class:'story-caption'},text.value));};text.oninput=draw;color.oninput=draw;
  picture.onchange=async()=>{busy=true;publish.disabled=true;try{img=picture.files.length?await encodeSocialImage(picture.files[0]):null;status.textContent='Фото готово';}catch(e){img=null;picture.value='';status.textContent=e.message;}finally{busy=false;publish.disabled=!s.policy||!s.guard||!s.durable||!samePolicy();draw();}};
  const publish=btn('Опубликовать',async()=>{if(busy)return;busy=true;publish.disabled=true;try{const r=await s.publish({text:text.value,img,color:parseInt(color.value.slice(1),16),expectedPolicy:draftPolicy});if(report(r)){toast('История опубликована');dlg.close();openStories();}else status.textContent=errors[r.reason]||'Сервер не подтвердил публикацию.';}finally{busy=false;publish.disabled=!s.policy||!s.guard||!s.durable||!samePolicy();}},'primary');
  const audience=h('p',{class:'hint'});const acceptAudience=btn('Подтвердить новую аудиторию',async()=>{if(!s.policy||!s.guard)return;const proposed=structuredClone(s.policy);if(await ask('Аудитория изменилась',proposed.audience==='contacts'?'Разрешить этой истории выбранные контакты ('+proposed.contacts.length+')?':'Опубликовать для всех подписчиков?')){if(JSON.stringify(proposed)!==JSON.stringify(s.policy)){toast('Аудитория снова изменилась. Проверьте её ещё раз.');return;}draftPolicy=proposed;redraw();}});const redraw=()=>{audience.textContent=s.policy&&s.guard?`Аудитория: ${s.policy.audience==='contacts'?'мои контакты ('+s.policy.contacts.length+')':'все подписчики'}${samePolicy()?'':' · изменилась, требуется подтверждение'}`:'Безопасная аудитория не подтверждена. Публикация отключена.';publish.disabled=busy||!s.policy||!s.guard||!s.durable||!samePolicy();acceptAudience.hidden=samePolicy()||!s.policy;}; const off=c.on('social',redraw);
  dlg=socialDialog('Новая история',h('div',{class:'social-body'},preview,text,h('label',{class:'field'},'Цвет фона',color),h('label',{class:'field'},'Фото JPEG / PNG',picture),btn('Убрать фото',()=>{img=null;picture.value='';draw();}),audience,acceptAudience,publish,status),off);draw();redraw();
}
export function openStoryViewer(initial){
  const c=ctx.client,s=c.social,stage=h('div',{class:'story-preview story-view'}),title=h('b'),count=h('span'),controls=h('div',{class:'story-controls'}),comments=h('div',{class:'social-scroll story-comments'}),edit=h('textarea',{class:'inp',rows:2,maxlength:300,placeholder:'Комментарий'}),stats=h('div',{class:'hint'}),reactions=h('div',{class:'story-controls'});let current=initial, timer=null,paused=false,dlg,lastKey='';
  const clearTimer=()=>{clearTimeout(timer);timer=null;};const arm=()=>{clearTimer();if(!paused&&!document.hidden&&dlg?.el.open)timer=setTimeout(()=>move(1),5500);};
  const pause=btn('Пауза',()=>{paused=!paused;pause.textContent=paused?'Продолжить':'Пауза';arm();});
  function move(delta){const all=s.list,idx=all.findIndex(x=>storyKey(x.author,x.sid)===storyKey(current.author,current.sid)), next=all[idx+delta]; if(idx<0||!next){dlg.close();return;}current=next;draw(true);}
  const next=btn('Следующая',()=>move(1)),prev=btn('Предыдущая',()=>move(-1));controls.append(prev,pause,next);
  const send=btn('Отправить комментарий',async()=>{paused=true;pause.textContent='Продолжить';clearTimer();const value=edit.value;if(report(await s.comment(current,value)))edit.value='';});
  const erase=btn('Удалить историю',async()=>{const target=current;paused=true;pause.textContent='Продолжить';clearTimer();if(await ask('Удалить историю?', 'Она будет удалена у всех подписчиков.')&&report(await s.deleteStory(target)))dlg.close();},'danger');
  function draw(force=false){if(!s.isLive(current)){dlg?.close();return;}const key=storyKey(current.author,current.sid),changed=key!==lastKey;if(changed||force){lastKey=key;clear(stage);stage.style.background=storyColor(current.color);if(current.img)stage.append(h('img',{src:'data:image/jpeg;base64,'+current.img,alt:'Фото истории'}));if(current.text)stage.append(h('div',{class:'story-caption'},current.text));title.textContent=current.author===c.me?'Моя история':c.nameOf(current.author);const order=s.list;const idx=order.findIndex(x=>storyKey(x.author,x.sid)===key);count.textContent=`${idx+1}/${order.length}`;prev.disabled=idx<=0;next.disabled=idx===order.length-1;edit.value='';s.view(current);arm();}
    clear(comments);for(const item of s.comments.get(key)?.list||[]){comments.append(h('div',{class:'story-comment'},h('b',null,item.from===c.me?'Вы':c.nameOf(item.from)),h('p',null,item.text),(item.from===c.me||current.author===c.me)&&btn('Удалить комментарий',async()=>{paused=true;pause.textContent='Продолжить';clearTimer();report(await s.deleteComment(current,item));})));}const own=current.author===c.me;erase.hidden=!own;const stat=s.stats.get(key);stats.textContent=own?`Просмотры: ${Object.keys(stat?.views||{}).length} · Реакции: ${Object.keys(stat?.reacts||{}).length}`:'';
    if(own&&stat)for(const [id,t] of Object.entries(stat.views||{}))stats.append(h('div',null,c.nameOf(id),' · ',fmtListTime(t),stat.reacts?.[id]?' '+stat.reacts[id]:''));clear(reactions);if(!own)for(const e of ['👍','❤️','😂','😮','😢','🙏']){const selected=s.local.reacted[key]?.emoji===e;const b=btn(e,async()=>{paused=true;pause.textContent='Продолжить';clearTimer();report(await s.react(current,selected?'':e));});b.setAttribute('aria-pressed',String(selected));reactions.append(b);}}
  const expiry=setInterval(()=>{if(!s.isLive(current))dlg?.close();},1000);const off=c.on('social',()=>draw()),visibility=()=>arm();document.addEventListener('visibilitychange',visibility);edit.onfocus=()=>{paused=true;pause.textContent='Продолжить';clearTimer();};
  dlg=socialDialog('Просмотр истории',h('div',{class:'social-body'},h('div',{class:'story-controls'},title,count),stage,controls,stats,reactions,erase,h('h3',null,'Комментарии'),comments,edit,send),()=>{clearInterval(expiry);clearTimer();off();document.removeEventListener('visibilitychange',visibility);});
  dlg.el.addEventListener('keydown',e=>{if(e.target===edit)return;if(e.key==='ArrowLeft'){e.preventDefault();move(-1);}else if(e.key==='ArrowRight'){e.preventDefault();move(1);}});draw(true);
}
