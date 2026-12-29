package app.bag.messenger.ui.chat

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatPhotoCaptureTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun onlyCameraDraftNamesAreAccepted() {
        val cache = temporary.newFolder()
        val dir = File(cache, "camera").apply { mkdirs() }
        val capture = File.createTempFile("chat-camera-", ".jpg", dir)
        assertEquals(capture.canonicalFile, chatCaptureFile(cache, capture.name))
        assertNull(chatCaptureFile(cache, "../${capture.name}"))
        assertNull(chatCaptureFile(cache, capture.absolutePath))
        assertNull(chatCaptureFile(cache, "story-camera-123.jpg"))
        assertNull(chatCaptureFile(cache, "chat-camera-123.png"))
        assertNull(chatCaptureFile(cache, null))
    }

    @Test fun pruningPreservesCurrentDraftAndOtherFiles() {
        val cache = temporary.newFolder()
        val dir = File(cache, "camera").apply { mkdirs() }
        val now = System.currentTimeMillis()
        fun create(name: String, age: Long): File = File(dir, name).apply {
            writeText("test")
            assertTrue(setLastModified(now - age))
        }
        val stale = create("chat-camera-stale.jpg", 86_400_001L)
        val active = create("chat-camera-active.jpg", 10L)
        val kept = create("chat-camera-kept.jpg", 86_400_001L)
        val unrelated = create("not-a-chat-capture.jpg", 86_400_001L)
        pruneChatCaptures(cache, now, keep = kept.name)
        assertFalse(stale.exists())
        assertTrue(active.exists())
        assertTrue(kept.exists())
        assertTrue(unrelated.exists())
    }
}
