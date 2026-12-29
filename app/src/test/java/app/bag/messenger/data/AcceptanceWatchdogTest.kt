package app.bag.messenger.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceptanceWatchdogTest {
    private val id = "peer" to "stable-id"
    @Test fun promptRetryDoesNotPostponeMissingReceipt() {
        val w=AcceptanceWatchdog()
        assertTrue(w.beginIfAllowed(id,100L,small=true))
        w.note(id,100L)
        assertFalse(w.beginIfAllowed(id,3099L,small=true))
        assertTrue(w.beginIfAllowed(id,3100L,small=true))
        w.note(id,3100L)
        assertFalse(w.beginIfAllowed(id,5000L,small=true))
        assertFalse(w.expired(setOf(id),8099L))
        assertTrue(w.expired(setOf(id),8100L))
    }
    @Test fun acceptedOrDeliveredIdsDoNotTriggerReconnect() {
        val w=AcceptanceWatchdog()
        w.note(id,0L)
        assertFalse(w.expired(emptySet(),40_000L))
        assertFalse(w.expired(setOf(id),60_000L))
    }
    @Test fun largeAttachmentHasBoundedLongerDeadlineAndNoDuplicateTransfer() {
        val w=AcceptanceWatchdog()
        w.note(id,0L,LARGE_ACCEPTANCE_TIMEOUT_MS)
        assertTrue(w.pending(id))
        assertFalse(w.beginIfAllowed(id,60_000L,small=false))
        assertFalse(w.expired(setOf(id),60_000L))
        w.note(id,150_000L,LARGE_ACCEPTANCE_TIMEOUT_MS)
        assertTrue(w.expired(setOf(id),180_000L))
        w.forget(id)
        assertFalse(w.pending(id))
        assertTrue(w.beginIfAllowed(id,180_001L,small=false))
    }
    @Test fun reconnectStartsNewDeadlineWithoutChangingMessageIdentity() {
        val w=AcceptanceWatchdog()
        w.note(id,0L)
        assertTrue(w.expired(setOf(id),8_000L))
        w.clear()
        assertTrue(w.beginIfAllowed(id,8_001L,small=true))
        w.note(id,8_001L)
        assertFalse(w.expired(setOf(id),8_002L))
        assertFalse(w.expired(setOf(id),16_000L))
        assertTrue(w.expired(setOf(id),16_001L))
    }
    @Test fun activePayloadCannotReconnectMidTransferButDeadlineRemains() {
        val w=AcceptanceWatchdog()
        w.note(id,0)
        assertFalse(w.expired(setOf(id),10_000L,active=setOf(id)))
        assertTrue(w.pending(id))
        assertTrue(w.expired(setOf(id),10_001L))
    }
    @Test fun separateChatIdAndMessageIdDoNotSuppressEachOther() {
        val w=AcceptanceWatchdog()
        w.note(id,0L)
        assertTrue(w.beginIfAllowed("other" to id.second,1L,small=true))
        assertTrue(w.beginIfAllowed(id.first to "other-id",1L,small=true))
        assertFalse(w.beginIfAllowed(id,1L,small=true))
    }
}
