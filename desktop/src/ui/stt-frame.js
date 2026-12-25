// Работает внутри stt-frame.html. Команды: {id, cmd:'transcribe', pcm: Float32Array}; модель берётся с app://…/stt/model.tar.gz
const RATE = 16000;
let model = null, loading = null;
const reply = (m) => parent.postMessage(m, '*');
// ошибки и сообщения движка пересылаем в основное окно (для диагностики)
for (const k of ['log', 'info', 'debug', 'warn', 'error']) { const o = console[k].bind(console); console[k] = (...x) => { o(...x); try { reply({ log: k + ': ' + x.map(String).join(' ').slice(0, 300) }); } catch {} }; }
const errHooks = new Set();
{ const W = Worker; // сообщения рабочего потока движка — в диагностику
  window.Worker = function (u, o) {
    const w = new W(u, o);
    w.addEventListener('error', (e) => { reply({ log: 'worker error: ' + (e.message || 'неизвестно') }); errHooks.forEach((f) => f(new Error(e.message || 'ошибка движка'))); });
    w.addEventListener('message', (e) => { const d = e.data || {}; if (d.event === 'error' || d.event === 'load') reply({ log: 'worker ' + d.event + ': ' + String(d.error || d.result).slice(0, 200) }); if (d.event === 'error' && !d.recognizerId) errHooks.forEach((f) => f(new Error(String(d.error || 'ошибка загрузки модели')))); });
    return w;
  };
}
addEventListener('error', (e) => reply({ log: 'error: ' + e.message }));
addEventListener('unhandledrejection', (e) => reply({ log: 'rejection: ' + (e.reason && e.reason.message || e.reason) }));
addEventListener('securitypolicyviolation', (e) => reply({ log: 'csp: ' + e.violatedDirective + ' ' + e.blockedURI }));

// Адрес модели постоянный (её отдаёт основной процесс): движок кладёт распакованную модель в IndexedDB по имени адреса,
// поэтому при каждом запуске она перезаписывается, а не копится.
async function getModel() {
  if (model) return model;
  return loading ||= (async () => {
    // если рабочий поток упал при загрузке (например, нет файла модели), createModel сам не завершится — ловим ошибку потока
    let hook, timer;
    const failed = new Promise((_, rej) => { hook = rej; errHooks.add(hook); timer = setTimeout(() => rej(new Error('модель не загрузилась за 3 минуты')), 180000); });
    try { return (model = await Promise.race([Vosk.createModel(location.origin + '/stt/model.tar.gz', 0), failed])); }
    finally { errHooks.delete(hook); clearTimeout(timer); loading = null; }
  })();
}

async function run(pcm) {
  const m = await getModel();
  const rec = new m.KaldiRecognizer(RATE);
  const parts = [];
  try {
    const CH = RATE, n = Math.ceil(pcm.length / CH);
    let events = 0;
    await new Promise((resolve, reject) => {
      let t;
      const arm = () => { clearTimeout(t); t = setTimeout(() => reject(new Error('движок не отвечает')), 90000); };
      const one = () => { arm(); if (++events >= n + 1) { clearTimeout(t); resolve(); } }; // на каждый кусок — одно событие, плюс итоговое
      arm();
      rec.on('result', (x) => { const s = x.result && x.result.text; if (s) parts.push(s); one(); });
      rec.on('partialresult', one);
      rec.on('error', (x) => { clearTimeout(t); reject(new Error(x.error || 'ошибка движка')); });
      for (let i = 0; i < n; i++) rec.acceptWaveformFloat(pcm.slice(i * CH, Math.min(pcm.length, (i + 1) * CH)), RATE);
      rec.retrieveFinalResult();
    });
  } finally { try { rec.remove(); } catch {} }
  return parts.join(' ');
}

addEventListener('message', async (e) => {
  const { id, cmd, pcm } = e.data || {};
  if (cmd === 'ping') return reply({ id, pong: typeof Vosk === 'object' && typeof Vosk.createModel === 'function' });
  if (cmd !== 'transcribe') return;
  try { reply({ id, text: await run(pcm) }); }
  catch (err) { reply({ id, error: String((err && err.message) || err) }); }
});
reply({ ready: true });
