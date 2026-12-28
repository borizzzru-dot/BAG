package app.bag.messenger.net

import app.bag.messenger.data.AttachmentStore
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

    @Test fun legacyAttachmentsFitWithoutIncreasingOutgoingLimit() {
        assertEquals(2_000_000L, AttachmentStore.MAX_BYTES)
        assertTrue(AttachmentStore.MAX_INCOMING_BYTES >= 3_000_000L)
        assertTrue(AttachmentStore.MAX_INCOMING_BYTES <= 3_500_000L)
    }
}
