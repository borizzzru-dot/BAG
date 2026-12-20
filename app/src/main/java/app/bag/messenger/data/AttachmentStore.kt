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

/** Вложения хранятся в файлах приложения; по сети уходят base64 внутри сообщения (лимит MAX_BYTES). */
class AttachmentStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "att").apply { mkdirs() }

    companion object {
        const val MAX_BYTES = 2_000_000L

        fun cleanName(n: String): String =
            n.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(60).ifEmpty { "file" }
    }

    private fun fileFor(msgId: String, name: String) = File(dir, "${msgId.take(36)}_${cleanName(name)}")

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
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        var q = 80
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, q, out)
            bytes = out.toByteArray(); q -= 10
        } while (bytes.size > MAX_BYTES && q >= 30)
        if (bytes.size > MAX_BYTES) return null
        val f = fileFor(msgId, "photo.jpg")
        f.writeBytes(bytes)
        Attachment("photo", "photo.jpg", "image/jpeg", bytes.size.toLong(), f.path)
    }.getOrNull()

    /** Файл или музыка. Возвращает null, если файл больше лимита или не читается. */
    fun importFile(msgId: String, uri: Uri, kind: String): Attachment? = runCatching {
        val name = displayName(uri)
        val f = fileFor(msgId, name)
        var total = 0L
        ctx.contentResolver.openInputStream(uri)!!.use { input ->
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) { f.delete(); return null }
                    out.write(buf, 0, n)
                }
            }
        }
        Attachment(kind, cleanName(name), ctx.contentResolver.getType(uri) ?: "application/octet-stream", total, f.path)
    }.getOrNull()

    fun base64(a: Attachment): String? =
        a.path?.let { File(it) }?.takeIf { it.exists() }?.let { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }

    fun saveIncoming(msgId: String, kind: String, name: String, mime: String, b64: String): Attachment? = runCatching {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        if (bytes.size > MAX_BYTES) return null
        val f = fileFor(msgId, name)
        f.writeBytes(bytes)
        Attachment(kind, cleanName(name), mime, bytes.size.toLong(), f.path)
    }.getOrNull()

    /** Записанный файл (голос / видеокружок) переносится в хранилище вложений. */
    fun adopt(msgId: String, kind: String, src: File, name: String, mime: String): Attachment? = runCatching {
        if (!src.exists() || src.length() > MAX_BYTES) { src.delete(); return null }
        val f = fileFor(msgId, name)
        src.copyTo(f, overwrite = true)
        val size = f.length()
        src.delete()
        Attachment(kind, cleanName(name), mime, size, f.path)
    }.getOrNull()

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    fun fileOf(a: Attachment): File? = a.path?.let { File(it) }?.takeIf { it.exists() }
}
