package app.bag.messenger.ui.chat

/** Keep video compatible with older Android/Windows clients: transfer as an original file. */
internal fun isVideoMime(mime: String?) = mime?.trim()?.startsWith("video/", ignoreCase = true) == true

internal fun galleryAttachmentKind(mime: String?): String =
    if (mime?.trim()?.startsWith("image/", ignoreCase = true) == true) "photo" else "file"
