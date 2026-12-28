package app.bag.messenger.ui.chat

import org.junit.Assert.*
import org.junit.Test

class RoundVideoTransactionTest {
    @Test fun releaseReviewsAndOnlyExplicitSendClaimsOnce() {
        val state = RoundVideoTransaction()
        assertFalse(state.claimSend())
        assertTrue(state.requestReview())
        assertEquals(RoundVideoPhase.FINISHING, state.phase)
        assertFalse(state.claimSend())
        assertTrue(state.finalized(true))
        assertEquals(RoundVideoPhase.READY, state.phase)
        assertTrue(state.claimSend())
        assertFalse(state.claimSend())
        assertFalse(state.cancel())
    }

    @Test fun cancellationWinsBeforeOrDuringCameraFinalize() {
        listOf(false, true).forEach { finishing ->
            val state = RoundVideoTransaction()
            if (finishing) assertTrue(state.requestReview())
            assertTrue(state.cancel())
            assertFalse(state.finalized(true))
            assertFalse(state.claimSend())
            assertEquals(RoundVideoPhase.CANCELLED, state.phase)
        }
    }

    @Test fun readyDraftCanBeCancelledAndAutoLimitNeverSends() {
        val state = RoundVideoTransaction()
        assertTrue(state.finalized(true))
        assertEquals(RoundVideoPhase.READY, state.phase)
        assertTrue(state.cancel())
        assertFalse(state.claimSend())
        assertFalse(state.finalized(true))
    }

    @Test fun invalidFinalizationCannotSend() {
        val state = RoundVideoTransaction()
        assertTrue(state.requestReview())
        assertFalse(state.finalized(false))
        assertEquals(RoundVideoPhase.CANCELLED, state.phase)
        assertFalse(state.claimSend())
    }

    @Test fun leftSwipeCancelsAndUpwardSwipeLocks() {
        assertEquals(RecordGesture.CANCEL, recordGesture(-100f, -100f, 90f))
        assertEquals(RecordGesture.LOCK, recordGesture(5f, -80f, 90f))
        assertEquals(RecordGesture.WAIT, recordGesture(5f, -30f, 90f))
    }

    @Test fun diameterFitsMeasuredViewportOnPortraitLandscapeAndTinyScreens() {
        assertEquals(320f, roundVideoDiameter(390f, 600f), 0f)
        assertEquals(140f, roundVideoDiameter(680f, 180f), 0f)
        assertEquals(20f, roundVideoDiameter(100f, 60f), 0f)
        assertEquals(0f, roundVideoDiameter(0f, 10f), 0f)
    }
}
