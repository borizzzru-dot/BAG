package app.bag.messenger.ui.chat

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AttachmentPreviewTest {
    @Test fun selectsSafeLocalRenderers() {
        assertEquals(AttachmentPreviewKind.IMAGE, attachmentPreviewKind("photo", "photo.jpg", "image/jpeg"))
        assertEquals(AttachmentPreviewKind.IMAGE, attachmentPreviewKind("file", "holiday.HEIC", "application/octet-stream"))
        assertEquals(AttachmentPreviewKind.VIDEO, attachmentPreviewKind("file", "clip.mp4", "video/mp4"))
        assertEquals(AttachmentPreviewKind.VIDEO, attachmentPreviewKind("file", "clip.WEBM", ""))
        assertEquals(AttachmentPreviewKind.AUDIO, attachmentPreviewKind("music", "song", ""))
        assertEquals(AttachmentPreviewKind.AUDIO, attachmentPreviewKind("file", "clip.wav", "application/octet-stream"))
        assertEquals(AttachmentPreviewKind.PDF, attachmentPreviewKind("file", "report.pdf", "application/pdf"))
        assertEquals(AttachmentPreviewKind.TEXT, attachmentPreviewKind("file", "notes.txt", "application/octet-stream"))
        assertEquals(AttachmentPreviewKind.TEXT, attachmentPreviewKind("file", "data", "text/plain; charset=utf-8"))
        assertEquals(AttachmentPreviewKind.OTHER, attachmentPreviewKind("file", "slides.pptx", "application/octet-stream"))
    }

    @Test fun activeFormatsAreNeverRenderedOrOpenedInternallyEvenWithForgedMetadata() {
        listOf("bad.apk", "page.html", "script.js", "icon.svg", "x.bat", "x.sh").forEach { name ->
            assertTrue(name, isActiveAttachment(name, "image/png"))
            assertEquals(name, AttachmentPreviewKind.OTHER, attachmentPreviewKind("photo", name, "image/png"))
        }
        assertTrue(isActiveAttachment("photo.jpg", "application/vnd.android.package-archive"))
        assertEquals(AttachmentPreviewKind.OTHER, attachmentPreviewKind("photo", "a.jpg", "text/html"))
        assertEquals("application/octet-stream", safeExternalMime("not-valid"))
        assertEquals("text/plain", safeExternalMime("TEXT/Plain; charset=utf-8"))
    }

    @Test fun textPreviewRetainsUnicodeAndReadsOnlyBoundedPrefix() {
        val file = File.createTempFile("bag-preview", ".txt")
        try {
            file.writeText("Привет мир\nСтрока")
            assertEquals(TextAttachmentPreview("Привет мир\nСтрока", false), readTextAttachment(file))
            file.writeText("Aя🙂")
            // The cut at 5 bytes splits a four-byte emoji; only incomplete bytes are discarded.
            assertEquals(TextAttachmentPreview("Aя", true), readTextAttachment(file, 5))
            file.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()) + "Тест".toByteArray(Charsets.UTF_16LE))
            assertEquals(TextAttachmentPreview("Тест", false), readTextAttachment(file))
            file.writeText((1..1000).joinToString("\n") { "line $it" })
            assertTrue(readTextAttachment(file)!!.truncated)
            assertEquals(600, readTextAttachment(file)!!.content.lines().size)
        } finally { file.delete() }
    }

    @Test fun binaryDisguisedAsTextFailsWithoutLeakingControls() {
        val file = File.createTempFile("bag-binary", ".txt")
        try {
            file.writeBytes(byteArrayOf(0, 1, 65, 66))
            assertNull(readTextAttachment(file))
            file.writeBytes(byteArrayOf(0xff.toByte(), 0xff.toByte()))
            assertNull(readTextAttachment(file))
            file.writeText("name\u202etxt.exe")
            assertEquals("name\uFFFDtxt.exe", readTextAttachment(file)!!.content)
        } finally { file.delete() }
    }
}
