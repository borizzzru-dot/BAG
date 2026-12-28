package app.bag.messenger.ui.chat

/** Camera finalization is asynchronous: only Ready permits a single explicit Send. */
internal enum class RoundVideoPhase { CAPTURING, FINISHING, READY, CANCELLED, SENT }
internal class RoundVideoTransaction {
    var phase = RoundVideoPhase.CAPTURING
        private set

    fun requestReview(): Boolean {
        if (phase != RoundVideoPhase.CAPTURING) return false
        phase = RoundVideoPhase.FINISHING
        return true
    }

    /** Auto limit and user stop both produce review, never send. A previous cancel wins. */
    fun finalized(valid: Boolean): Boolean {
        if (phase != RoundVideoPhase.CAPTURING && phase != RoundVideoPhase.FINISHING) return false
        phase = if (valid) RoundVideoPhase.READY else RoundVideoPhase.CANCELLED
        return valid
    }

    fun cancel(): Boolean {
        if (phase == RoundVideoPhase.SENT || phase == RoundVideoPhase.CANCELLED) return false
        phase = RoundVideoPhase.CANCELLED
        return true
    }

    fun claimSend(): Boolean {
        if (phase != RoundVideoPhase.READY) return false
        phase = RoundVideoPhase.SENT
        return true
    }
}

/** Sticky gesture: once moved left past threshold, moving back cannot turn cancellation into send. */
internal enum class RecordGesture { WAIT, CANCEL, LOCK }
internal fun recordGesture(dx: Float, dy: Float, threshold: Float): RecordGesture = when {
    dx < -threshold -> RecordGesture.CANCEL
    dy < -threshold * .8f -> RecordGesture.LOCK
    else -> RecordGesture.WAIT
}

/** DP math is independent of screen density and honors the actual measured chat viewport. */
internal fun roundVideoDiameter(width: Float, height: Float): Float {
    if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return 0f
    return minOf(320f, (width - 28f).coerceAtLeast(0f), (height - 40f).coerceAtLeast(0f))
}
