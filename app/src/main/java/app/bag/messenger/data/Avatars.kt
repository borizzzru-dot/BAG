package app.bag.messenger.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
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

    private fun file(id: String) = File(dir, "${id.lowercase()}.jpg")

    fun load(id: String): ImageBitmap? =
        file(id).takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }.getOrNull() }

    fun saveBytes(id: String, bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > 60_000) return
        file(id).writeBytes(bytes)
        _version.value++
    }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
    fun clear() { dir.listFiles()?.forEach { it.delete() }; _version.value++ }

    fun base64(id: String): String? =
        file(id).takeIf { it.exists() }?.let { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }

    fun saveBase64(id: String, data: String) {
        runCatching { saveBytes(id, Base64.decode(data, Base64.DEFAULT)) }
    }

    /** Читает выбранное фото, обрезает по центру до квадрата, уменьшает и сохраняет. */
    fun saveFromUri(id: String, uri: Uri): Boolean = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > 1000 || opts.outHeight / sample > 1000) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }!!
        val side = minOf(bmp.width, bmp.height)
        val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(square, 192, 192, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        saveBytes(id, out.toByteArray())
        true
    }.getOrDefault(false)
}
