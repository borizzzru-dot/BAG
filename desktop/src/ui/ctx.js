import { uiDocument } from './detached-chat.js';
import { defaultMediaPrefs } from '../core/call.js';
import { resolveTheme, buildVars } from './themes.js';
import { normalizeLayout, applyWorkspaceLayout, workspaceReadingVars } from './workspace-style.js';
import { normalizeGlass, requestedQuality, buildGlassDesign } from './glass-design.js';
import { installCaptionGeometry, applyCaptionTheme } from './caption-style.js';
installCaptionGeometry();
export const ctx = { native: window.native, client: null, calls: null, openChat: null, info: null };
const KEY = 'bag.prefs';
const defaults = () => ({ theme: 'auto', fx: 'liquid', ...defaultMediaPrefs(), layout: 'workspace' });
export function loadPrefs() {
  let p;
  try { p = { ...defaults(), ...JSON.parse(localStorage.getItem(KEY) || '{}') }; } catch { p = defaults(); }
  // миграция: до версии 2 видео заполняло окно с обрезкой («увеличено»), а битрейт камеры был 2,5 Мбит/с
  if (p.vidv !== 2) { p.fit = 'contain'; if (!p.camBps || p.camBps <= 2500000) p.camBps = 4000000; p.vidv = 2; }
  p.layout=normalizeLayout(p.layout);
  p.glass=normalizeGlass(p.glass); p.glassQuality=requestedQuality(p);
  return p;
}
ctx.prefs = loadPrefs();
export function savePrefs() { try { localStorage.setItem(KEY, JSON.stringify(ctx.prefs)); } catch {} }
let appliedVars = [];
let nativeAppearance={};
const mediaFeatures=['(prefers-color-scheme: dark)','(prefers-reduced-transparency: reduce)','(prefers-contrast: more)','(forced-colors: active)','(prefers-reduced-motion: reduce)'];
const mq=mediaFeatures.map(q=>matchMedia(q));
/** Тема мгновенно: база (light/dark) и id темы — в атрибутах <html>, палитра — переменными на нём же. */
export function applyTheme() {
  const root = document.documentElement;
  const layoutChanged = applyWorkspaceLayout(root, ctx.prefs.layout);
  const th = resolveTheme(ctx.prefs.theme, mq[0].matches);
  root.dataset.theme = th.base; root.dataset.skin = th.id;
  for (const k of appliedVars) root.style.removeProperty(k);
  const appearance=buildGlassDesign(th,ctx.prefs.accent,ctx.prefs,{reducedTransparency:mq[1].matches||nativeAppearance.reducedTransparency,highContrast:mq[2].matches||nativeAppearance.highContrast,forcedColors:mq[3].matches||nativeAppearance.forcedColors,softwareGpu:nativeAppearance.softwareGpu,backdrop:CSS.supports('backdrop-filter','blur(2px)'),refraction:CSS.supports('backdrop-filter','url(#bag-lens)'),cores:navigator.hardwareConcurrency,memory:navigator.deviceMemory});
  ctx.glassAppearance=appearance;
  const vars={...buildVars(th,ctx.prefs.accent),...appearance.vars,...workspaceReadingVars(ctx.prefs)};
  for (const [k, v] of Object.entries(vars)) root.style.setProperty(k, v);
  appliedVars = Object.keys(vars);
  root.dataset.fx = ({refraction:'liquid',blur:'frosted',frosted:'frosted',off:'off'})[appearance.mode];
  root.dataset.glassMode=appearance.mode;root.dataset.glassQuality=appearance.quality;root.dataset.glassDepth=appearance.depth>0?'on':'off';
  document.getElementById('bag-lens')?.querySelector('feDisplacementMap')?.setAttribute('scale',String(appearance.depth));
  // Keep the native Windows hit targets and title-bar controls. Workspace is
  // intentionally opaque; Classic uses the original glass caption unchanged.
  const captionAppearance = root.dataset.layout === 'workspace'
    ? {...appearance, mode:'off', colors:{...appearance.colors, tint:vars['--panel']}}
    : appearance;
  applyCaptionTheme(th,captionAppearance,ctx.native);
  if(layoutChanged) window.dispatchEvent(new CustomEvent('bag-layout-change', {detail:root.dataset.layout}));
  document.querySelectorAll('section.bag-glass-settings').forEach(x=>x.refreshBagGlass?.());
}
mq.forEach(x=>x.addEventListener('change',applyTheme));
ctx.native?.appearanceState?.().then(v=>{if(v){nativeAppearance=v;applyTheme();}}).catch(()=>{});
ctx.native?.onAppearanceChanged?.(v=>{nativeAppearance=v||{};applyTheme();});
export function toast(text, ms = 3200) {
  const doc=uiDocument(),el=doc.createElement('div'); el.className='toast';el.textContent=text;
  doc.getElementById('toasts')?.append(el); setTimeout(() => el.remove(), ms);
}
export const open = (url) => ctx.native.openExternal(url);
export const ERR = {
  'bad-id': 'Недопустимый ID: 4–20 символов, латиница, цифры и «_»', 'id-taken': 'Этот ID уже занят', timeout: 'Сервер не ответил. Подождите минуту и повторите',
  network: 'Не удалось подключиться к серверу. Проверьте адрес и интернет', 'no-url': 'Введите адрес сервера', 'bad-code': 'Код неверный или уже использован', 'too-many': 'К аккаунту уже подключено максимум устройств (5)', 'too-many-codes': 'Слишком много активных кодов', denied: 'Вход отклонён на телефоне', expired: 'QR-код устарел — покажите новый', busy: 'Код занят, попробуйте ещё раз',
};
export const errText = (e) => ERR[e?.message] || ERR[e] || ('Ошибка: ' + (e?.message || e));
