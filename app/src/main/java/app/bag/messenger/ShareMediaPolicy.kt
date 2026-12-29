package app.bag.messenger

import app.bag.messenger.data.AppState
import java.util.Locale

internal const val SHARE_MAX_ITEMS = 10
internal const val SHARE_BATCH_MAX_BYTES = 300L * 1024 * 1024

/** Exact provider MIME is required; an intent's wildcard is not proof of content. */
internal object ShareMediaPolicy {
    private val mediaMime = Regex("(image|video)/[a-z0-9!#$&^_.+-]{1,96}")

    fun normalizedMediaMime(raw: String?): String? =
        raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.takeIf(mediaMime::matches)

    fun allowedIntentMime(raw: String?): Boolean {
        val type = raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        return type == "image/*" || type == "video/*" || type == "*/*" || normalizedMediaMime(type) != null
    }

    /** Mixed explicit shares can carry a general wildcard; the system filter remains media-only. */
    fun accepts(intentMime: String?, providerMime: String?): Boolean {
        val actual = normalizedMediaMime(providerMime) ?: return false
        val declared = intentMime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        return allowedIntentMime(declared) &&
            (declared == "*/*" || declared?.substringBefore('/') == actual.substringBefore('/'))
    }

    fun recipientIds(state: AppState): List<String> {
        val self = state.profile?.id ?: return emptyList()
        val ids = listOf(self) + state.chats.sortedByDescending { it.lastTime }.map { it.id } +
            state.contacts.sortedBy { it.name.lowercase(Locale.ROOT) }.map { it.id }
        return ids.distinct().filter { id ->
            id.isNotBlank() && id.length <= 128 && id.none { it.isISOControl() } &&
                id !in state.departedGroups &&
                (!id.startsWith("g-") || state.chats.any { it.id == id && self in it.members })
        }
    }
}
