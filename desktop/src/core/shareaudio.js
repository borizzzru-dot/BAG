// Звук компьютера при показе экрана.
//
// Проблема: «петля» системного звука (WASAPI loopback) записывает ВСЁ, что играет на ПК, в том числе голос
// собеседника из самого звонка. Если отправить такую запись обратно, собеседник слышит себя (эхо), причём
// наушники не помогают — запись снимается до того, как звук попадёт в наушники.
//
// Решение: просим у Chromium/Electron `restrictOwnAudio: true` — тогда звук снимается «без звука самого приложения»
// (WASAPI process loopback, режим EXCLUDE). Электрон 43.4+ это учитывает в setDisplayMediaRequestHandler,
// но только там, где ОС умеет такой захват (Windows 11 / Windows 10 сборки 20348+). Иначе ограничение молча
// отбрасывается и приходит обычная петля со звуком звонка. Узнать это можно по getSettings().restrictOwnAudio.

/** Ограничения звука для getDisplayMedia: голосовая обработка выключена, звук приложения исключаем. */
export const SHARE_AUDIO_CONSTRAINTS = Object.freeze({ echoCancellation: false, noiseSuppression: false, autoGainControl: false, restrictOwnAudio: true });

/** true — браузер подтвердил, что звук самого приложения (звонка) в дорожку не попадает. */
export function ownAudioExcluded(track, nativeExcluded = false) {
  try { const s = track?.getSettings?.() || {}; return s.restrictOwnAudio === true || (s.restrictOwnAudio !== false && nativeExcluded === true && s.deviceId === 'loopbackWithoutChrome'); } catch { return false; }
}

/** Сводка настроек дорожки для журнала диагностики. */
export function describeShareAudio(track) {
  try {
    const s = track?.getSettings?.() || {};
    return 'restrictOwnAudio=' + String(s.restrictOwnAudio) + ', echoCancellation=' + String(s.echoCancellation) + (s.deviceId ? ', device=' + s.deviceId : '');
  } catch (e) { return 'настройки дорожки недоступны: ' + (e?.message || e); }
}

export function shareVolume(value) { const n = Number(value ?? 100); return Number.isFinite(n) ? Math.max(0, Math.min(100, n)) : 100; }

// Дорожка звука экрана проходит через отдельный усилитель; ни микрофон, ни динамики не подключены.
export async function createShareAudio(AC, track, value) {
  const ctx = new AC({ sampleRate: 48000 }); let out;
  try {
    const dest = ctx.createMediaStreamDestination(), gain = ctx.createGain();
    gain.gain.value = shareVolume(value) / 100;
    ctx.createMediaStreamSource(new MediaStream([track])).connect(gain).connect(dest);
    out = dest.stream.getAudioTracks()[0];
    await ctx.resume();
    if (ctx.state !== 'running' || !out) throw Error('Аудиопроцессор недоступен');
    return { ctx, gain, out, source: track, close() { out.stop(); ctx.close().catch(() => {}); } };
  } catch (err) { out?.stop(); ctx.close().catch(() => {}); throw err; }
}
