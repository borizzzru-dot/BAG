import { ico } from './icons.js';
// Групповые чаты: создание, состав (добавить, убрать, выйти).
import { h, clear, avatar } from './util.js';
import { ctx, toast } from './ctx.js';
import { modal, confirmBox } from './dialogs.js';

const MAX_MEMBERS = 50;

function contactRows(list, chosen, onChange) {
  return list.map((x) => {
    const cb = h('input', { type: 'checkbox', checked: chosen.has(x.id), onchange: (e) => { if (e.target.checked) chosen.add(x.id); else chosen.delete(x.id); onChange?.(); } });
    return h('label', { class: 'chat-i gsel' }, avatar(x.id, x.name, 38), h('div', { class: 'grow' }, h('div', { class: 'nm' }, x.name), h('div', { class: 'prev' }, '@' + x.id)), cb);
  });
}

export function openCreateGroup() {
  const c = ctx.client;
  const list = c.state.contacts.filter((x) => x.id !== c.me);
  if (!list.length) { toast('Сначала добавьте контакты'); return; }
  const title = h('input', { class: 'inp', placeholder: 'Название группы', maxLength: 40 });
  const chosen = new Set(), cnt = h('small', null, 'Участников: 0');
  const body = h('div', null, h('label', { class: 'field' }, h('span', null, 'Название'), title), h('div', { class: 'gsel-list' }, contactRows(list, chosen, () => { cnt.textContent = 'Участников: ' + chosen.size; })), cnt,
    h('p', { class: 'hint' }, 'Каждое сообщение шифруется отдельно для каждого участника. Группа появится у остальных после первого сообщения.'));
  modal('Новая группа', body, { cls: 'sm', buttons: [{ label: 'Отмена' }, { label: 'Создать', cls: 'primary', onclick: () => {
    if (!title.value.trim()) { toast('Введите название'); return false; }
    if (!chosen.size) { toast('Выберите хотя бы одного участника'); return false; }
    if (chosen.size + 1 > MAX_MEMBERS) { toast('Максимум ' + MAX_MEMBERS + ' участников'); return false; }
    const gid = c.createGroup(title.value, [...chosen]);
    if (!gid) { toast('Не удалось создать группу'); return false; }
    ctx.openChatById?.(gid);
  } }] });
}

export function openGroupInfo(gid) {
  const c = ctx.client;
  const body = h('div');
  let m;
  const draw = () => {
    const ch = c.state.chats[gid];
    if (!ch) { m?.close(); return; }
    clear(body);
    body.append(h('div', { class: 'row', style: { margin: '6px 0 12px' } }, avatar(gid, ch.title, 64), h('div', null, h('b', { style: { fontSize: '18px' } }, ch.title || 'Группа'), h('div', { class: 'hint' }, 'Участников: ' + ch.members.length))));
    body.append(h('h3', null, 'Состав'));
    for (const id of ch.members) {
      const me = id === c.me;
      body.append(h('div', { class: 'chat-i mrow' }, avatar(id, me ? c.state.profile.name : c.nameOf(id), 36), h('div', { class: 'grow' }, h('div', { class: 'nm' }, me ? c.state.profile.name + ' (вы)' : c.nameOf(id)), h('div', { class: 'prev' }, '@' + id)),
        !me && h('button', { class: 'btn danger', onclick: async () => { if (await confirmBox('Убрать участника?', c.nameOf(id) + ' больше не будет получать сообщения группы.', 'Убрать', true)) { c.removeGroupMember(gid, id); draw(); } } }, 'Убрать')));
    }
    const myTag = ch.tags?.[c.me] || '';
    body.append(h('button', { class: 'btn ic-l', style: { marginTop: '10px' }, onclick: () => {
      const inp = h('input', { class: 'inp', maxLength: 20, placeholder: 'Например: бухгалтер', value: myTag });
      modal('Моя метка в группе', h('div', null, inp, h('p', { class: 'hint' }, 'Видна всем участникам рядом с вашим именем.')), { cls: 'sm', buttons: [{ label: 'Отмена' }, { label: 'Сохранить', cls: 'primary', onclick: () => { c.setMyTag(gid, inp.value); setTimeout(draw, 50); } }] });
    } }, ico('tag'), h('span', null, 'Моя метка' + (myTag ? ': ' + myTag : ''))));
    const cand = c.state.contacts.filter((x) => x.id !== c.me && !ch.members.includes(x.id));
    if (cand.length && ch.members.length < MAX_MEMBERS) body.append(h('button', { class: 'btn', style: { marginTop: '10px' }, onclick: () => pickMembers(gid, cand, draw) }, '+ Добавить участников'));
  };
  draw();
  m = modal('Группа', body, { cls: 'sm', buttons: [
    { label: 'Очистить историю', onclick: async () => { if (await confirmBox('Очистить историю?', 'Сообщения удалятся только на этом устройстве.', 'Очистить', true)) c.clearChat(gid); return false; }, keep: true },
    { label: 'Выйти из группы', cls: 'danger', onclick: async (close) => {
      if (!(await confirmBox('Выйти из группы?', 'Остальные участники узнают об этом, а чат удалится на ваших устройствах.', 'Выйти', true))) return false;
      if (!c.leaveGroup(gid)) { toast('Нет соединения: выйти из группы можно только онлайн'); return false; }
      if (ctx.openChat === gid) ctx.closeChat();
      close(); return false;
    }, keep: true },
  ] });
}

function pickMembers(gid, cand, done) {
  const chosen = new Set();
  const body = h('div', null, h('div', { class: 'gsel-list' }, contactRows(cand, chosen)));
  modal('Добавить в группу', body, { cls: 'sm', buttons: [{ label: 'Отмена' }, { label: 'Добавить', cls: 'primary', onclick: () => {
    if (!chosen.size) { toast('Выберите контакты'); return false; }
    ctx.client.addGroupMembers(gid, [...chosen]); done();
  } }] });
}
