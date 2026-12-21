import { test } from 'node:test';
import assert from 'node:assert/strict';
import { searchAll, searchChat, parseDay, splitHits, snippet, matches } from '../src/ui/search.js';
test('поиск по истории', () => {
const msgs = { a: [{ id: '1', time: 1, text: 'Привет, ЁЖ и ссылка https://example.org/x.' }, { id: '2', time: 2, text: '', att: { kind: 'file', name: 'Отчёт.pdf' } }, { id: '3', time: 3, text: 'вечером', att: { kind: 'poll', extra: JSON.stringify({ q: 'Чай?', opts: ['да', 'нет'] }) } }], b: [{ id: '4', time: 4, text: 'привет всем' }] };
assert.deepEqual(searchAll(msgs, 'привет').map((r) => r.m.id), ['4', '1']);
assert.equal(searchAll(msgs, 'еж')[0].m.id, '1', 'ё=е без учёта регистра');
assert.equal(searchAll(msgs, 'отчет')[0].m.id, '2', 'поиск по имени файла');
assert.equal(searchAll(msgs, 'чай')[0].m.id, '3', 'поиск по опросу');
assert.equal(searchAll(msgs, 'п').length, 0, 'один символ не ищем');
assert.deepEqual(searchChat(msgs.a, '', 'link').map((m) => m.id), ['1']);
assert.deepEqual(searchChat(msgs.a, '', 'file').map((m) => m.id), ['2']);
assert.ok(parseDay('вчера') < parseDay('сегодня')); assert.equal(new Date(parseDay('14.08.2026')).getMonth(), 7); assert.equal(parseDay('31.02'), null); assert.equal(parseDay('привет'), null);
assert.deepEqual(splitHits('Ёжик ёж', 'еж'), [{ t: 'Ёж', hit: true }, { t: 'ик ' }, { t: 'ёж', hit: true }]);
assert.match(snippet({ text: 'a'.repeat(100) + 'СЛОВО' + 'b'.repeat(100) }, 'слово'), /…a+СЛОВОb+…/);

});
