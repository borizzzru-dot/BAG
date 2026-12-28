# Исследование Liquid Glass для BAG (Android / Kotlin / Jetpack Compose)

Дата исследования: 29 декабря 2026 г. (по московскому времени).

## Методика

Широкий поиск по OriginOS 7, Android AGSL, графическим движкам, библиотекам Compose, оптике, доступности и оптимизации GPU. Просмотрены результаты поиска и полученные текстовые фрагменты открытых страниц; страницы с ошибками доступа, пустым содержимым, очевидные дубликаты и зеркала не включены. Итоговый реестр содержит **154 страницы, сгруппированные по 105 различным сайтам/группам доменов**. Родственные официальные ресурсы (vivo, Android, Skia, Haze) объединены для подсчёта сайтов; GitHub учитывается как один сайт, а независимые авторские сайты на хостингах могут учитываться отдельно.

Это не утверждение, что прочитаны целиком все 154 публикации, что существуют 105 независимых реализаций, или что известен закрытый алгоритм vivo. Основные технические выводы основаны на официальной документации и исходниках разработчиков, остальные материалы — сравнительные обзоры, дополнительные примеры и общие графические техники.

## Что подтверждено

- [vivo OriginOS 7](https://www.vivo.com/en/originos) описывает динамический полупрозрачный материал, три визуальных режима Realistic, Natural и Soft, упругую анимацию и световой отклик на касание.
- [Официальная справка vivo](https://www.vivo.com.cn/service/questions?categoryId=170) подтверждает слой оптического преломления: линии сложного фона изгибаются, а читаемость адаптируется к изменяющемуся фону. [Материалы презентации](https://bbs.vivo.com.cn/newbbs/thread/39772613) подтверждают локальную коррекцию контраста. Точные шейдеры и параметры закрыты.
- [Android RuntimeShader](https://developer.android.com/reference/android/graphics/RuntimeShader.html) и [AGSL](https://developer.android.com/develop/ui/views/graphics/agsl/using-agsl) позволяют реализовать пиксельные эффекты на GPU начиная с API 33. [RenderEffect](https://developer.android.com/reference/android/graphics/RenderEffect) доступен с API 31.
- [Kyant Backdrop](https://github.com/Kyant0/AndroidLiquidGlass) (Apache-2.0) предназначен для Compose: эффект отделяет источник фона от рисуемой поверхности. Готовые компоненты являются примерами; совместимость версий SDK, Kotlin и Compose следует проверять до внедрения.
- [Mortd3kay](https://github.com/Mortd3kay/liquid-glass-android) описывает библиотеку как экспериментальную. [QWEA0](https://github.com/QWEA0/Liquid-Glass-Android) предназначен для классических Android Views. [Haze](https://chrisbanes.github.io/haze/dev/effects/glass/) предлагает моделируемые стеклянные поверхности с преломлением, размытием, окрашиванием и отражениями.
- [WCAG](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html) задаёт ориентир контраста 4,5:1 для обычного текста. Это полезный критерий читаемости интерфейса, а не гарантия соответствия всем требованиям доступности.

## Рекомендации для реализации

1. Раздельные слои: общий фон, размытие за стеклом, смещение координат фона около фаски, оптические блики по контуру, затем читаемые текст и иконки. Нельзя размывать сами надписи или накладывать несколько тяжёлых стеклянных слоёв.
2. Форма стекла должна соответствовать реальному закруглённому контуру плитки. Преломление и блики усиливаются у кромки, центр остаётся спокойным; тонкая направленная подсветка вместо одинаковой яркой обводки.
3. Realistic — больше прозрачности, заметная фаска и преломление; Natural — умеренный эффект; Soft — матовый фон и меньшая нагрузка. Контраст текста важнее экстремальной прозрачности; для старых устройств предусмотрено упрощённое отображение.
4. Пружинный отклик и локальное свечение при нажатии предпочтительнее постоянного дорогостоящего перерисовывания. Наклон устройства можно использовать для изменения направления блика, если его экономичность и стабильность подтверждены.
5. Один захваченный слой фона, кэширование шейдеров и ограничение лишней перерисовки. Не применять CPU-снимки всего экрана на каждом кадре. Проверять прокрутку и нагрузку GPU, а не только статичный скриншот.
6. Проверять эффект на детализированном контрастном фоне и на штатных обоях: на однотонной поверхности геометрическое преломление почти незаметно. Контроль на светлой и тёмной темах, на интерактивных панелях и во всех основных разделах.
7. Редактор истории — отдельная нижняя панель с читаемым фоном, открывающаяся примерно на половину доступной высоты. Поля прокручиваются независимо, нижняя кнопка остаётся доступной при открытии клавиатуры.

## Реестр изученных источников

Нумерация соответствует реестру исследования, поэтому разделы не идут в сплошной числовой последовательности. URL приведены для воспроизводимости обзора. Содержимое источников не копируется.

### Официальные документы, стандарты, учебные и инженерные материалы

- 2. <https://www.vivo.com/en/products/x500>
- 3. <https://developer.android.com/reference/android/graphics/RuntimeShader.html>
- 19. <https://developer.apple.com/design/human-interface-guidelines/materials>
- 20. <https://docs.skia.org/docs/user/sksl/>
- 29. <https://developer.nvidia.com/gpugems/gpugems2/part-ii-shading-lighting-and-shadows/chapter-19-generic-refraction-simulation>
- 42. <https://central.sonatype.com/artifact/io.github.itsomkar30/liquidglass>
- 44. <https://www.figma.com/resource-library/glassmorphism/>
- 69. <https://learn.microsoft.com/en-us/windows/apps/design/style/acrylic>
- 72. <https://www.w3.org/WAI/tips/designing/>
- 75. <https://docs.flutter.dev/ui/design/graphics/fragment-shaders>
- 76. <https://docs.godotengine.org/en/latest/about/list_of_features.html>
- 82. <https://docs.unity.cn/Manual/StandardShaderFresnel.html>
- 85. <https://dev.epicgames.com/documentation/unreal-engine/overview-of-substrate-materials-in-unreal-engine?lang=en-US>
- 98. <https://www.vivo.com/en/originos>
- 104. <https://www.vivo.com.cn/service/questions?categoryId=170>
- 105. <https://bbs.vivo.com.cn/newbbs/thread/39772613>
- 128. <https://registry.khronos.org/OpenGL/specs/es/3.2/GLSL_ES_Specification_3.20.html>
- 133. <https://developer.arm.com/community/arm-community-blogs/b/mobile-graphics-and-gaming-blog/posts/mali-performance-7-accelerating-2d-rendering-using-opengl-es>
- 134. <https://developer.arm.com/community/arm-community-blogs/b/mobile-graphics-and-gaming-blog/posts/post-processing-effects-on-mobile-optimization-and-alternatives>
- 137. <https://developer.android.com/develop/ui/views/graphics/agsl/using-agsl>
- 138. <https://developer.android.com/develop/ui/compose/graphics/draw/modifiers>
- 139. <https://developer.android.com/develop/ui/compose/animation/customize>
- 140. <https://developer.android.com/reference/android/graphics/RenderEffect>
- 141. <https://developer.android.com/develop/ui/compose/performance/bestpractices>
- 142. <https://developer.android.com/develop/ui/compose/components/bottom-sheets>
- 143. <https://developer.android.com/develop/ui/compose/accessibility/api-defaults>
- 144. <https://developer.apple.com/videos/play/wwdc2025/219/>
- 145. <https://developer.mozilla.org/en-US/docs/Web/SVG/Reference/Element/feDisplacementMap>
- 146. <https://google.github.io/filament/Filament.md.html>
- 147. <https://pbr-book.org/4ed/Reflection_Models/Specular_Reflection_and_Transmission>
- 148. <https://perfetto.dev/docs/>
- 149. <https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html>
- 150. <https://developer.android.com/develop/sensors-and-location/sensors/sensors_position>
- 151. <https://developer.android.com/topic/performance/rendering/inspect-gpu-rendering>
- 152. <https://webkit.org/blog/3632/introducing-backdrop-filters/>
- 153. <https://openstax.org/books/university-physics-volume-3/pages/1-3-refraction>
- 154. <https://docs.gl/el3/refract>

### Исходники, документация библиотек и авторские реализации / эксперименты

- 1. <https://github.com/Mortd3kay/liquid-glass-android>
- 14. <https://liquid-glass-engineering.vercel.app/docs/android>
- 15. <https://chrisbanes.me/posts/haze-2.0.0/>
- 16. <https://medium.com/androiddevelopers/agsl-made-in-the-shade-r-7d06d14fe02a>
- 17. <https://www.reddit.com/r/JetpackComposeDev/comments/1qr7dt5/library_hydrochroma_fluid_physics_glassmorphism/>
- 18. <https://xckevin.github.io/en/blog/android-agsl-runtimeshader-skia/>
- 21. <https://www.ekino.fr/publications/liquid-glass-in-css-and-svg/>
- 22. <https://specy.app/blog/posts/liquid-glass-in-the-web>
- 23. <https://hardartcore.itch.io/liquid-glass-real-time-glass-ui-refraction-shader-urp>
- 24. <https://www.aghajari.com/publications/liquid-glass/>
- 25. <https://nicholasgamolin.com/experiments/glass>
- 26. <https://zenn.dev/orectic/articles/liquid-glass-webgl-refraction?locale=en>
- 27. <https://www.honestui.com/docs/shaders/liquid-glass>
- 28. <https://kube.io/blog/liquid-glass-css-svg/>
- 30. <https://www.fourelementscorp.com/en/showcases/refractive-glass-lens-liquid-glass-ui>
- 31. <https://rukkiecodes.github.io/liquid-glass/>
- 33. <https://beverlyui.com/docs/rendering/liquid-glass.html>
- 35. <https://subhankarcodegeek.github.io/lumen-glass/docs/getting-started/>
- 36. <https://mkscreatives.com/tutorials/threejs-liquid-glass-effect/>
- 40. <https://motion3d.dev/shaders/liquid-glass-refraction-card/>
- 45. <https://rushil.is-a.dev/writing/liquid-glass>
- 49. <https://axesslab.com/glassmorphism-meets-accessibility-can-frosted-glass-be-inclusive/>
- 50. <https://swiftpackageregistry.com/Czajnikowski/GlassEffect>
- 51. <https://html-in-canvas.page/liquid-glass/>
- 52. <https://assets.koenig.kodeco.com/books/metal-by-tutorials/v5.0/chapters/22-reflection-refraction>
- 53. <https://pub.dev/documentation/liquid_glass_lts/latest/>
- 54. <https://blog.frost.kiwi/analytical-anti-aliasing/>
- 55. <https://study-game-engines.github.io/beginner-shaders/screen-space-refraction.html>
- 56. <https://radiumlzhang.github.io/Realtime_Glass_Rendering.html>
- 57. <https://gametech.byte888.com/urp/en/c04.html>
- 59. <https://blog.lbproject.dev/creating-a-refractive-material-with-chromatic-aberration-in-three-js>
- 60. <https://www.froyok.fr/blog/2024-12-refraction/>
- 61. <https://www.teachme.sh/shader-programming/signed-distance-functions>
- 62. <https://game-developers.org/screen-space-refraction-for-glass-and-water-using-shader-graph>
- 63. <https://tympanus.net/codrops/2019/10/29/real-time-multiside-refraction-in-three-steps/comment-page-1/>
- 64. <https://blog.selfshadow.com/publications/s2012-shading-course/martinez/s2012_pbs_osl_slides.pdf#page=23>
- 65. <https://gamedev.net/shaderlab/52-screen-space-refraction/>
- 66. <https://www.ronja-tutorials.com/post/044-spheretracing-shading/>
- 70. <https://hitrevor.com/en/posts/liquid-glass/>
- 73. <https://fletchmckee.github.io/liquid/>
- 74. <https://www.linkedin.com/posts/aoun-raza-is-cool_android-androiddevelopment-jetpackcompose-activity-7489246898344640512-6aLw>
- 77. <https://hasen.substack.com/p/sdf-rectangles-masking-rotation>
- 78. <https://eternalstudent.dev/sdf>
- 79. <https://godotshaders.com/shader/frosted-glass-gaussian-blur/>
- 80. <https://www.xepsa.net/manual/book/graphics-2d/sdf2d>
- 81. <https://thebookofshaders.com//07/>
- 83. <https://jcgt.org/published/0003/04/01/paper.pdf#page=5>
- 84. <https://blog.pkh.me/p/44-perfecting-anti-aliasing-on-signed-distance-functions.html>
- 86. <https://www.infocusp.com/blogs/unleashing-the-power-of-agsl>
- 87. <https://blog.realogs.in/composing-pixels/>
- 88. <https://habr.com/en/articles/1022546/>
- 90. <https://proandroiddev.com/stranger-things-upside-down-compose-modifier-using-agsl-415dd8bd040e>
- 91. <https://confpad.io/conferences/droidcon-san-francisco-2023/unlocking-the-power-of-shaders-in-android-with-agsl-and-jetpack-compose>
- 92. <https://note.com/hakuboku4/n/ne9e516d3d04e?hl=en>
- 93. <https://liquid-glass.ybouane.com/>
- 94. <https://docs.varmusnoort.com/platform/ui/shader/>
- 95. <https://slack-chats.kotlinlang.org/t/19598530/runtime-shader-can-achieve-many-effects-with-hardware-accele>
- 96. <https://github.com/Kyant0/AndroidLiquidGlass>
- 97. <https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/backdrop/build.gradle.kts>
- 99. <https://github.com/chengmatt416/umbra/blob/main/third_party/backdrop/README.md>
- 100. <https://github.com/Kyant0/AndroidLiquidGlass/releases>
- 101. <https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/settings.gradle.kts>
- 102. <https://github.com/wzhdgithub/LiquidGlassBar/blob/main/NOTICE.md>
- 103. <https://github.com/jtt0001/liquid-glass-demo>
- 106. <https://github.com/styropyr0/PrismalAGSL>
- 107. <https://github.com/BuildItCode/LiquidGlass/blob/master/README.md>
- 108. <https://github.com/chrisbanes/haze>
- 109. <https://chrisbanes.github.io/haze/latest/>
- 110. <https://chrisbanes.github.io/haze/dev/effects/glass/>
- 111. <https://chrisbanes.github.io/haze/dev/blur/usage/>
- 112. <https://github.com/chrisbanes/haze/blob/main/docs/core-concepts.md>
- 113. <https://github.com/chrisbanes/haze/blob/main/docs/blur/index.md>
- 114. <https://chrisbanes.github.io/haze/latest/blur/faq/>
- 115. <https://github.com/chrisbanes/haze/blob/main/docs/performance.md>
- 116. <https://github.com/skydoves/Cloudy>
- 117. <https://github.com/SimformSolutionsPvtLtd/SSCompose-Blurred-Effect-Demo>
- 118. <https://github.com/naohstudio/KMPLiquidGlass/blob/master/README.md>
- 119. <https://github.com/ybouane/liquidglass/blob/main/src/shaders.ts>
- 120. <https://github.com/hwyuanzi/LiquidGlass-UI/blob/main/skills/liquid-glass-ui/references/design-guidelines.md>
- 121. <https://github.com/archisvaze/liquid-glass>
- 122. <https://github.com/ybouane/liquidglass>
- 123. <https://github.com/hwyuanzi/LiquidGlass-UI>
- 124. <https://github.com/IshiakiZ/liquid-glass-web>
- 125. <https://github.com/zeroCoder1/LiquidGlass>
- 126. <https://github.com/rezzminator/liquid-glass>
- 127. <https://github.com/hungduong-projects/LiquidGlassUI>
- 129. <https://kyant.gitbook.io/backdrop/tutorials/glass-bottom-bar>
- 130. <https://kyant.gitbook.io/backdrop>
- 131. <https://kyant.gitbook.io/backdrop/api/backdrops>
- 132. <https://github.com/Evil-Freedom/liquid-glass-android-recipes>
- 135. <https://github.com/QWEA0/Liquid-Glass-Android>
- 136. <https://github.com/vvccwang/android-liquid-glass>

### Сравнительные обзоры и дополнительные поясняющие материалы

- 4. <https://www.gadgets360.com/mobiles/reviews/vivo-x500-review-12379296>
- 5. <https://www.pcquest.com/reviews/vivo-x500-review-12910338>
- 6. <https://gadgets.beebom.com/reviews/vivo-x500-review>
- 7. <https://www.91mobiles.com/reviews/vivo-originos-7-deep-dive/>
- 8. <https://weibo.com/2/detail/5343735384904550>
- 9. <https://www.notebookcheck.net/OriginOS-7-leaks-in-full-revealing-everything-coming-to-Vivo-smartphones.1399288.0.html>
- 10. <https://news.mydrivers.com/1/1154/1154473_all.htm>
- 11. <https://www.sina.cn/news/detail/5343768947196768.html>
- 12. <https://www.smartprix.com/bytes/vivo-x500-review-with-pros-and-cons/>
- 13. <https://h5.ifeng.com/c/vivoArticle/v002iYjfS9stKnu7AwG29SpbuwBWHUufqMrxrItJonBbeMw__?vivoBusiness=hiboardnews>
- 32. <https://blog.logrocket.com/how-create-liquid-glass-effects-css-and-svg/>
- 34. <https://androidinsider.ru/os/obzor-originos-7-dlya-rossii-chto-novogo-poluchat-smartfony-vivo-i-iqoo.html>
- 37. <https://techpp.com/2026/10/06/originos-7-features>
- 38. <https://www.moneycontrol.com/technology/originos-6-review-refinement-meets-ai-and-modern-design-language-2-article-14082663.html>
- 39. <https://www.liquidglassresources.com/development/liquid-glass-compose-android/>
- 41. <https://tech.sportskeeda.com/mobiles/originos-7-unveiled-vivo-iqoo-smartphones-features-changes-release-window>
- 43. <https://www.nngroup.com/articles/glassmorphism/?lm=neobrutalism&pt=article>
- 46. <https://liquidglassdesign.com/resources/flutter-liquid-glass>
- 47. <https://www.orizon.co/blog/glassmorphism-in-2026-how-to-use-frosted-glass-without-killing-ux>
- 48. <https://www.akendi.com/ux-glossary/details/glassmorphism.php>
- 58. <https://80.lv/articles/making-stunning-glass-refraction-effects-in-unity>
- 67. <https://www.ithome.com/0/991/220.htm>
- 68. <https://www.leikeji.com/article/79571>
- 71. <https://www.anzhuo.cn/news/p_68224>
- 89. <https://www.elgrupoinformatico.com/android/originos7-android17-vivo/>

