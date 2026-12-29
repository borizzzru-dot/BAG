package app.bag.messenger.push

/** A content-free msg wake is a hint to fetch the authoritative durable queue.
 * First eligible stale recovery is prompt; repeated delayed/out-of-order hints
 * cannot reset the client's reconnect/backoff or fallback timer. A delivered
 * HIGH hint retains its independent OS foreground-service launch opportunity.
 * Use elapsedRealtime, never wall-clock time. No call wake consumes this lane. */
internal data class WakeDisposition(val runRecovery: Boolean, val startForegroundService: Boolean)

internal class MessageWakeGate(private val intervalMs: Long = 20_000L) {
    private var lastBackgroundMessage: Long? = null

    fun disposition(now: Long, callWake: Boolean, foreground: Boolean, callActive: Boolean, highPriority: Boolean): WakeDisposition =
        WakeDisposition(admit(now, callWake, foreground, callActive), highPriority)

    @Synchronized
    fun admit(now: Long, callWake: Boolean, foreground: Boolean, callActive: Boolean): Boolean {
        // Keep foreground and active-call behavior unchanged. Urgent calls
        // always get their own immediate recovery path; the payload has no call
        // ID with which to distinguish separate simultaneous callers.
        if (callWake || foreground || callActive) return true
        val last = lastBackgroundMessage
        if (last != null && (now < last || now - last < intervalMs)) return false
        lastBackgroundMessage = now
        return true
    }
}

/** Arrival and execution both need to be background/idle: a call or Activity
 * can appear between the Firebase callback thread and the main coroutine. */
internal fun canForceOnlineWakeRestart(
    backgroundIdleAtArrival: Boolean,
    foregroundNow: Boolean,
    callActiveNow: Boolean,
): Boolean = backgroundIdleAtArrival && !foregroundNow && !callActiveNow

/** Ordinary hints must not create a second transport while an existing socket
 * drains queued sends. Calls keep the old urgent behavior: their durable offer
 * expires in 45s, unlike ordinary messages. Never call this during an active call. */
internal fun canRestartWhileDraining(callWake: Boolean, outboundQueued: Boolean): Boolean =
    callWake || !outboundQueued
