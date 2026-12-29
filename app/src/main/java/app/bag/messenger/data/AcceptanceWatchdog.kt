package app.bag.messenger.data

/** Time starts on the first successful socket write, not on every retry.
 * It never changes a message's delivery status, only asks the transport to reconnect. */
internal class AcceptanceWatchdog(private val timeoutMs: Long = 30_000L) {
    private val deadlines = HashMap<Pair<String, String>, Long>()
    @Synchronized fun note(message: Pair<String, String>, nowMs: Long, limitMs: Long = timeoutMs) {
        deadlines.putIfAbsent(message, nowMs + limitMs)
    }
    @Synchronized fun pending(message: Pair<String, String>): Boolean = deadlines.containsKey(message)
    @Synchronized fun forget(message: Pair<String, String>) { deadlines.remove(message) }
    @Synchronized fun expired(stillPending: Set<Pair<String, String>>, nowMs: Long): Boolean {
        deadlines.keys.retainAll(stillPending)
        return deadlines.values.any { nowMs >= it }
    }
    @Synchronized fun clear() { deadlines.clear() }
}
