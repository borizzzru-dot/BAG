// Снимки интерфейса для визуальной проверки: node test/shots.mjs <папка>
import { spawn } from 'node:child_process';
import { mkdtempSync, writeFileSync, mkdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRequire } from 'node:module';
const { launch } = createRequire(import.meta.url)('./smoke.cjs');
const out = process.argv[2] || '/tmp/shots'; mkdirSync(out, { recursive: true });
const PORT = 19700 + Math.floor(Math.random() * 200); const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const srv = spawn(process.execPath, ['server.js'], { cwd: new URL('../../server/', import.meta.url), env: { ...process.env, PORT: String(PORT), HOST: '127.0.0.1', USERS_FILE: join(mkdtempSync(join(tmpdir(), 'bag-')), 'u.json') }, stdio: 'ignore' });
for (let i = 0; i < 40; i++) { try { if ((await fetch(`http://127.0.0.1:${PORT}/health`)).ok) break; } catch {} await sleep(200); }
async function app(n, name, id) {
  const a = await launch(9800 + n * 7 + Math.floor(Math.random() * 20) * 100, mkdtempSync(join(tmpdir(), 'bagshot-')));
  await a.cdp('Emulation.setDeviceMetricsOverride', { width: 1280, height: 800, deviceScaleFactor: 1, mobile: false });
  await a.until(`!!document.querySelector('.onb')`);
  await a.ev(`(()=>{const i=document.querySelectorAll('.onb input');i[0].value='ws://127.0.0.1:${PORT}';i[1].value=${JSON.stringify(name)};i[2].value='${id}';document.querySelector('.onb .btn.primary').click();})()`);
  await a.until(`!!document.querySelector('.app') && document.querySelector('.conn')?.textContent==='в сети'`, 20000);
  return a;
}
const shot = async (a, name) => { await sleep(500); const r = await a.cdp('Page.captureScreenshot', { format: 'png' }); writeFileSync(join(out, name + '.png'), Buffer.from(r.result.data, 'base64')); };
try {
  const a = await app(1, 'Алиса', 'shot_alice'), b = await app(2, 'Боб', 'shot_bob'), c = await app(3, 'Вика', 'shot_vika');
  await shot(a, '0-empty');
  await c.ev(`__bag.client.sendMessage('shot_alice','Ты видел новый дизайн?')`);
  await b.ev(`(async()=>{const c=__bag.client;await c.lookup?.('shot_alice');})()`).catch(() => {});
  await a.ev(`(()=>{const s=document.querySelector('.search input');s.value='shot_bob';s.dispatchEvent(new Event('input'));})()`);
  await a.until(`!!document.querySelector('.chat-i')`);
  await a.ev(`document.querySelector('.chat-i').click()`);
  await a.until(`!!document.querySelector('.composer textarea')`);
  const say = async (who, to, t) => { await who.ev(`__bag.client.sendMessage('${to}', ${JSON.stringify(t)})`); await sleep(250); };
  await say(a, 'shot_bob', 'Привет! Смотри, какое теперь стекло в BAG 🙂');
  await b.until(`!!document.querySelector('.chat-i')`); await b.ev(`document.querySelector('.chat-i').click()`);
  await say(b, 'shot_alice', 'Выглядит как вода! А пузыри объёмные?');
  await say(a, 'shot_bob', 'Да, с бликом сверху и мягкой тенью. Ссылка: https://example.com/design');
  await say(b, 'shot_alice', 'Супер. Скинь ещё фото интерфейса, когда будет готово.');
  await say(a, 'shot_bob', 'Конечно. Сегодня вечером выложу обновление для Windows и Android.');
  await a.ev(`__bag.client.sendMessage('shot_bob','Длинное сообщение, чтобы проверить перенос строк и ширину пузыря: стеклянные панели должны красиво скругляться, а текст оставаться читаемым при любом фоне.')`);
  await sleep(600);
  for (const th of ['light', 'dark']) for (const fx of ['liquid', 'frosted', 'off']) {
    await a.ev(`__bag.prefs.theme='${th}';__bag.prefs.fx='${fx}';document.documentElement.dataset.theme='${th}';document.documentElement.dataset.fx='${fx}'`);
    await shot(a, `${th}-${fx}`);
  }
  await a.ev(`document.documentElement.dataset.theme='light';document.documentElement.dataset.fx='liquid';document.querySelector('.side-h .ibtn').click()`);
  await shot(a, 'light-settings');
} finally { srv.kill(); spawn('pkill', ['-f', 'remote-debugging-port']); }
process.exit(0);
