// One trusted about:blank native child; never boot a second BAG client.
// Nodes are adopted, not cloned: event handlers, draft, selection and scroll
// belong to the original chat controller. The main renderer owns all IPC.
let childDoc=null,interactionDoc=null;
function rememberInteraction(e){const d=e.currentTarget;interactionDoc=d;queueMicrotask(()=>{if(interactionDoc===d)interactionDoc=null;});}
const interactionEvents=['click','contextmenu','keydown','change','drop','paste'];
function bindInteractions(doc,on){for(const t of interactionEvents)doc[on?'addEventListener':'removeEventListener'](t,rememberInteraction,true);}
bindInteractions(document,true);
const cleanup=new WeakMap();
export function uiDocument(){return interactionDoc?.defaultView&&!interactionDoc.defaultView.closed?interactionDoc:childDoc?.defaultView&&!childDoc.defaultView.closed&&childDoc.hasFocus()?childDoc:document;}
export function uiDocuments(){return childDoc&&childDoc!==document?[document,childDoc]:[document];}
export function onUiDocumentClose(doc,fn){
  const set=cleanup.get(doc)||new Set();cleanup.set(doc,set);set.add(fn);return ()=>set.delete(fn);
}
function closeDocumentUi(doc){
  for(const fn of [...(cleanup.get(doc)||[])]){try{fn();}catch(e){console.error(e);}}cleanup.delete(doc);
}
// Intersection observers belong to a specific document. Rebind lazily when
// nodes are first inserted, and explicitly when the live chat moves.
export function observeOwnerIntersection(node,callback,options,fallback=()=>{}){
  let observer=null,closed=false;
  function bind(){if(closed)return;observer?.disconnect();observer=null;const W=node.ownerDocument.defaultView;if(!W?.IntersectionObserver){fallback();return;}observer=new W.IntersectionObserver(callback,options);observer.observe(node);}
  node.addEventListener('bag-owner-document',bind);queueMicrotask(bind);
  return ()=>{closed=true;observer?.disconnect();node.removeEventListener('bag-owner-document',bind);};
}
function signalOwnerDocument(node){node.dispatchEvent(new Event('bag-owner-document'));for(const n of node.querySelectorAll('[data-media-bound],[data-klipy-host]'))n.dispatchEvent(new Event('bag-owner-document'));}
function syncTheme(doc){
  const src=document.documentElement,dst=doc.documentElement;
  for(const a of ['layout','theme','skin','fx','glassMode','glassQuality','glassDepth']){if(src.dataset[a]!=null)dst.dataset[a]=src.dataset[a];else delete dst.dataset[a];}
  dst.style.cssText=src.style.cssText;
  dst.dataset.captionOverlay='off';dst.style.setProperty('--bag-caption-height','0px');
  const depth=document.querySelector('#bag-lens feDisplacementMap')?.getAttribute('scale');
  if(depth!=null)doc.querySelector('#bag-lens feDisplacementMap')?.setAttribute('scale',depth);
}
export function createDetachedChat({native,node,title,onRedock,onFocus,onKey,beforeRedock=()=>true}){
  if(!node?.isConnected)return null;
  const holder=node.ownerDocument.createElement('div');holder.className='chat detached-chat-placeholder';
  const returnBtn=holder.ownerDocument.createElement('button');returnBtn.className='btn';returnBtn.textContent='Вернуть чат в BAG';holder.append(returnBtn);
  let win;try{win=window.open('about:blank','bag-chat','width=440,height=660');}catch{return null;}
  if(!win)return null;
  let doc,observer,timer,closed=false;
  const originalFocus=node.contains(document.activeElement)?document.activeElement:null;
  function move(target){
    const scroll=node.querySelector('.msgs'),position=scroll?.scrollTop;
    const ta=node.querySelector('textarea'),selection=ta?[ta.selectionStart,ta.selectionEnd,ta.selectionDirection]:null;
    target(node);signalOwnerDocument(node);
    if(scroll&&position!=null)scroll.scrollTop=position;
    if(ta&&selection)ta.setSelectionRange(...selection);
  }
  function redock({close=true,force=false}={}){
    if(closed)return true;
    if(!force&&!beforeRedock())return false;
    closed=true;clearInterval(timer);observer?.disconnect();
    try{closeDocumentUi(doc);}catch{}
    try{if(doc)bindInteractions(doc,false);doc?.removeEventListener('keydown',onKey);win.removeEventListener('focus',onFocus);win.removeEventListener('blur',onFocus);win.removeEventListener('beforeunload',unload);}catch{}
    if(interactionDoc===doc)interactionDoc=null;childDoc=null;
    if(holder.isConnected)move(n=>holder.replaceWith(n));
    if(close&&!win.closed){try{win.close();}catch{}}
    onRedock?.();
    originalFocus?.focus({preventScroll:true});
    return true;
  }
  function unload(e){if(!redock({close:false})){e.preventDefault();e.returnValue=false;}}
  function focus(){try{if(native.focusCallWindow)native.focusCallWindow('bag-chat').catch(()=>{});else win.focus();}catch{}}
  try{
    doc=win.document;
    // The about:blank origin and CSP are inherited from the trusted opener.
    // No remote navigation, scripts, account state, preload, or new socket.
    doc.documentElement.lang='ru';doc.title=title;
    for(const link of document.querySelectorAll('head link[rel=stylesheet]')){
      const copy=doc.createElement('link');copy.rel='stylesheet';copy.href=link.href;doc.head.append(copy);
    }
    const aurora=document.querySelector('.aurora');if(aurora)doc.body.append(doc.importNode(aurora,true));
    const lens=document.getElementById('bag-lens')?.closest('svg');if(lens)doc.body.append(doc.importNode(lens,true));
    doc.body.classList.add('bag-detached-chat');
    const root=doc.createElement('div');root.id='root';
    const shell=doc.createElement('div');shell.className='app bag-detached-app';
    const tools=doc.createElement('div');tools.className='detached-tools';
    const pin=doc.createElement('button');pin.className='btn';pin.type='button';pin.textContent='Поверх окон';pin.setAttribute('aria-pressed','false');
    let pinned=false,busy=false;
    pin.onclick=async()=>{if(busy)return;busy=true;try{native.popTop?.('bag-chat',!pinned);if(native.callWindowsState){const state=(await native.callWindowsState())?.find(x=>x.name==='bag-chat');pinned=!!state?.top;}else pinned=!pinned;pin.setAttribute('aria-pressed',String(pinned));}finally{busy=false;}};
    if(native.popTop)tools.append(pin);
    const back=doc.createElement('button');back.className='btn';back.type='button';back.textContent='Вернуть чат';back.onclick=()=>redock();tools.append(back);
    shell.append(tools);root.append(shell);doc.body.append(root);
    const toasts=doc.createElement('div');toasts.id='toasts';doc.body.append(toasts);
    syncTheme(doc);observer=new MutationObserver(()=>syncTheme(doc));observer.observe(document.documentElement,{attributes:true,attributeFilter:['style','data-layout','data-theme','data-skin','data-fx','data-glass-mode','data-glass-quality','data-glass-depth']});
    childDoc=doc;bindInteractions(doc,true);
    node.before(holder);move(n=>shell.append(n));returnBtn.onclick=()=>redock();
    doc.addEventListener('keydown',onKey);win.addEventListener('focus',onFocus);win.addEventListener('blur',onFocus);win.addEventListener('beforeunload',unload);
    timer=setInterval(()=>{if(win.closed)redock({close:false,force:true});},250);
    focus();onFocus?.();node.querySelector('textarea')?.focus({preventScroll:true});
    return {get window(){return win},get document(){return doc},focus,redock};
  }catch(e){console.error('Detached chat',e);redock({force:true});return null;}
}
