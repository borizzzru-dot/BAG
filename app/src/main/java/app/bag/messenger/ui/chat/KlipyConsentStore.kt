package app.bag.messenger.ui.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.security.MessageDigest

/** New explicit, per-account permission for direct provider traffic including
 * automatically showing incoming GIFs. Old per-session consent is not migrated.
 * No key, token, search query or provider media is stored here. */
internal class KlipyConsentStore(ctx: Context, owner: String) {
    private val prefs = ctx.applicationContext.getSharedPreferences("bag_klipy_device", Context.MODE_PRIVATE)
    private val preference = consentKey(owner)

    fun allowed(): Boolean = runCatching { preference?.let { prefs.getBoolean(it, false) } == true }.getOrDefault(false)

    fun setAllowed(value: Boolean): Boolean = runCatching {
        preference?.let { prefs.edit().putBoolean(it, value).commit() } ?: false
    }.getOrDefault(false)

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)
    fun remove(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    companion object {
        internal fun consentKey(owner: String): String? {
            if (owner.isBlank()) return null
            val hash = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            return "external_media_consent_v2_$hash"
        }
    }
}

@Composable
internal fun rememberKlipyConsent(owner: String): Pair<KlipyConsentStore, Boolean> {
    val context = LocalContext.current
    val store = remember(context, owner) { KlipyConsentStore(context, owner) }
    var allowed by remember(store) { mutableStateOf(store.allowed()) }
    DisposableEffect(store) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> allowed = store.allowed() }
        store.observe(listener)
        allowed = store.allowed()
        onDispose { store.remove(listener) }
    }
    return store to allowed
}
