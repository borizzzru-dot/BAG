package app.bag.messenger.ui.chat

import android.content.Context

/**
 * Private history of files the user chose to open in BAG. Android does not expose
 * arbitrary other apps' recent documents; those remain in the system SAF picker.
 * Store only paths that already belong to BAG's attachment records, not external
 * document URIs or broad filesystem paths. Bounded metadata, no file contents.
 */
internal object AttachmentHistory {
    private const val LIMIT = 200
    private const val PREFS = "bag_opened_attachments"

    fun markOpened(ctx: Context, path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val items = prefs.all.mapNotNull { (k,v) -> (v as? Long)?.let { k to it } }.toMap().toMutableMap()
            items[path] = System.currentTimeMillis()
            val keep = items.entries.sortedByDescending { it.value }.take(LIMIT).map { it.key }.toSet()
            prefs.edit().apply {
                putLong(path, items.getValue(path))
                items.keys.filterNot(keep::contains).forEach { remove(it) }
            }.apply()
        }
    }

    fun snapshot(ctx: Context): Map<String,Long> = runCatching {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.mapNotNull { (key,value) ->
            (value as? Long)?.let { key to it }
        }.toMap()
    }.getOrDefault(emptyMap())
}
