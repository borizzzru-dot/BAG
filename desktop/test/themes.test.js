import { test } from 'node:test';
import assert from 'node:assert/strict';
import { THEMES, THEME_IDS, REQUIRED, contrast, buildVars, resolveTheme, deriveAccent, pickOn, ACCENT_PRESETS } from '../src/ui/themes.js';

const own = THEMES.filter((t) => t.colors);

test('id тем уникальны, есть светлая и тёмная и не меньше 10 новых', () => {
  assert.equal(new Set(THEME_IDS).size, THEME_IDS.length);
  assert.ok(THEME_IDS.includes('light') && THEME_IDS.includes('dark'));
  assert.ok(own.length >= 10, 'своих тем: ' + own.length);
  for (const t of THEMES) { assert.ok(t.name, t.id); assert.ok(t.base === 'light' || t.base === 'dark', t.id); }
});

test('у каждой темы заданы все обязательные цвета в виде #rrggbb', () => {
  for (const t of own) for (const k of REQUIRED) assert.match(String(t.colors[k]), /^#[0-9a-f]{6}$/i, `${t.id}.${k}`);
});

test('база темы соответствует яркости фона', () => {
  for (const t of own) { const light = contrast(t.colors.panel, '#ffffff') < 2; assert.equal(t.base, light ? 'light' : 'dark', t.id); }
});

test('контраст текста по WCAG AA', () => {
  for (const t of own) {
    const c = t.colors;
    for (const bg of [c.panel, c.bg, c.panel2]) assert.ok(contrast(c.text, bg) >= 4.5, `${t.id}: text/${bg} = ${contrast(c.text, bg).toFixed(2)}`);
    for (const bg of [c.panel, c.bg]) assert.ok(contrast(c.muted, bg) >= 3, `${t.id}: muted/${bg} = ${contrast(c.muted, bg).toFixed(2)}`);
    assert.ok(contrast(c.accent, c.panel) >= 3, `${t.id}: accent/panel = ${contrast(c.accent, c.panel).toFixed(2)}`);
    assert.ok(contrast('#ffffff', c.out2) >= 4.5, `${t.id}: белый на out2 = ${contrast('#ffffff', c.out2).toFixed(2)}`);
    assert.ok(contrast('#ffffff', c.out1) >= 3, `${t.id}: белый на out1 = ${contrast('#ffffff', c.out1).toFixed(2)}`);
    const v = buildVars(t);
    assert.ok(contrast(v['--accent-t'], c.accent) >= 4.5, `${t.id}: текст на акценте`);
  }
});

test('buildVars: у своих тем полный набор переменных, у светлой/тёмной пусто', () => {
  for (const id of ['light', 'dark']) assert.deepEqual(buildVars(THEMES.find((t) => t.id === id)), {});
  for (const t of own) {
    const v = buildVars(t);
    for (const k of ['--bg', '--panel', '--panel2', '--text', '--muted', '--line', '--accent', '--accent-t', '--out1', '--out2', '--a1', '--a2', '--a3', '--bgbase', '--g-fill', '--g-fill2', '--in-fill', '--shadow']) assert.ok(v[k], `${t.id} ${k}`);
  }
});

test('resolveTheme: auto идёт за системой, неизвестный id — тоже', () => {
  assert.equal(resolveTheme('auto', true).id, 'dark'); assert.equal(resolveTheme('auto', false).id, 'light');
  assert.equal(resolveTheme('нет-такой', true).id, 'dark'); assert.equal(resolveTheme('ocean', true).id, 'ocean');
});

test('свой акцент: читаемый на любой теме', () => {
  for (const hex of [...ACCENT_PRESETS, '#ffff00', '#00ff00', '#ffffff', '#000000', '#ff0000']) {
    for (const panel of ['#ffffff', '#171e26', '#000000']) {
      const d = deriveAccent(hex, panel);
      assert.ok(contrast('#ffffff', d.out2) >= 4.5, `${hex}: out2 ${contrast('#ffffff', d.out2).toFixed(2)}`);
      assert.ok(contrast('#ffffff', d.out1) >= 3, `${hex}: out1`);
      assert.ok(contrast(d.accent, panel) >= 3, `${hex} на ${panel}: ${contrast(d.accent, panel).toFixed(2)}`);
      assert.ok(contrast(pickOn(d.accent), d.accent) >= 4.5);
    }
  }
  const v = buildVars(THEMES.find((t) => t.id === 'forest'), '#d32f2f');
  assert.ok(v['--out2'] && v['--accent'] !== '#4fd08a');
  assert.deepEqual(buildVars(THEMES[0], 'мусор'), {});
});
