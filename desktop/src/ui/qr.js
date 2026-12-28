// Рисует QR-код в виде SVG (без внешних сервисов и без innerHTML). Белое поле вокруг обязательно: без него камеры телефонов не находят код.
import qrcode from '../vendor/qrcode.js';

export function qrMatrix(text, ec = 'M') {
  const q = qrcode(0, ec); q.addData(String(text), 'Byte'); q.make();
  const n = q.getModuleCount(), rows = [];
  for (let r = 0; r < n; r++) { const row = []; for (let c = 0; c < n; c++) row.push(q.isDark(r, c)); rows.push(row); }
  return rows;
}

export function qrSvg(text, { size = 232, margin = 4, ec = 'M' } = {}) {
  const m = qrMatrix(text, ec), n = m.length, total = n + margin * 2;
  let d = '';
  for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) if (m[r][c]) d += `M${c + margin} ${r + margin}h1v1h-1z`;
  const ns = 'http://www.w3.org/2000/svg', el = (t, a) => { const e = document.createElementNS(ns, t); for (const [k, v] of Object.entries(a)) e.setAttribute(k, v); return e; };
  const svg = el('svg', { viewBox: `0 0 ${total} ${total}`, width: size, height: size, role: 'img', 'aria-label': 'QR-код для входа', 'shape-rendering': 'crispEdges' });
  svg.append(el('rect', { width: total, height: total, fill: '#fff' }), el('path', { d, fill: '#000' }));
  return svg;
}
