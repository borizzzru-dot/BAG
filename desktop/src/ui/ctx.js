import { defaultMediaPrefs } from '../core/call.js';
export const ctx = { native: window.native, client: null, calls: null, openChat: null, info: null };
const KEY = 'bag.prefs';
const defaults = () => ({ theme: 'auto', fx: 'liquid', ...defaultMediaPrefs() });
export function loadPrefs() { try { return { ...defaults(), ...JSON.parse(localStorage.getItem(KEY) || '{}') }; } catch { return defaults(); } }
ctx.prefs = loadPrefs();
export function savePrefs() { try { localStorage.setItem(KEY, JSON.stringify(ctx.prefs)); } catch {} }
export function applyTheme() {
  const t = ctx.prefs.theme === 'auto' ? (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light') : ctx.prefs.theme;
  document.documentElement.dataset.theme = t;
  document.documentElement.dataset.fx = ctx.prefs.fx || 'liquid';
}
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', applyTheme);
export function toast(text, ms = 3200) {
  const el = document.createElement('div'); el.className = 'toast'; el.textContent = text;
  document.getElementById('toasts').append(el); setTimeout(() => el.remove(), ms);
}
export const open = (url) => ctx.native.openExternal(url);
export const ERR = {
  'bad-id': 'Недопустимый ID: 4–20 символов, латиница, цифры и «_»', 'id-taken': 'Этот ID уже занят', timeout: 'Сервер не ответил. Подождите минуту и повторите',
  network: 'Не удалось подключиться к серверу. Проверьте адрес и интернет', 'no-url': 'Введите адрес сервера', 'bad-code': 'Код неверный или уже использован', 'too-many': 'К аккаунту уже подключено максимум устройств (5)', 'too-many-codes': 'Слишком много активных кодов',
};
export const errText = (e) => ERR[e?.message] || ERR[e] || ('Ошибка: ' + (e?.message || e));
