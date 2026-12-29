# BAG: многооконность Windows и macOS — ведомость первичных источников

**41 отдельно прочитанная страница: Microsoft — 22, Apple — 19.** Изучены содержательные части официальных руководств и API, а не только заголовки/поисковые выдержки. Для Apple использовались официальные Markdown-представления документации, когда HTML был только оболочкой JavaScript. Редиректы, локализованные повторы и недоступные страницы не считаются отдельными ресурсами. Выводы — собственный пересказ и инженерные рекомендации, а не копирование. Это исследование до изменения кода; API Win32/WinUI и AppKit/SwiftUI служат для понимания нативных соглашений, не требуют переписывать Electron.

## Проверенные ресурсы Windows (1–22)

1. [Window features](https://learn.microsoft.com/en-us/windows/win32/winmsg/window-features) — **Факт:** Обычное верхнеуровневое окно, дочернее окно и принадлежащее другому окно имеют разные роли и порядок наложения. **BAG:** Отдельная переписка — нормальное окно; временная панель и модальный диалог — особые типы.

2. [Window styles](https://learn.microsoft.com/en-us/windows/win32/winmsg/window-styles) — **Факт:** Системные стили определяют рамку, дочерность, выключенное состояние, Tab и группы; часть стилей задаётся при создании. **BAG:** Сохранять штатные функции рамки и порядок клавиатурного фокуса.

3. [Extended styles](https://learn.microsoft.com/en-us/windows/win32/winmsg/extended-window-styles) — **Факт:** WS_EX_APPWINDOW, WS_EX_TOOLWINDOW, WS_EX_CONTROLPARENT и TOPMOST задают разные свойства системного представления и навигации. **BAG:** Обычные окна видимы в переключателе; утилиты и PiP не подменяют все окна.

4. [SetWindowPos](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-setwindowpos) — **Факт:** Изменяет положение, размер, порядок; TOPMOST сохраняется даже при потере активации. **BAG:** Поверх всех — только по явному выбору, с обратным переключателем.

5. [GetWindowPlacement](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-getwindowplacement) — **Факт:** Состояние показа и координаты восстановления — отдельные данные. **BAG:** Запоминать нормальную геометрию независимо от максимизации; не открывать сразу свёрнутым.

6. [SetWindowPlacement](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-setwindowplacement) — **Факт:** При изменении конфигурации экрана штатная функция корректирует полностью невидимую позицию. **BAG:** В Electron реализовать явную проверку доступной рабочей зоны, а не считать старые координаты вечными.

7. [MonitorFromWindow](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-monitorfromwindow) — **Факт:** Монитор выбирается по наибольшему пересечению с окном, есть вариант ближайшего; свёрнутое окно использует предыдущий прямоугольник. **BAG:** Выбирать ближайший исходному окну дисплей, а не всегда первичный.

8. [GetMonitorInfoW](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-getmonitorinfow) — **Факт:** Сведения о мониторе получают по актуальному дескриптору; доступны области и идентификатор устройства. **BAG:** Перед восстановлением проверять текущие экраны и рабочие области.

9. [WM_DPICHANGED](https://learn.microsoft.com/en-us/windows/win32/hidpi/wm-dpichanged) — **Факт:** Смена DPI сообщает предполагаемый прямоугольник окна; возможна при переносе между мониторами. **BAG:** Геометрия в DIP, перестройка интерфейса при смене масштаба.

10. [High DPI desktop development](https://learn.microsoft.com/en-us/windows/win32/hidpi/high-dpi-desktop-application-development-on-windows) — **Факт:** Разные DPI одновременно, docking, смена масштаба и удалённый сеанс требуют адаптации. **BAG:** Матрица 100/125/150/200%, перенос и отключение дисплея.

11. [WM_NCHITTEST](https://learn.microsoft.com/en-us/windows/win32/inputdev/wm-nchittest) — **Факт:** Системная классификация точек различает заголовок, содержимое, кнопку максимизации и другие области. **BAG:** Нативные кнопки/drag-зоны не накрывать интерактивными элементами BAG.

12. [Title bar design](https://learn.microsoft.com/en-us/windows/apps/develop/title-bar) — **Факт:** Стандартная панель включает название, иконку, системное меню и кнопки; WinUI предлагает расширение клиентской области при сохранении управления. **BAG:** Использовать существующий нативный overlay Electron, а не рисовать нештатные кнопки.

13. [Snap Layouts support](https://learn.microsoft.com/en-us/windows/apps/desktop/modernize/ui/apply-snap-layout-menu) — **Факт:** Windows 11 предоставляет меню раскладок через наведение на максимизацию и Win+Z; рисуемый самостоятельно Win32 caption требует HTMAXBUTTON. **BAG:** Оставить штатную максимизацию; не обещать Windows 11 hover-меню на Windows 10.

14. [Windowing overview](https://learn.microsoft.com/en-us/windows/apps/develop/ui/windowing-overview) — **Факт:** AppWindow связан с HWND и заканчивает жизнь при его уничтожении. **BAG:** Модель отдельных ID окон и независимый жизненный цикл интерфейса.

15. [UI Automation Window control](https://learn.microsoft.com/en-us/windows/win32/winauto/uiauto-implementingwindow) — **Факт:** Провайдер взаимодействия описывает окна, модальность и состояние; перемещение/размер имеют отдельное представление. **BAG:** Доступность системных и пользовательских контролов, тестирование клавиатурой/экранным диктором.

16. [Manage app windows](https://learn.microsoft.com/en-us/windows/apps/develop/ui/manage-app-windows) — **Факт:** Событие Changed сообщает изменение геометрии, видимости, представления и порядка. **BAG:** Реагировать на фактические события окна, а не оптимистично менять состояние.

17. [OverlappedPresenter](https://learn.microsoft.com/en-us/windows/windows-app-sdk/api/winrt/microsoft.ui.windowing.overlappedpresenter?view=windows-app-sdk-2.0) — **Факт:** Обычное перемещаемое окно с восстановлением, максимизацией, минимизацией и настройкой topmost. **BAG:** Стандартное состояние переписки; источник WinAppSDK 2.0 имеет предварительные сведения, не зависимость BAG.

18. [CompactOverlayPresenter](https://learn.microsoft.com/en-us/windows/windows-app-sdk/api/winrt/microsoft.ui.windowing.compactoverlaypresenter?view=windows-app-sdk-2.0) — **Факт:** Компактное представление для PiP с собственным начальным размером. **BAG:** Использовать отдельный режим для мини-звонка, не для всех чатов.

19. [FullScreenPresenter](https://learn.microsoft.com/en-us/windows/windows-app-sdk/api/winrt/microsoft.ui.windowing.fullscreenpresenter?view=windows-app-sdk-2.0) — **Факт:** Полноэкранное представление скрывает системные панели; не равно максимизации. **BAG:** Отдельное состояние fullscreen с возвратом прежней геометрии; предварительный SDK только как ориентир.

20. [WM_CLOSE](https://learn.microsoft.com/en-us/windows/win32/winmsg/wm-close) — **Факт:** Обычно окно уничтожается, приложение может предварительно обработать запрос закрытия. **BAG:** Закрытие окна переписки не должно завершать звонок/аккаунт; защищать черновик.

21. [Taskbar](https://learn.microsoft.com/en-us/windows/win32/shell/taskbar) — **Факт:** Кнопки панели задач представляют видимые самостоятельные окна подходящего стиля; область уведомлений — иная функция. **BAG:** Понятные заголовки отдельных чатов, быстрое переключение; tray только как осознанная настройка.

22. [Keyboard accelerators](https://learn.microsoft.com/en-us/windows/apps/develop/input/keyboard-accelerators) — **Факт:** Комбинации с фокусом и области обработки ускоряют действия, повышают доступность; меню могут показать комбинации. **BAG:** Локальные команды окна, без перехвата системных глобальных сочетаний.

## Проверенные ресурсы macOS (23–41)

23. [NSWindow](https://developer.apple.com/documentation/appkit/nswindow.md) — **Факт:** Отдельное окно маршрутизирует события, имеет frame/content rect, размер, состояние key/main и сохранение рамки. **BAG:** Каждое отдельное окно BAG имеет собственный UI и фокус, но общее ядро.

24. [NSPanel](https://developer.apple.com/documentation/appkit/nspanel.md) — **Факт:** Вспомогательное окно может быть плавающим и получать клавиатурный фокус лишь когда нужно. **BAG:** PiP/инспектор — не обычная переписка и не крадёт фокус.

25. [NSWindowController](https://developer.apple.com/documentation/appkit/nswindowcontroller.md) — **Факт:** Контроллер загружает, показывает, закрывает окно и управляет заголовком/сохранением рамки. **BAG:** Разделить ресурсы и очистку UI каждого окна; общая логика аккаунта централизована.

26. [NSScreen](https://developer.apple.com/documentation/appkit/nsscreen.md) — **Факт:** Список экранов, main для сфокусированного окна, visibleFrame, safeAreaInsets и backingScaleFactor. **BAG:** Учитывать Dock, меню, вырез, дисплеи и рабочие области; не использовать primary как единственный экран.

27. [NSWindowDelegate](https://developer.apple.com/documentation/appkit/nswindowdelegate.md) — **Факт:** Делегат сообщает фактические move/resize, minimize, zoom, fullscreen и sheets. **BAG:** Асинхронные нативные события — источник состояния и освобождения ресурсов.

28. [HIG Windows](https://developer.apple.com/design/human-interface-guidelines/windows.md) — **Факт:** Главные и вспомогательные окна предназначены для разных задач; есть различия main/key/неактивного представления; полезно явное открытие в новом окне. **BAG:** Команда «Открыть в отдельном окне», различать активный заголовок, не создавать много окон без запроса.

29. [HIG Panels](https://developer.apple.com/design/human-interface-guidelines/panels.md) — **Факт:** Инспектор может следить за выделением, Info —фиксированное содержимое; панели скрываются/показываются с приложением и не являются обычными документами. **BAG:** Вспомогательный HUD звонка по выбору; самостоятельный чат — нормальное окно.

30. [HIG Menu bar](https://developer.apple.com/design/human-interface-guidelines/the-menu-bar.md) — **Факт:** Меню Window организует окна, предлагает Minimize/Zoom, File — Close, View — fullscreen; управление вкладками только при их поддержке. **BAG:** Mac-команды в штатных меню, различать Zoom и fullscreen.

31. [SwiftUI Windows](https://developer.apple.com/documentation/swiftui/windows.md) — **Факт:** WindowGroup создаёт независимое состояние окон, Window — единственное окно, UtilityWindow — вспомогательное. **BAG:** Аналогичная модель в Electron без перехода на SwiftUI.

32. [WindowGroup](https://developer.apple.com/documentation/swiftui/windowgroup.md) — **Факт:** Начиная macOS 11 каждое окно группы имеет собственные данные состояния и системное управление. **BAG:** Черновик, прокрутка и выделение принадлежат конкретной переписке; не дублировать окна случайно.

33. [OpenWindowAction](https://developer.apple.com/documentation/swiftui/openwindowaction.md) — **Факт:** Начиная macOS 13 действие открывает/активирует окно по идентификатору или значению; singleton поднимает существующее. **BAG:** Реестр окон по kind и chat ID, повторное открытие фокусирует имеющееся.

34. [WindowResizability](https://developer.apple.com/documentation/swiftui/windowresizability.md) — **Факт:** С macOS 13 размеры могут ограничиваться размером содержимого, настройки ведут себя иначе обычных окон. **BAG:** Раздельные минимумы для чата и настроек; не блокировать стандартную раскладку большим минимумом.

35. [Full-screen tiling](https://developer.apple.com/documentation/appkit/nswindow/collectionbehavior-swift.struct/fullscreenallowstiling.md) — **Факт:** С macOS 10.11 resizable окно не-панель может участвовать в полноэкранной раскладке; минимальный размер способен препятствовать. **BAG:** Обычный чат должен быть resizable; не обещать любое сочетание плиток.

36. [Full-screen auxiliary](https://developer.apple.com/documentation/appkit/nswindow/collectionbehavior-swift.struct/fullscreenauxiliary.md) — **Факт:** С macOS 10.7 вспомогательное окно может разделять полноэкранный Space. **BAG:** Использовать для специального сопровождающего UI при наличии поддержки, не для всех чатов.

37. [Designing for macOS](https://developer.apple.com/design/human-interface-guidelines/designing-for-macos.md) — **Факт:** Много дисплеев, высокий DPI, клавиатура и указатель, отдельная активность окон, системные меню — важные свойства платформы. **BAG:** Дать полноценный desktop UX, не увеличенный мобильный экран.

38. [HIG Toolbars](https://developer.apple.com/design/human-interface-guidelines/toolbars.md) — **Факт:** Команды группируются, а переполнение при уменьшении ширины обрабатывается адаптивно. **BAG:** Оставить основные чат/звонок действия видимыми, вынести второстепенные; не перекрывать traffic lights.

39. [Mission Control](https://support.apple.com/guide/mac-help/view-open-windows-spaces-mission-control-mh35798/mac) — **Факт:** Mission Control перечисляет настоящие окна и Spaces, поддерживает разные дисплеи и управление размещением. **BAG:** Отдельные окна участвуют в штатном переключателе; не подменять их единым DOM-модалом.

40. [Window tiling shortcuts](https://support.apple.com/guide/mac-help/mac-window-tiling-icons-keyboard-shortcuts-mchl9674d0b0/mac) — **Факт:** В актуальных версиях macOS меню зелёной кнопки и Window > Move & Resize предлагает половины, четверти, возврат к прежнему размеру; Split View отдельный. **BAG:** Не имитировать системные комбинации; современные раскладки не обещать на старых версиях.

41. [Window style/restoration sample](https://developer.apple.com/documentation/swiftui/customizing-window-styles-and-state-restoration-behavior-in-macos.md) — **Факт:** Пример macOS 15+: можно убрать видимый титул сохранив его для accessibility и меню, отделить drag region от playback controls; Option+зелёная кнопка — zoom, восстановление отдельных сцен регулируется. **BAG:** При декоративном заголовке сохранять имя окна для AT/переключателя, не захватывать drag-областью кнопки; временный просмотр не восстанавливать автоматически.

## Инженерные требования перед реализацией

1. Настоящие независимые системные окна: главное, чаты по ID собеседника, singleton настройки, отдельное представление звонка, специальный opt-in PiP. Повторная команда фокусирует существующее окно. Нормальные окна появляются в системных переключателях; служебные не захламляют их.
2. Одно ядро сессии/аккаунта, доставки, уведомлений, медиа и звука; каждое окно имеет собственные навигацию, выделение, черновик и прокрутку. Закрытие окна чата не должно дублировать/завершать сетевой сеанс, сообщения, уведомления и звонок. При выходе — контролируемая очистка. Вызов отдельного представления не создаёт второй звонок.
3. Штатные заголовки: Windows сохраняет native caption/overlay, перетаскивание, системное меню, resize, minimize/restore/maximize. Windows 11 Snap Layouts — проверять нативный hover и Win+Z; Windows 10 не обязан иметь это меню. Mac — traffic lights слева, Zoom и fullscreen различны, отдельные команды Window/File/View. Не подменять системные сочетания своими.
4. Геометрия — DIP; хранить normal bounds и состояние отдельно, ограничивать рабочей областью при отключении дисплея/смене DPI. Маленькие окна адаптируются без наложений; Dock/меню/taskbar и safe areas должны оставаться доступны. Не навязывать primary monitor и обязательный центр. Для временных media/tool окон отдельная ограниченная политика восстановления.
5. Always-on-top только по выбору пользователя для компактного PiP, с явным отключением; не красть фокус уведомлениями, не держать скрытые окна недоступными для переключения. Независимое модальное поведение; исключить блокировку всего приложения при локальном диалоге.
6. Активные/неактивные окна различимы; светлая/тёмная/Liquid Glass с читаемым текстом и визуально ясным caption. Не смешивать стеклянный фон с кликабельными контролами, не накрывать жестом drag поля ввода/кнопки. У каждого окна название в системе и accessibility. Tab, экранный диктор, Escape и клавиатурные команды локального контекста, видимые focus states.
7. Автоматические регрессии: открыть два чата, повторно открыть один, менять черновики независимо, свернуть/восстановить/закрыть окно, продолжить доставку и связанный звонок; сохранить нормальную геометрию и корректно восстановить при удалении монитора; открыть окно из уведомления, перекинуть вызов в отдельное окно без второго медиасеанса. Тестировать узкие окна, resize/zoom/fullscreen, разные DPI, светлую/тёмную темы, экранные дикторы и вызовы в разных активных окнах.
8. Достоверность проверок: интерактивный Windows CI может проверить реальные BrowserWindow, события и геометрию, UI-снимки/дерево доступности, штатные кнопки если доступен Explorer desktop. Хостинговый Windows Server, виртуальный дисплей, headless или один DPI **не** подтверждают Windows 11 Snap hover, смешанные физические дисплеи, реальные системные уведомления, системный taskbar, SmartScreen или GPU-эффект. На реальном Win10/11 проверять обычным запуском без обхода защит. Для macOS нужны реальные проверки traffic lights, Spaces, оконных меню, нескольких мониторов, VoiceOver; наличие исследованных API не означает готовность Mac-сборки. Сборка и аппаратное тестирование должны отчитываться раздельно.
