package app.bag.messenger.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** Сначала читаем только размеры, затем уменьшаем декодирование до безопасного бюджета памяти. */
object BoundedImages {
    private const val MAX_SIDE = 32_768
    private const val MAX_SOURCE_PIXELS = 100_000_000L
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int? {
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || maxSide !in 1..2048 ||
            width.toLong() * height > MAX_SOURCE_PIXELS) return null
        var sample = 1
        while ((width + sample - 1) / sample > maxSide || (height + sample - 1) / sample > maxSide) sample *= 2
        return sample
    }
    fun decodeFile(path: String, maxSide: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) ?: return@runCatching null
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
    fun decodeBytes(bytes: ByteArray, maxSide: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) ?: return@runCatching null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
