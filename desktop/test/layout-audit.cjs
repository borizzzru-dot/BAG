// Автоматический аудит вёрстки в настоящем окне Electron: проверяет каждую видимую кнопку и элемент управления.
//   • центровка значка/текста внутри кнопки (по реальным прямоугольникам, а не «на глаз»);
//   • обрезка и выход содержимого за границы кнопки;
//   • кнопка перекрыта другим элементом / частично обрезана родителем / вышла за окно;
//   • кнопки одного ряда стоят на одной высоте и одного размера;
//   • «мёртвые» кнопки (нет ни одного обработчика) и значки без подписи.
// Используется и для снимков экранов (/tmp/repro/audit.cjs), и как защита от регрессий в test/ui.test.js.

const PAGE_SRC = String.raw`(() => {
  const R = (el) => el.getBoundingClientRect();
  const vw = innerWidth, vh = innerHeight;
  const cssPath = (el) => {
    const parts = [];
    for (let e = el, n = 0; e && e.nodeType === 1 && e !== document.body && n < 4; e = e.parentElement, n++) {
      let s = e.tagName.toLowerCase();
      if (e.id) s += '#' + e.id;
      const c = typeof e.className === 'string' ? e.className.trim().split(/\s+/).filter(Boolean).slice(0, 2).join('.') : '';
      if (c) s += '.' + c;
      if (n === 0) { const t = e.getAttribute('title'); if (t) s += '[' + t + ']'; }
      parts.unshift(s);
    }
    return parts.join(' > ');
  };
  const visible = (el) => {
    const r = R(el);
    if (r.width < 1 || r.height < 1) return false;
    for (let p = el; p && p.nodeType === 1; p = p.parentElement) {
      const cs = getComputedStyle(p);
      if (cs.display === 'none' || cs.visibility === 'hidden' || +cs.opacity === 0) return false;
    }
    return true;
  };
  // область, не обрезанная прокручиваемыми/скрывающими предками (и окном)
  const clipOf = (el) => {
    let l = -1e9, t = -1e9, r = 1e9, b = 1e9, scrolls = false;
    for (let p = el.parentElement; p && p !== document.documentElement; p = p.parentElement) {
      const cs = getComputedStyle(p);
      if (cs.overflowX !== 'visible' || cs.overflowY !== 'visible') {
        const pr = R(p);
        if (cs.overflowX !== 'visible') { l = Math.max(l, pr.left); r = Math.min(r, pr.right); }
        if (cs.overflowY !== 'visible') { t = Math.max(t, pr.top); b = Math.min(b, pr.bottom); }
        const sc = (v) => v === 'auto' || v === 'scroll';
        if ((sc(cs.overflowY) && p.scrollHeight > p.clientHeight + 1) || (sc(cs.overflowX) && p.scrollWidth > p.clientWidth + 1)) scrolls = true;
      }
    }
    return { l, t, r, b, scrolls };
  };
  const SEL = 'button, .btn, .ibtn, .cbtn, .mi, [role=button], a[href], select, input:not([type=hidden]):not([type=file]), textarea, summary, .chat-i, .tabs > *, .rx, .tgl, .sw';
  const els = [...document.querySelectorAll(SEL)].filter(visible);
  document.querySelectorAll('[data-aud]').forEach((e) => e.removeAttribute('data-aud'));
  els.forEach((e, i) => e.setAttribute('data-aud', String(i)));
  const out = [];
  const add = (el, kind, msg) => out.push({ id: el.getAttribute('data-aud'), kind, msg, path: cssPath(el), text: (el.textContent || '').trim().slice(0, 30), title: el.getAttribute('title') || '' });

  // прямоугольник «чернил»: тексты и фигуры значков (без полей и невидимых пустот)
  const ink = (el) => {
    const rects = [];
    // прямоугольник, обрезанный скрывающим предком внутри кнопки (текст с «…» не считается вылезающим)
    const cut = (r, clip) => {
      if (!clip) return r;
      const l = Math.max(r.left, clip.left), t = Math.max(r.top, clip.top), rr = Math.min(r.right, clip.right), b = Math.min(r.bottom, clip.bottom);
      return rr - l > 0 && b - t > 0 ? { left: l, top: t, right: rr, bottom: b, width: rr - l, height: b - t, svg: r.svg } : null;
    };
    const push = (r, clip) => { const x = cut(r, clip); if (x) rects.push(x); };
    const walk = (n, clip) => {
      for (const c of n.childNodes) {
        if (c.nodeType === 3) {
          if (!c.textContent.trim()) continue;
          const rg = document.createRange(); rg.selectNodeContents(c);
          for (const r of rg.getClientRects()) if (r.width > 0 && r.height > 0) push(r, clip);
        } else if (c.nodeType === 1) {
          const cs = getComputedStyle(c);
          if (cs.display === 'none' || cs.visibility === 'hidden') continue;
          if (cs.position === 'absolute' || cs.position === 'fixed') continue; // бейджи и точки — не часть содержимого
          const sub = cs.overflowX !== 'visible' || cs.overflowY !== 'visible' ? (() => { const cr = R(c); return clip ? { left: Math.max(clip.left, cr.left), top: Math.max(clip.top, cr.top), right: Math.min(clip.right, cr.right), bottom: Math.min(clip.bottom, cr.bottom) } : cr; })() : clip;
          if (c.namespaceURI === 'http://www.w3.org/2000/svg') {
            if (c.tagName.toLowerCase() === 'svg') {
              const shapes = [...c.querySelectorAll('path,circle,line,rect,polyline,polygon,ellipse')];
              const rs = shapes.map(R).filter((r) => r.width > 0 || r.height > 0);
              if (rs.length) rects.push({ left: Math.min(...rs.map((r) => r.left)), right: Math.max(...rs.map((r) => r.right)), top: Math.min(...rs.map((r) => r.top)), bottom: Math.max(...rs.map((r) => r.bottom)), width: 1, height: 1, svg: true });
              else rects.push(R(c));
              rects.svgBox = R(c);
            }
          } else if (c.tagName === 'IMG' || c.tagName === 'CANVAS' || c.tagName === 'VIDEO') push(R(c), clip);
          else if (!c.firstChild && !c.textContent) { /* пустой декоративный элемент */ }
          else walk(c, sub);
        }
      }
    };
    walk(el, null);
    if (!rects.length) return null;
    const u = { left: Math.min(...rects.map((r) => r.left)), right: Math.max(...rects.map((r) => r.right)), top: Math.min(...rects.map((r) => r.top)), bottom: Math.max(...rects.map((r) => r.bottom)) };
    u.hasText = rects.some((r) => !r.svg && r.width > 0 && !(r.width === 1 && r.height === 1)) && [...el.childNodes].some((n) => n.nodeType === 3 ? n.textContent.trim() : n.nodeType === 1 && n.namespaceURI !== 'http://www.w3.org/2000/svg' && n.textContent.trim());
    u.svgBox = rects.svgBox || null;
    return u;
  };

  for (const el of els) {
    const r = R(el), cs = getComputedStyle(el), tag = el.tagName;
    const name = (el.getAttribute('title') || el.getAttribute('aria-label') || el.textContent || '').trim();
    const isInput = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT';
    const isRow = el.matches('.chat-i, .mi, .rx, .menu button, .cm button, .tcard, nav button, .set nav *');
    // размеры
    if (r.width < 24 || r.height < 24) { if (!isInput && !el.matches('.rx, .sw, .tabs > *')) add(el, 'small', 'мелкая кнопка ' + Math.round(r.width) + '×' + Math.round(r.height)); }
    // значок без подписи
    if (!isInput && !name && !el.matches('.sw')) add(el, 'noname', 'кнопка без подписи (title) — непонятна и недоступна');
    // центровка
    if (!isInput) {
      const k = ink(el);
      const pl = parseFloat(cs.paddingLeft), pr = parseFloat(cs.paddingRight), pt = parseFloat(cs.paddingTop), pb = parseFloat(cs.paddingBottom);
      const bl = parseFloat(cs.borderLeftWidth), br = parseFloat(cs.borderRightWidth), bt = parseFloat(cs.borderTopWidth), bb = parseFloat(cs.borderBottomWidth);
      if (k) {
        const cx = (k.left + k.right) / 2, cy = (k.top + k.bottom) / 2;
        const ex = (r.left + bl + pl + r.right - br - pr) / 2, ey = (r.top + bt + pt + r.bottom - bb - pb) / 2;
        const dy = cy - ey;
        const centeredX = !k.hasText || cs.textAlign === 'center' || cs.justifyContent === 'center' || cs.placeItems.includes('center') || cs.display === 'grid' && cs.justifyItems === 'center';
        const dx = cx - ex;
        if (Math.abs(dy) > 1.6 && !el.matches('.tcard')) add(el, 'center-y', 'содержимое смещено по вертикали на ' + dy.toFixed(1) + 'px');
        // Profile is an intentionally left-aligned avatar/text row; role=button makes it keyboard-accessible.
        // Keep hit, clipping, bounds, size and vertical checks; it is not a centered icon button.
        if (!isRow && !el.matches('.side-h > .me[role=button]') && centeredX && Math.abs(dx) > 1.6) add(el, 'center-x', 'содержимое смещено по горизонтали на ' + dx.toFixed(1) + 'px');
        // выход содержимого за кнопку
        if (k.left < r.left - 1 || k.right > r.right + 1 || k.top < r.top - 1 || k.bottom > r.bottom + 1) add(el, 'overflow', 'содержимое выходит за границы кнопки');
        if (k.svgBox && !k.hasText && (k.svgBox.width > r.width + 0.5 || k.svgBox.height > r.height + 0.5)) add(el, 'overflow', 'значок крупнее кнопки');
      }
      if (cs.overflowX !== 'visible' && el.scrollWidth > el.clientWidth + 1 && !isRow) add(el, 'clipped', 'текст обрезан: ' + el.scrollWidth + ' > ' + el.clientWidth);
    }
    // вне окна / обрезана предками / перекрыта
    // содержимое ленты сообщений прокручивается под шапкой и панелью ввода — проверяем только вылет за пузырь (ниже)
    if (el.closest('.msgs')) continue;
    const c = clipOf(el);
    // видимая часть: обрезка предками (прокрутка/скрытие), затем окном
    const al = Math.max(r.left, c.l), at = Math.max(r.top, c.t), ar = Math.min(r.right, c.r), ab = Math.min(r.bottom, c.b);
    if (ar - al < 1 || ab - at < 1) continue; // целиком прокручена за край — это нормально
    const area = r.width * r.height, anc = (ar - al) * (ab - at);
    if (al < -0.5 || at < -0.5 || ar > vw + 0.5 || ab > vh + 0.5) add(el, 'offscreen', 'выходит за окно: ' + [al, at, ar - vw, ab - vh].map((x) => Math.round(x)).join('/'));
    else if (anc < area * 0.9 && !isRow && !c.scrolls) add(el, 'cropped', 'обрезана родителем (без прокрутки) на ' + Math.round((1 - anc / area) * 100) + '%');
    const vl = Math.max(al, 0), vt = Math.max(at, 0), vr = Math.min(ar, vw), vb = Math.min(ab, vh);
    if (vr - vl < 1 || vb - vt < 1) continue;
    const px = (vl + vr) / 2, py = (vt + vb) / 2;
    const top = document.elementFromPoint(px, py);
    const overlay = (n) => n && n.closest && n.closest('.menu, .cm, .moremenu, .ov, .toast, .lightbox');
    const layer = (n) => n && n.closest && n.closest('.call, .incoming, .callbar, .pop');
    if (top && !el.contains(top) && !top.contains(el) && !overlay(top) && !(layer(top) && !layer(el)) && !(top.closest && top.closest('label') && top.closest('label').contains(el))) add(el, 'covered', 'перекрыта элементом ' + cssPath(top));
  }
  // кнопки одного ряда: одинаковый размер и общая линия центров
  const groups = new Map();
  for (const el of els) if (!el.matches('input, textarea, select, .chat-i, .mi, .rx')) { const p = el.parentElement; if (!groups.has(p)) groups.set(p, []); groups.get(p).push(el); }
  for (const [p, list] of groups) {
    if (list.length < 2 || !p) continue;
    const pcs = getComputedStyle(p);
    if (!(pcs.display.includes('flex') && pcs.flexDirection.startsWith('row'))) continue;
    const rs = list.map(R);
    const byCls = new Map();
    list.forEach((e, i) => { if (e.classList.contains('ibtn') || e.classList.contains('cbtn')) { if (e.classList.contains('more') || e.classList.contains('wide')) return; const k = e.classList.contains('ibtn') ? 'ibtn' : 'cbtn'; if (!byCls.has(k)) byCls.set(k, []); byCls.get(k).push(i); } });
    for (const idx of byCls.values()) {
      if (idx.length < 2) continue;
      const w = idx.map((i) => rs[i].width), hh = idx.map((i) => rs[i].height), cy = idx.map((i) => rs[i].top + rs[i].height / 2);
      if (Math.max(...w) - Math.min(...w) > 1 || Math.max(...hh) - Math.min(...hh) > 1) add(list[idx[0]], 'row-size', 'кнопки ряда разного размера: ' + idx.map((i) => Math.round(rs[i].width) + '×' + Math.round(rs[i].height)).join(', '));
      if (Math.max(...cy) - Math.min(...cy) > 1.2) add(list[idx[0]], 'row-line', 'кнопки ряда стоят на разной высоте: ' + cy.map((x) => x.toFixed(1)).join(', '));
    }
  }
  // пузыри сообщений: длинные слова и ссылки не должны вылезать за край пузыря
  for (const m of document.querySelectorAll('.msg')) {
    if (!visible(m)) continue;
    const mr = R(m), bad = [];
    for (const d of m.querySelectorAll('*')) { const r = R(d); if (r.width > 0 && (r.right > mr.right + 1 || r.left < mr.left - 1)) { bad.push(d); break; } }
    if (bad.length || m.scrollWidth > m.clientWidth + 1) out.push({ id: null, kind: 'bubble-overflow', msg: 'содержимое сообщения выходит за пузырь', path: cssPath(bad[0] || m), text: (m.textContent || '').trim().slice(0, 30), title: '' });
  }
  // всплывающие окна и меню целиком в окне
  for (const el of document.querySelectorAll('.dlg, .menu, .cm, .moremenu, .toast, .picker')) {
    if (!visible(el)) continue;
    const r = R(el);
    if (r.left < -0.5 || r.top < -0.5 || r.right > vw + 0.5 || r.bottom > vh + 0.5) { add(el, 'pop-offscreen', 'всплывающее окно выходит за окно: ' + [r.left, r.top, r.right - vw, r.bottom - vh].map((x) => Math.round(x)).join('/')); }
  }
  const de = document.documentElement;
  if (de.scrollWidth > vw + 1 || de.scrollHeight > vh + 1) out.push({ id: null, kind: 'page-scroll', msg: 'у страницы появилась прокрутка: ' + de.scrollWidth + '×' + de.scrollHeight + ' при окне ' + vw + '×' + vh, path: 'html', text: '', title: '' });
  return { count: els.length, vw, vh, findings: out };
})()`;

// События, достаточные, чтобы кнопка «что-то делала»
const ACTION = new Set(['click', 'mousedown', 'mouseup', 'pointerdown', 'pointerup', 'change', 'input', 'submit', 'keydown', 'contextmenu']);

// Запускает проверку в окне `app` (объект из smoke.cjs launch). Возвращает {count, vw, vh, findings}.
async function audit(app, { dead = true } = {}) {
  const res = await app.ev(PAGE_SRC);
  if (!dead) return res;
  // «мёртвые» кнопки: ни у самой кнопки, ни у трёх ближайших предков нет обработчиков действия
  const arr = await app.cdp('Runtime.evaluate', { expression: `[...document.querySelectorAll('[data-aud]')]` });
  const props = await app.cdp('Runtime.getProperties', { objectId: arr.result.result.objectId, ownProperties: true });
  const items = props.result.result.filter((p) => /^\d+$/.test(p.name) && p.value?.objectId);
  const info = await app.ev(`[...document.querySelectorAll('[data-aud]')].map((e) => ({ tag: e.tagName, type: e.type || '', disabled: !!e.disabled, href: !!e.getAttribute('href'), inForm: !!e.closest('form'), inLabel: !!e.closest('label'), inSummary: e.tagName === 'SUMMARY', cursor: getComputedStyle(e).cursor, onclick: typeof e.onclick, id: e.getAttribute('data-aud'), row: e.matches('.chat-i, .mi') }))`);
  const heard = async (objectId) => {
    const r = await app.cdp('DOMDebugger.getEventListeners', { objectId });
    return (r.result?.listeners || []).filter((l) => ACTION.has(l.type)).map((l) => l.type);
  };
  for (let i = 0; i < items.length; i++) {
    const meta = info[i]; if (!meta) continue;
    if (['INPUT', 'TEXTAREA', 'SELECT', 'SUMMARY'].includes(meta.tag) || meta.href || meta.inLabel) continue;
    if (meta.row && meta.cursor !== 'pointer') continue;
    if (meta.disabled) { const f = res.findings; f.push({ id: meta.id, kind: 'disabled', msg: 'кнопка отключена (disabled)', path: '', text: '', title: '' }); continue; }
    let types = await heard(items[i].value.objectId);
    if (!types.length) {
      // делегирование: смотрим предков
      const up = await app.cdp('Runtime.callFunctionOn', { objectId: items[i].value.objectId, functionDeclaration: 'function(){const a=[];for(let p=this.parentElement,n=0;p&&n<3;p=p.parentElement,n++)a.push(p);return a;}' });
      const ps = await app.cdp('Runtime.getProperties', { objectId: up.result.result.objectId, ownProperties: true });
      for (const p of ps.result.result.filter((x) => /^\d+$/.test(x.name))) if (!types.length && p.value?.objectId) types = await heard(p.value.objectId);
    }
    if (!types.length && !meta.inForm) {
      const f = res.findings.find((x) => x.id === meta.id);
      const base = f || (await app.ev(`(()=>{const e=document.querySelector('[data-aud="${meta.id}"]');return {path:e.tagName.toLowerCase()+'.'+e.className,text:(e.textContent||'').trim().slice(0,30),title:e.getAttribute('title')||''}})()`));
      res.findings.push({ id: meta.id, kind: 'dead', msg: 'у кнопки нет ни одного обработчика действия', path: base.path, text: base.text, title: base.title });
    } else if (types.length && meta.cursor !== 'pointer' && !meta.row && meta.tag === 'BUTTON') {
      const base = await app.ev(`(()=>{const e=document.querySelector('[data-aud="${meta.id}"]');return {path:e.tagName.toLowerCase()+'.'+e.className,text:(e.textContent||'').trim().slice(0,30),title:e.getAttribute('title')||''}})()`);
      res.findings.push({ id: meta.id, kind: 'cursor', msg: 'кнопка не показывает курсор-«руку» (cursor: ' + meta.cursor + ')', ...base });
    }
  }
  return res;
}

module.exports = { PAGE_SRC, audit };
