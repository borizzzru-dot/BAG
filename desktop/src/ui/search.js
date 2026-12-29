import { locationLabel } from '../core/richchat.js';
// Поиск по локальной истории. Сообщения зашифрованы сквозным шифрованием, поэтому искать на сервере нельзя — ищем у себя.
export const FILTERS = [['all', 'Всё'], ['photo', 'Фото'], ['file', 'Файлы'], ['link', 'Ссылки'], ['voice', 'Голосовые'], ['music', 'Музыка']];
const URL_RE = /\bhttps?:\/\/[^\s<>"']+/i;
export const norm = (s) => String(s || '').toLowerCase().replace(/ё/g, 'е');

export function kindOf(m) {
  const k = m.att?.kind;
  if (k === 'photo') return 'photo';
  if (k === 'file') return 'file';
  if (k === 'music') return 'music';
  if (k === 'voice' || k === 'vnote') return 'voice';
  return null;
}
export const hasLink = (m) => URL_RE.test(m.text || '');
/** Что искать у сообщения: текст, имя файла, текст вопроса опроса, имя контакта. */
export function haystack(m) {
  let s = locationLabel(m.text || '');
  const a = m.att;
  if (a?.name) s += ' ' + a.name;
  if (a?.kind === 'event' && a.extra) { try { const o = JSON.parse(a.extra); s += ' ' + (o.t || '') + ' ' + (o.p || ''); } catch {} }
  if ((a?.kind === 'poll' || a?.kind === 'contact') && a.extra) { try { const o = JSON.parse(a.extra); s += ' ' + (o.q || '') + ' ' + (o.opts || []).join(' ') + ' ' + (o.name || '') + ' ' + (o.id || ''); } catch {} }
  return norm(s);
}
export function matches(m, q, filter = 'all') {
  if (filter === 'link' ? !hasLink(m) : filter !== 'all' && kindOf(m) !== filter) return false;
  return !q || haystack(m).includes(norm(q));
}
/** Все совпадения в одном чате (по возрастанию времени). */
export const searchChat = (list = [], q, filter = 'all') => list.filter((m) => matches(m, q, filter));

/** Поиск по всем чатам: свежие сообщения первыми, не больше limit. */
export function searchAll(messages, q, limit = 40) {
  const out = []; const nq = norm(q.trim()); if (nq.length < 2) return out;
  for (const [peer, list] of Object.entries(messages)) for (const m of list) if (haystack(m).includes(nq)) out.push({ peer, m });
  out.sort((a, b) => b.m.time - a.m.time);
  return out.slice(0, limit);
}
/** Кусок текста вокруг найденного слова. */
export function snippet(m, q, span = 36) {
  const text = (locationLabel(m.text) || m.att?.name || '').replace(/\s+/g, ' ');
  const i = norm(text).indexOf(norm(q));
  if (i < 0) return text.slice(0, span * 2);
  const from = Math.max(0, i - span), to = Math.min(text.length, i + q.length + span);
  return (from ? '…' : '') + text.slice(from, to) + (to < text.length ? '…' : '');
}
/** «вчера», «сегодня», 14.08 или 14.08.2026 → начало суток (мс) или null. */
export function parseDay(q, now = new Date()) {
  const s = norm(q.trim());
  const d = new Date(now); d.setHours(0, 0, 0, 0);
  if (s === 'сегодня') return d.getTime();
  if (s === 'вчера') { d.setDate(d.getDate() - 1); return d.getTime(); }
  const m = s.match(/^(\d{1,2})[./](\d{1,2})(?:[./](\d{2,4}))?$/);
  if (!m) return null;
  let y = m[3] ? Number(m[3]) : now.getFullYear(); if (y < 100) y += 2000;
  const t = new Date(y, Number(m[2]) - 1, Number(m[1]));
  return t.getMonth() === Number(m[2]) - 1 && t.getDate() === Number(m[1]) ? t.getTime() : null;
}
/** Разбить строку на куски с подсветкой совпадений: [{t, hit}] */
export function splitHits(text, q) {
  const nq = norm(q); if (!nq) return [{ t: text }];
  const n = norm(text), out = []; let i = 0, j;
  while ((j = n.indexOf(nq, i)) >= 0) { if (j > i) out.push({ t: text.slice(i, j) }); out.push({ t: text.slice(j, j + nq.length), hit: true }); i = j + nq.length; }
  if (i < text.length) out.push({ t: text.slice(i) });
  return out;
}
