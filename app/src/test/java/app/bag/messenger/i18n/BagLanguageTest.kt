package app.bag.messenger.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BagLanguageTest {
    @Test fun defaultAndSupportedLocales() {
        assertEquals(BagLocale.RUSSIAN, BagLocale.fromId(null))
        assertEquals(BagLocale.RUSSIAN, BagLocale.fromId("unknown"))
        assertEquals(BagLocale.RUSSIAN, BagLocale.fromId("ru"))
        assertEquals(BagLocale.ENGLISH, BagLocale.fromId("en"))
        assertEquals("en", BagLocale.ENGLISH.locale.language)
    }

    @Test fun keyScreensAndHiddenDeveloperLabels() {
        for ((ru, en) in mapOf("Чаты" to "Chats", "Контакты" to "Contacts",
            "Настройки" to "Settings", "Профиль" to "Profile", "Сообщение" to "Message",
            "Аккаунт" to "Account", "Разработчик" to "Developer", "О приложении" to "About",
            "Язык приложения" to "App language", "Галерея" to "Gallery", "Видеозвонок" to "Video call")) {
            assertEquals(ru, localizedText(BagLocale.RUSSIAN, ru))
            assertEquals(en, localizedText(BagLocale.ENGLISH, ru))
        }
    }

    @Test fun substitutionsDoNotTranslateOrReinterpretUserValues() {
        val name = "Сообщение ⟦2⟧"
        val value = localizedText(BagLocale.ENGLISH, "Найден: ⟦1⟧ (⟦2⟧)", name, "online")
        assertEquals("Found: Сообщение ⟦2⟧ (online)", value)
        assertEquals("Найден: Сообщение ⟦2⟧ (online)", localizedText(BagLocale.RUSSIAN, "Найден: ⟦1⟧ (⟦2⟧)", name, "online"))
        assertEquals("Unrecognized text", localizedText(BagLocale.ENGLISH, "Unrecognized text"))
    }

    @Test fun dictionaryHasMatchingPlaceholders() {
        assertTrue(EnglishStrings.values.size >= 1500)
        val marker = Regex("⟦\\d+⟧")
        for ((ru, en) in EnglishStrings.values) {
            assertEquals(ru, marker.findAll(ru).map { it.value }.toList().sorted(),
                marker.findAll(en).map { it.value }.toList().sorted())
            assertTrue("Blank translation: $ru", en.isNotBlank())
        }
    }
}
