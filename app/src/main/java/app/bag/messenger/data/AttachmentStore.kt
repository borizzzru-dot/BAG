package app.bag.messenger.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import android.util.AtomicFile

/** Private local attachment files. Legacy messages use bounded base64; large files stream in chunks. */
class AttachmentStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "att").apply { mkdirs() }
    init { ctx.cacheDir.listFiles()?.filter { it.name.startsWith("bag-download-") && it.name.endsWith(".part") && System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60_000L }?.forEach { it.delete() } }

    companion object {
        const val LEGACY_BYTES = 5L * 1024 * 1024
        const val MAX_BYTES = 100L * 1024 * 1024
        const val MAX_INCOMING_BYTES = LEGACY_BYTES
        const val DEFERRED_THRESHOLD = 512L * 1024
        // Gallery photos remain compressed instead of using the document limit.
        private const val MAX_PHOTO_BYTES = 2_000_000L

        fun cleanName(n: String): String =
            n.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(60).ifEmpty { "file" }
    }

    private fun fileFor(msgId: String, name: String): File {
        require(msgId.length in 1..512)
        val digest = MessageDigest.getInstance("SHA-256").digest(msgId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(dir, "${digest}_${cleanName(name)}").canonicalFile.also {
            require(it.parentFile == dir.canonicalFile)
        }
    }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try { out.write(bytes); atomic.finishWrite(out) }
        catch (e: Exception) { atomic.failWrite(out); throw e }
    }

    /** Stream a user-selected file into AtomicFile; publish only after commit. */
    private fun copyAtomic(file: File, input: java.io.InputStream): Long {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        var total = 0L
        try {
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                require(total <= MAX_BYTES) { "Attachment too large" }
                out.write(buf, 0, n)
            }
            atomic.finishWrite(out)
            return total
        } catch (e: Exception) { atomic.failWrite(out); throw e }
    }

    private fun safeFile(path: String?): File? = runCatching {
        path?.let { File(it).canonicalFile }?.takeIf { it.parentFile == dir.canonicalFile && it.isFile }
    }.getOrNull()

    private fun displayName(uri: Uri): String =
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: "file"

    /** Фото: уменьшаем до 1280 px и сжимаем в JPEG, чтобы уместиться в лимит. */
    fun importPhoto(msgId: String, uri: Uri): Attachment? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0 || opts.outWidth > 32768 || opts.outHeight > 32768) return null
        var sample = 1
        while (opts.outWidth / sample > 2600 || opts.outHeight / sample > 2600) sample *= 2
        var bmp = ctx.contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }!!
        val rotation = runCatching {
            ctx.contentResolver.openInputStream(uri)!!.use {
                when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
                }
            }
        }.getOrDefault(0f)
        val k = 1280f / maxOf(bmp.width, bmp.height)
        val m = Matrix().apply { if (k < 1f) postScale(k, k); if (rotation != 0f) postRotate(rotation) }
        val transformed = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (transformed !== bmp) bmp.recycle()
        bmp = transformed
        var q = 80
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, q, out)
            bytes = out.toByteArray(); q -= 10
        } while (bytes.size > MAX_PHOTO_BYTES && q >= 30)
        bmp.recycle()
        if (bytes.size > MAX_PHOTO_BYTES) return null
        val f = fileFor(msgId, "photo.jpg")
        writeAtomic(f, bytes)
        Attachment("photo", "photo.jpg", "image/jpeg", bytes.size.toLong(), f.path)
    }.getOrNull()

    /** Файл или музыка. Возвращает null, если файл больше лимита или не читается. */
    fun importFile(msgId: String, uri: Uri, kind: String, mimeOverride: String? = null): Attachment? = runCatching {
        val name = displayName(uri)
        val f = fileFor(msgId, name)
        val total = ctx.contentResolver.openInputStream(uri)!!.use { input -> copyAtomic(f, input) }
        Attachment(kind, cleanName(name), mimeOverride ?: ctx.contentResolver.getType(uri) ?: "application/octet-stream", total, f.path)
    }.getOrNull()

    fun base64(a: Attachment): String? =
        fileOf(a)?.takeIf { it.length() <= LEGACY_BYTES }?.let { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }

    fun sha256(a: Attachment): String? = runCatching {
        safeFile(a.path)?.takeIf { it.length() == a.size && it.length() <= MAX_BYTES }?.inputStream()?.use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }.getOrNull()

    fun saveIncoming(msgId: String, kind: String, name: String, mime: String, b64: String,
                     expectedSize: Long? = null, expectedSha256: String? = null): Attachment? {
        if (b64.length > 4 * ((MAX_INCOMING_BYTES + 2) / 3) + 4) return null
        val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return null
        if (bytes.size > MAX_INCOMING_BYTES || (expectedSize != null && bytes.size.toLong() != expectedSize)) return null
        if (expectedSha256 != null && MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) } != expectedSha256) return null
        if (kind == "photo") {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth !in 1..4096 || opts.outHeight !in 1..4096 || opts.outWidth.toLong() * opts.outHeight > 12_000_000L) return null
        }
        val f = fileFor(msgId, name)
        writeAtomic(f, bytes)
        return Attachment(kind, cleanName(name), mime.take(128), bytes.size.toLong(), f.path)
    }

    /** Записанный файл (голос / видеокружок) переносится в хранилище вложений. */
    fun adopt(msgId: String, kind: String, src: File, name: String, mime: String): Attachment? = runCatching {
        if (!src.exists() || src.length() > MAX_BYTES) { src.delete(); return null }
        val f = fileFor(msgId, name)
        val size = src.inputStream().use { copyAtomic(f, it) }
        src.delete()
        Attachment(kind, cleanName(name), mime, size, f.path)
    }.getOrNull()

    /** The staging file is private and never exposed through a FileProvider
     * until size and SHA-256 have been verified and it has been atomically copied. */
    internal fun downloadTemp(): File = File.createTempFile("bag-download-", ".part", ctx.cacheDir)

    internal fun commitChunkDownload(id: String, att: Attachment, temp: File): Attachment? = runCatching {
        require(temp.canonicalFile.parentFile == ctx.cacheDir.canonicalFile && temp.isFile)
        require(att.size in (LEGACY_BYTES + 1)..MAX_BYTES && temp.length() == att.size)
        val expected = requireNotNull(att.remoteSha256)
        val digest = MessageDigest.getInstance("SHA-256")
        temp.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        require(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expected)
        require(att.kind != "photo") { "Gallery photo exceeds photo size limit" }
        val file = fileFor(id, att.name)
        val total = temp.inputStream().use { copyAtomic(file, it) }
        require(total == att.size)
        val saved = att.copy(path = file.path)
        if (sha256(saved) != expected) {
            file.delete()
            error("Saved file integrity check failed")
        }
        saved
    }.getOrNull()

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    fun fileOf(a: Attachment): File? = safeFile(a.path)?.takeIf { a.size <= 0 || it.length() == a.size }

    /** Only remove unreferenced files after state has been successfully persisted. */
    fun pruneUnused(used: Set<String>) {
        val roots = used.mapNotNull { safeFile(it)?.path }.toSet()
        dir.listFiles()?.filter { f ->
            f.isFile && f.path !in roots && System.currentTimeMillis() - f.lastModified() > 60 * 60_000L
        }?.forEach { it.delete() }
    }
}
