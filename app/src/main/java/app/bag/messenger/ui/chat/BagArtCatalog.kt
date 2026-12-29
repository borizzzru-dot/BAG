package app.bag.messenger.ui.chat

internal data class BagArt(val key: String, val label: String, val gif: Boolean, val category: String = "Коллекция")
internal val legacyBagArt = listOf(
    BagArt("sticker_cat.png", "Кот", false, "BAG классика"), BagArt("sticker_leaf.png", "Листик", false, "BAG классика"), BagArt("sticker_fox.png", "Лиса", false, "BAG классика"),
    BagArt("sticker_sun.png", "Солнышко", false, "BAG классика"), BagArt("sticker_flower.png", "Цветок", false, "BAG классика"), BagArt("sticker_heart.png", "Сердце", false, "BAG классика"),
    BagArt("gif_cat.gif", "Прыгающий кот", true, "BAG классика"), BagArt("gif_leaf.gif", "Танцующий лист", true, "BAG классика"), BagArt("gif_sun.gif", "Сияющее солнце", true, "BAG классика"),
    BagArt("gif_flower.gif", "Цветок", true, "BAG классика"),
)


/** Redistributable art, bundled offline: see assets/bag_media/NOTICE.txt. */
internal val licensedBagArt = listOf(
    BagArt("sticker_smile.png", "С улыбкой", false, "Эмоции"),
    BagArt("sticker_laugh.png", "До слёз", false, "Эмоции"),
    BagArt("sticker_love.png", "С любовью", false, "Эмоции"),
    BagArt("sticker_wink.png", "Подмигивание", false, "Эмоции"),
    BagArt("sticker_cool.png", "Круто", false, "Эмоции"),
    BagArt("sticker_plead.png", "Ну пожалуйста", false, "Эмоции"),
    BagArt("sticker_cry.png", "Грустно", false, "Эмоции"),
    BagArt("sticker_mindblown.png", "Вот это да", false, "Эмоции"),
    BagArt("sticker_party.png", "Праздник", false, "Эмоции"),
    BagArt("sticker_think.png", "Хм", false, "Эмоции"),
    BagArt("sticker_thumb.png", "Молодец", false, "Реакции"),
    BagArt("sticker_clap.png", "Аплодисменты", false, "Реакции"),
    BagArt("sticker_fire.png", "Огонь", false, "Реакции"),
    BagArt("sticker_rose.png", "Роза", false, "Реакции"),
    BagArt("sticker_gift.png", "Подарок", false, "Реакции"),
    BagArt("sticker_cake.png", "Тортик", false, "Реакции"),
    BagArt("sticker_dog.png", "Пёсик", false, "Животные"),
    BagArt("sticker_panda.png", "Панда", false, "Животные"),
    BagArt("sticker_bear.png", "Мишка", false, "Животные"),
    BagArt("sticker_rabbit.png", "Зайка", false, "Животные"),
    BagArt("sticker_frog.png", "Лягушонок", false, "Животные"),
    BagArt("sticker_owl.png", "Сова", false, "Животные"),
    BagArt("sticker_butterfly.png", "Бабочка", false, "Животные"),
    BagArt("gif_laugh.gif", "До слёз", true, "Эмоции"),
    BagArt("gif_rofl.gif", "Умираю со смеху", true, "Эмоции"),
    BagArt("gif_love.gif", "С любовью", true, "Эмоции"),
    BagArt("gif_kiss.gif", "Воздушный поцелуй", true, "Эмоции"),
    BagArt("gif_wink.gif", "Подмигиваю", true, "Эмоции"),
    BagArt("gif_party.gif", "Празднуем", true, "Эмоции"),
    BagArt("gif_cool.gif", "Круто", true, "Эмоции"),
    BagArt("gif_cry.gif", "Плачу", true, "Эмоции"),
    BagArt("gif_mindblown.gif", "Вот это да", true, "Эмоции"),
    BagArt("gif_think.gif", "Задумался", true, "Эмоции"),
    BagArt("gif_thumb.gif", "Молодец", true, "Реакции"),
    BagArt("gif_clap.gif", "Аплодисменты", true, "Реакции"),
    BagArt("gif_wave.gif", "Привет", true, "Реакции"),
    BagArt("gif_heart.gif", "Сердечко", true, "Реакции"),
    BagArt("gif_fire.gif", "Огонь", true, "Реакции"),
    BagArt("gif_confetti.gif", "Ура", true, "Реакции"),
    BagArt("gif_sparkles.gif", "Искры", true, "Реакции"),
    BagArt("gif_rocket.gif", "Взлетаем", true, "Реакции"),
)
internal val bagArt = licensedBagArt + legacyBagArt
