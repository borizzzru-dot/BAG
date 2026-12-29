// Shared BAG surface palette for the native Windows title bar. The native
// control background stays opaque (consistent contrast and OS hit testing),
// while glass decorations fade into that exact base on the custom drag area.
import {contrast,mix} from './themes.js';
import {blendOver} from './glass-design.js';

const validHex=v=>typeof v==='string'&&/^#[0-9a-f]{6}$/i.test(v);
const read=(v,f)=>validHex(v)?v.toUpperCase():f;
export const CAPTION_HEIGHT=36;
export function captionPalette(theme,appearance={}){
  const dark=theme?.base==='dark',c=appearance.colors||{},vars=appearance.vars||{};
  const panel=read(vars['--panel'],dark?'#172336':'#F2F6FD');
  const wallpaper=read(vars['--bgbase'],dark?'#08111E':'#E8F5FC');
  const tint=read(c.tint,panel),ink=read(c.text,dark?'#FFFFFF':'#101D32');
  const glass=appearance.mode!='off'&&!appearance.accessible;
  const alpha=glass&&Number.isFinite(c.chrome)?Math.max(.82,Math.min(1,c.chrome)):1;
  let bg=blendOver(tint,wallpaper,alpha);
  // A restrained, directional glass highlight stays inside the drag area:
  // the rightmost native button region uses exactly the same base background.
  const accent=read(c.accent,ink),target=dark?'#FFFFFF':'#000000';
  let gleam=glass?mix(bg,accent,.07):bg;
  function minimum(fg){return Math.min(contrast(fg,bg),contrast(fg,gleam),...(glass?['#000000','#FFFFFF'].map(back=>contrast(fg,blendOver(gleam,back,.92))):[]))}
  let fg=ink;
  if(minimum(fg)<4.5)fg=minimum('#FFFFFF')>=minimum('#000000')?'#FFFFFF':'#000000';
  if(minimum(fg)<4.5){
    for(let i=0;i<12&&Math.max(minimum('#FFFFFF'),minimum('#000000'))<4.5;i++){
      bg=mix(bg,dark?'#000000':'#FFFFFF',.15);gleam=bg;
    }
    fg=minimum('#FFFFFF')>=minimum('#000000')?'#FFFFFF':'#000000';
  }
  const line=glass?mix(bg,target,dark?.18:.12):mix(bg,fg,.20);
  return {color:bg.toUpperCase(),symbolColor:fg.toUpperCase(),gleam:gleam.toUpperCase(),border:line.toUpperCase(),glass};
}

let serial=0;
const hexUpper=v=>read(v,'#000000');
/** No geometry guesswork: Chromium exposes the actual safe title-bar region
 * and height. Hidden/fullscreen windows do not reserve a second title bar. */
export function captionInset(doc=document){
  const h=doc.getElementById('bag-caption')?.getBoundingClientRect().height;
  return Number.isFinite(h)&&h>0?Math.ceil(h):0;
}
export function installCaptionGeometry(){
  const overlay=navigator.windowControlsOverlay,root=document.documentElement;
  let nativeFullscreen=false;
  const update=()=>{
    // Electron 45 on Windows can retain the most recent custom WCO rectangle
    // while the real native caption has zero height. Native window state wins.
    const rect=!nativeFullscreen&&overlay?.visible?overlay.getTitlebarAreaRect():null;
    root.dataset.captionOverlay=rect&&rect.height>0&&rect.width>0?'on':'off';
  };
  if(overlay){
    overlay.addEventListener('geometrychange',update);
    window.addEventListener('resize',update);
  }
  const fullscreenState=state=>{if(typeof state?.fullscreen==='boolean'){nativeFullscreen=state.fullscreen;update();}};
  window.native?.onCallFocusState?.(fullscreenState);
  window.native?.callFocusState?.()?.then(fullscreenState).catch(()=>{});
  update();
}
export function applyCaptionTheme(theme,appearance,native){
  const p=captionPalette(theme,appearance),id=++serial,root=document.documentElement;
  function paint(value){
    root.style.setProperty('--bag-caption-bg',value.color);
    root.style.setProperty('--bag-caption-fg',value.symbolColor);
    root.style.setProperty('--bag-caption-gleam',value.gleam);
    root.style.setProperty('--bag-caption-edge',value.border);
    root.dataset.captionGlass=value.glass?'on':'off';
  }
  paint(p);root.dataset.captionApplied='pending';
  // Main owns symbolColor/background of real window controls. On Windows
  // high-contrast themes it can supply actual system colors, not guesses.
  if(!native?.titleBarTheme){root.dataset.captionApplied='off';return;}
  Promise.resolve(native.titleBarTheme({color:p.color,symbolColor:p.symbolColor})).then(actual=>{
    if(id!==serial)return;
    if(!actual||!validHex(actual.color)||!validHex(actual.symbolColor)){
      root.dataset.captionApplied='off';return;
    }
    const current={...p,color:hexUpper(actual.color),symbolColor:hexUpper(actual.symbolColor)};
    if(actual.system){current.gleam=current.color;current.border=current.symbolColor;current.glass=false;}
    paint(current);root.dataset.captionApplied='on';
  }).catch(()=>{if(id===serial)root.dataset.captionApplied='off';});
}
