package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import app.bag.messenger.data.AttachmentStore
import app.bag.messenger.data.BoundedImages
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal data class PreviewMedia(val file: File, val mime: String, val originalName: String)
internal data class PreviewPoint(val x: Float, val y: Float)
internal data class PictureEdits(
    val rotation: Int = 0,
    val square: Boolean = false,
    val brightness: Float = 0f,
    val strokes: List<List<PreviewPoint>> = emptyList(),
) {
    val changed get() = rotation != 0 || square || brightness != 0f || strokes.isNotEmpty()
}

internal class PreviewBatch(val folder: File, val media: List<PreviewMedia>, val defaultOriginal: Boolean) {
    fun close() { folder.deleteRecursively() }
}

/** Copy only files deliberately selected by the user into an app-private temporary
 * directory. No attachment database/network mutation happens until confirmation. */
internal suspend fun stageMediaPreview(ctx: Context, uris: List<Uri>, cameraDraft: File? = null, defaultOriginal: Boolean = false): PreviewBatch {
    require(uris.isNotEmpty() && uris.size <= MAX_PREVIEW_ITEMS)
    val root = File(ctx.cacheDir, "send_preview").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
    root.listFiles()?.filter { it.isDirectory && it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    val folder = File(root, UUID.randomUUID().toString())
    check(folder.mkdir())
    try {
        var remaining = MAX_PREVIEW_BATCH
        val files = uris.distinct().mapIndexed { index, uri ->
            val camera = cameraDraft != null && uri == Uri.fromFile(cameraDraft)
            require(camera || uri.scheme == "content")
            val mime = if (camera) "image/jpeg" else previewMediaMime(ctx.contentResolver.getType(uri))
                ?: throw IOException(tr("Выберите фото или видео"))
            val metadata = if (camera) requireNotNull(cameraDraft).let { it.name to it.length() } else
                runCatching {
                    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                        if (it.moveToFirst()) {
                            val n = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val s = it.getColumnIndex(OpenableColumns.SIZE)
                            (if (n >= 0) it.getString(n) else null) to
                                (if (s >= 0 && !it.isNull(s)) it.getLong(s).takeIf { b -> b >= 0L } else null)
                        } else null
                    }
                }.getOrNull()
            val name = AttachmentStore.cleanName(metadata?.first ?: if (mime.startsWith("image/")) "Фото" else "Видео")
            val limit = minOf(remaining, AttachmentStore.MAX_BYTES)
            if (metadata?.second?.let { it <= 0L || it > limit } == true)
                throw IOException(tr("Файл превышает лимит 100 МБ или общий лимит 300 МБ"))
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,10}")) }
                ?: name.substringAfterLast('.', "bin").lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
            val itemFolder = File(folder, index.toString()).apply { check(mkdir()) }
            val stem = AttachmentStore.cleanName(name.substringBeforeLast('.', name)).take(42)
            val temp = File(itemFolder, "$stem.$ext")
            var bytes = 0L
            val input = if (camera) cameraDraft!!.inputStream() else ctx.contentResolver.openInputStream(uri)
                ?: throw IOException(tr("Файл недоступен"))
            input.use { stream ->
                temp.outputStream().buffered().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = stream.read(buffer)
                        if (n < 0) break
                        if (n == 0) throw IOException(tr("Не удалось прочитать файл"))
                        bytes += n
                        if (bytes > limit) throw IOException(tr("Файл превышает лимит"))
                        out.write(buffer, 0, n)
                    }
                }
            }
            if (bytes <= 0L) throw IOException(tr("Файл пуст"))
            remaining -= bytes
            PreviewMedia(temp, mime, name)
        }
        return PreviewBatch(folder, files, defaultOriginal)
    } catch (e: Throwable) {
        folder.deleteRecursively()
        throw e
    }
}

internal fun previewUri(ctx: Context, file: File): Uri =
    FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)

/** Bounded decode, faithful EXIF orientation, then user rotation/crop and brightness.
 * Drawings use normalized coordinates in the resulting image, independent of display size. */
internal fun renderPreviewImage(media: PreviewMedia, edits: PictureEdits, maxSide: Int, draw: Boolean): Bitmap? {
    var src = BoundedImages.decodeFile(media.file.path, maxSide) ?: return null
    val orientation = runCatching {
        ExifInterface(media.file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
    }.getOrDefault(1)
    fun transform(matrix: Matrix) {
        val next = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (next !== src) { src.recycle(); src = next }
    }
    val exif = Matrix().apply {
        when (orientation) {
            2 -> setScale(-1f, 1f)
            3 -> setRotate(180f)
            4 -> setScale(1f, -1f)
            5 -> { setRotate(90f); postScale(-1f, 1f) }
            6 -> setRotate(90f)
            7 -> { setRotate(-90f); postScale(-1f, 1f) }
            8 -> setRotate(-90f)
        }
    }
    if (orientation in 2..8) transform(exif)
    if (edits.rotation != 0) transform(Matrix().apply { setRotate(edits.rotation.toFloat()) })
    if (edits.square) {
        val side = previewCropSize(src.width, src.height, true).first
        val cropped = Bitmap.createBitmap(src, (src.width-side)/2, (src.height-side)/2, side, side)
        if (cropped !== src) { src.recycle(); src = cropped }
    }
    if (edits.brightness != 0f || (draw && edits.strokes.isNotEmpty())) {
        val result = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val b = edits.brightness.coerceIn(-1f, 1f) * 96f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                1f,0f,0f,0f,b, 0f,1f,0f,0f,b, 0f,0f,1f,0f,b, 0f,0f,0f,1f,0f)))
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
        if (draw) {
            val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xffff4242.toInt(); strokeWidth = minOf(src.width, src.height)*.018f
                strokeCap = Paint.Cap.ROUND
            }
            edits.strokes.forEach { stroke ->
                stroke.zipWithNext().forEach { (a,b) ->
                    canvas.drawLine(a.x*src.width, a.y*src.height, b.x*src.width, b.y*src.height, brush)
                }
            }
        }
        src.recycle(); src = result
    }
    return src
}

internal fun writeEditedPreview(media: PreviewMedia, edits: PictureEdits): File? {
    val output = File(media.file.parentFile, "edited-photo.jpg")
    val bitmap = renderPreviewImage(media, edits, 2048, true) ?: return null
    try {
        if (!output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it) }) {
            output.delete(); return null
        }
        return output
    } finally { bitmap.recycle() }
}
