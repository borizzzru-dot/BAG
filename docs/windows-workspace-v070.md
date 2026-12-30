# BAG Windows — рабочее пространство звонка (0.7)

## Цель
Новая самостоятельная тема BAG, удобная как современный настольный мессенджер. Прежний стиль остаётся выбираемым. Существующие чаты, сохранённые данные, протокол Android, сервер и механизм обновления не заменяются.

## Что обнаружено в 0.6.3
Проверен тег [win-v0.6.3](https://github.com/borizzzru-dot/BAG/tree/win-v0.6.3), а не поведение, предполагаемое по внешнему виду.

* `desktop/src/ui/callui.js:205–220,288–314`: вывод жёстко основан на трёх плитках. Собственный экран отсутствует; при показе своего экрана обе камеры скрываются.
* `callui.js:571–575`: автоматическая миниатюра выбирает камеру без перехода на доступный экран собеседника.
* `desktop/src/core/call.js:60–66`, `callui.js:551–565`: временный mute дорожки может выглядеть как её завершение и закрыть отдельное окно.
* `callui.js:818–824`: сворачивание внутри приложения оставляет только текстовую плашку вместо видео.
* `callui.js:524–544`, `desktop/main.js:310–348,519`: управление закреплением может происходить до регистрации нативного дочернего окна.

## Схема решения
Один владелец WebRTC и аудио, отдельно управляющий четырьмя визуальными источниками: камеры и экраны двух участников. Состояние окна и положение визуальной плитки не останавливают медиадорожку. Удаление потока отличаем от временной потери кадров. Нативные окна должны быть представлениями тех же потоков, не новыми звонками. При показе экрана окна, содержащие входящее видео, исключаются из захвата, где это подтверждено системой; иначе безопасный режим не должен создавать рекурсию. Нельзя обещать отсутствие эха при обычном loopback-захвате смешанного выхода. Управление громкостью трансляции независимо от голоса.

Проверять необходимо реальные переходы: вызов и приём, обе камеры, оба экрана, выбор главного потока, pin/pop-out, сворачивание с экраном вместо камеры, восстановление, прекращение только одной трансляции, завершение с обеих сторон, обновление поверх старой сборки.

## Первичные источники (30.12.2026)
- [Discord: Video Calls](https://support.discord.com/hc/en-us/articles/360041721052-Video-Calls) — одновременная камера и показ экрана, Grid/Focus, закрепление.
- [Discord: Go Live](https://support.discord.com/hc/en-us/articles/360040816151-Go-Live-and-Screen-Share) — выбор источника, параметры качества, отдельное окно.
- [Discord: multistream](https://support.discord.com/hc/en-us/articles/360045784891-Video-Screenshare-Updates-Multistream-and-More) — несколько потоков и раздельные настройки.
- [Discord: desktop refresh](https://discord.com/blog/player-release-q12025) — компактная панель управления и адаптивная структура.
- [Discord: changelog 2024-08-28](https://discord.com/blog/discord-update-august-28-2024-changelog) — изменение размера PiP.
- [Discord: Streaming Technology](https://discord.com/blog/how-it-all-goes-live-an-overview-of-discords-streaming-technology) — нативный захват и адаптивное кодирование.
- [Discord: WebRTC](https://discord.com/blog/how-discord-handles-two-and-half-million-concurrent-voice-users-using-webrtc) — собственный медиадвижок на базе C++ WebRTC.
- [Discord: libdave](https://github.com/discord/libdave) — публичный медиакомпонент, а не исходники официального UI.
- [Electron BrowserWindow](https://www.electronjs.org/docs/latest/api/browser-window) — жизненный цикл и setAlwaysOnTop.
- [Electron desktopCapturer](https://www.electronjs.org/docs/latest/api/desktop-capturer) — захват экрана с учётом платформы.
- [Electron screen](https://www.electronjs.org/docs/latest/api/screen) — мониторы и DPI.
- [W3C WebRTC](https://www.w3.org/TR/webrtc/) — отдельные треки и состояния соединения.
- [Microsoft SetWindowDisplayAffinity](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-setwindowdisplayaffinity) — исключение окна из захвата, ограничение Windows 10 2004+.
- [Microsoft Application Loopback Audio](https://learn.microsoft.com/en-us/samples/microsoft/windows-classic-samples/applicationloopbackaudio-sample/) — изоляция звука процесса, ограничения версий Windows.
- [VAV — stage.js](https://github.com/borizzzru-dot/VAV/blob/main/stage.js) — предыдущий собственный проект пользователя.
- [BAG — callui.js](https://github.com/borizzzru-dot/BAG/blob/win-v0.6.3/desktop/src/ui/callui.js) — конкретные расхождения.

Закрытый исходный код Discord не изучался; используются опубликованные документы и публичные компоненты, без копирования графики или брендовых элементов. Физический Windows-ПК пользователя не был подключён; фактическая проверка его устройства и Bluetooth-гарнитуры остаётся необходимой.
