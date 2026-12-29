/** KLIPY wire compatibility with Android. All media/provider addresses are
 * exact HTTPS allowlisted URLs. No caches, proxy servers or API keys in chat. */
export const LIMIT = Object.freeze({ json:512*1024, thumbnail:512*1024, category:2*1024*1024, gif:8*1024*1024 });
const API='api.klipy.com', HOSTS=new Set(['static.klipy.com','static1.klipy.com','static2.klipy.com']);
export const validKey=k=>typeof k==='string'&&/^[A-Za-z0-9_-]{8,200}$/.test(k);
const slug=s=>typeof s==='string'&&/^[A-Za-z0-9_-]{1,200}$/.test(s);
const customer=s=>typeof s==='string'&&/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/.test(s);
const cleanLabel=s=>String(s??'').replace(/[\u0000-\u001f\u007f-\u009f\u2028-\u202e\u2066-\u2069]/g,'').slice(0,180).trim();
const insist=(b)=>{if(!b)throw Error('bad-klipy-data')};
function exactUrl(raw){
  if(typeof raw!=='string'||raw.length<12||raw.length>2800||!raw.startsWith('https://')||/[\s\\\u0000-\u001f\u007f]/.test(raw))return null;
  try{const u=new URL(raw);return u.protocol==='https:'&&!u.port&&!u.username&&!u.password&&!u.hash&&u.href===raw?u:null}catch{return null}
}
export function mediaUrl(raw,format='gif'){const u=exactUrl(raw);return !!u&&HOSTS.has(u.hostname)&&u.pathname.toLowerCase().endsWith('.'+format)}
export function categoryFormat(raw){
  const u=exactUrl(raw);if(!u)return null;
  const ext=u.pathname.split('.').at(-1).toLowerCase();if(!['jpg','jpeg','png','gif','webp'].includes(ext))return null;
  if(HOSTS.has(u.hostname))return ext;
  if(u.hostname!==API)return null;
  try{return /^\/assets\/images\/category\/[\p{L}\p{N} _-]{1,100}\.(png|jpg|jpeg|gif|webp)$/u.test(decodeURIComponent(u.pathname))?ext:null}catch{return null}
}
const legacyCover=q=>/^[A-Za-z0-9_-]{1,80}$/.test(q)?'https://'+API+'/assets/images/category/'+q+'.png':null;
export function parseReference(text){
  if(typeof text!=='string'||text.length>3900)return null;
  const l=text.split('\n');if(l.length!==5||l[0]!=='🎞 GIF · KLIPY'||!l[2].startsWith('Название: ')||!l[3].startsWith('Источник: ')||!l[4].startsWith('KLIPY-ID: '))return null;
  const ref={url:l[1],title:l[2].slice(10),credit:l[3].slice(10),slug:l[4].slice(10)};
  return mediaUrl(ref.url)&&slug(ref.slug)&&cleanLabel(ref.title)===ref.title&&cleanLabel(ref.credit)===ref.credit?ref:null;
}
export function referenceText(r){
  insist(mediaUrl(r.url)&&slug(r.slug));return ['🎞 GIF · KLIPY',r.url,'Название: '+cleanLabel(r.title),'Источник: '+cleanLabel(r.credit),'KLIPY-ID: '+r.slug].join('\n');
}
export function categories(body){
  insist(body?.result===true);
  const legacy=Array.isArray(body.data), rows=legacy?body.data:body.data?.categories;
  insist(Array.isArray(rows)&&rows.length<=64);
  return rows.map(row=>{
    const query=legacy?row:row?.query,title=cleanLabel(legacy?row:row?.category),cover=legacy?legacyCover(query):row?.preview_url;
    insist(typeof query==='string'&&query.length<=120&&query.trim()&&!/[\u0000-\u001f\u007f-\u009f]/.test(query)&&title);
    return {query,title,cover:categoryFormat(cover)?cover:null};
  });
}
export const trendingCategory=()=>({title:'Популярные',query:'',cover:legacyCover('trending')});
function variant(row,sizes,ext,max){
  for(const size of sizes){
    const v=row.file?.[size]?.[ext];
    if(v&&mediaUrl(v.url,ext)&&Number.isInteger(v.size)&&v.size>0&&v.size<=max&&Number.isInteger(v.width)&&v.width>0&&v.width<=1024&&Number.isInteger(v.height)&&v.height>0&&v.height<=1024)return v;
  }return null;
}
export function page(body,n){
  const rows=body?.data?.data;
  insist(body?.result===true&&Array.isArray(rows)&&rows.length<=16&&body.data.current_page===n);
  return {next:body.data.has_next===true,items:rows.map(row=>{
    insist(row?.type==='gif'&&slug(row.slug));
    const still=variant(row,['sm','xs','md','hd'],'jpg',LIMIT.thumbnail),motion=variant(row,['xs','sm','md','hd'],'gif',LIMIT.thumbnail),delivery=variant(row,['md','sm','hd','xs'],'gif',LIMIT.gif),preview=motion||still;
    const credit=[row.username,row.user_name,row.creator?.username,row.author?.name,typeof row.author==='string'?row.author:'',typeof row.creator==='string'?row.creator:'',row.source].filter(v=>typeof v==='string').map(cleanLabel).find(Boolean)||'';
    return {slug:row.slug,title:cleanLabel(row.title)||'GIF',credit,url:delivery?.url||null,
      thumb:preview?.url||null,format:motion?'gif':'jpg',aspect:Math.min(2.8,Math.max(.45,(preview||delivery)?.width/((preview||delivery)?.height||1)||1))};
  })};
}
export const reasons=['nudity','violence','hate_speech','harassment','spam','misinformation','copyright','offensive','illegal','broken','low_quality','not_relevant','impersonation','other'];
function imageHeader(bytes){
  const n=bytes.length,v=new DataView(bytes.buffer,bytes.byteOffset,n);
  const str=(i,k)=>String.fromCharCode(...bytes.subarray(i,i+k));
  if(n>=13&&['GIF87a','GIF89a'].includes(str(0,6)))return ['image/gif',v.getUint16(6,true),v.getUint16(8,true)];
  if(n>=24&&bytes[0]===137&&str(1,3)==='PNG'&&bytes[4]===13&&bytes[5]===10&&bytes[6]===26&&bytes[7]===10&&str(12,4)==='IHDR')return ['image/png',v.getUint32(16),v.getUint32(20)];
  if(n>=30&&str(0,4)==='RIFF'&&str(8,4)==='WEBP'){
    const type=str(12,4);
    if(type==='VP8X')return ['image/webp',1+bytes[24]+bytes[25]*256+bytes[26]*65536,1+bytes[27]+bytes[28]*256+bytes[29]*65536];
    if(type==='VP8L'&&bytes[20]===47){const b=v.getUint32(21,true);return ['image/webp',1+(b&16383),1+((b>>>14)&16383)];}
    if(type==='VP8 '&&bytes[23]===157&&bytes[24]===1&&bytes[25]===42)return ['image/webp',v.getUint16(26,true)&16383,v.getUint16(28,true)&16383];
  }
  if(n>=4&&bytes[0]===255&&bytes[1]===216){
    let i=2;
    while(i+4<n){
      if(bytes[i++]!==255)break;
      while(i<n&&bytes[i]===255)i++;
      const m=bytes[i++];if(m===217||m===218)break;
      const l=v.getUint16(i);if(l<2||i+l>n)break;
      if([192,193,194,195,197,198,199,201,202,203,205,206,207].includes(m)&&l>=7)return ['image/jpeg',v.getUint16(i+5),v.getUint16(i+3)];
      i+=l;
    }
  }return null;
}
export function safeImage(bytes,allowed,maxDimension){
  const info=imageHeader(bytes);insist(info&&allowed.includes(info[0])&&info[1]>0&&info[2]>0&&info[1]<=maxDimension&&info[2]<=maxDimension);
  return {mime:info[0],width:info[1],height:info[2]};
}
async function bounded(response,max,types){
  insist(response.ok);const type=response.headers.get('content-type')?.split(';')[0].trim().toLowerCase();
  insist(types.includes(type));const len=response.headers.get('content-length');if(len!==null)insist(/^\d+$/.test(len)&&Number(len)>0&&Number(len)<=max);
  const rd=response.body?.getReader();insist(rd);let size=0,chunks=[];
  try{while(true){const {value,done}=await rd.read();if(done)break;size+=value.byteLength;insist(size<=max);chunks.push(value)}}
  finally{try{await rd.cancel()}catch{}}
  insist(size>0);const output=new Uint8Array(size);let offset=0;for(const c of chunks){output.set(c,offset);offset+=c.byteLength}
  return output;
}
/** Process-local client service. Only typed operations; no arbitrary URL
 * proxy, keys are held in memory, requests are cancellable and bounded. */
export function createKlipyService(fetcher){
  let allowed=false,key=null;const active=new Map();const IMAGE_TYPES=['image/jpeg','image/png','image/gif','image/webp'];
  function cancel(id){active.get(id)?.abort()}
  function setConsent(v){allowed=v===true;if(!allowed){key=null;for(const c of active.values())c.abort();active.clear()}}
  function clearKey(){key=null}
  function setKey(v){if(!allowed||!validKey(v))return false;key=v;return true}
  async function request(o){
    if(!allowed||!o||typeof o.id!=='string'||!slug(o.id)||active.has(o.id)||active.size>=12)return {ok:false};
    const ctl=new AbortController();active.set(o.id,ctl);const timer=setTimeout(()=>ctl.abort(),15000);
    try{
      let url,method='GET',payload,limit=LIMIT.json,types=['application/json'],image=false,dim=1024;
      if(o.op==='media'){
        const cat=o.kind==='category';
        if(cat){insist(categoryFormat(o.url));limit=LIMIT.category;types=IMAGE_TYPES;dim=2048}
        else if(o.kind==='thumbnail'){insist(mediaUrl(o.url,o.format)&&['gif','jpg'].includes(o.format));limit=LIMIT.thumbnail;types=[o.format==='gif'?'image/gif':'image/jpeg']}
        else{insist(o.kind==='full'&&mediaUrl(o.url));limit=LIMIT.gif;types=['image/gif']}
        url=o.url;image=true;
      }else{
        insist(validKey(key));const base='https://'+API+'/api/v1/'+key+'/gifs/';
        const locale=typeof o.locale==='string'&&/^[a-z]{2}_[A-Z]{2}$/.test(o.locale)?o.locale:'ru_RU';
        if(o.op==='categories')url=base+'categories?'+new URLSearchParams({locale});
        else if(o.op==='results'){
          insist(customer(o.customer)&&typeof o.q==='string'&&o.q.length<=120&&Number.isInteger(o.page)&&o.page>=1&&o.page<=10);
          const query=new URLSearchParams({page:String(o.page),per_page:'16',customer_id:o.customer,locale,content_filter:'high',format_filter:'gif,jpg'});
          if(o.q.trim())query.set('q',o.q);
          url=base+(o.q.trim()?'search':'trending')+'?'+query;
        }else{
          insist(['share','report'].includes(o.op)&&customer(o.customer)&&slug(o.slug));
          if(o.op==='share'){insist(typeof o.q==='string'&&o.q.length<=120);payload={q:o.q,customer_id:o.customer}}
          else{insist(reasons.includes(o.reason));payload={reason:o.reason,customer_id:o.customer}}
          url=base+o.op+'/'+o.slug;method='POST';limit=8192;
        }
      }
      if(!allowed||ctl.signal.aborted)return {ok:false};
      const response=await fetcher(url,{method,signal:ctl.signal,redirect:'error',cache:'no-store',credentials:'omit',
        headers:{'Cache-Control':'no-store',...(payload?{'Content-Type':'application/json'}:{})},...(payload?{body:JSON.stringify(payload)}:{})});
      insist(!response.redirected);
      const b=await bounded(response,limit,types);
      if(!allowed||ctl.signal.aborted)return {ok:false};
      if(image){const meta=safeImage(b,types,dim);return {ok:true,bytes:b, ...meta}}
      const body=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(b));
      const data=o.op==='categories'?categories(body):o.op==='results'?page(body,o.page):body?.result===true;
      return {ok:true,data};
    }catch{return {ok:false}}
    finally{clearTimeout(timer);active.delete(o.id)}
  }
  return {setConsent,setKey,clearKey,request,cancel};
}
