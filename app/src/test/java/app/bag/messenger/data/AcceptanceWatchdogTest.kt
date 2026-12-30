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
    @Test fun temporaryRejectionKeepsStableIdentityPendingWithBoundedRetry() {
        val w = AcceptanceWatchdog()
        assertTrue(w.beginIfAllowed(id, 0L, small = true))
        w.note(id, 0L)
        w.defer(id, 100L)
        // Server can reply before coroutine has recorded socket enqueue.
        w.note(id, 101L)
        assertFalse(w.pending(id))
        assertFalse(w.beginIfAllowed(id, 2099L, small = true))
        assertFalse(w.mayBegin(id, 2099L, small = true))
        assertFalse(w.mayBegin(id, 2099L, small = false))
        assertTrue(w.mayBegin("fresh" to "stable-id", 2099L, small = true))
        // Reconnecting does not reset explicit backpressure.
        w.clear()
        assertFalse(w.beginIfAllowed(id, 2099L, small = true))
        w.defer(id, 2090L) // duplicate does not stall the retry
        assertTrue(w.beginIfAllowed(id, 2350L, small = true))
        w.note(id, 2350L)
        w.defer(id, 2400L)
        assertFalse(w.expired(setOf(id), 6000L))
        assertFalse(w.beginIfAllowed(id, 6399L, small = false))
        assertTrue(w.beginIfAllowed(id, 6900L, small = false))
        w.forget(id) // authenticated late acceptance settles the same ID
        assertFalse(w.expired(emptySet(), 60_000L))
        assertTrue(w.beginIfAllowed(id, 6901L, small = true))
    }
    @Test fun onlyKnownTemporaryRejectionsAreRetriable() {
        for (reason in listOf("storage", "queue-full", "file-storage-full", "offline", "push-failed"))
            assertTrue(reason, retryableMessageRejection(reason))
        for (reason in listOf("unknown-account", "recipient-update-required", "bad-frame", "file-incomplete", ""))
            assertFalse(reason, retryableMessageRejection(reason))
    }
    @Test fun backoffCapsAndGroupSendCannotEraseIt() {
        val w = AcceptanceWatchdog()
        var now = 100L
        for (delay in listOf(2000L, 4000L, 8000L, 16000L, 32000L, 64000L, 128000L, 256000L, 300000L, 300000L)) {
            w.defer(id, now)
            w.forgetDeadline(id)
            assertFalse(w.beginIfAllowed(id, now + delay - 1, small = true))
            now += delay + delay / 8
            assertTrue(w.beginIfAllowed(id, now, small = true))
        }
        w.defer(id, now)
        assertFalse(w.expired(emptySet(), now))
        assertTrue(w.beginIfAllowed(id, now, small = true))
    }
    @Test fun rejectionAndPartialGroupDeliveryKeepHonestStatus() {
        val group = listOf("mine", "alice", "bob")
        var message = Message("stable-id", "g-x", true, "text", 1L, MsgStatus.SENDING)
        message = applyGroupAcceptance(message, "alice", group, "mine", delivered = true)
        org.junit.Assert.assertEquals(setOf("alice"), message.acceptedBy)
        org.junit.Assert.assertEquals(setOf("alice"), message.deliveredBy)
        org.junit.Assert.assertEquals(MsgStatus.SENDING, message.status)
        org.junit.Assert.assertEquals(RejectionAction.DEFER, outgoingRejectionAction(message.status, "queue-full"))
        org.junit.Assert.assertEquals(RejectionAction.FAIL, outgoingRejectionAction(message.status, "unknown-account"))
        message = applyGroupAcceptance(message, "bob", group, "mine", delivered = false)
        org.junit.Assert.assertEquals(MsgStatus.SENT, message.status)
        org.junit.Assert.assertEquals(RejectionAction.IGNORE, outgoingRejectionAction(message.status, "storage"))
        message = applyGroupAcceptance(message, "bob", group, "mine", delivered = true)
        org.junit.Assert.assertEquals(MsgStatus.DELIVERED, message.status)
        org.junit.Assert.assertEquals(message, applyGroupAcceptance(message, "alice", group, "mine", delivered = false))
        org.junit.Assert.assertEquals(RejectionAction.IGNORE, outgoingRejectionAction(message.status, "unknown-account"))
        org.junit.Assert.assertEquals(RejectionAction.IGNORE, outgoingRejectionAction(MsgStatus.FAILED, "storage"))
        org.junit.Assert.assertEquals(RejectionAction.IGNORE, outgoingRejectionAction(null, "storage"))
    }
    @Test fun chunkBackpressureResumesButCorruptOrIncompatibleFilesRemainFailures() {
        for (reason in listOf("network", "busy", "expired-or-unavailable", "storage", "file-storage-full"))
            assertTrue(reason, retryableChunkRejection(reason))
        for (reason in listOf("bad-file", "file-order", "file-conflict", "file-incomplete", "recipient-update-required"))
            assertFalse(reason, retryableChunkRejection(reason))
    }
    @Test fun partialAcceptanceAndStableIdPersistAcrossOfflineRestart() {
        val members = listOf("mine", "alice", "bob")
        val original = Message("stable-id", "g-x", true, "text", 1L, MsgStatus.SENDING)
        val partial = applyGroupAcceptance(original, "alice", members, "mine", delivered = true)
        val oldFailed = original.copy(id = "old-failure", status = MsgStatus.FAILED)
        val snapshot = AppState(messages = mapOf("g-x" to listOf(partial, oldFailed)),
            settings = Settings(serverUrl = "wss://example.test"))
        val restored = appStateFromJson(org.json.JSONObject(snapshot.toJson().toString()), "wss://default")
        org.junit.Assert.assertEquals(listOf(partial), restored.messages["g-x"]!!.filter(::isOutgoingPending))
        org.junit.Assert.assertEquals(setOf("alice"), restored.messages["g-x"]!!.first().acceptedBy)
        org.junit.Assert.assertEquals(setOf("alice"), restored.messages["g-x"]!!.first().deliveredBy)
        val afterRetry = applyGroupAcceptance(restored.messages["g-x"]!!.first(), "bob", members, "mine", delivered = false)
        org.junit.Assert.assertEquals(original.id, afterRetry.id)
        org.junit.Assert.assertEquals(MsgStatus.SENT, afterRetry.status)
        assertFalse(isOutgoingPending(afterRetry))
    }
}
