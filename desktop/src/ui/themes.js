// Темы оформления. Чистые данные и функции без DOM — их проверяет test/themes.test.js.
// Каждая тема: base ('light' | 'dark') включает встроенные правила стекла/теней для светлого или тёмного режима,
// colors — палитра. Из палитры buildVars() считает все CSS-переменные (стекло, пузыри, аврора).

export const hexToRgb = (hex) => { const s = String(hex).replace('#', ''); const n = parseInt(s.length === 3 ? s.replace(/./g, '$&$&') : s, 16); return [(n >> 16) & 255, (n >> 8) & 255, n & 255]; };
export const rgbToHex = (r, g, b) => '#' + [r, g, b].map((v) => Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, '0')).join('');
export function luminance(hex) {
  const [r, g, b] = hexToRgb(hex).map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
/** Контраст по WCAG 2.x: от 1 до 21. */
export function contrast(a, b) { const x = luminance(a), y = luminance(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); }
export const mix = (a, b, t) => { const p = hexToRgb(a), q = hexToRgb(b); return rgbToHex(p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t, p[2] + (q[2] - p[2]) * t); };
const rgba = (hex, a) => { const [r, g, b] = hexToRgb(hex); return `rgba(${r},${g},${b},${a})`; };
/** Цвет текста на заливке: белый или почти чёрный — что контрастнее. */
export const pickOn = (bg) => (contrast(bg, '#ffffff') >= contrast(bg, '#0b0f14') ? '#ffffff' : '#0b0f14');

const T = (id, name, base, colors) => ({ id, name, base, colors });
// Source palette table: Android app/bag/messenger/ui/theme/Skins.kt (same IDs and exact colors).
export const ANDROID_SKINS = Object.freeze([
  [
    "garden",
    "BAG · Сад",
    "light",
    "#e5efd1 #fffef8 #f2f6e9 #ccdabb #1e3024 #62725d #f9fcf3 #ffffff #e2f5d2 #287e4e #256a42"
  ],
  [
    "ios",
    "Дневная (iPhone)",
    "light",
    "#ffffff #ffffff #f2f2f7 #d1d1d6 #000000 #8e8e93 #f9f9f9 #ffffff #3a8ee6 #3a8ee6 #3a8ee6"
  ],
  [
    "iosnight",
    "Ночная (iPhone)",
    "dark",
    "#000000 #000000 #1c1c1e #38383a #ffffff #8e8e93 #1c1c1e #262628 #4ea1f2 #4ea1f2 #6fb6ff"
  ],
  [
    "pure",
    "Pure White",
    "light",
    "#f6f7f9 #ffffff #eef1f5 #e5e9ef #12161c #5f6976 #ffffff #ffffff #dbe7ff #2f5fe0 #2455c9"
  ],
  [
    "milk",
    "Milk White",
    "light",
    "#f5f2ea #fdfbf6 #eeeadf #e4ded0 #201c16 #6c6558 #fdfbf6 #fffdf8 #ffe1cd #b34a1b #9c4117"
  ],
  [
    "pearl",
    "Pearl White",
    "light",
    "#f0eff5 #fbfaff #e9e7f1 #dcd9e8 #1b1a22 #656275 #fbfaff #ffffff #e3ddfa #6450bd #5541a8"
  ],
  [
    "cream",
    "Warm Cream",
    "light",
    "#f7f0e0 #fffaf0 #f1e8d3 #e7dbc0 #2a2113 #71644a #fffaf0 #fffdf7 #fbe5b0 #8c5d08 #7d5206"
  ],
  [
    "beige",
    "Soft Beige",
    "light",
    "#eee6dd #f8f2eb #e7ddd1 #dbcebd #2a221b #6b5e54 #f8f2eb #fcf8f3 #e8d2bd #85563a #774c31"
  ],
  [
    "ice",
    "Ice Blue",
    "light",
    "#e9f2f9 #f8fcff #e0edf7 #cfe1ee #0f2230 #4f697b #f8fcff #ffffff #cbe7fb #12679a #0f5b89"
  ],
  [
    "mint",
    "Mint Breeze",
    "light",
    "#e9f5f0 #f8fdfb #deefe8 #cbe4da #10241d #49685c #f8fdfb #ffffff #c6eedb #0e7054 #0b624a"
  ],
  [
    "lavender",
    "Lavender Light",
    "light",
    "#f1edfb #fcfaff #eae4f8 #dcd3f0 #211b33 #645b7f #fcfaff #ffffff #e4d8fc #7043c0 #6139ac"
  ],
  [
    "sand",
    "Sand Light",
    "light",
    "#f1e9da #fbf5e9 #eadfca #ded0b5 #2b2314 #6c5f44 #fbf5e9 #fefaf1 #edd8a8 #7d5712 #714e10"
  ],
  [
    "arctic",
    "Arctic Minimal",
    "light",
    "#ffffff #ffffff #f3f5f7 #e9ecef #0b0d10 #5f666e #ffffff #f1f3f5 #e0e6ec #1c2530 #0b5fad"
  ],
  [
    "geek",
    "Geek Dark",
    "dark",
    "#0b0c10 #111318 #161a20 #272c36 #eaeaea #9aa0ab #111318 #161a20 #2b1519 #d43737 #ff5c5c"
  ],
  [
    "night",
    "Ночная",
    "dark",
    "#0f1720 #17212b #222e3b #2b3947 #f2f5f8 #8595a6 #17212b #1f2b38 #47352f #ff7a45 #ff9a70"
  ],
  [
    "amoled",
    "Чёрная (AMOLED)",
    "dark",
    "#000000 #000000 #15171b #22252b #f2f3f5 #8b8f98 #000000 #15171b #352118 #ff7a45 #ff9a70"
  ]
]);
function accessible(hex, backgrounds, fallback, threshold=4.5) {
  let v=hex;
  for(let i=0;i<48&&backgrounds.some(bg=>contrast(v,bg)<threshold);i++)v=mix(v,fallback,.1);
  return v;
}
export function androidPalette(id) {
 const tuple=ANDROID_SKINS.find(x=>x[0]===id);if(!tuple)return null;
 const [bg,panel,panel2,line,text,muted,bar,inBubble,outBubble,accent,link]=tuple[3].split(' ');
 return {bg,panel,panel2,line,text,muted,bar,inBubble,outBubble,accent,link};
}
function androidTheme(tuple){
 const [id,name,base]=tuple,p=androidPalette(id),d=deriveAccent(p.accent,p.panel);
 const colors={bg:p.bg,panel:p.panel,panel2:p.panel2,line:p.line,text:p.text,
 muted:accessible(p.muted,[p.panel,p.bg],p.text,4.5),accent:d.accent,out1:d.out1,out2:d.out2,
 a1:mix(p.accent,p.bg,.7),a2:mix(p.outBubble,p.bg,.45),a3:mix(p.link,p.bg,.8),bgbase:p.bg};
 return T(id,name,base,colors);
}

export const THEMES = [
  // Светлая и тёмная — как были: палитру берут из styles.css / glass.css, поэтому colors пустые
  T('light', 'Светлая', 'light', null),
  T('dark', 'Тёмная', 'dark', null),
  T('ocean', 'Океан', 'light', { bg: '#eaf4fb', panel: '#ffffff', panel2: '#e1eef8', text: '#0f2433', muted: '#4d6578', line: '#cfe0ee', accent: '#0a72b8', out1: '#1e8fd6', out2: '#0b5f9e', a1: '#7cc4f2', a2: '#6aa0f5', a3: '#4fd1c5', bgbase: '#e3f1fa' }),
  T('sakura', 'Сакура', 'light', { bg: '#fdf0f4', panel: '#ffffff', panel2: '#f9e3ea', text: '#3a1f2b', muted: '#7a5565', line: '#f0d3dc', accent: '#c2185b', out1: '#d63a78', out2: '#ad1457', a1: '#ffb3cc', a2: '#f5a3e0', a3: '#ffd1a8', bgbase: '#fbe9ef' }),
  T('lavender', 'Лаванда', 'light', { bg: '#f3f0fb', panel: '#ffffff', panel2: '#ebe6f8', text: '#231c3a', muted: '#5f5780', line: '#dcd4f0', accent: '#6b46d6', out1: '#7d5ae0', out2: '#5530b8', a1: '#c3b3f5', a2: '#e6a8f0', a3: '#9fc5ff', bgbase: '#ece7fa' }),
  T('mint', 'Мята', 'light', { bg: '#ecf8f3', panel: '#ffffff', panel2: '#dff1e9', text: '#10281f', muted: '#496a5c', line: '#cbe5d9', accent: '#0b7d5c', out1: '#14976f', out2: '#0a6e50', a1: '#9be3c8', a2: '#8fd6e8', a3: '#c5e8a0', bgbase: '#e3f5ed' }),
  T('amber', 'Янтарь', 'light', { bg: '#fdf4e3', panel: '#fffdf7', panel2: '#f8ebcf', text: '#2e2108', muted: '#6e5a2e', line: '#ecdcb8', accent: '#9a5200', out1: '#c66f00', out2: '#8f4a00', a1: '#ffd58a', a2: '#ffb6a0', a3: '#ffe9a3', bgbase: '#fbeed0' }),
  T('nordic', 'Нордик', 'light', { bg: '#eceff4', panel: '#ffffff', panel2: '#e5e9f0', text: '#2e3440', muted: '#566174', line: '#d8dee9', accent: '#46688f', out1: '#5a7ea8', out2: '#3f6089', a1: '#88c0d0', a2: '#b48ead', a3: '#a3be8c', bgbase: '#e5e9f0' }),
  T('sunset', 'Закат', 'light', { bg: '#fff1ea', panel: '#ffffff', panel2: '#ffe4d8', text: '#3a1d14', muted: '#7a5446', line: '#f6d3c4', accent: '#b23a08', out1: '#d2561a', out2: '#a83606', a1: '#ffb48a', a2: '#ff8fab', a3: '#ffd480', bgbase: '#ffe9de' }),
  T('forest', 'Лес', 'dark', { bg: '#0c1511', panel: '#131f19', panel2: '#1a2a22', text: '#e6f2ea', muted: '#8fa89a', line: '#243a2f', accent: '#4fd08a', out1: '#2f9e63', out2: '#1c7a49', a1: '#1f7a4d', a2: '#2e6f8a', a3: '#5aa33c', bgbase: '#08100c' }),
  T('deep', 'Глубина', 'dark', { bg: '#08121e', panel: '#0f1c2c', panel2: '#162a40', text: '#e4f0fb', muted: '#8aa7c2', line: '#1f3a56', accent: '#4cc3ff', out1: '#2c8fd0', out2: '#1c68a3', a1: '#1b5a8f', a2: '#2a4aa0', a3: '#138f9a', bgbase: '#050d16' }),
  T('midnight', 'Полночь (OLED)', 'dark', { bg: '#000000', panel: '#0a0a0a', panel2: '#141414', text: '#f2f2f2', muted: '#9a9a9a', line: '#232323', accent: '#5aa9ff', out1: '#3a7be0', out2: '#2457c9', a1: '#1b2a55', a2: '#2d1b55', a3: '#0b3b3b', bgbase: '#000000' }),
  T('graphite', 'Графит', 'dark', { bg: '#16181c', panel: '#1e2126', panel2: '#272b31', text: '#e9ecef', muted: '#9199a3', line: '#30353c', accent: '#8ab4ff', out1: '#5b7fbf', out2: '#3f5f9e', a1: '#3a4252', a2: '#4a4158', a3: '#2f4a4a', bgbase: '#101215' }),
  T('coffee', 'Кофе', 'dark', { bg: '#17110d', panel: '#211812', panel2: '#2c2018', text: '#f1e6dc', muted: '#b09a88', line: '#3a2b20', accent: '#e0a46a', out1: '#a8693a', out2: '#82491f', a1: '#6b4423', a2: '#5a3a2e', a3: '#7a5c2a', bgbase: '#0f0a07' }),
  T('cyber', 'Киберпанк', 'dark', { bg: '#0b0614', panel: '#140b24', panel2: '#1d1033', text: '#f5ecff', muted: '#b39bd6', line: '#33204f', accent: '#ff4fdc', out1: '#c11fa8', out2: '#8a1380', a1: '#ff2bd6', a2: '#00b8d4', a3: '#7b2cff', bgbase: '#07030f' }),
];
for(const tuple of ANDROID_SKINS)if(!THEMES.some(t=>t.id===tuple[0]))THEMES.push(androidTheme(tuple));
export const THEME_IDS = THEMES.map((t) => t.id);
export const REQUIRED = ['bg', 'panel', 'panel2', 'text', 'muted', 'line', 'accent', 'out1', 'out2', 'a1', 'a2', 'a3', 'bgbase'];

/** 'auto' и неизвестные значения → светлая/тёмная по системе. */
export function resolveTheme(id, osDark) {
  if (id && id !== 'auto') { const t = THEMES.find((x) => x.id === id); if (t) return t; }
  return THEMES.find((x) => x.id === (osDark ? 'dark' : 'light'));
}

/** Палитра из одного цвета-акцента: подбираем out2 (под белый текст ≥ 4.5), out1 и цвет акцента на панели (≥ 3). */
export function deriveAccent(hex, panel = '#ffffff') {
  let out2 = hex, n = 0;
  while (contrast(out2, '#ffffff') < 4.5 && n++ < 40) out2 = mix(out2, '#000000', 0.06);
  let out1 = mix(out2, '#ffffff', 0.22); n = 0;
  while (contrast(out1, '#ffffff') < 3 && n++ < 20) out1 = mix(out1, out2, 0.2);
  let accent = hex; n = 0;
  const dark = luminance(panel) < 0.4;
  while (contrast(accent, panel) < 3 && n++ < 40) accent = mix(accent, dark ? '#ffffff' : '#000000', 0.08);
  return { accent, out1, out2 };
}

/** Все CSS-переменные темы (для light/dark без своей палитры — пусто, действуют стили из styles.css/glass.css). */
export function buildVars(theme, customAccent) {
  const v = {};
  const c = theme?.colors ? { ...theme.colors } : null;
  if (c) {
    const dark = theme.base === 'dark';
    const a = hexToRgb(c.panel);
    Object.assign(v, {
      '--bg': c.bg, '--panel': c.panel, '--panel2': c.panel2, '--text': c.text, '--muted': c.muted, '--line': c.line,
      '--accent': c.accent, '--accent-t': pickOn(c.accent), '--out': mix(c.out2, c.panel, 0.2), '--in': c.panel2,
      '--out1': c.out1, '--out2': c.out2, '--a1': c.a1, '--a2': c.a2, '--a3': c.a3, '--bgbase': c.bgbase,
      '--g-fill': rgba(c.panel, dark ? 0.55 : 0.58), '--g-fill2': rgba(c.panel, dark ? 0.38 : 0.4),
      '--in-fill': rgba(dark ? c.panel2 : c.panel, dark ? 0.78 : 0.82),
      '--shadow': dark ? '0 6px 28px rgba(0,0,0,.5)' : `0 6px 24px ${rgba(mix(c.text, c.panel, 0.4), 0.18)}`,
      '--g-shadow': dark ? '0 14px 40px rgba(0,0,0,.5),0 2px 8px rgba(0,0,0,.35)' : `0 10px 34px ${rgba(mix(c.text, c.panel, 0.4), 0.16)},0 2px 6px ${rgba(mix(c.text, c.panel, 0.4), 0.08)}`,
    });
    void a;
  }
  if (customAccent && /^#[0-9a-f]{6}$/i.test(customAccent)) {
    const panel = c?.panel || (theme?.base === 'dark' ? '#171e26' : '#ffffff');
    const d = deriveAccent(customAccent, panel);
    Object.assign(v, { '--accent': d.accent, '--accent-t': pickOn(d.accent), '--out1': d.out1, '--out2': d.out2, '--out': mix(d.out2, panel, 0.2) });
  }
  return v;
}

export const ACCENT_PRESETS = ['#2f80ed', '#0a72b8', '#0b7d5c', '#6b46d6', '#c2185b', '#b23a08', '#9a5200', '#46688f'];
