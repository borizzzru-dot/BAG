// Android profile tokens, adapted to desktop DIPs. Shared light/dark frost/ink
// from GlassProfile.kt; controlled scrims keep foreground and backgrounds separate.
import {androidPalette,contrast,mix,pickOn,hexToRgb,rgbToHex} from './themes.js';
export const GLASS_DEFAULTS=Object.freeze({color:'theme',scale:100,corners:100,transparency:50,blur:50,depth:50,highlight:100,readable:false});
export const QUALITY_LABELS=Object.freeze({realistic:'Реалистичный',natural:'Естественный',soft:'Мягкий',off:'Без эффектов'});
const clamp=(v,min,max,f)=>typeof v==='number' && Number.isFinite(v)?Math.min(max,Math.max(min,Math.round(v))):f;
const validHex=v=>typeof v==='string'&&/^#[0-9a-f]{6}$/i.test(v);
export function normalizeGlass(o){
 o=o&&typeof o==='object'?o:{};
 return {color:validHex(o.color)?o.color.toUpperCase():'theme',scale:clamp(o.scale,85,120,100),corners:clamp(o.corners,60,150,100),transparency:clamp(o.transparency,0,100,50),blur:clamp(o.blur,0,100,50),depth:clamp(o.depth,0,100,50),highlight:clamp(o.highlight,0,100,100),readable:o.readable===true};
}
export function requestedQuality(p={}){
 return Object.hasOwn(QUALITY_LABELS,p.glassQuality)?p.glassQuality:({liquid:'realistic',frosted:'soft',off:'off'})[p.fx]||'realistic';
}
export function effectiveGlass(p={},env={}){
 const requested=requestedQuality(p),c=normalizeGlass(p.glass);
 const accessible=c.readable||env.highContrast===true||env.forcedColors===true||env.reducedTransparency===true;
 const constrained=env.softwareGpu===true||env.backdrop===false||(Number.isFinite(env.cores)&&env.cores>0&&env.cores<=2)||(Number.isFinite(env.memory)&&env.memory>0&&env.memory<=2);
 const quality=requested==='off'?'off':accessible||constrained?'soft':requested;
 const mode=quality==='off'?'off':quality==='soft'?'frosted':quality==='realistic'&&env.refraction!==false?'refraction':'blur';
 return {requested,quality,mode,c,accessible,constrained};
}
// The opacity against arbitrary content is bounded by contrast; the outer shell
// only views our controlled wallpaper, so can safely be substantially clearer.
const paletteLight={bg:'#E8F5FC',panel:'#F2F6FD',panel2:'#E6EEF9',line:'#607795',text:'#142337',muted:'#34445A',accent:'#184384',inBubble:'#F2F6FD',outBubble:'#D8E7F6',a1:'#DFEBF9',a2:'#F6F3FE',a3:'#E5F4F3',bgbase:'#E8F5FC'};
const paletteDark={bg:'#08111E',panel:'#172336',panel2:'#243043',line:'#7F98B7',text:'#F7F9FD',muted:'#E0E8F6',accent:'#CEE5FF',inBubble:'#172336',outBubble:'#293950',a1:'#192C40',a2:'#10182A',a3:'#0A1D28',bgbase:'#08111E'};
export function designPalette(theme){
 const dark=theme?.base==='dark',def=dark?paletteDark:paletteLight;
 const skin=androidPalette(theme?.id);
 if(skin)return {...skin,a1:mix(skin.accent,skin.bg,.78),a2:mix(skin.outBubble,skin.bg,.55),a3:mix(skin.link,skin.bg,.85),bgbase:skin.bg};
 if(!theme?.colors)return {...def};
 const x=theme.colors;
 return {...def,...x,inBubble:x.panel2,outBubble:mix(x.accent,x.panel,dark?.78:.80)};
}
export function safeColor(hex, backgrounds, goal, target){
 let v=hex;
 for(let i=0;i<64&&backgrounds.some(bg=>contrast(v,bg)<goal);i++)v=mix(v,target,.085);
 return v;
}
export function blendOver(fg,bg,a){const p=hexToRgb(fg),q=hexToRgb(bg);return rgbToHex(...p.map((x,i)=>x*a+q[i]*(1-a)));}
function getAlpha(base,min,max,transparency){
 return transparency<50?base+(max-base)*(50-transparency)/50:transparency>50?base-(base-min)*(transparency-50)/50:base;
}
function safeAlpha(tint,ink,muted,requested,backgrounds,goal=5){
 let a=requested;
 for(let i=0;i<101;i++,a=Math.min(1,a+.01))if(backgrounds.every(bg=>{const b=blendOver(tint,bg,a);return contrast(ink,b)>=goal&&contrast(muted,b)>=goal;}))return Math.round(a*1000)/1000;
 return 1;
}
const rgba=(hex,a)=>{const [r,g,b]=hexToRgb(hex);return `rgba(${r},${g},${b},${a.toFixed(3)})`;};
const px=n=>Math.round(n*100)/100+'px';
export function buildGlassDesign(theme,customAccent,prefs={},env={}){
 const e=effectiveGlass(prefs,env),c=e.c,p=designPalette(theme),dark=theme?.base==='dark',target=dark?'#FFFFFF':'#101D32';
 const frost=dark?'#101722':'#F2F6FD';
 // Tint is deliberately blended, not unrestricted recoloring beneath text.
 const baseTint=c.color==='theme'?p.panel:mix(c.color,frost,dark?.84:.86);
 const bg=[p.bg,p.bgbase,p.a1,p.a2,p.a3].filter(Boolean);
 const tint=safeColor(baseTint,[p.text],5,dark?'#101722':'#F2F6FD');
 const text=safeColor(p.text,[tint,p.panel,p.panel2,...bg],5,target);
 const muted=safeColor(p.muted,[tint,p.panel,p.panel2,...bg],5,target);
 const opaque=e.mode==='off'||e.accessible;
 const soft=e.quality==='soft';
 const base=e.quality==='realistic'?(dark?.47:.22):e.quality==='natural'?(dark?.61:.50):(dark?.83:.88);
 let shell=e.mode==='off'?1:getAlpha(base,soft?(dark?.74:.78):(dark?.45:.20),.96,c.transparency);
 if(opaque)shell=1;else shell=safeAlpha(tint,text,muted,shell,bg);
 const arbitrary=['#000000','#FFFFFF',...bg];
 let chrome=opaque?1:safeAlpha(tint,text,muted,Math.max(shell,soft?.87:.68),arbitrary);
 let msg=opaque?1:safeAlpha(tint,text,muted,Math.max(shell,dark?.86:.89),arbitrary);
 const menu=opaque?1:Math.max(chrome,.94);
 const accentBase=validHex(customAccent)?customAccent:p.accent;
 const visibleShell=bg.map(b=>blendOver(tint,b,shell)),visibleChrome=arbitrary.map(b=>blendOver(tint,b,chrome));
 const outCandidate=validHex(customAccent)?mix(customAccent,tint,dark?.77:.80):p.outBubble;
 const out=safeColor(outCandidate,[text,muted],5,dark?'#101722':'#F2F6FD');
 const inColor=safeColor(p.inBubble||tint,[text,muted],5,dark?'#101722':'#F2F6FD');
 const inAlpha=opaque?1:safeAlpha(inColor,text,muted,msg,arbitrary);
 const accent=safeColor(accentBase,[p.panel,p.panel2,tint,out,inColor,...visibleShell,...visibleChrome,...arbitrary.map(b=>blendOver(inColor,b,inAlpha))],5,target);
 const control=pickOn(accent);
 const border=safeColor(p.line,[p.panel,p.panel2,tint],3,target);
 const danger=safeColor(dark?'#FF8F92':'#B32636',[p.panel,p.panel2,tint,out,inColor,...visibleChrome],5,target);
 const ok=safeColor(dark?'#78E2AC':'#14683C',[p.panel,p.panel2,tint,out,inColor,...visibleChrome],5,target);
 const warn=safeColor(dark?'#FFDA8A':'#8B5000',[p.panel,p.panel2,tint,out,inColor,...visibleChrome],5,target);
 const edge=(dark?.30:.75)*(.25+.75*c.highlight/100),edge2=(dark?.12:.32)*(.25+.75*c.highlight/100);
 const blur=e.mode==='off'||e.mode==='frosted'?0:e.quality==='realistic'?2.4:4;
 const blurPx=blur===0?0:c.blur<=50?blur*c.blur/50:blur+(18-blur)*(c.blur-50)/50;
 const depth=e.mode==='refraction'?(c.depth<=50?c.depth/50:1+(c.depth-50)/100)*12:0;
 const scale=c.scale/100,r=c.corners/100;
 return { ...e, colors:{text,muted,tint,accent,out,inColor,shell,chrome,msg,inAlpha}, depth,
 vars:{
  '--bg':p.bg,'--panel':p.panel,'--panel2':p.panel2,'--text':text,'--muted':muted,'--line':border,'--danger':danger,'--ok':ok,'--bag-warning':warn,'--accent':accent,'--accent-t':control,'--out':out,'--in':inColor,
  '--a1':p.a1,'--a2':p.a2,'--a3':p.a3,'--bgbase':p.bgbase,
  '--g-fill':rgba(tint,chrome),'--g-fill2':rgba(tint,shell),'--in-fill':rgba(inColor,inAlpha),
  '--bag-shell':rgba(tint,shell),'--bag-chrome':rgba(tint,chrome),'--bag-menu':rgba(tint,menu),'--bag-msg-out':out,
  '--bag-selected':out,'--bag-primary':accent,'--bag-primary-fg':control,'--bag-hover':mix(p.panel2,accent,dark?.12:.09),
  '--g-edge':opaque?p.line:rgba('#FFFFFF',edge),'--g-edge2':opaque?p.line:rgba('#FFFFFF',edge2),
  '--g-inner':opaque?'0 0 0 transparent':`inset 0 1px 0 ${rgba('#FFFFFF',edge)},inset 0 -1px 0 ${rgba('#FFFFFF',edge2)}`,
  '--g-shadow':opaque?'0 0 0 transparent':dark?'0 8px 28px rgba(0,0,0,.28)':'0 6px 24px rgba(20,46,75,.12)',
  '--r-card':px(24*r),'--r-pill':px(24*r),'--r-bubble':px(18*r),'--r-ctl':px(13*r),
  '--bag-unit-gap':px(8*scale),'--bag-pad':px(10*scale),'--bag-chat-pad':px(8*scale),'--bag-row-height':px(56*scale),
  '--bag-chrome-height':px(Math.max(48,52*scale)),'--bag-blur':px(blurPx),'--bag-depth':String(depth)
 }};
}
