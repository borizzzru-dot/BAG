// Мелкие помощники интерфейса. Весь пользовательский текст попадает в DOM только через textContent — никакого innerHTML.
export function h(tag, props, ...kids) {
  const el = document.createElement(tag);
  if (props) for (const [k, v] of Object.entries(props)) {
    if (v == null || v === false) continue;
    if (k === 'class') el.className = v;
    else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
    else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === 'dataset') Object.assign(el.dataset, v);
    else if (k in el && k !== 'list' && k !== 'form') { try { el[k] = v; } catch { el.setAttribute(k, v); } }
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids.flat(Infinity)) if (k != null && k !== false) el.append(k.nodeType ? k : document.createTextNode(String(k)));
  return el;
}
export const $ = (s, r = document) => r.querySelector(s);
export const clear = (el) => { while (el.firstChild) el.removeChild(el.firstChild); return el; };

const COLORS = ['#e17076', '#eda86c', '#a695e7', '#7bc862', '#6ec9cb', '#65aadd', '#ee7aae', '#9b8cf0'];
export function avatarColor(id) { let x = 0; for (const c of String(id)) x = (x * 31 + c.charCodeAt(0)) >>> 0; return COLORS[x % COLORS.length]; }
let avatarSource=()=>null;
export function setAvatarSource(source){avatarSource=typeof source==='function'?source:()=>null;}
export function avatar(id, name, size = 42, online = null) {
  const el = h('div', { class: 'avatar', style: { width: size + 'px', height: size + 'px', background: avatarColor(id), fontSize: Math.round(size * 0.42) + 'px' } }, (String(name || id).trim()[0] || '?').toUpperCase());
  const data=avatarSource(id);
  if(data){const img=h('img',{class:'avatar-photo',src:'data:image/jpeg;base64,'+data,alt:''});img.addEventListener('error',()=>img.remove(),{once:true});el.append(img);}
  if (online) el.append(h('i', { class: 'dot' }));
  return el;
}
const pad = (n) => String(n).padStart(2, '0');
export const fmtClock = (t) => { const d = new Date(t); return `${pad(d.getHours())}:${pad(d.getMinutes())}`; };
export function fmtListTime(t) {
  if (!t) return '';
  const d = new Date(t), n = new Date();
  if (d.toDateString() === n.toDateString()) return fmtClock(t);
  const y = new Date(n); y.setDate(n.getDate() - 1);
  if (d.toDateString() === y.toDateString()) return 'вчера';
  if (n - d < 6 * 864e5) return ['вс', 'пн', 'вт', 'ср', 'чт', 'пт', 'сб'][d.getDay()];
  return `${pad(d.getDate())}.${pad(d.getMonth() + 1)}.${String(d.getFullYear()).slice(2)}`;
}
export function fmtDay(t) {
  const d = new Date(t), n = new Date(), y = new Date(n); y.setDate(n.getDate() - 1);
  if (d.toDateString() === n.toDateString()) return 'Сегодня';
  if (d.toDateString() === y.toDateString()) return 'Вчера';
  return d.toLocaleDateString('ru-RU', { day: 'numeric', month: 'long', year: d.getFullYear() === n.getFullYear() ? undefined : 'numeric' });
}
export const fmtDur = (ms) => { const s = Math.floor(ms / 1000); return `${pad(Math.floor(s / 60))}:${pad(s % 60)}`; };
export const fmtSize = (n) => n < 1024 ? n + ' Б' : n < 1048576 ? (n / 1024).toFixed(0) + ' КБ' : (n / 1048576).toFixed(1) + ' МБ';
export const fmtLastSeen = (t) => { if (!t) return ''; const d = Date.now() - t; return d < 6e4 ? 'только что' : d < 36e5 ? `${Math.floor(d / 6e4)} мин назад` : d < 864e5 ? `${Math.floor(d / 36e5)} ч назад` : new Date(t).toLocaleDateString('ru-RU'); };

/** Текст со ссылками: возвращает массив узлов (ссылки открываются во внешнем браузере). */
export function linkify(text, open) {
  const out = []; const re = /\bhttps?:\/\/[^\s<>"']+/gi; let last = 0, m;
  while ((m = re.exec(text))) {
    let url = m[0]; const tail = url.match(/[.,;:!?)\]]+$/); if (tail) url = url.slice(0, -tail[0].length);
    if (m.index > last) out.push(text.slice(last, m.index));
    out.push(h('a', { href: '#', class: 'lnk', title: url, onclick: (e) => { e.preventDefault(); open(url); } }, url));
    last = m.index + url.length; re.lastIndex = last;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

export const b64ToBytes = (b64) => { const bin = atob(b64); const u = new Uint8Array(bin.length); for (let i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i); return u; };
export const bytesToB64 = (u8) => { let s = ''; for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000)); return btoa(s); };
export const blobToB64 = async (blob) => bytesToB64(new Uint8Array(await blob.arrayBuffer()));

/** Уменьшить фото до 1280 px по длинной стороне и пережать в JPEG (как делает Android). */
export async function downscalePhoto(file, maxSide = 1280, q = 0.82) {
  const bmp = await createImageBitmap(file);
  const k = Math.min(1, maxSide / Math.max(bmp.width, bmp.height));
  const c = document.createElement('canvas'); c.width = Math.round(bmp.width * k); c.height = Math.round(bmp.height * k);
  c.getContext('2d').drawImage(bmp, 0, 0, c.width, c.height);
  const blob = await new Promise((r) => c.toBlob(r, 'image/jpeg', q));
  return { blob, name: (file.name || 'photo').replace(/\.[^.]+$/, '') + '.jpg' };
}

export function badgeIcon(n) {
  const c = document.createElement('canvas'); c.width = c.height = 32; const g = c.getContext('2d');
  g.fillStyle = '#e53935'; g.beginPath(); g.arc(16, 16, 16, 0, Math.PI * 2); g.fill();
  g.fillStyle = '#fff'; g.font = 'bold 20px Segoe UI, sans-serif'; g.textAlign = 'center'; g.textBaseline = 'middle';
  g.fillText(n > 99 ? '99+' : String(n), 16, 17.5, 28);
  return c.toDataURL('image/png');
}
