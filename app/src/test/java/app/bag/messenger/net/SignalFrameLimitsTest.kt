package app.bag.messenger.net

import app.bag.messenger.data.AttachmentStore
import app.bag.messenger.crypto.Crypto
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalFrameLimitsTest {
    @Test fun legacyLargeEncryptedEnvelopeDoesNotDisconnectClient() {
        val frame = JSONObject().put("type", "msg")
            .put("deliveryId", "synthetic-delivery")
            .put("enc", "a".repeat(5_172_477)).toString()
        assertTrue(frame.length > 4_000_000)
        assertTrue(fitsSignalFrame(frame))
        assertEquals("synthetic-delivery", JSONObject(frame).getString("deliveryId"))
    }

    @Test fun serverMaximumPlusRoutingMetadataFitsButExcessIsRejected() {
        assertTrue(fitsSignalFrame("a".repeat(6 * 1024 * 1024 + 1024)))
        assertTrue(fitsSignalFrame("a".repeat(MAX_SIGNAL_FRAME_CHARS)))
        assertFalse(fitsSignalFrame("a".repeat(MAX_SIGNAL_FRAME_CHARS + 1)))
    }

    @Test fun fullFiveMiBFileFitsTheEncryptedWireFrame() {
        assertEquals(5L * 1024 * 1024, AttachmentStore.LEGACY_BYTES)
        assertEquals(100L * 1024 * 1024, AttachmentStore.MAX_BYTES)
        assertEquals(AttachmentStore.LEGACY_BYTES, AttachmentStore.MAX_INCOMING_BYTES)
        val data = ByteArray(AttachmentStore.LEGACY_BYTES.toInt()) { (it % 251).toByte() }
        val key = ByteArray(32) { it.toByte() }
        val plain = JSONObject().put("text", "fixture")
            .put("att", JSONObject().put("kind", "file").put("name", "test.bin")
                .put("mime", "application/octet-stream").put("data", Base64.getEncoder().encodeToString(data))).toString()
        val enc = Crypto.sealText(key, "fixture", plain)
        val packet = JSONObject().put("type", "msg").put("to", "fixture").put("id", "stable-id")
            .put("enc", enc).put("deliveryId", "synthetic-delivery").toString()
        assertTrue(fitsOutgoingFrame(packet, MAX_SERVER_FRAME_BYTES))
        assertFalse(fitsOutgoingFrame(packet, LEGACY_SERVER_FRAME_BYTES))
        assertTrue(fitsSignalFrame(packet))
        assertTrue(Base64.getDecoder().decode(JSONObject(Crypto.openText(key, "fixture", enc)!!)
            .getJSONObject("att").getString("data")).contentEquals(data))
    }

    @Test fun oldServerIsNegotiatedSafelyAndUnicodeCountsBytes() {
        assertEquals(LEGACY_SERVER_FRAME_BYTES, negotiatedFrameLimit(0))
        assertEquals(LEGACY_SERVER_FRAME_BYTES, negotiatedFrameLimit(LEGACY_SERVER_FRAME_BYTES))
        assertEquals(MAX_SERVER_FRAME_BYTES, negotiatedFrameLimit(MAX_SERVER_FRAME_BYTES))
        assertEquals(LEGACY_SERVER_FRAME_BYTES, negotiatedFrameLimit(Int.MAX_VALUE))
        assertTrue(fitsOutgoingFrame("a".repeat(3), 3))
        assertFalse(fitsOutgoingFrame("я".repeat(3), 3))
    }
}
