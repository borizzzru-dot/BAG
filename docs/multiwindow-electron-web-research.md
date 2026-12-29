# BAG — исследование многооконного режима Windows/macOS, блок Electron и Web API

**Дата проверки:** 29.12.2026. **40 основных уникальных канонических страниц + 19 дополнительных MDN**. Реально извлечено содержание каждой страницы, а не только поисковые сниппеты. Electron: официальный исходный Markdown тег v45.8.2 (версия BAG того периода), URL документа для дедупликации и проверяемый pinned source. W3C/WHATWG/WICG/Chromium/Chrome: открыты официальные страницы с текущим статусом; рабочие проекты/Community draft не выдаются за утверждённые рекомендации или факт наличия в конкретном релизе. MDN — дополнительные страницы официальной документации/справки (исходники MDN main), отдельно от первичных стандартов. Три неудачных/малосодержательных попытки Electron не учтены.

Все выводы — инженерные переформулировки, не обещания совпадающей реализации ОС. Код BAG не изменялся. Конкретные API проверить на целевой версии и физическом ПК.

## Основные источники — Electron (30)

1. [api/browser-window](https://www.electronjs.org/docs/latest/api/browser-window) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/browser-window.md)) — разделы: ready-to-show; parent; fullscreen; setContentProtection. Готовность первого кадра отличается от видимости; дочерние окна macOS сохраняют относительную позицию, Windows нет; fullscreen на macOS асинхронен; Windows 2004+ исключает окно из захвата, но ScreenCaptureKit на Mac может игнорировать защиту. В BAG: единая машина состояний окон и реальная проверка исключения, а не только флаг.

2. [api/base-window](https://www.electronjs.org/docs/latest/api/base-window) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/base-window.md)) — разделы: Resource management. Закрытие BaseWindow не уничтожает WebContentsView.webContents автоматически. При составном окне нужен явный владелец и освобождение; для отдельных окон проще BrowserWindow.

3. [api/web-contents](https://www.electronjs.org/docs/latest/api/web-contents) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/web-contents.md)) — разделы: render-process-gone; did-create-window; setWindowOpenHandler. Сбой renderer сообщается main; вновь созданные окна можно учитывать и запрещать по политике. Реестр windows должен убирать аварийные записи и не позволять повторную регистрацию клиента.

4. [api/web-contents-view](https://www.electronjs.org/docs/latest/api/web-contents-view) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/web-contents-view.md)) — разделы: Class WebContentsView. WebContentsView отображает WebContents и создаётся после app.ready. Это компонент составного окна, не самостоятельный разговор.

5. [api/app](https://www.electronjs.org/docs/latest/api/app) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/app.md)) — разделы: requestSingleInstanceLock; second-instance; lifecycle. Второй экземпляр с тем же userData получает событие в первичном. Создавать новые окна в одном приложении, а не несколько экземпляров с конкурирующим аккаунтом.

6. [api/screen](https://www.electronjs.org/docs/latest/api/screen) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/screen.md)) — разделы: Display events; getDisplayMatching; DIP. Геометрия в логических единицах, изменения/удаление дисплеев доступны событиями. Восстановить окно на доступном экране, ограничить workArea; не предполагать один монитор или 100% DPI.

7. [api/tray](https://www.electronjs.org/docs/latest/api/tray) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/tray.md)) — разделы: Tray.destroy; click; platform considerations. Tray — объект с собственной жизнью и платформенными событиями. Закрытие подокна звонка не должно удалять tray; убрать его только при фактическом выходе.

8. [api/menu](https://www.electronjs.org/docs/latest/api/menu) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/menu.md)) — разделы: Menu.setApplicationMenu; popup. Глобальное меню macOS и оконное меню Windows работают по-разному; popup можно привязать к выбранному окну. Контекстное меню разных окон без глобального перехвата фокуса.

9. [api/menu-item](https://www.electronjs.org/docs/latest/api/menu-item) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/menu-item.md)) — разделы: radio/checkbox; checked; accelerator. Состояние переключателя всегда сверху/выбор источника можно показывать нативным меню через checked; горячие клавиши не должны дублироваться между окнами.

10. [api/ipc-main](https://www.electronjs.org/docs/latest/api/ipc-main) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/ipc-main.md)) — разделы: handle/removeHandler. Обработчики invoke-регистраций принадлежат main; удалить по окончании службы, назначить единожды, проверять текущие id окна/звонка.

11. [api/ipc-renderer](https://www.electronjs.org/docs/latest/api/ipc-renderer) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/ipc-renderer.md)) — разделы: Structured clone; DOM types; invoke. Структурное клонирование не передаёт DOM-объекты в main. MediaStream нельзя считать разрешённым IPC payload; передавать только сериализуемое состояние и команды.

12. [api/context-bridge](https://www.electronjs.org/docs/latest/api/context-bridge) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/context-bridge.md)) — разделы: exposeInMainWorld; copying/freezing. Функции проксируются, остальные значения копируются и замораживаются. Давать окнам конкретные методы, не общий ipcRenderer, не пытаться раздавать live mutable state через bridge.

13. [api/session](https://www.electronjs.org/docs/latest/api/session) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/session.md)) — разделы: fromPartition; setDisplayMediaRequestHandler. Одинаковый partition возвращает общий Session; запрос захвата связан с requesting frame/securityOrigin. Доверять явному окну и владельцу захвата, не всем окнам с одинаковой сессией.

14. [api/desktop-capturer](https://www.electronjs.org/docs/latest/api/desktop-capturer) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/desktop-capturer.md)) — разделы: Mac CoreAudio Tap; ended track; source selection. На macOS при недоступном системном разрешении аудиотрек может сразу оказаться ended без ошибки; Electron 45 удалил старый fallback. Показывать фактическую доступность звука и не выдавать немой поток за рабочий.

15. [api/system-preferences](https://www.electronjs.org/docs/latest/api/system-preferences) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/system-preferences.md)) — разделы: getMediaAccessStatus. Доступ микрофона, камеры и экрана различим; macOS требует отдельного согласия для разных классов. Не просить микрофон у зеркальных окон повторно и не обходить системные разрешения.

16. [api/power-monitor](https://www.electronjs.org/docs/latest/api/power-monitor) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/power-monitor.md)) — разделы: lock-screen; unlock-screen; suspend. Windows/macOS сообщают о блокировке и смене питания. Единственный обработчик жизненного цикла звонка, удаление зеркал на завершении; не путать minimize и lock.

17. [api/native-theme](https://www.electronjs.org/docs/latest/api/native-theme) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/native-theme.md)) — разделы: updated; shouldUseDarkColors; shouldUseHighContrastColors. Системные изменения темы/контраста нужно применять ко всем существующим окнам и к новым, но сохранять доступность и пользовательскую тему.

18. [api/global-shortcut](https://www.electronjs.org/docs/latest/api/global-shortcut) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/global-shortcut.md)) — разделы: ready; unregisterAll. Глобальная регистрация после готовности приложения и снятие перед выходом. Не регистрировать отдельно в каждом окне; Escape предпочтительно локальный, чтобы не красть системную горячую клавишу.

19. [api/shell](https://www.electronjs.org/docs/latest/api/shell) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/shell.md)) — разделы: openExternal; sandbox restriction. Внешние ссылки следует открывать доверенным main с проверенной схемой/адресом, не предоставлять shell произвольному renderer нового окна.

20. [api/web-frame](https://www.electronjs.org/docs/latest/api/web-frame) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/web-frame.md)) — разделы: setZoomFactor. Масштаб web frame — отдельная величина от нативного DPI/geometries. Проверять 100/125/150/200% и не привязывать нативные координаты к CSS zoom.

21. [api/window-open](https://www.electronjs.org/docs/latest/api/window-open) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/window-open.md)) — разделы: trusted renderer child; WebPreferences; about:blank. Нативное окно может создаваться из renderer, который имеет same-origin доступ к DOM дочернего окна. Main контролирует параметры; about:blank наследует настройки, нельзя полагаться на ослабление политик.

22. [api/structures/window-open-handler-response](https://www.electronjs.org/docs/latest/api/structures/window-open-handler-response) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/structures/window-open-handler-response.md)) — разделы: outlivesOpener; createWindow. По умолчанию подокно закрывается с opener, outlivesOpener явно меняет это. Для медиа owner должен переживать скрытие основной панели; без живого владельца не оставлять зависшее окно.

23. [tutorial/security](https://www.electronjs.org/docs/latest/tutorial/security) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/tutorial/security.md)) — разделы: Validate sender; handle permissions; limit navigation. Проверять источник каждого привилегированного IPC, запретить ненужную навигацию и новые окна. Дополнительное окно — новая поверхность атаки; нельзя раздавать секреты или разрешения за пределы owner.

24. [tutorial/context-isolation](https://www.electronjs.org/docs/latest/tutorial/context-isolation) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/tutorial/context-isolation.md)) — разделы: What is it; contextBridge. Preload и сайт изолированы; узкий API от preload к UI. Сохранять contextIsolation, Node integration off и ограниченные доверенные каналы.

25. [tutorial/process-model](https://www.electronjs.org/docs/latest/tutorial/process-model) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/tutorial/process-model.md)) — разделы: main and renderer. Один main управляет native окнами; web content работает в renderer. Один логический BagClient и CallManager, а не запуск всего app entry при каждом открытии панели.

26. [tutorial/ipc](https://www.electronjs.org/docs/latest/tutorial/ipc) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/tutorial/ipc.md)) — разделы: 2-way invoke/handle; main-to-renderer. Для запросов состояния подходит асинхронный invoke, для обновлений уведомления. События с версией состояния/проверенным id, чтобы опоздавший ответ старого окна не переключил актуальный звонок.

27. [tutorial/message-ports](https://www.electronjs.org/docs/latest/tutorial/message-ports) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/tutorial/message-ports.md)) — разделы: MessagePortMain; transfer. Переносимые порты позволяют строить отдельный канал сообщений между процессами; нужен явный срок жизни. Для state/delta, не обещание переноса DOM MediaStream.

28. [tutorial/sandbox](https://www.electronjs.org/docs/latest/tutorial/sandbox) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/tutorial/sandbox.md)) — разделы: Process sandboxing. Sandbox ограничивает ресурсы renderer и делегирует операции через IPC. Не отключать sandbox ради удобства межоконной связи; не расширять права камеры/файлов дочернему окну.

29. [api/structures/display](https://www.electronjs.org/docs/latest/api/structures/display) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/structures/display.md)) — разделы: workArea; scaleFactor; bounds. Display несёт DIPs и scaleFactor; физический, виртуальный или удалённый экран. Хранить per-role геометрию и проверять доступность дисплея после hotplug.

30. [api/web-frame-main](https://www.electronjs.org/docs/latest/api/web-frame-main) ([прочитанный pinned source](https://raw.githubusercontent.com/electron/electron/v45.8.2/docs/api/web-frame-main.md)) — разделы: frame.origin; frame identity. origin и URL могут различаться, особенно about:blank и parent. Авторизация IPC по зарегистрированному window/webContents/frame плюс точной разрешённой навигации, не только по строке URL.

## Основные источники — стандарты и Chromium/Chrome (10)

31. [https://www.w3.org/TR/mediacapture-streams/](https://www.w3.org/TR/mediacapture-streams/) — §4 MediaStream; tracks and sinks. Один MediaStream может обслуживать несколько выходов одновременно. Визуальное зеркало использует тот же видеотрек без новых getUserMedia и без остановки общего трека при закрытии; не дублировать аудио.

32. [https://www.w3.org/TR/webrtc/](https://www.w3.org/TR/webrtc/) — RTCRtpSender.track / RTCRtpReceiver.track. Трек принадлежит receiver/sender; stop() финален для данного трека, clones не затрагиваются. Переразмещение UI не требует нового RTCPeerConnection или сигналинга; закрывается только представление.

33. [https://www.w3.org/TR/screen-capture/](https://www.w3.org/TR/screen-capture/) — getDisplayMedia; transient activation. Рабочий проект требует user activation; экран выбирает пользователь. Мультиоконность не должна сама запускать/переключать демонстрацию или прятать индикаторы.

34. [https://www.w3.org/TR/audio-output/](https://www.w3.org/TR/audio-output/) — setSinkId; permissions; persisted identifiers. Вывод аудио привязан к разрешённому устройству конкретного media element. Один audible sink владельца; зеркала muted и не меняют headset route.

35. [https://www.w3.org/TR/picture-in-picture/](https://www.w3.org/TR/picture-in-picture/) — §3.2, §3.7; visibility/fullscreen. Спецификация предполагает максимум одно video PiP на документ; несколько зависят от реализации/ОС; синхронность кадров требуется, если видео одновременно на странице и PiP. Поэтому обычное native окно для настоящей многооконности.

36. [https://wicg.github.io/document-picture-in-picture/](https://wicg.github.io/document-picture-in-picture/) — §6.5–6.7; §3 security. Draft Community Group, не стандарт. На верхний контекст максимум один Document PiP, окно закрывается при уходе opener; разработчик не управляет его положением. Не основа полноценного управления несколькими окнами.

37. [https://fullscreen.spec.whatwg.org/](https://fullscreen.spec.whatwg.org/) — Model; API; transient activation. HTML fullscreen относится к top layer документа и требует user gesture; это не гарантирует OS полноэкранность отдельного окна. BAG native fullscreen управляется main, сохраняет точную геометрию и restore.

38. [https://www.w3.org/TR/pointerevents3/](https://www.w3.org/TR/pointerevents3/) — setPointerCapture; pointer up/cancel. Pointer Events едины для мыши/пера/тача, захват событий закрепляет drag за целевым элементом. Для перемещения/resize внутренних элементов использовать захват и завершение cancel; не перекрывать native resize/titlebar hit-test.

39. [https://www.chromium.org/developers/design-documents/multi-process-architecture/](https://www.chromium.org/developers/design-documents/multi-process-architecture/) — Architectural overview. Разные процессы ограничивают влияние сбоя renderer, main координирует остальное. Не полагаться на сохранность каждого зеркала; при падении view переоткрывается, а при падении owner — контролируемое завершение звонка.

40. [https://developer.chrome.com/docs/web-platform/document-picture-in-picture/](https://developer.chrome.com/docs/web-platform/document-picture-in-picture/) — Document PiP capabilities and limits. Практическая документация Chrome: произвольный HTML, always-on-top, окно не переживает opener, не навигируется и его позицию не задаёт сайт. Нативное приложение с управляемыми окнами имеет другие подходы; для BAG — role-specific BrowserWindows.

## Дополнительные MDN (19, отдельно от основных)

1. [MediaStream](https://developer.mozilla.org/en-US/docs/Web/API/MediaStream) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/mediastream/index.md)) — stream tracks, clone. Трек-коллекция с audio/video и clone; создавать представление из существующих video tracks, не новый call.

2. [MediaStreamTrack](https://developer.mozilla.org/en-US/docs/Web/API/MediaStreamTrack) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/mediastreamtrack/index.md)) — stop; ended. Не вызывать stop() при уничтожении визуального зеркала; остановить только реально owned capture при hangup.

3. [RTCPeerConnection](https://developer.mozilla.org/en-US/docs/Web/API/RTCPeerConnection) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/rtcpeerconnection/index.md)) — connection lifecycle. Отдельный сетевой объект для одного peer; перенос UI не должен пересоздавать PC.

4. [RTCPeerConnection/track_event](https://developer.mozilla.org/en-US/docs/Web/API/RTCPeerConnection/track_event) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/rtcpeerconnection/track_event/index.md)) — ontrack. Получение нового receiver track — обновление реестра источников, а не создание нового окна с новой связью.

5. [RTCRtpSender/replaceTrack](https://developer.mozilla.org/en-US/docs/Web/API/RTCRtpSender/replaceTrack) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/rtcrtpsender/replacetrack/index.md)) — same-kind switch; negotiation. Переключение камеры через sender, если допустимо без переговоров; зеркало само не управляет sender.

6. [HTMLMediaElement/srcObject](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement/srcObject) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/htmlmediaelement/srcobject/index.md)) — MediaStream assignment. Видеоокна получают srcObject из живого owner, не base64/сетевую повторную передачу.

7. [HTMLMediaElement/setSinkId](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement/setSinkId) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/htmlmediaelement/setsinkid/index.md)) — secure contexts; permission. Выбор output требует поддержки/разрешения, route сохраняет owner; не создавать несколько audible sinks.

8. [HTMLMediaElement/muted](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement/muted) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/htmlmediaelement/muted/index.md)) — boolean property. Явно mute дополнительные media elements ещё до присвоения stream.

9. [Document/pictureInPictureEnabled](https://developer.mozilla.org/en-US/docs/Web/API/Document/pictureInPictureEnabled) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/document/pictureinpictureenabled/index.md)) — capability check. PiP скрыть/disable при недоступном API, fallback native mirror.

10. [HTMLVideoElement/requestPictureInPicture](https://developer.mozilla.org/en-US/docs/Web/API/HTMLVideoElement/requestPictureInPicture) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/htmlvideoelement/requestpictureinpicture/index.md)) — transient user activation; promise. User gesture и обработка отклонения, отразить enter/leave событие.

11. [DocumentPictureInPicture/requestWindow](https://developer.mozilla.org/en-US/docs/Web/API/DocumentPictureInPicture/requestWindow) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/documentpictureinpicture/requestwindow/index.md)) — size pairs; top-level; activation. Открытие требует активации, размеры clamp; не пытаться использовать как многоконный registry.

12. [MediaDevices/getDisplayMedia](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getDisplayMedia) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/mediadevices/getdisplaymedia/index.md)) — permission not persisted; user activation. Каждый новый захват по явному пользовательскому выбору; не переснимать захват для зеркала.

13. [MediaDevices/devicechange_event](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/devicechange_event) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/mediadevices/devicechange_event/index.md)) — hardware attach/remove. Hotplug камеры/микрофона/наушников обрабатывает единственный owner.

14. [BroadcastChannel](https://developer.mozilla.org/en-US/docs/Web/API/BroadcastChannel) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/broadcastchannel/index.md)) — same-origin communication. Подходит для уведомлений между trusted documents; не транспортирует MediaStream и секреты, не заменяет проверенный privilege IPC.

15. [Window/postMessage](https://developer.mozilla.org/en-US/docs/Web/API/Window/postMessage) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/window/postmessage/index.md)) — exact target origin; source validation. Проверять origin/source/schema; не отправлять управляющие действия с wildcard.

16. [Page_Visibility_API](https://developer.mozilla.org/en-US/docs/Web/API/Page_Visibility_API) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/page_visibility_api/index.md)) — visibilitychange when minimized/hidden. Отличать скрытие view от завершения звонка; останавливать лишние представления, но сохранить живой owner.

17. [Element/setPointerCapture](https://developer.mozilla.org/en-US/docs/Web/API/Element/setPointerCapture) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/element/setpointercapture/index.md)) — capture until release/pointerup. Drag внутри представления продолжать за пределами элемента; обработать отмену и потерю capture.

18. [ResizeObserver](https://developer.mozilla.org/en-US/docs/Web/API/ResizeObserver) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/resizeobserver/index.md)) — content/border box. Автоматически адаптировать сетку/fit видео при изменении размеров независимо от DPI.

19. [Fullscreen_API](https://developer.mozilla.org/en-US/docs/Web/API/Fullscreen_API) ([прочитанный source](https://raw.githubusercontent.com/mdn/content/main/files/en-us/web/api/fullscreen_api/index.md)) — fullscreen element & exit. DOM fullscreen отдельно от native fullscreen; синхронизировать exit/escape, не оставлять controls в противоречивом состоянии.

## Рекомендация по BAG

- Один главный реестр окон в main, один логический BAG-клиент/аккаунт, один CallManager/GroupCallManager на разговор. По роли: main/chat, call, отдельное peer-video, screen-share и mini/PiP. Не создавать отдельную сетевую сессию при вынесении изображения. Входящие WebRTC tracks остаются в renderer-владельце; дочерний same-origin trusted window может получать ссылку на видеотрек в памяти непосредственно, если поддержка реально проверена на Electron. Если cross-process доступ невозможен, проектировать отдельный проверенный media broker/рендеринг, но не передавать MediaStream через main IPC как данные.
- Один audible output, отдельные видимые video-only/muted зеркала. При закрытии зеркала detach srcObject и слушатели, не stop(), не hangup(). При hangup владелец останавливает захват и закрывает все связанные окна. Установка/выход приложения — прежние гарантии flush/активного звонка.
- Main выбирает окно по role+callId+generation, проверяет webContents/frame/origin, запрещает произвольное window.open/navigation, ограничивает permission handler. Переоткрытие после аварии представления не создаёт второй разговор. Доверенный owner обязан оставаться живым даже когда main UI скрыт; падение owner обрабатывается честным завершением/recovery.
- Сохранять per-role bounds и прежнее max/fullscreen/topmost, clamp в существующем workArea (DIP), отличать display bounds от work area, восстанавливать после unplug/смены DPI и Spaces на Mac. Окна не перекрывают чужой интерфейс постоянно; topmost — пользовательская настройка, контекстное меню/закрытие всегда доступны. В true fullscreen скрывать нативную панель и taskbar лишь для выбранного окна, сохранять точное восстановление.
- Захват: Windows 2004+ exclusion может помочь, но ScreenCaptureKit на macOS способен его игнорировать. Проверять реальный захват; если исключение недоказано, предупреждать, скрывать preview или требовать явный выбор другого источника. Не выдавать флаг isContentProtected за универсальную защиту. Аудио Mac CoreAudio Tap может быть ended при отказе, не включать ложный звук; сохранять существующую безопасную политику Windows 10/11.
- Тесты: UI/реальное Electron окно; 2 peer WebRTC с synthetic audio/video, 2+ native окна и отсутствие двойного аудио; закрытие/повторное открытие/смена camera-screen без изменения PC; основное скрыто/восстановлено; fullscreen max/normal, resize/negative coordinates/2+ монитора/DPI, platform-specific always-on-top; отключение дисплея, потеря фокуса/renderer crash, hangup, logout; malicious IPC/navigation; actual screen capture content exclusion, OS consent/physical Windows 10/11 и macOS отдельно. Не считать эмуляцию настоящим физическим тестом.
