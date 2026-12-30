package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException

/** Export is always a separate, user-triggered copy. No shared-storage permission is needed. */
internal object AttachmentExport {
    private const val MAX_EXPORT_BYTES = 100L * 1024 * 1024
    private fun privateFile(ctx: Context, source: File): File = source.canonicalFile.also {
        require(it.parentFile == File(ctx.filesDir, "att").canonicalFile && it.isFile)
        require(it.length() in 0L..MAX_EXPORT_BYTES)
    }

    private fun copy(ctx: Context, source: File, destination: Uri) {
        val f = privateFile(ctx, source)
        val length = f.length()
        val copied = ctx.contentResolver.openOutputStream(destination, "w")?.use { output ->
            f.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > length || total > MAX_EXPORT_BYTES) throw IOException(tr("Изменился размер файла"))
                    output.write(buffer, 0, n)
                }
                output.flush()
                total
            }
        } ?: throw IOException(tr("Не удалось открыть место сохранения"))
        if (copied != length) throw IOException(tr("Файл записан не полностью"))
    }

    /** Android 8/9: use a system CreateDocument destination chosen by the user. */
    fun saveDocument(ctx: Context, source: File, destination: Uri): Uri {
        require(destination.scheme == "content")
        try {
            copy(ctx, source, destination)
            return destination
        } catch (e: Exception) {
            // CreateDocument creates a fresh document, not an overwritten existing file.
            runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, destination) }
            throw e
        }
    }

    /** Android 10+: pending MediaStore insertion; incomplete files never become visible. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun saveToPhone(ctx: Context, source: File, name: String, presentation: AttachmentPresentation): Uri {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        privateFile(ctx, source)
        val galleryImage = !presentation.active && presentation.kind == AttachmentPreviewKind.IMAGE && presentation.mime.startsWith("image/")
        val galleryVideo = !presentation.active && presentation.kind == AttachmentPreviewKind.VIDEO && presentation.mime.startsWith("video/")
        val collection = when {
            galleryImage -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            galleryVideo -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val folder = when {
            galleryImage -> Environment.DIRECTORY_PICTURES
            galleryVideo -> Environment.DIRECTORY_MOVIES
            else -> Environment.DIRECTORY_DOWNLOADS
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeAttachmentExportName(name, presentation))
            put(MediaStore.MediaColumns.MIME_TYPE, presentation.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/BAG")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IOException(tr("Не удалось создать файл"))
        var complete = false
        try {
            copy(ctx, source, uri)
            val published = resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            if (published != 1) throw IOException(tr("Не удалось завершить запись"))
            complete = true
            return uri
        } finally {
            if (!complete) runCatching { resolver.delete(uri, null, null) }
        }
    }
}
