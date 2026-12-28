package app.bag.messenger.data

/** Time starts on the first successful socket write, not on every retry.
 * It never changes a message's delivery status, only asks the transport to reconnect. */
internal class AcceptanceWatchdog(private val timeoutMs: Long = 30_000L) {
    private val firstAttempt = HashMap<Pair<String, String>, Long>()
    @Synchronized fun note(message: Pair<String, String>, nowMs: Long) {
        firstAttempt.putIfAbsent(message, nowMs)
    }
    @Synchronized fun expired(stillPending: Set<Pair<String, String>>, nowMs: Long): Boolean {
        firstAttempt.keys.retainAll(stillPending)
        return firstAttempt.values.any { nowMs - it >= timeoutMs }
    }
    @Synchronized fun clear() { firstAttempt.clear() }
}
