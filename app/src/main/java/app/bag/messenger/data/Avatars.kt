package app.bag.messenger.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.AtomicFile
import java.security.MessageDigest
import app.bag.messenger.crypto.KeyVault
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.io.File

/** Аватарки: маленькие квадратные JPEG (192 px) в файлах приложения. Свою аватарку видят и контакты. */
class Avatars(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "avatars").apply { mkdirs() }
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private fun file(id: String): File {
        val normalized = id.lowercase(java.util.Locale.ROOT)
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        val target = File(dir, "$digest.jpg")
        // Совместимость со старыми безопасными именами; не принимаем произвольные относительные пути.
        if (!target.exists() && normalized.matches(Regex("[a-z0-9_.+@-]{1,128}")) && normalized !in listOf(".", "..")) {
            val legacy = File(dir, "$normalized.jpg")
            if (legacy != target && legacy.isFile && legacy.canonicalFile.parentFile == dir.canonicalFile) {
                runCatching { legacy.renameTo(target) }
            }
        }
        return target
    }

    fun load(id: String): ImageBitmap? =
        file(id).takeIf { it.exists() }?.let { runCatching { BoundedImages.decodeFile(it.path, 256)?.asImageBitmap() }.getOrNull() }

    fun saveBytes(id: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > 60_000) return false
        val image = BoundedImages.decodeBytes(bytes, 256) ?: return false
        val out = ByteArrayOutputStream()
        try {
            // Не сохраняем удалённые метаданные и потенциально опасные исходные размеры.
            if (!image.compress(Bitmap.CompressFormat.JPEG, 80, out)) return false
            val encoded = out.toByteArray()
            if (encoded.size > 60_000) return false
            KeyVault.atomicWrite(AtomicFile(file(id)), encoded)
            _version.value++
            return true
        } finally { image.recycle() }
    }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
    fun clear() { dir.listFiles()?.forEach { it.delete() }; _version.value++ }

    fun base64(id: String): String? =
        file(id).takeIf { it.isFile && it.length() <= 60_000 }?.let { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }

    fun saveBase64(id: String, data: String) {
        if (data.length <= 82_000) runCatching { saveBytes(id, Base64.decode(data, Base64.DEFAULT)) }
    }

    /** Читает выбранное фото, обрезает по центру до квадрата, уменьшает и сохраняет. */
    fun saveFromUri(id: String, uri: Uri): Boolean = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
        val sample = BoundedImages.sampleSize(opts.outWidth, opts.outHeight, 1000) ?: return@runCatching false
        val bmp = ctx.contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }!!
        val side = minOf(bmp.width, bmp.height)
        val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(square, 192, 192, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        try { saveBytes(id, out.toByteArray()) } finally {
            if (scaled !== square) scaled.recycle()
            if (square !== bmp) square.recycle()
            bmp.recycle()
        }
    }.getOrDefault(false)
}
