// Отложенные сообщения и напоминания: хранятся в состоянии клиента (state.sched / state.rem), без сервера.
import { h } from './util.js';
import { modal } from './dialogs.js';
import { ctx, toast } from './ctx.js';

const pad = (n) => String(n).padStart(2, '0');
export const fmtWhen = (t) => { const d = new Date(t); return `${d.getDate()}.${pad(d.getMonth() + 1)} ${pad(d.getHours())}:${pad(d.getMinutes())}`; };
const at = (hh, mm = 0, plus = 0) => { const d = new Date(); d.setDate(d.getDate() + plus); d.setHours(hh, mm, 0, 0); return d.getTime(); };
const uid = () => (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random());

export const sendOpts = () => [['Через час', Date.now() + 36e5], ['Сегодня в 20:00', at(20)], ['Завтра в 9:00', at(9, 0, 1)]];
export const remindOpts = () => [['Через 15 минут', Date.now() + 9e5], ['Через час', Date.now() + 36e5], ['Через 3 часа', Date.now() + 108e5], ['Сегодня в 20:00', at(20)], ['Завтра в 9:00', at(9, 0, 1)]];

/** Окно выбора даты и времени. */
export function pickTime(title, done) {
  const d = new Date(Date.now() + 36e5); d.setMinutes(0, 0, 0);
  const val = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
  const inp = h('input', { type: 'datetime-local', class: 'inp', value: val });
  modal(title, h('div', null, inp), { cls: 'sm', buttons: [{ label: 'Отмена' }, { label: 'Готово', cls: 'primary', onclick: () => {
    const t = new Date(inp.value).getTime();
    if (!t || t <= Date.now()) { toast('Выберите время в будущем'); return false; }
    done(t);
  } }] });
}

/** Пункты меню «когда»: быстрые варианты и свой выбор. */
export function whenItems(title, opts, done) {
  return [...opts.filter(([, t]) => t > Date.now() + 3e4).map(([l, t]) => [`${l} · ${fmtWhen(t)}`, () => done(t)]), ['Выбрать дату и время…', () => pickTime(title, done)]];
}

const list = (k) => (ctx.client.state[k] ||= []);
export const countFor = (peer) => list('sched').filter((x) => x.peer === peer).length + list('rem').filter((x) => x.peer === peer).length;

export function scheduleSend(peer, text, t) { list('sched').push({ id: uid(), peer, text, at: t }); ctx.client.changed(); toast('Отправится ' + fmtWhen(t)); }
export function addReminder(peer, msgId, text, t) { list('rem').push({ id: uid(), peer, msgId, text: String(text || '').slice(0, 200), at: t }); ctx.client.changed(); toast('Напомню ' + fmtWhen(t)); }

/** Отправляет наступившие сообщения и показывает наступившие напоминания. */
export function processDue() {
  const c = ctx.client; if (!c || !c.state) return;
  const now = Date.now();
  const s = c.state.sched || [], r = c.state.rem || [];
  const ds = s.filter((x) => x.at <= now), dr = r.filter((x) => x.at <= now);
  if (!ds.length && !dr.length) return;
  c.state.sched = s.filter((x) => x.at > now); c.state.rem = r.filter((x) => x.at > now);
  for (const x of ds) { try { c.sendMessage(x.peer, x.text, {}); } catch (e) { console.error(e); } }
  for (const x of dr) {
    ctx.native.notify({ title: 'Напоминание: ' + c.nameOf(x.peer), body: x.text || 'Сообщение', chat: x.peer });
    toast('Напоминание: ' + (x.text || 'Сообщение'));
  }
  c.changed();
}

/** Список отложенных и напоминаний чата с отменой. */
export function openLaterList(peer) {
  const c = ctx.client;
  const m = modal('Отложенные и напоминания', h('div'), { cls: 'sm' });
  const body = m.el.querySelector('.dlg-b');
  const draw = () => {
    body.replaceChildren();
    const s = list('sched').filter((x) => x.peer === peer).sort((a, b) => a.at - b.at);
    const r = list('rem').filter((x) => x.peer === peer).sort((a, b) => a.at - b.at);
    if (!s.length && !r.length) body.append(h('p', { class: 'hint' }, 'Пока ничего нет'));
    const row = (x, kind) => h('div', { class: 'setrow' }, h('div', null, x.text || 'Сообщение', h('small', null, fmtWhen(x.at))),
      h('button', { class: 'btn', onclick: () => { c.state[kind] = list(kind).filter((y) => y.id !== x.id); c.changed(); draw(); } }, 'Отменить'));
    if (s.length) body.append(h('h3', null, 'Отправятся позже'), ...s.map((x) => row(x, 'sched')));
    if (r.length) body.append(h('h3', null, 'Напоминания'), ...r.map((x) => row(x, 'rem')));
  };
  draw();
}
