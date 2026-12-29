import { uiDocument,onUiDocumentClose } from './detached-chat.js';
import {h,clear} from './util.js';
import {parseReference,referenceText,trendingCategory,reasons} from '../core/klipy.js';
const sessions=new WeakMap();
const PRIVACY='KLIPY получает ваш IP-адрес, запросы, язык, случайный ID устройства и события выбора GIF. BAG не передаёт контакты, ID аккаунта, собеседников или переписку. После согласия видимые GIF загружаются напрямую с KLIPY. Медиа не сохраняются на диске или сервере BAG. Разрешение можно отключить во вкладке GIF.';
const locale=()=>{const l=(navigator.language||'ru-RU').split('-');return l.length>=2&&l[0].length===2&&l[1].length===2?l[0].toLowerCase()+'_'+l[1].toUpperCase():'ru_RU'};
const exact=()=>crypto.randomUUID();
export function klipySession(client,native,confirmBox,toast){
  if(sessions.has(client))return sessions.get(client);
  const settings=client.state.settings ||= {};
  let allowed=settings.klipyAllowed===true, init=Promise.resolve(native.klipyConsent(allowed)), managed=false, keyPromise=null;
  const images=new Map(), listeners=new Set();
  const destroy=(el)=>{const v=images.get(el);if(v){v.stop();images.delete(el)}};
  const observers=new Map();
  const prune=()=>{for(const [d,o] of observers)if(![...images.values()].some(v=>v.doc()===d)){o.disconnect();observers.delete(d);}};
  function watch(doc){if(observers.has(doc))return;const W=doc.defaultView;if(!W)return;const ob=new W.MutationObserver(()=>{for(const [host,v] of images)if(host.ownerDocument!==v.doc())v.bind();else if(!host.isConnected)destroy(host);prune();});ob.observe(doc.documentElement,{childList:true,subtree:true});observers.set(doc,ob);}
  function change(v){
    allowed=v===true;settings.klipyAllowed=allowed;
    if(!allowed){managed=false;keyPromise=null;for(const v of images.values())v.stop()}
    init=Promise.resolve(native.klipyConsent(allowed));client.changed();for(const f of listeners)f(allowed);
    return init;
  }
  let asking=null;
  async function ask(){if(allowed)return true;if(asking)return asking;
    asking=(async()=>{const ok=await confirmBox('Подключить GIF KLIPY?',PRIVACY,'Разрешить GIF KLIPY');if(ok)await change(true);return allowed})().finally(()=>{asking=null});return asking}
  async function key(){
    await init;if(!allowed)return false;
    // Re-read the managed key only through the account's authenticated socket.
    if(managed)return true;
    if(keyPromise)return keyPromise;
    keyPromise=(async()=>{const raw=await client.managedKlipyKey();if(!allowed||!raw)return false;
      return managed=await native.klipyKey(raw)===true})().finally(()=>{keyPromise=null});
    return keyPromise;
  }
  const offConn=client.on('conn',state=>{if(state!=='online'){managed=false;keyPromise=null;native.klipyClearKey?.()}});
  function customer(){
    // Device preference, not a BAG account identifier or contact token.
    if(!/^[a-f0-9-]{36}$/.test(settings.klipyCustomer||'')){settings.klipyCustomer=crypto.randomUUID();client.changed()}
    return settings.klipyCustomer;
  }
  async function request(o,requiresKey=true){
    await init;
    if(!allowed)return {ok:false};
    if(requiresKey&&!await key())return {ok:false,unavailable:true};
    if(!allowed)return {ok:false};
    return native.klipyRequest({...o,id:o.id||exact(),locale:locale(),...(['results','share','report'].includes(o.op)?{customer:customer()}:{} )});
  }
  function loadImage(host,opts,onLoaded=()=>{},onFailure=()=>{}){
    // The element only receives a temporary object URL after explicit consent.
    let id=null,url=null,visible=false,disposed=false,epoch=0,img=null,doc=null,io=null;
    host.dataset.klipyHost='1';
    function release(){if(id)native.klipyCancel(id);id=null;epoch++;if(img){img.removeAttribute('src');img.remove();img=null}if(url)URL.revokeObjectURL(url);url=null;onLoaded(false)}
    async function start(){
      if(disposed||!allowed||!visible||doc?.hidden||id||url)return;
      const e=++epoch;id=exact();
      const result=await request({...opts,op:'media',id},false).catch(()=>({ok:false}));if(e!==epoch||disposed||!allowed||!visible)return;id=null;
      if(!result?.ok){onFailure();return}
      url=URL.createObjectURL(new Blob([result.bytes],{type:result.mime}));
      img=h('img',{alt:'',class:'klipy-img'});img.addEventListener('load',()=>{if(e===epoch)onLoaded(true)},{once:true});
      img.addEventListener('error',()=>{if(e===epoch){release();onFailure()}},{once:true});
      host.prepend(img);img.src=url;
    }
    const visibility=()=>doc?.hidden?release():start();
    const unbind=()=>{io?.disconnect();doc?.removeEventListener('visibilitychange',visibility);};
    const bind=()=>{
      if(disposed)return;
      const next=host.ownerDocument;if(next===doc&&io)return;
      unbind();visible=false;release();doc=next;
      const W=doc.defaultView;if(!W)return;
      io=new W.IntersectionObserver(rows=>{visible=rows.some(r=>r.isIntersecting);if(visible)start();else release()});io.observe(host);
      watch(doc);doc.addEventListener('visibilitychange',visibility);prune();
    };
    const stop=()=>{if(disposed)return;disposed=true;release();unbind();host.removeEventListener('bag-owner-document',bind);delete host.dataset.klipyHost;images.delete(host);prune();};
    images.set(host,{stop,bind,doc:()=>doc});host.addEventListener('bag-owner-document',bind);queueMicrotask(bind);return stop;
  }
  async function report(ref){
    if(!allowed&&!await ask())return;
    const reason=await chooseReason();if(!reason)return;
    const r=await request({op:'report',slug:ref.slug,reason});
    toast(r?.ok&&r.data?'Жалоба отправлена':'Не удалось отправить жалобу');
  }
  function chooseReason(){
    const labels=['Непристойное содержание','Насилие','Ненависть','Домогательства','Спам','Дезинформация','Авторские права','Оскорбление','Незаконное содержание','GIF не работает','Низкое качество','Нерелевантно','Выдача себя за другого','Другое'];
    return new Promise(resolve=>{
      const doc=uiDocument();let off=()=>{};const dialog=h('dialog',{class:'klipy-report'}),sel=h('select',{class:'inp'},reasons.map((v,i)=>h('option',{value:v},labels[i]||v)));
      const close=v=>{off();dialog.close();dialog.remove();resolve(v)};
      dialog.append(h('h3',null,'Пожаловаться на GIF'),sel,h('div',{class:'klipy-row'},h('button',{class:'btn',onclick:()=>close(null)},'Отмена'),h('button',{class:'btn primary',onclick:()=>close(sel.value)},'Отправить жалобу')));
      dialog.addEventListener('cancel',e=>{e.preventDefault();close(null)},{once:true});off=onUiDocumentClose(doc,()=>close(null));doc.body.append(dialog);dialog.showModal();
    });
  }
  const api={get allowed(){return allowed},ask,change,key,request,loadImage,report,cancel:id=>native.klipyCancel(id),subscribe:f=>{listeners.add(f);return()=>listeners.delete(f)},dispose:()=>{offConn?.();for(const o of observers.values())o.disconnect();observers.clear();for(const el of images.keys())destroy(el);listeners.clear();native.klipyConsent(false);sessions.delete(client)}};
  sessions.set(client,api);return api;
}
export function disposeKlipySession(client){sessions.get(client)?.dispose()}
function credit(s){return s?h('small',{class:'klipy-credit'},s):null}
export function klipyCard(ref,session){
  const host=h('div',{class:'klipy-card'});
  if(!session.allowed){host.append(h('button',{class:'btn',onclick:e=>{e.stopPropagation();session.ask()}},'Показать GIF'));return host}
  const body=h('div',{class:'klipy-media'}),status=h('span',{class:'hint'},'GIF');host.append(body,status,credit(ref.credit));
  const load=()=>session.loadImage(body,{kind:'full',url:ref.url},ready=>{status.hidden=ready},()=>{status.hidden=false;clear(status).append(h('button',{class:'btn',onclick:()=>{stop();stop=load()}},'Повторить'))});
  let stop=load();return host;
}
export function klipyPanel(session,onSend,toast){
  const panel=h('div',{class:'klipy-panel'}),search=h('input',{class:'inp',placeholder:'Search KLIPY','aria-label':'Search KLIPY',maxlength:120});
  const body=h('div',{class:'klipy-body'}),action=h('button',{class:'btn'},'Найти GIF');
  let generation=0,stops=[],rpc=null,mode='categories',query='',pageNo=1,more=false,sending=false,loading=false,disposed=false;
  const cancel=()=>{generation++;loading=false;for(const fn of stops)fn();stops=[];if(rpc)session.cancel?.(rpc);rpc=null};
  const heading=h('div',{class:'klipy-row'},search,action),attrib=h('div',{class:'klipy-row klipy-attribution'},h('span',null,'Powered by KLIPY · BAG'),h('button',{class:'btn',onclick:async()=>{await session.change(false);show()}},'Отключить'));
  panel.append(heading,attrib,body);
  function status(msg){clear(body).append(h('p',{class:'hint'},msg))}
  async function show(){
    cancel();clear(body);mode='categories';query='';search.value='';
    search.disabled=action.disabled=!session.allowed;attrib.lastChild.hidden=!session.allowed;
    if(!session.allowed){body.append(h('h3',null,'Перед подключением к KLIPY'),h('p',{class:'hint'},PRIVACY),
      h('button',{class:'btn primary',onclick:async()=>{if(await session.ask())show()}},'Разрешить GIF KLIPY'));return}
    status('Загрузка категорий…');const tag=generation;loading=true;
    rpc=exact();const r=await session.request({op:'categories',id:rpc}).catch(()=>({ok:false}));
    if(disposed||tag!==generation)return;loading=false;
    if(!r?.ok){status(r.unavailable?'Каталог KLIPY не подключён: нужен доступ владельца BAG и связь с сервером.':'Каталог временно недоступен.');
      body.append(h('button',{class:'btn',onclick:show},'Повторить'));return}
    const grid=h('div',{class:'klipy-grid'});clear(body).append(grid);
    for(const cat of [trendingCategory(),...r.data]){
      const tile=h('button',{class:'klipy-tile klipy-cat','aria-label':cat.title,onclick:()=>results(cat.query,1)});
      const placeholder=h('span',{class:'klipy-fallback'},'GIF · Открыть подборку');
      tile.append(placeholder,h('b',{class:'klipy-category-title'},cat.title));grid.append(tile);
      if(cat.cover)stops.push(session.loadImage(tile,{kind:'category',url:cat.cover},loaded=>{placeholder.hidden=loaded}));
    }
  }
  async function results(q,n){
    if(sending||loading||!session.allowed)return;
    if(n===1){cancel();clear(body);mode='results';query=q;search.value=q;pageNo=1}
    loading=true;const tag=generation,progress=h('p',{class:'hint'},'Загрузка GIF…');body.append(progress);
    if(rpc)session.cancel(rpc);rpc=exact();const r=await session.request({op:'results',q,page:n,id:rpc}).catch(()=>({ok:false}));
    if(disposed||tag!==generation)return;loading=false;progress.remove();
    if(!r?.ok){body.append(h('p',{class:'hint'},'GIF временно недоступны'),h('button',{class:'btn',onclick:()=>results(q,n)},'Повторить'));return}
    let grid=body.querySelector('.klipy-grid');
    if(!grid){grid=h('div',{class:'klipy-grid'});body.append(h('button',{class:'btn',onclick:show},'‹ Категории'),grid)}
    body.querySelector('.klipy-more')?.remove();
    for(const item of r.data.items){
      let ready=false;
      const tile=h('button',{class:'klipy-tile','aria-label':item.title,disabled:true,style:{aspectRatio:String(item.aspect)},onclick:async()=>{
        if(!ready||!item.url||sending||!session.allowed)return;
        sending=true;
        const sent=await session.request({op:'share',slug:item.slug,q:query}).catch(()=>({ok:false}));
        if(!disposed&&sent?.ok&&sent.data&&session.allowed){onSend(referenceText(item));return}
        sending=false;toast('Не удалось отправить GIF');
      }});
      const wait=h('span',{class:'hint'},item.thumb?'Загрузка…':'GIF недоступен');tile.append(wait,credit(item.credit));grid.append(tile);
      tile.oncontextmenu=e=>{e.preventDefault();session.report(item)};
      if(item.thumb)stops.push(session.loadImage(tile,{kind:'thumbnail',url:item.thumb,format:item.format},yes=>{ready=yes;tile.disabled=!yes||!item.url;wait.hidden=yes},()=>{wait.textContent='GIF недоступен'}));
    }
    pageNo=n;more=r.data.next&&n<10;
    if(!r.data.items.length)body.append(h('p',{class:'hint'},'Нет GIF'));
    if(more)body.append(h('button',{class:'btn klipy-more',onclick:()=>results(query,pageNo+1)},'Ещё GIF'));
  }
  action.onclick=()=>results(search.value.trim().slice(0,120),1);
  search.onkeydown=e=>{if(e.key==='Enter'){e.preventDefault();action.click()}else if(e.key==='Escape'&&mode==='results'){e.preventDefault();e.stopPropagation();show()}};
  panel.addEventListener('keydown',e=>{if(e.key==='Escape'&&mode==='results'){e.preventDefault();e.stopPropagation();show()}});
  const unsub=session.subscribe(v=>{if(!v)show()});
  show();
  return {element:panel,dispose(){disposed=true;cancel();unsub()},back(){if(mode==='results'){show();return true}return false}};
}
