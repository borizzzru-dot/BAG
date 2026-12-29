package app.bag.messenger.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceptanceWatchdogTest {
    private val id = "peer" to "stable-id"
    @Test fun retriesDoNotPostponeMissingReceipt() {
        val w=AcceptanceWatchdog()
        w.note(id,100L)
        w.note(id,20_000L)
        assertFalse(w.expired(setOf(id),29_999L))
        assertTrue(w.expired(setOf(id),30_100L))
    }
    @Test fun acceptedOrDeliveredIdsDoNotTriggerReconnect() {
        val w=AcceptanceWatchdog()
        w.note(id,0L)
        assertFalse(w.expired(emptySet(),40_000L))
        assertFalse(w.expired(setOf(id),60_000L))
    }
    @Test fun largeAttachmentHasBoundedLongerDeadlineAndManualRetryResetsIt() {
        val w = AcceptanceWatchdog()
        w.note(id, 0L, 180_000L)
        assertTrue(w.pending(id))
        assertFalse(w.expired(setOf(id), 60_000L))
        w.note(id, 150_000L, 180_000L)
        assertTrue(w.expired(setOf(id), 180_000L))
        w.forget(id)
        assertFalse(w.pending(id))
        assertFalse(w.expired(setOf(id), 200_000L))
    }
    @Test fun reconnectStartsNewDeadlineWithoutChangingMessageIdentity() {
        val w=AcceptanceWatchdog()
        w.note(id,0L)
        assertTrue(w.expired(setOf(id),35_000L))
        w.clear()
        w.note(id,36_000L)
        assertFalse(w.expired(setOf(id),50_000L))
    }
}
