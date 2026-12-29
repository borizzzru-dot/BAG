// Byte-compatible Android LocationPayload.kt. No network until the user explicitly requests a map.
const num=s=>typeof s==='string'&&/^[+-]?(?:\d+(?:[.,]\d*)?|[.,]\d+)$/.test(s.trim())?Number(s.trim().replace(',','.')):NaN;
function decimal(n){return Object.is(n,-0)?'-0.000000':n.toFixed(6);}
export function locationPoint(lat,lon){const a=typeof lat==='number'?lat:num(lat),b=typeof lon==='number'?lon:num(lon);return Number.isFinite(a)&&Number.isFinite(b)&&Math.abs(a)<=90&&Math.abs(b)<=180?{latitude:a,longitude:b}:null;}
export function mapUrl(p){const a=decimal(p.latitude),b=decimal(p.longitude);return 'https://www.openstreetmap.org/?mlat='+a+'&mlon='+b+'#map=16/'+a+'/'+b;}
export function locationMessage(p){return '📍 Геопозиция\n'+decimal(p.latitude)+', '+decimal(p.longitude)+'\n'+mapUrl(p);}
export function parseLocation(text){if(typeof text!=='string')return null;const lines=text.split('\n');if(lines.length!==3||lines[0]!=='📍 Геопозиция')return null;const parts=lines[1].split(', ');if(parts.length!==2)return null;const p=locationPoint(...parts);if(!p)return null;return locationMessage(p)===text?p:null;}
export function locationLabel(text){return parseLocation(text)?'Геопозиция':text;}
export function viewport(p){
 if(!p||Math.abs(p.latitude)>85.05112878)return null;
 const zoom=14,count=2**zoom,w=320,h=210,world=count*256,r=p.latitude*Math.PI/180;
 const x=(p.longitude+180)/360*world,y=Math.min(world-1,Math.max(0,(1-Math.log(Math.tan(r)+1/Math.cos(r))/Math.PI)/2*world));
 const left=Math.floor(x-w/2),top=Math.max(0,Math.min(world-h,Math.floor(y-h/2))),tiles=[];
 for(let ty=Math.floor(top/256);ty<=Math.floor((top+h-1)/256);ty++)for(let tx=Math.floor(left/256);tx<=Math.floor((left+w-1)/256);tx++)tiles.push({x:((tx%count)+count)%count,y:ty,left:tx*256-left,top:ty*256-top});
 return {zoom,width:w,height:h,tiles,pinX:x-left,pinY:y-top};
}
export function articleMessage(title,body,link){
 const t=title.trim(),b=body.trim(),u=link.trim();if(!t||!b&&!u)return null;
 if(u){if(/\s|\\/.test(u))return null;try{const p=new URL(u);if(!['http:','https:'].includes(p.protocol)||!p.hostname||p.username||p.password||!/^https?:\/\//i.test(u))return null;}catch{return null;}}
 const text=['📝 '+t,b,u].filter(Boolean).join('\n\n');return text.length<=4000?text:null;
}
export function taskMessage(title,body){const a=body.split(/\r?\n/).map(x=>x.trim()).filter(Boolean).slice(0,35);return a.length?((title.trim()||'Задачи')+'\n'+a.map(x=>'☐ '+x).join('\n')).slice(0,4000):null;}
export function deletableForAll(m){return !!m?.fromMe&&m.status!=='failed'&&m.status!=='sending';}
export function forwardable(m){return !!m&&m.status!=='failed'&&m.status!=='sending';}
