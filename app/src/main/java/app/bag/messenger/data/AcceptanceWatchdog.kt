package app.bag.messenger.data

internal const val OUTBOX_TICK_MS = 2_000L
internal const val MESSAGE_ACCEPTANCE_TIMEOUT_MS = 8_000L
internal const val MESSAGE_ACCEPTANCE_RETRY_MS = 3_000L
internal const val LARGE_ACCEPTANCE_TIMEOUT_MS = 180_000L

/** A socket enqueue is not acceptance. Keep a monotonic first-send deadline
 * for the stable message id. A small envelope may retry once on the same
 * transport before reconnect; large uploads wait for their longer deadline. */
internal class AcceptanceWatchdog(
    private val timeoutMs: Long = MESSAGE_ACCEPTANCE_TIMEOUT_MS,
    private val retryMs: Long = MESSAGE_ACCEPTANCE_RETRY_MS,
) {
    private data class Attempt(val deadline: Long, val retryAt: Long, var retried: Boolean = false)
    private val deadlines = HashMap<Pair<String, String>, Attempt>()

    @Synchronized fun note(message: Pair<String, String>, nowMs: Long, limitMs: Long = timeoutMs) {
        deadlines.putIfAbsent(message, Attempt(nowMs + limitMs, nowMs + retryMs))
    }
    @Synchronized fun pending(message: Pair<String, String>): Boolean = deadlines.containsKey(message)
    @Synchronized fun beginIfAllowed(message: Pair<String, String>, nowMs: Long, small: Boolean): Boolean {
        val attempt = deadlines[message] ?: return true
        if (!small || attempt.retried || nowMs < attempt.retryAt || nowMs >= attempt.deadline) return false
        attempt.retried = true
        return true
    }
    @Synchronized fun forget(message: Pair<String, String>) { deadlines.remove(message) }
    @Synchronized fun expired(
        stillPending: Set<Pair<String, String>>, nowMs: Long,
        active: Set<Pair<String, String>> = emptySet(),
    ): Boolean {
        deadlines.keys.retainAll(stillPending)
        return deadlines.any { (message, attempt) -> message !in active && nowMs >= attempt.deadline }
    }
    @Synchronized fun clear() { deadlines.clear() }
}
