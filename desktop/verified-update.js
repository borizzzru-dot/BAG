'use strict';
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto');
const BASE='https://api.github.com/repos/borizzzru-dot/BAG/releases?per_page=100';
const LINK='https://github.com/borizzzru-dot/BAG/releases';
const MAX_ASSET=300*1024*1024, VERSION=/^(0|[1-9]\d{0,4})\.(0|[1-9]\d{0,4})\.(0|[1-9]\d{0,4})$/;
const hosts=new Set(['release-assets.githubusercontent.com','objects.githubusercontent.com','github-releases.githubusercontent.com']);
const cmp=(a,b)=>{const x=a.split('.').map(Number),y=b.split('.').map(Number);for(let i=0;i<3;i++)if(x[i]!==y[i])return x[i]-y[i];return 0;};
function selectRelease(list,portable=false,requested=null){
  if(!Array.isArray(list)||list.length>500)return null;
  const found=[];
  for(const r of list){
    const v=typeof r?.tag_name==='string'&&r.tag_name.startsWith('win-v')?r.tag_name.slice(5):'';
    if(!VERSION.test(v)||r.draft!==false||r.prerelease!==false||(requested&&v!==requested)||!Array.isArray(r.assets)||r.assets.length>100)continue;
    const name='BAG-'+(portable?'Portable':'Setup')+'-'+v+'.exe';
    const url=LINK+'/download/win-v'+v+'/'+name;
    const asset=r.assets.find(a=>a?.name===name&&a.state==='uploaded'&&a.browser_download_url===url&&
      Number.isSafeInteger(a.size)&&a.size>0&&a.size<=MAX_ASSET&&/^sha256:[a-f0-9]{64}$/.test(a.digest||''));
    if(!asset)continue;
    found.push({version:v,name,download:url,url:LINK+'/tag/win-v'+v,sha256:asset.digest.slice(7),size:asset.size,notes:String(r.body||'').slice(0,600)});
  }
  return found.sort((a,b)=>cmp(b.version,a.version))[0]||null;
}
async function releases(fetch){
  const all=[];
  // GitHub mixes Android and Windows release tags. Use fixed, bounded
  // pagination, never follow a server-supplied URL or its latest Android tag.
  for(let page=1;page<=5;page++){
    const r=await fetch(BASE+'&page='+page,{signal:AbortSignal.timeout(30000),headers:{'User-Agent':'BAG-Desktop',Accept:'application/vnd.github+json'},redirect:'error',cache:'no-store'});
    if(!r.ok)throw Error('release metadata unavailable');
    const chunks=[];let size=0;
    for await(const c of r.body){size+=c.length;if(size>8*1024*1024)throw Error('release metadata too large');chunks.push(Buffer.from(c));}
    const list=JSON.parse(Buffer.concat(chunks).toString('utf8'));
    if(!Array.isArray(list)||list.length>100)throw Error('invalid release metadata');
    all.push(...list);
    if(list.length<100||!/(?:^|,)\s*<[^>]+>;\s*rel="next"/.test(r.headers.get('link')||''))return all;
  }
  // No silent "latest" claim if the bounded scan cannot finish.
  throw Error('release metadata exceeds page limit');
}
function redirectAllowed(raw){
  try{const u=new URL(raw);return u.protocol==='https:'&&!u.username&&!u.password&&!u.port&&hosts.has(u.hostname)&&!u.hash;}
  catch(_){return false;}
}
async function downloadVerified({fetch,asset,dest,onProgress=()=>{},signal,markInternet=false}){
  // Caller passes freshly selected trusted GitHub metadata, never a renderer URL/hash.
  const name='BAG-'+(/Portable/.test(asset.name)?'Portable':'Setup')+'-'+asset.version+'.exe';
  if(!VERSION.test(asset.version)||asset.name!==name||asset.download!==LINK+'/download/win-v'+asset.version+'/'+name||
     !/^[a-f0-9]{64}$/.test(asset.sha256||'')||!Number.isSafeInteger(asset.size)||asset.size<1||asset.size>MAX_ASSET)throw Error('invalid release metadata');
  let u=asset.download,r;
  for(let i=0;i<=4;i++){
    r=await fetch(u,{signal,redirect:'manual',cache:'no-store',headers:{'User-Agent':'BAG-Desktop'}});
    if(r.status>=300&&r.status<400){
      const loc=r.headers.get('location');try{await r.body?.cancel();}catch(_){}
      if(i===4||!redirectAllowed(loc))throw Error('untrusted update redirect');
      u=loc;continue;
    }
    break;
  }
  if(!r?.ok||!r.body)throw Error('update download unavailable');
  const declared=r.headers.get('content-length');
  if(declared!==null&&Number(declared)!==asset.size)throw Error('update size mismatch');
  const temp=path.join(path.dirname(dest),'.bag-update-'+crypto.randomUUID()+'.part');
  let fh;
  try{
    fh=await fs.promises.open(temp,'wx',0o600);
    let got=0,last=-1;const h=crypto.createHash('sha256');onProgress({received:0,total:asset.size});
    for await(const chunk of r.body){
      signal?.throwIfAborted();const b=Buffer.from(chunk);got+=b.length;
      if(got>asset.size)throw Error('update exceeds verified size');
      h.update(b);let n=0;
      while(n<b.length){const w=await fh.write(b,n,b.length-n,null);if(!w.bytesWritten)throw Error('short write');n+=w.bytesWritten;}
      const pct=Math.floor(got*100/asset.size);if(pct!==last){last=pct;onProgress({received:got,total:asset.size});}
    }
    if(got!==asset.size||h.digest('hex')!==asset.sha256)throw Error('update integrity check failed');
    signal?.throwIfAborted();await fh.sync();await fh.close();fh=null;
    if(markInternet)await writeInternetMark(temp,asset.download);
    signal?.throwIfAborted();await fs.promises.rename(temp,dest);
    if(markInternet&&!await hasInternetMark(dest,asset.download)){await fs.promises.unlink(dest);throw Error('Windows security zone unavailable');}
    return true;
  }finally{if(fh)try{await fh.close();}catch(_){}try{await fs.promises.unlink(temp);}catch(_){}}
}
// Windows Attachment Manager/SmartScreen uses the Internet zone ADS. Fail
// closed on filesystems which cannot preserve it. It is not a signature.
function internetMark(url){return '[ZoneTransfer]\r\nZoneId=3\r\nHostUrl='+url+'\r\n';}
async function writeInternetMark(file,url){
  if(process.platform!=='win32')throw Error('Windows security zone unavailable');
  await fs.promises.writeFile(file+':Zone.Identifier',internetMark(url),{encoding:'utf8',flag:'wx'});
  if(!await hasInternetMark(file,url))throw Error('Windows security zone unavailable');
}
async function hasInternetMark(file,url){
  if(process.platform!=='win32')return false;
  try{return await fs.promises.readFile(file+':Zone.Identifier','utf8')===internetMark(url);}catch{return false;}
}
async function verifyLocal(file,asset,{markInternet=true}={}){
  const stat=await fs.promises.lstat(file);
  if(!stat.isFile()||stat.isSymbolicLink())throw Error('update file type changed');
  if(stat.size!==asset.size)throw Error('update file size changed');
  // Windows realpath can normalize drive/directory case. Comparing
  // Win32 paths through path.relative is case-insensitive without accepting
  // another directory, a junction target, or a different executable.
  if(path.relative(path.toNamespacedPath(path.resolve(file)),path.toNamespacedPath(await fs.promises.realpath(file)))!=='')throw Error('update file path changed');
  if(markInternet&&!await hasInternetMark(file,asset.download))throw Error('Windows security zone unavailable');
  const h=crypto.createHash('sha256');let size=0;
  for await(const b of fs.createReadStream(file)){size+=b.length;if(size>asset.size)throw Error('update file changed');h.update(b);}
  if(size!==asset.size||h.digest('hex')!==asset.sha256)throw Error('update file changed');
  return true;
}
module.exports={selectRelease,releases,downloadVerified,cmp,redirectAllowed,MAX_ASSET,verifyLocal,writeInternetMark,hasInternetMark};
