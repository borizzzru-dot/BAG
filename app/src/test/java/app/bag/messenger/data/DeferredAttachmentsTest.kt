package app.bag.messenger.data

import org.junit.Assert.*
import org.junit.Test

class DeferredAttachmentsTest {
    @Test fun deferredManifestPersistsAcrossRestart() {
        val sha = "a".repeat(64)
        val a = Attachment("file", "fixture.bin", "application/octet-stream", 1024L * 1024, remoteSha256 = sha)
        val msg = Message("mid", "sender", false, "", 42L, MsgStatus.DELIVERED, att = a)
        val state = AppState(messages = mapOf("sender" to listOf(msg)), settings = Settings(serverUrl = "wss://example.invalid"))
        val decoded = appStateFromJson(state.toJson(), "wss://example.invalid").messages.getValue("sender").single().att!!
        assertEquals(a, decoded)
        assertNull(decoded.path)
        assertEquals(sha, decoded.remoteSha256)
    }

    @Test fun legacyAttachmentRemainsLocalAndWithoutManifest() {
        val a = Attachment("file", "old.bin", "application/octet-stream", 123L, "/local/old.bin")
        val m = Message("mid", "sender", false, "", 1L, MsgStatus.DELIVERED, att = a)
        val state = AppState(messages = mapOf("sender" to listOf(m)), settings = Settings(serverUrl = "wss://example.invalid"))
        val decoded = appStateFromJson(state.toJson(), "wss://example.invalid").messages.getValue("sender").single().att!!
        assertEquals(a, decoded)
        assertNull(decoded.remoteSha256)
    }
}
