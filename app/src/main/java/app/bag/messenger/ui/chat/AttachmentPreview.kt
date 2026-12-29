package app.bag.messenger.ui.chat

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** A renderer is selected from declared metadata; platform decoders still validate real bytes. */
internal enum class AttachmentPreviewKind { IMAGE, VIDEO, AUDIO, PDF, TEXT, OTHER }

private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "tif", "tiff", "jfif", "ico", "dng", "jxl", "tga", "pnm")
private val videoExtensions = setOf("mp4", "webm", "mkv", "3gp", "3g2", "mov", "mpeg", "mpg", "m4v", "avi", "3gpp", "mts", "m2ts", "flv", "wmv", "asf", "ogv", "divx", "mxf")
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

/** Only an intentional tap initiates a small remote download. Larger files
 * require the dedicated download button, not merely opening the card. */
internal const val ATTACHMENT_AUTO_DOWNLOAD_BYTES = 20L * 1024 * 1024

internal enum class AttachmentOpenAction { VIEW, FETCH, CONFIRM_DOWNLOAD, UNAVAILABLE }

internal fun attachmentOpenAction(localAvailable: Boolean, remotelyAvailable: Boolean, bytes: Long, explicitDownload: Boolean = false): AttachmentOpenAction = when {
    localAvailable -> AttachmentOpenAction.VIEW
    !remotelyAvailable || bytes <= 0L -> AttachmentOpenAction.UNAVAILABLE
    explicitDownload || bytes <= ATTACHMENT_AUTO_DOWNLOAD_BYTES -> AttachmentOpenAction.FETCH
    else -> AttachmentOpenAction.CONFIRM_DOWNLOAD
}

internal data class AttachmentPresentation(val kind: AttachmentPreviewKind, val mime: String, val active: Boolean)

private fun ByteArray.startsWithBytes(vararg bytes: Int) = size >= bytes.size && bytes.indices.all { (this[it].toInt() and 255) == bytes[it] }
private fun ByteArray.ascii(at: Int, n: Int): String =
    if (at >= 0 && n >= 0 && at <= size - n) String(this, at, n, Charsets.US_ASCII) else ""

internal fun sniffAttachmentMime(prefix: ByteArray, declaredMime: String): String? {
    val type = mediaType(declaredMime)
    return when {
        prefix.startsWithBytes(0xff, 0xd8, 0xff) -> "image/jpeg"
        prefix.startsWithBytes(137, 80, 78, 71, 13, 10, 26, 10) -> "image/png"
        prefix.ascii(0, 6) in setOf("GIF87a", "GIF89a") -> "image/gif"
        prefix.ascii(0, 4) == "RIFF" && prefix.ascii(8, 4) == "WEBP" -> "image/webp"
        prefix.ascii(0, 4) == "RIFF" && prefix.ascii(8, 4) == "AVI " -> "video/x-msvideo"
        prefix.ascii(0, 4) == "RIFF" && prefix.ascii(8, 4) == "WAVE" -> "audio/wav"
        prefix.ascii(0, 2) == "BM" && prefix.size >= 14 -> "image/bmp"
        prefix.startsWithBytes(73, 73, 42, 0) || prefix.startsWithBytes(77, 77, 0, 42) -> "image/tiff"
        prefix.ascii(4, 4) == "ftyp" && prefix.size >= 12 -> {
            val brands = (8..minOf(64, prefix.size - 4) step 4).map { prefix.ascii(it, 4) }
            when {
                brands.any { it == "avif" || it == "avis" } -> "image/avif"
                brands.any { it in setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "heif") } -> "image/heic"
                brands.first() in setOf("M4A ", "M4B ", "M4P ") -> "audio/mp4"
                brands.first() == "qt  " -> "video/quicktime"
                brands.first().startsWith("3g") -> "video/3gpp"
                type.startsWith("audio/") -> type
                else -> "video/mp4"
            }
        }
        prefix.startsWithBytes(0x1a, 0x45, 0xdf, 0xa3) -> if (type.startsWith("audio/")) type else if (type == "video/webm" || "webm" in String(prefix, Charsets.US_ASCII)) "video/webm" else "video/x-matroska"
        prefix.ascii(0, 4) == "OggS" -> if (type.startsWith("video/")) type else "audio/ogg"
        prefix.ascii(0, 4) == "fLaC" -> "audio/flac"
        prefix.ascii(0, 3) == "ID3" -> "audio/mpeg"
        prefix.ascii(0, 5) == "%PDF-" -> "application/pdf"
        prefix.ascii(0, 2) == "MZ" || prefix.startsWithBytes(0x7f, 0x45, 0x4c, 0x46) || prefix.ascii(0, 4) == "dex\n" -> "application/x-executable"
        prefix.ascii(0, 2) == "#!" -> "application/x-sh"
        else -> {
            val head = String(prefix, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase(Locale.ROOT)
            when {
                head.startsWith("<!doctype html") || head.startsWith("<html") || head.startsWith("<script") -> "text/html"
                head.startsWith("<svg") || (head.startsWith("<?xml") && "<svg" in head) -> "image/svg+xml"
                else -> null
            }
        }
    }
}

private fun mimeForExtension(name: String): String? = when (extension(name)) {
    "jpg", "jpeg", "jfif" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "bmp" -> "image/bmp"
    "heic", "heif" -> "image/heic"
    "avif" -> "image/avif"
    "tif", "tiff" -> "image/tiff"
    "ico" -> "image/x-icon"
    "dng" -> "image/x-adobe-dng"
    "jxl" -> "image/jxl"
    "tga" -> "image/x-tga"
    "pnm" -> "image/x-portable-anymap"
    "mp4", "m4v" -> "video/mp4"
    "webm" -> "video/webm"
    "mkv" -> "video/x-matroska"
    "mov" -> "video/quicktime"
    "3gp", "3g2", "3gpp" -> "video/3gpp"
    "mts", "m2ts" -> "video/mp2t"
    "flv" -> "video/x-flv"
    "wmv", "asf" -> "video/x-ms-wmv"
    "ogv" -> "video/ogg"
    "divx" -> "video/divx"
    "mxf" -> "video/mxf"
    "avi" -> "video/x-msvideo"
    "mpg", "mpeg" -> "video/mpeg"
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "m4a" -> "audio/mp4"
    "ogg", "oga", "opus" -> "audio/ogg"
    "flac" -> "audio/flac"
    "pdf" -> "application/pdf"
    else -> null
}

/** Declared active types stay blocked even if the bytes look like an image.
 * A bounded prefix can identify mislabeled pictures/videos, never executes data. */
internal fun attachmentPresentation(kind: String, name: String, mime: String, prefix: ByteArray = byteArrayOf()): AttachmentPresentation {
    val sniffed = sniffAttachmentMime(prefix, mime)
    val active = isActiveAttachment(name, mime) || (sniffed != null && isActiveAttachment(name, sniffed))
    if (active) return AttachmentPresentation(AttachmentPreviewKind.OTHER, "application/octet-stream", true)
    val declared = safeExternalMime(mime)
    val resolved = sniffed ?: mimeForExtension(name) ?: declared
    val presentationKind = when {
        resolved.startsWith("image/") -> AttachmentPreviewKind.IMAGE
        resolved.startsWith("video/") -> AttachmentPreviewKind.VIDEO
        resolved.startsWith("audio/") -> AttachmentPreviewKind.AUDIO
        resolved == "application/pdf" -> AttachmentPreviewKind.PDF
        else -> attachmentPreviewKind(kind, name, mime)
    }
    return AttachmentPresentation(presentationKind, resolved, false)
}

internal fun localAttachmentPresentation(kind: String, name: String, mime: String, file: File): AttachmentPresentation {
    val prefix = runCatching {
        file.inputStream().use { input ->
            val bytes = ByteArray(512)
            var read = 0
            while (read < bytes.size) {
                val n = input.read(bytes, read, bytes.size - read)
                if (n <= 0) break
                read += n
            }
            bytes.copyOf(read)
        }
    }.getOrDefault(byteArrayOf())
    return attachmentPresentation(kind, name, mime, prefix)
}

/** A name that is safe to export outside private storage, with a suffix
 * matching the detected media type where known. */
internal fun safeAttachmentExportName(name: String, presentation: AttachmentPresentation): String {
    val cleaned = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().trim('.').ifBlank { "file" }
    val suffix = when (presentation.mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/bmp" -> "bmp"
        "image/heic" -> "heic"
        "image/avif" -> "avif"
        "image/tiff" -> "tiff"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/x-matroska" -> if (extension(cleaned) == "webm") "webm" else "mkv"
        "video/quicktime" -> "mov"
        "video/3gpp" -> "3gp"
        "video/x-msvideo" -> "avi"
        "video/mpeg" -> "mpeg"
        else -> null
    }
    if (suffix != null) return cleaned.substringBeforeLast('.', cleaned).take(78).trim().trim('.').ifBlank { "file" } + "." + suffix
    val ext = extension(cleaned).takeIf { it.length in 1..12 }
    return if (ext == null) cleaned.take(90) else cleaned.substringBeforeLast('.').take(78).trim().trim('.').ifBlank { "file" } + "." + ext
}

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
