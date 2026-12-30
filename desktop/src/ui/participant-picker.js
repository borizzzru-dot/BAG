// Local selection only. Nothing is sent until the surrounding dialog is explicitly confirmed.
import { h, clear, avatar } from './util.js';

export function participantSelection(contacts, { existing = 1, limit = 50, initial = [] } = {}) {
  const people = [...new Map(contacts.filter(c => c?.id).map(c => [c.id, c])).values()];
  const allowed = new Map(people.map(c => [c.id, c]));
  const capacity = Math.max(0, limit - existing);
  const picked = new Set();
  for (const id of initial) if (allowed.has(id) && picked.size < capacity) picked.add(id);
  return {
    capacity, existing, limit,
    get count() { return existing + picked.size; },
    get ids() { return [...picked]; },
    get contacts() { return [...picked].map(id => allowed.get(id)); },
    has(id) { return picked.has(id); },
    select(id, checked) {
      if (!allowed.has(id)) return false;
      if (!checked) { picked.delete(id); return true; }
      if (picked.has(id)) return true;
      if (picked.size >= capacity) return false;
      picked.add(id); return true;
    },
    matching(search = '') {
      const q = String(search).trim().toLocaleLowerCase('ru-RU').replace(/^@/, '');
      return people.filter(c => !q || String(c.name || '').toLocaleLowerCase('ru-RU').includes(q) || String(c.id).toLocaleLowerCase('ru-RU').includes(q));
    },
  };
}

export function participantPicker(contacts, options) {
  const model = participantSelection(contacts, options);
  const search = h('input', { class: 'inp group-search', type: 'search', placeholder: 'Имя или ID контакта', 'aria-label': 'Поиск участников', autocomplete: 'off' });
  const selected = h('div', { class: 'group-selected', 'aria-label': 'Выбранные участники' });
  const count = h('div', { class: 'hint group-count', role: 'status', 'aria-live': 'polite' });
  const list = h('div', { class: 'gsel-list', role:'group', 'aria-label':'Список контактов' });
  const summary = () => {
    clear(selected);
    for (const c of model.contacts) selected.append(h('button', { class: 'group-chip', type:'button', title:'Убрать из выбора: '+(c.name || c.id), 'aria-label':'Убрать из выбора: '+(c.name || c.id), onclick: () => { model.select(c.id,false); draw(); search.focus({preventScroll:true}); } }, c.name || c.id, ' ×'));
    count.textContent = `${model.count} из ${model.limit} участников` + (model.ids.length ? ` · выбрано ${model.ids.length}` : '');
  };
  const draw = () => {
    clear(list);
    for (const c of model.matching(search.value)) {
      const cb = h('input', { type:'checkbox', checked:model.has(c.id), disabled:!model.has(c.id)&&model.ids.length>=model.capacity, 'aria-label':'Выбрать '+(c.name || c.id), onchange: e => {
        model.select(c.id,e.target.checked); draw();
        const next=[...list.querySelectorAll('input')].find(x=>x.dataset.memberId===c.id);
        next?.focus({preventScroll:true});
      }, dataset:{memberId:c.id} });
      list.append(h('label', { class:'chat-i gsel', dataset:{selected:String(model.has(c.id))} }, avatar(c.id,c.name,36), h('div',{class:'grow'},h('div',{class:'nm'},c.name||c.id),h('div',{class:'prev'},'@'+c.id)),cb));
    }
    if (!list.childElementCount) list.append(h('div',{class:'hint group-no-results'}, 'Контакты не найдены'));
    summary();
  };
  search.addEventListener('input',draw); draw();
  return { el:h('section',{class:'participant-picker'},search,selected,count,list), get ids(){return model.ids;}, model };
}
