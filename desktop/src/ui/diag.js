// Журнал для диагностики: ошибки, предупреждения и события звонка. Копируется одной кнопкой во вкладке «Диагностика».
const MAX = 400;
const lines = [];
const t0 = Date.now();
const clock = () => { const s = Math.floor((Date.now() - t0) / 1000); return String(Math.floor(s / 3600)).padStart(2, '0') + ':' + String(Math.floor(s / 60) % 60).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0'); };
export function dlog(kind, text) {
  lines.push(clock() + '  ' + kind + ': ' + String(text).slice(0, 600));
  if (lines.length > MAX) lines.splice(0, lines.length - MAX);
}
export const diagLines = () => lines.slice();
export const diagClear = () => { lines.length = 0; };
const fmt = (a) => a.map((x) => (x instanceof Error ? (x.name + ': ' + x.message) : typeof x === 'object' ? (() => { try { return JSON.stringify(x); } catch { return String(x); } })() : String(x))).join(' ');
const ce = console.error.bind(console), cw = console.warn.bind(console);
console.error = (...a) => { dlog('ОШИБКА', fmt(a)); ce(...a); };
console.warn = (...a) => { dlog('предупреждение', fmt(a)); cw(...a); };
window.addEventListener('error', (e) => dlog('ОШИБКА', 'Uncaught ' + (e.error?.name || 'Error') + ': ' + e.message + (e.filename ? ' (' + e.filename.split('/').pop() + ':' + e.lineno + ')' : '')));
window.addEventListener('unhandledrejection', (e) => dlog('ОШИБКА', 'Promise: ' + (e.reason?.name || '') + ' ' + (e.reason?.message || e.reason)));
dlog('старт', 'BAG запущен; ' + navigator.userAgent.replace(/^Mozilla\/5.0 /, ''));
