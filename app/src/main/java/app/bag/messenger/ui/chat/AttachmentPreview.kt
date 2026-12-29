package app.bag.messenger.ui.chat

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** A renderer is selected from declared metadata; platform decoders still validate real bytes. */
internal enum class AttachmentPreviewKind { IMAGE, VIDEO, AUDIO, PDF, TEXT, OTHER }

private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
private val videoExtensions = setOf("mp4", "webm", "mkv", "3gp", "3g2", "mov", "mpeg", "mpg", "m4v", "avi")
private val audioExtensions = setOf("mp3", "ogg", "oga", "opus", "wav", "aac", "m4a", "flac", "amr", "mid", "midi")
private val textExtensions = setOf("txt", "md", "csv", "tsv", "log", "json", "xml", "yaml", "yml", "ini", "conf", "srt")
private val activeExtensions = setOf(
    "apk", "apks", "xapk", "aab", "dex", "jar", "exe", "msi", "com", "scr",
    "bat", "cmd", "sh", "ps1", "vbs", "js", "mjs", "html", "htm", "svg", "xhtml"
)

private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
private fun mediaType(mime: String): String = mime.substringBefore(';').trim().lowercase(Locale.ROOT)

internal fun isActiveAttachment(name: String, mime: String): Boolean {
    val type = mediaType(mime)
    return extension(name) in activeExtensions || type in setOf(
        "application/vnd.android.package-archive", "application/x-msdownload",
        "application/x-executable", "application/java-archive", "application/javascript",
        "text/javascript", "text/html", "application/xhtml+xml", "image/svg+xml", "application/x-sh"
    )
}

internal fun attachmentPreviewKind(kind: String, name: String, mime: String): AttachmentPreviewKind {
    val type = mediaType(mime)
    val ext = extension(name)
    // Never render active HTML/XML graphics, scripts or installers in a browser/
    // WebView, regardless of contradictory kind/MIME metadata supplied by a peer.
    if (isActiveAttachment(name, mime)) return AttachmentPreviewKind.OTHER
    return when {
        type.startsWith("image/") || kind == "photo" || ext in imageExtensions -> AttachmentPreviewKind.IMAGE
        type.startsWith("video/") || kind == "vnote" || ext in videoExtensions -> AttachmentPreviewKind.VIDEO
        type.startsWith("audio/") || kind == "voice" || kind == "music" || ext in audioExtensions -> AttachmentPreviewKind.AUDIO
        type == "application/pdf" || ext == "pdf" -> AttachmentPreviewKind.PDF
        type.startsWith("text/") || type in setOf("application/json", "application/xml", "application/yaml")
            || ext in textExtensions -> AttachmentPreviewKind.TEXT
        else -> AttachmentPreviewKind.OTHER
    }
}

internal fun safeExternalMime(mime: String): String =
    mediaType(mime).takeIf { it.matches(Regex("[a-z0-9.+_-]+/[a-z0-9.+_-]+")) }
        ?: "application/octet-stream"

internal data class TextAttachmentPreview(val content: String, val truncated: Boolean)

/** Preview only a fixed prefix. No native parser, links, scripts or embedded HTML. */
internal fun readTextAttachment(file: File, maxBytes: Int = 48 * 1024): TextAttachmentPreview? = runCatching {
    require(maxBytes in 1..48 * 1024)
    val data = file.inputStream().use { input ->
        val bytes = ByteArray(maxBytes + 1)
        var total = 0
        while (total < bytes.size) {
            val n = input.read(bytes, total, bytes.size - total)
            if (n <= 0) break
            total += n
        }
        bytes.copyOf(total)
    }
    val truncatedBytes = data.size > maxBytes
    val limit = minOf(data.size, maxBytes)
    val utf16le = limit >= 2 && data[0] == 0xff.toByte() && data[1] == 0xfe.toByte()
    val utf16be = limit >= 2 && data[0] == 0xfe.toByte() && data[1] == 0xff.toByte()
    val utf8bom = limit >= 3 && data[0] == 0xef.toByte() && data[1] == 0xbb.toByte() && data[2] == 0xbf.toByte()
    val offset = if (utf16le || utf16be) 2 else if (utf8bom) 3 else 0
    val charset = when {
        utf16le -> Charsets.UTF_16LE
        utf16be -> Charsets.UTF_16BE
        else -> Charsets.UTF_8
    }
    var decoded: String? = null
    // Cutting at the byte limit may split an otherwise valid UTF-8 sequence or
    // surrogate pair. Allow up to three trailing bytes only for a truncated file.
    for (tail in 0..(if (truncatedBytes) 3 else 0)) {
        if (limit - offset - tail < 0) break
        try {
            decoded = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data, offset, limit - offset - tail)).toString()
            break
        } catch (_: CharacterCodingException) { }
    }
    val raw = decoded ?: return@runCatching null
    // Reject binary masquerading as text; allow tabs and normal newlines.
    val invalid = raw.count { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }
    if (invalid > 0) return@runCatching null
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
    val lines = normalized.lineSequence().take(601).toList()
    // Bound the layout cost of thousands of tiny lines, and make suspicious bidi
    // override/isolate markers visible rather than letting them spoof adjacent UI.
    val display = lines.take(600).joinToString("\n").map {
        if (it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069') '\uFFFD' else it
    }.joinToString("")
    TextAttachmentPreview(display, truncatedBytes || lines.size > 600)
}.getOrNull()
