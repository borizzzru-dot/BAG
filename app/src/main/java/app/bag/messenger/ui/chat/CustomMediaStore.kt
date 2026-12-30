package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal enum class CustomArtKind(val key: String, val title: String, val suffix: String) {
    EMOJI("emoji", "эмодзи", "png"),
    STICKER("sticker", "стикер", "png"),
    GIF("gif", "GIF", "gif");

    companion object {
        fun fromTab(tab: String) = entries.firstOrNull { it.key == tab } ?: EMOJI
        fun fromKey(key: String) = entries.firstOrNull {
            key.matches(Regex(it.key + "_[a-f0-9]{32}\\." + it.suffix))
        }
    }
}

internal data class CustomBagArt(val key: String, val kind: CustomArtKind, val label: String) {
    val asArt get() = BagArt(key, label, kind == CustomArtKind.GIF, "Мои")
}

/** A private per-account library. Sending copies an item into ordinary encrypted attachments;
 * deletion of an original therefore never removes an already sent message. */
internal class CustomMediaStore(private val ctx: Context, owner: String) {
    private val ownerHash = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private val collection = File(File(ctx.filesDir, "custom_media"), ownerHash)
    private val labels = ctx.getSharedPreferences("custom_art_$ownerHash", Context.MODE_PRIVATE)
    private val enabled = owner.isNotBlank()

    companion object {
        const val MAX_ITEMS = 64
        const val MAX_ITEM_BYTES = 512 * 1024
        const val MAX_COLLECTION_BYTES = 24L * 1024 * 1024
        private val lock = Any()

        fun cleanLabel(label: String, kind: CustomArtKind) =
            label.filter { !it.isISOControl() && it !in '\u202a'..'\u202e' && it !in '\u2066'..'\u2069' }
                .trim().take(48).ifBlank { "Мой ${kind.title}" }
    }

    private fun root(): File? = runCatching {
        if (!enabled) return@runCatching null
        val parent = File(ctx.filesDir, "custom_media").canonicalFile
        if (parent.parentFile != ctx.filesDir.canonicalFile) return@runCatching null
        val dir = collection.canonicalFile
        if (dir.parentFile != parent) return@runCatching null
        if (!dir.isDirectory && !dir.mkdirs()) return@runCatching null
        dir
    }.getOrNull()

    private fun fileFor(key: String): File? {
        if (CustomArtKind.fromKey(key) == null) return null
        val dir = root() ?: return null
        return runCatching { File(dir, key).canonicalFile.takeIf { it.parentFile == dir && it.name == key } }.getOrNull()
    }

    fun file(key: String): File? = synchronized(lock) {
        fileFor(key)?.takeIf { it.isFile && it.length() in 1L..MAX_ITEM_BYTES.toLong() }
    }

    fun list(): List<CustomBagArt> = synchronized(lock) {
        root()?.listFiles().orEmpty().asSequence()
            .filter { f -> fileFor(f.name)?.let { it.isFile && it.length() in 1L..MAX_ITEM_BYTES.toLong() } == true }
            .sortedByDescending { it.lastModified() }.take(MAX_ITEMS)
            .mapNotNull { f -> CustomArtKind.fromKey(f.name)?.let { kind ->
                CustomBagArt(f.name, kind, cleanLabel(labels.getString(f.name, "").orEmpty(), kind))
            } }.toList()
    }

    fun save(kind: CustomArtKind, label: String, bytes: ByteArray): CustomBagArt? = synchronized(lock) {
        if (bytes.size !in 1..MAX_ITEM_BYTES || !validSignature(kind, bytes)) return@synchronized null
        val current = list()
        if (current.size >= MAX_ITEMS || current.sumOf { file(it.key)?.length() ?: 0L } + bytes.size > MAX_COLLECTION_BYTES) return@synchronized null
        val key = kind.key + "_" + UUID.randomUUID().toString().replace("-", "") + "." + kind.suffix
        val target = fileFor(key) ?: return@synchronized null
        if (target.exists()) return@synchronized null
        val item = CustomBagArt(key, kind, cleanLabel(label, kind))
        runCatching {
            val atomic = AtomicFile(target)
            val output = atomic.startWrite()
            try { output.write(bytes); atomic.finishWrite(output) }
            catch (e: Exception) { atomic.failWrite(output); throw e }
            if (!labels.edit().putString(key, item.label).commit()) {
                atomic.delete()
                error(tr("Не удалось сохранить коллекцию"))
            }
            item
        }.getOrNull()
    }

    fun delete(key: String): Boolean = synchronized(lock) {
        val f = file(key) ?: return@synchronized false
        // Never traverse a supplied path; fileFor validates exact kind/id/suffix.
        runCatching {
            AtomicFile(f).delete()
            if (f.exists()) false else {
                labels.edit().remove(key).apply()
                true
            }
        }.getOrDefault(false)
    }

    fun stage(key: String): File? = synchronized(lock) {
        val source = file(key) ?: return@synchronized null
        runCatching {
            val target = File.createTempFile("bag_art_", "." + source.extension, ctx.cacheDir)
            try { source.copyTo(target, overwrite = true); target }
            catch (e: Exception) { target.delete(); throw e }
        }.getOrNull()
    }

    private fun validSignature(kind: CustomArtKind, bytes: ByteArray): Boolean =
        if (kind == CustomArtKind.GIF) bytes.size > 13 &&
            String(bytes, 0, 6, Charsets.US_ASCII) == "GIF89a" && bytes.last() == 0x3b.toByte()
        else bytes.size > 24 && bytes.take(8).map { it.toInt() and 255 } == listOf(137, 80, 78, 71, 13, 10, 26, 10)
}
