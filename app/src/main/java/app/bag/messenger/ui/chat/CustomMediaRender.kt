package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import app.bag.messenger.data.BoundedImages
import java.io.ByteArrayOutputStream

internal data class ArtPoint(val x: Float, val y: Float)
internal data class ArtStroke(val points: List<ArtPoint>, val color: Int)
internal data class StaticArtSpec(
    val caption: String = "",
    val background: Int = Color.TRANSPARENT,
    val round: Boolean = false,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val strokes: List<ArtStroke> = emptyList(),
)

/** Only explicitly selected content URIs are used. Decode bounds first, no raw URI copies. */
internal fun loadArtworkPhoto(ctx: Context, uri: Uri): Bitmap? = runCatching {
    require(uri.scheme == "content")
    val resolver = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val input = resolver.openInputStream(uri) ?: error(tr("Фото недоступно"))
    input.use { BitmapFactory.decodeStream(it, null, bounds) }
    val sample = BoundedImages.sampleSize(bounds.outWidth, bounds.outHeight, 768) ?: error(tr("Размер фото не поддерживается"))
    val image = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    } ?: error(tr("Формат фото не поддерживается"))
    val orientation = runCatching {
        resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } ?: 1
    }.getOrDefault(1)
    val transform = Matrix().apply {
        when (orientation) {
            2 -> setScale(-1f, 1f)
            3 -> setRotate(180f)
            4 -> setScale(1f, -1f)
            5 -> { setRotate(90f); postScale(-1f, 1f) }
            6 -> setRotate(90f)
            7 -> { setRotate(270f); postScale(-1f, 1f) }
            8 -> setRotate(270f)
        }
    }
    if (transform.isIdentity) image else Bitmap.createBitmap(image, 0, 0, image.width, image.height, transform, true).also {
        if (it !== image) image.recycle()
    }
}.getOrNull()

/** Draw preview and final PNG with precisely the same square/circular crop and overlay. */
internal fun drawStaticArt(canvas: Canvas, side: Float, photo: Bitmap?, spec: StaticArtSpec) {
    if (side <= 0) return
    canvas.save()
    try {
        if (spec.round) canvas.clipPath(Path().apply { addCircle(side / 2f, side / 2f, side / 2f, Path.Direction.CW) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (spec.background != Color.TRANSPARENT) {
            paint.color = spec.background
            canvas.drawRect(0f, 0f, side, side, paint)
        }
        if (photo != null && !photo.isRecycled) {
            val scale = maxOf(side / photo.width, side / photo.height) * spec.zoom.coerceIn(1f, 3f)
            val w = photo.width * scale
            val h = photo.height * scale
            val left = (side - w) / 2 + ((w - side) / 2).coerceAtLeast(0f) * spec.panX.coerceIn(-1f, 1f)
            val top = (side - h) / 2 + ((h - side) / 2).coerceAtLeast(0f) * spec.panY.coerceIn(-1f, 1f)
            paint.color = Color.WHITE
            canvas.drawBitmap(photo, null, RectF(left, top, left + w, top + h), paint)
        }
        for (stroke in spec.strokes.take(40)) {
            val points = stroke.points.take(512)
            if (points.isEmpty()) continue
            paint.color = stroke.color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side * .035f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            if (points.size == 1) {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(points[0].x * side, points[0].y * side, paint.strokeWidth / 2, paint)
            } else {
                canvas.drawPath(Path().apply {
                    moveTo(points.first().x * side, points.first().y * side)
                    points.drop(1).forEach { lineTo(it.x * side, it.y * side) }
                }, paint)
            }
        }
        val label = spec.caption.replace('\n', ' ').trim().take(40)
        if (label.isNotEmpty()) {
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = side * if (photo == null) .40f else .19f
            val maxTextWidth = side * .84f
            val measured = paint.measureText(label)
            if (measured > maxTextWidth) paint.textSize *= maxTextWidth / measured
            paint.setShadowLayer(side * .023f, 0f, side * .008f, Color.BLACK)
            val y = if (photo == null) side / 2 - (paint.ascent() + paint.descent()) / 2 else side * .81f
            canvas.drawText(label, side / 2f, y, paint)
        }
    } finally { canvas.restore() }
}

private fun squarePhoto(photo: Bitmap, side: Int): Bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { result ->
    val source = if (photo.config == Bitmap.Config.HARDWARE) (photo.copy(Bitmap.Config.ARGB_8888, false) ?: error(tr("Не удалось прочитать кадр"))) else photo
    try { drawStaticArt(Canvas(result), side.toFloat(), source, StaticArtSpec()) }
    finally { if (source !== photo) source.recycle() }
}

internal fun encodeStaticArt(kind: CustomArtKind, photo: Bitmap?, spec: StaticArtSpec): ByteArray {
    require(kind != CustomArtKind.GIF)
    val side = if (kind == CustomArtKind.EMOJI) 160 else 256
    val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    try {
        drawStaticArt(Canvas(bitmap), side.toFloat(), photo, spec)
        val out = ByteArrayOutputStream()
        require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        return out.toByteArray().also { require(it.size <= CustomMediaStore.MAX_ITEM_BYTES) }
    } finally { bitmap.recycle() }
}

internal fun loadArtworkFrames(ctx: Context, uris: List<Uri>): List<Bitmap> {
    val chosen = uris.distinct().take(8)
    require(chosen.size >= 2)
    val frames = mutableListOf<Bitmap>()
    try {
        for (uri in chosen) {
            val photo = loadArtworkPhoto(ctx, uri) ?: error(tr("Не удалось прочитать одно из фото"))
            try { frames += squarePhoto(photo, LocalGifEncoder.SIDE) } finally { photo.recycle() }
        }
        return frames
    } catch (e: Exception) {
        frames.forEach { it.recycle() }
        throw e
    }
}

/** First 2.5 seconds only, no audio. All returned frames are small RGBA squares. */
internal fun loadArtworkVideo(ctx: Context, uri: Uri): List<Bitmap> {
    require(uri.scheme == "content")
    val retriever = MediaMetadataRetriever()
    val frames = mutableListOf<Bitmap>()
    try {
        retriever.setDataSource(ctx, uri)
        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        require(w in 1..8192 && h in 1..8192 && w.toLong() * h <= 40_000_000L && ms >= 150)
        if (Build.VERSION.SDK_INT < 27) require(w.toLong() * h <= 1_000_000)
        val length = minOf(ms, 2500L)
        val count = (length / 125L).toInt().coerceIn(2, LocalGifEncoder.MAX_FRAMES)
        val factor = (320f / maxOf(w, h)).coerceAtMost(1f)
        val tw = (w * factor).toInt().coerceAtLeast(1)
        val th = (h * factor).toInt().coerceAtLeast(1)
        for (i in 0 until count) {
            val timeUs = (length * i * 1000L / count)
            val frame = if (Build.VERSION.SDK_INT >= 27)
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, tw, th)
            else retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            if (frame != null) {
                try { frames += squarePhoto(frame, LocalGifEncoder.SIDE) }
                finally { frame.recycle() }
            }
        }
        require(frames.size >= 2)
        return frames
    } catch (e: Exception) {
        frames.forEach { it.recycle() }
        throw e
    } finally { runCatching { retriever.release() } }
}

internal fun encodeArtworkGif(frames: List<Bitmap>, delayCs: Int): ByteArray {
    val side = LocalGifEncoder.SIDE
    require(frames.size in 2..LocalGifEncoder.MAX_FRAMES)
    val pixels = frames.map { frame ->
        require(frame.width == side && frame.height == side)
        IntArray(side * side).also { frame.getPixels(it, 0, side, 0, 0, side, side) }
    }
    return LocalGifEncoder.encode(side, side, pixels, delayCs)
}
