import { defaultMediaPrefs } from '../core/call.js';
import { resolveTheme, buildVars } from './themes.js';
export const ctx = { native: window.native, client: null, calls: null, openChat: null, info: null };
const KEY = 'bag.prefs';
const defaults = () => ({ theme: 'auto', fx: 'liquid', ...defaultMediaPrefs() });
export function loadPrefs() {
  let p;
  try { p = { ...defaults(), ...JSON.parse(localStorage.getItem(KEY) || '{}') }; } catch { p = defaults(); }
  // миграция: до версии 2 видео заполняло окно с обрезкой («увеличено»), а битрейт камеры был 2,5 Мбит/с
  if (p.vidv !== 2) { p.fit = 'contain'; if (!p.camBps || p.camBps <= 2500000) p.camBps = 4000000; p.vidv = 2; }
  return p;
}
ctx.prefs = loadPrefs();
export function savePrefs() { try { localStorage.setItem(KEY, JSON.stringify(ctx.prefs)); } catch {} }
let appliedVars = [];
/** Тема мгновенно: база (light/dark) и id темы — в атрибутах <html>, палитра — переменными на нём же. */
export function applyTheme() {
  const root = document.documentElement;
  const th = resolveTheme(ctx.prefs.theme, matchMedia('(prefers-color-scheme: dark)').matches);
  root.dataset.theme = th.base; root.dataset.skin = th.id;
  for (const k of appliedVars) root.style.removeProperty(k);
  const vars = buildVars(th, ctx.prefs.accent);
  for (const [k, v] of Object.entries(vars)) root.style.setProperty(k, v);
  appliedVars = Object.keys(vars);
  root.dataset.fx = ctx.prefs.fx || 'liquid';
}
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', applyTheme);
export function toast(text, ms = 3200) {
  const el = document.createElement('div'); el.className = 'toast'; el.textContent = text;
  document.getElementById('toasts').append(el); setTimeout(() => el.remove(), ms);
}
export const open = (url) => ctx.native.openExternal(url);
export const ERR = {
  'bad-id': 'Недопустимый ID: 4–20 символов, латиница, цифры и «_»', 'id-taken': 'Этот ID уже занят', timeout: 'Сервер не ответил. Подождите минуту и повторите',
  network: 'Не удалось подключиться к серверу. Проверьте адрес и интернет', 'no-url': 'Введите адрес сервера', 'bad-code': 'Код неверный или уже использован', 'too-many': 'К аккаунту уже подключено максимум устройств (5)', 'too-many-codes': 'Слишком много активных кодов', denied: 'Вход отклонён на телефоне', expired: 'QR-код устарел — покажите новый', busy: 'Код занят, попробуйте ещё раз',
};
export const errText = (e) => ERR[e?.message] || ERR[e] || ('Ошибка: ' + (e?.message || e));
