package app.bag.messenger.i18n

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import app.bag.messenger.Notifier
import java.util.Locale

/** App-only language: persisted on this device, never sent as account metadata. */
enum class BagLocale(val id: String, val displayName: String, val locale: Locale) {
    RUSSIAN("ru", "Русский", Locale.forLanguageTag("ru-RU")),
    ENGLISH("en", "English", Locale.US);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: RUSSIAN
    }
}

object BagLanguage {
    private const val PREFERENCES = "bag_interface"
    private const val LANGUAGE = "language"
    private val selected = mutableStateOf(BagLocale.RUSSIAN)
    val current: BagLocale get() = selected.value
    val locale: Locale get() = current.locale

    fun initialize(ctx: Context) {
        selected.value = BagLocale.fromId(ctx.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(LANGUAGE, null))
    }

    /** Commit before changing the UI so the user's selection survives process death. */
    fun select(ctx: Context, language: BagLocale): Boolean {
        if (language == current) return true
        val saved = ctx.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(LANGUAGE, language.id).commit()
        if (saved) {
            selected.value = language
            // Same notification channel IDs: existing sound/priority preferences are retained.
            runCatching { Notifier.createChannels(ctx.applicationContext) }
        }
        return saved
    }
}

private val placeholder = Regex("⟦(\\d+)⟧")

internal fun localizedText(language: BagLocale, russian: String, vararg args: Any?): String {
    val template = if (language == BagLocale.ENGLISH) EnglishStrings.values[russian] ?: russian else russian
    if (args.isEmpty()) return template
    return placeholder.replace(template) { match ->
        val index = match.groupValues[1].toInt() - 1
        if (index in args.indices) args[index].toString() else match.value
    }
}

/** Only call on app-authored labels. Interpolated user values are preserved byte-for-byte. */
fun tr(russian: String, vararg args: Any?): String = localizedText(BagLanguage.current, russian, *args)
