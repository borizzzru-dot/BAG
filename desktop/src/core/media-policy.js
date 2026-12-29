// Passive media classification is shared by renderer and main-process export.
// Never treats a name or untrusted MIME as proof that bytes are safe to open.
export const MEDIA_LIMIT = 100 * 1024 * 1024;
export const PHOTO_INLINE_LIMIT = 5 * 1024 * 1024;
export const CIRCLE_MAX_SECONDS = 60;
export const CIRCLE_MAX_BYTES = 5 * 1024 * 1024;

const activeExtensions = new Set(['exe','com','scr','msi','msp','bat','cmd','ps1','vbs','js','mjs','jar','apk','apks','xapk','aab','dex','lnk','url','reg','hta','html','htm','xhtml','svg','svgz','sh','dll','sys','cpl','chm','iso']);
const imageExtensions = new Set(['jpg','jpeg','png','gif','webp','bmp','avif','heif','heic','tif','tiff']);
const videoExtensions = new Set(['mp4','m4v','mov','3gp','3g2','webm','mkv','avi','ogv','mpeg','mpg','wmv','flv','mts','m2ts']);
export const baseMime = mime => String(mime || '').split(';')[0].trim().toLowerCase();
export const extension = name => String(name||'').split(/[\\/]/).pop().split('.').pop().trim().toLowerCase();
export function isActiveMedia(name, mime) {
  const m = baseMime(mime);
  return activeExtensions.has(extension(name)) || ['text/html','application/xhtml+xml','image/svg+xml','application/javascript','text/javascript','application/x-msdownload','application/x-executable','application/vnd.android.package-archive','application/java-archive'].includes(m);
}
export function declaredMediaKind(att) {
  if (!att || isActiveMedia(att.name, att.mime)) return '';
  if (att.kind && !['photo','file','vnote','video'].includes(att.kind)) return '';
  const type = baseMime(att.mime), ext = extension(att.name);
  if (type.startsWith('video/') || att.kind==='vnote' || videoExtensions.has(ext)) return 'video';
  if (type.startsWith('image/') || att.kind==='photo' || imageExtensions.has(ext)) return 'image';
  return '';
}
const eq = (a, offset, b) => offset + b.length <= a.length && b.every((v,i) => a[offset+i] === v);
const ascii = (a,at,len) => String.fromCharCode(...a.slice(at,at+len));
const result = (kind,mime,ext,extensions=[ext]) => ({kind,mime,ext,extensions});
/** At most 4 KiB, no decoding/execution. A recognized passive container may
 * still contain an unsupported/corrupt codec; the decoder handles that. */
export function sniffMedia(prefix, name='', declared='') {
  if (isActiveMedia(name, declared)) return null;
  const a = prefix instanceof Uint8Array ? prefix.subarray(0,4096) : new Uint8Array(prefix).subarray(0,4096);
  if(eq(a,0,[0xff,0xd8,0xff])) return result('image','image/jpeg','jpg',['jpg','jpeg']);
  if(eq(a,0,[137,80,78,71,13,10,26,10])) return result('image','image/png','png');
  if(['GIF87a','GIF89a'].includes(ascii(a,0,6))) return result('image','image/gif','gif');
  if(ascii(a,0,4)==='RIFF' && ascii(a,8,4)==='WEBP') return result('image','image/webp','webp');
  if(ascii(a,0,2)==='BM' && a.length>=14) return result('image','image/bmp','bmp');
  if(eq(a,0,[73,73,42,0]) || eq(a,0,[77,77,0,42])) return result('image','image/tiff','tiff',['tif','tiff']);
  if(ascii(a,4,4)==='ftyp' && a.length>=16) {
    // ISO BMFF brands: the four-byte minor-version field is not a brand.
    const size = a[0]*16777216 + a[1]*65536 + a[2]*256 + a[3];
    if(size<16 || size>4096 || size>a.length) return null;
    const brands=[ascii(a,8,4)];
    for(let i=16;i+4<=size;i+=4) brands.push(ascii(a,i,4));
    if(brands.some(x=>['avif','avis'].includes(x))) return result('image','image/avif','avif');
    if(brands.some(x=>['heic','heix','hevc','hevx','mif1','msf1','heif'].includes(x))) return result('image','image/heic','heic',['heic','heif']);
    if(brands[0]==='qt  ') return result('video','video/quicktime','mov');
    if(brands[0]?.startsWith('3g')) return result('video','video/3gpp','3gp',['3gp','3g2']);
    if(['M4A ','M4B ','M4P '].includes(brands[0]) || baseMime(declared).startsWith('audio/')) return null;
    if(brands.some(x=>['isom','iso2','iso3','iso4','iso5','iso6','iso7','iso8','iso9','mp41','mp42','avc1','dash','M4V ','MSNV'].includes(x))) return result('video','video/mp4','mp4',['mp4','m4v']);
    return null;
  }
  if(eq(a,0,[0x1a,0x45,0xdf,0xa3])) {
    const text=ascii(a,0,Math.min(a.length,4096));
    if(text.includes('webm')) return result('video','video/webm','webm');
    if(text.includes('matroska')) return result('video','video/x-matroska','mkv');
    return null;
  }
  if(ascii(a,0,4)==='RIFF'&&ascii(a,8,4)==='AVI ') return result('video','video/x-msvideo','avi');
  if(ascii(a,0,4)==='OggS'&&baseMime(declared).startsWith('video/')) return result('video','video/ogg','ogv');
  if(eq(a,0,[0,0,1,0xba])||eq(a,0,[0,0,1,0xb3])) return result('video','video/mpeg','mpeg',['mpeg','mpg']);
  return null;
}
export async function inspectMediaBlob(blob, name='', mime='') {
  if(!blob || !Number.isSafeInteger(blob.size) || blob.size<=0 || blob.size>MEDIA_LIMIT) return null;
  const prefix = new Uint8Array(await blob.slice(0,4096).arrayBuffer());
  return sniffMedia(prefix,name,mime||blob.type);
}
export function safeMediaName(name, media) {
  const leaf=String(name||'media').split(/[\\/]/).pop().replace(/[\x00-\x1f<>:"|?*]/g,'_').trim();
  // Avoid reserved DOS names, trailing dots/spaces and executable suffixes.
  const plain=leaf.replace(/\.[^.]+$/,'').replace(/[. ]+$/,'').slice(0,100);
  const stem=!plain||/^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$)/i.test(plain)?'media':plain;
  return stem+'.'+media.ext;
}
export function permitsMediaExtension(name, media) {
  const leaf=String(name||'').split(/[\\/]/).pop();
  return !!leaf && !/[\x00-\x1f<>:"|?*]/.test(leaf) && !/[. ]$/.test(leaf) &&
    !/^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$)/i.test(leaf) &&
    media?.extensions.includes(extension(leaf)) && !isActiveMedia(leaf,media.mime);
}
/** Center crop for the same preview and encoded video; mirror setting is a
 * user-visible choice, not an extra CSS mirror on playback. */
export function squareCrop(width,height) {
  const w=Number(width), h=Number(height);
  if(!Number.isFinite(w)||!Number.isFinite(h)||w<=0||h<=0) return null;
  const edge=Math.min(w,h);
  return {sx:(w-edge)/2,sy:(h-edge)/2,sw:edge,sh:edge};
}
export function recorderMime(supports) {
  return ['video/mp4;codecs=avc1.42E01E,mp4a.40.2','video/mp4','video/webm;codecs=vp8,opus','video/webm;codecs=vp9,opus','video/webm'].find(supports)||'';
}
export function localGallery(messages,selectedId) {
  return messages.filter(m=>declaredMediaKind(m.att) && (m.id===selectedId || m.att?.has || m.att?.data));
}
