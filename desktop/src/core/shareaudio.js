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
export function ownAudioExcluded(track) {
  try { return track?.getSettings?.().restrictOwnAudio === true; } catch { return false; }
}

/** Сводка настроек дорожки для журнала диагностики. */
export function describeShareAudio(track) {
  try {
    const s = track?.getSettings?.() || {};
    return 'restrictOwnAudio=' + String(s.restrictOwnAudio) + ', echoCancellation=' + String(s.echoCancellation) + (s.deviceId ? ', device=' + s.deviceId : '');
  } catch (e) { return 'настройки дорожки недоступны: ' + (e?.message || e); }
}
