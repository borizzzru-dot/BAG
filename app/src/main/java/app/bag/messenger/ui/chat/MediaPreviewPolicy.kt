package app.bag.messenger.ui.chat

import java.util.Locale

internal const val MAX_PREVIEW_ITEMS = 10
internal const val MAX_PREVIEW_BATCH = 300L * 1024 * 1024
internal const val MAX_MEDIA_CAPTION = 1000

internal fun previewMediaMime(value: String?): String? {
    val mime = value?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
    if (mime == "image/svg+xml" || mime == "image/*" || mime == "video/*") return null
    return mime.takeIf { (it.startsWith("image/") || it.startsWith("video/")) &&
        it.matches(Regex("[a-z]+/[a-z0-9.+_-]{1,100}")) }
}

internal fun editablePreviewMime(mime: String): Boolean =
    mime.startsWith("image/") && mime !in setOf("image/gif", "image/apng")

internal fun normalizePreviewRotation(rotation: Int) = ((rotation % 360) + 360) % 360

internal fun previewCropSize(width: Int, height: Int, square: Boolean): Pair<Int, Int> =
    if (square) minOf(width, height) to minOf(width, height) else width to height
