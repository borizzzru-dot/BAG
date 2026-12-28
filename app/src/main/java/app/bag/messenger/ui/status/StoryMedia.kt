package app.bag.messenger.ui.status

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import app.bag.messenger.data.BoundedImages
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
internal fun rememberStoryClock(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) {
        delay(2000)
        value = System.currentTimeMillis()
    }
}

internal fun storyTextSize(length: Int, availableHeight: Float, availableWidth: Float): Float {
    val normal = when {
        length <= 55 -> 32f
        length <= 130 -> 27f
        length <= 240 -> 22f
        else -> 17f
    }
    val width = availableWidth.coerceAtLeast(120f) - 24f
    val height = availableHeight.coerceAtLeast(80f) - 24f
    val fit = kotlin.math.sqrt(width * height / (length.coerceAtLeast(1) * 0.78f))
    return minOf(normal, fit.coerceAtLeast(12f))
}

internal enum class StoryCrop(val label: String, val ratio: Float?) {
    ORIGINAL("Оригинал", null), SQUARE("1:1", 1f), PORTRAIT("9:16", 9f / 16f)
}
internal enum class StoryFilter(val label: String) {
    NATURAL("Без фильтра"), MONO("Ч/б"), WARM("Тёплый"), COOL("Холодный")
}
internal data class StoryPhotoTools(val quarterTurns: Int = 0, val crop: StoryCrop = StoryCrop.ORIGINAL, val filter: StoryFilter = StoryFilter.NATURAL)
internal data class StoryRenderedPhoto(val jpeg: String, val preview: ImageBitmap)

/** Decode at most 1600 px; respect EXIF orientation, including mirrored photos. */
internal fun loadStoryPhoto(ctx: Context, uri: Uri): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val sample = BoundedImages.sampleSize(bounds.outWidth, bounds.outHeight, 1600) ?: return null
    val original = ctx.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val exif = ctx.contentResolver.openInputStream(uri)?.use { runCatching { ExifInterface(it) }.getOrNull() }
    val degrees = exif?.rotationDegrees ?: 0
    val flipped = exif?.isFlipped == true
    if (!flipped && degrees == 0) return original
    try {
        val matrix = Matrix().apply {
            if (flipped) postScale(-1f, 1f)
            if (degrees != 0) postRotate(degrees.toFloat())
        }
        Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, true).also {
            if (it !== original) original.recycle()
        }
    } catch (e: Exception) { original.recycle(); throw e }
}.getOrNull()

/**
 * Edits are baked into the actual JPEG rather than stored as unsupported wire attributes.
 * Preserve the untouched source so switching filters/crops never compounds quality loss.
 */
internal fun renderStoryPhoto(source: Bitmap, tools: StoryPhotoTools): StoryRenderedPhoto? = runCatching {
    val temps = mutableListOf<Bitmap>()
    fun temp(bitmap: Bitmap): Bitmap {
        if (bitmap !== source && temps.none { it === bitmap }) temps.add(bitmap)
        return bitmap
    }
    try {
        var image = source
        val turns = ((tools.quarterTurns % 4) + 4) % 4
        if (turns != 0) image = temp(Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postRotate(turns * 90f) }, true))
        tools.crop.ratio?.let { ratio ->
            val w = minOf(image.width, (image.height * ratio).roundToInt()).coerceAtLeast(1)
            val h = minOf(image.height, (image.width / ratio).roundToInt()).coerceAtLeast(1)
            image = temp(Bitmap.createBitmap(image, (image.width - w) / 2, (image.height - h) / 2, w, h))
        }
        val k = minOf(1f, 1080f / maxOf(image.width, image.height))
        image = temp(Bitmap.createScaledBitmap(image, (image.width * k).roundToInt().coerceAtLeast(1), (image.height * k).roundToInt().coerceAtLeast(1), true))
        if (tools.filter != StoryFilter.NATURAL) {
            val matrix = when (tools.filter) {
                StoryFilter.MONO -> ColorMatrix().apply { setSaturation(0f) }
                StoryFilter.WARM -> ColorMatrix(floatArrayOf(1.08f,0f,0f,0f,0f, 0f,1.01f,0f,0f,3f, 0f,0f,0.90f,0f,0f, 0f,0f,0f,1f,0f))
                StoryFilter.COOL -> ColorMatrix(floatArrayOf(0.92f,0f,0f,0f,0f, 0f,1.02f,0f,0f,0f, 0f,0f,1.09f,0f,3f, 0f,0f,0f,1f,0f))
                StoryFilter.NATURAL -> ColorMatrix()
            }
            val output = temp(Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888))
            Canvas(output).drawBitmap(image, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) })
            image = output
        }
        var bytes: ByteArray? = null
        var attempts = 0
        while (bytes == null && attempts++ < 6) {
            for (quality in 82 downTo 42 step 10) {
                val stream = ByteArrayOutputStream()
                if (image.compress(Bitmap.CompressFormat.JPEG, quality, stream) && stream.size() <= MAX_STORY_JPEG_BYTES) {
                    bytes = stream.toByteArray()
                    break
                }
            }
            if (bytes == null) {
                if (maxOf(image.width, image.height) <= 280) break
                image = temp(Bitmap.createScaledBitmap(image, (image.width * 0.8f).roundToInt().coerceAtLeast(1), (image.height * 0.8f).roundToInt().coerceAtLeast(1), true))
            }
        }
        val jpeg = bytes ?: return null
        val preview = BoundedImages.decodeBytes(jpeg, 1080)?.asImageBitmap() ?: return null
        StoryRenderedPhoto(Base64.encodeToString(jpeg, Base64.NO_WRAP), preview)
    } finally {
        temps.forEach { it.recycle() }
    }
}.getOrNull()

/** Stories are sent as JPEG base64 <=160000 chars. Bound memory before decoding remote content. */
internal fun decodeStoryImage(b64: String?): ImageBitmap? {
    if (b64.isNullOrBlank() || b64.length > 160_000) return null
    return runCatching { BoundedImages.decodeBytes(Base64.decode(b64, Base64.DEFAULT), 1080)?.asImageBitmap() }.getOrNull()
}
