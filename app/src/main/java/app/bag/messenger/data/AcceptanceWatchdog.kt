package app.bag.messenger.data

internal const val OUTBOX_TICK_MS = 2_000L
internal const val MESSAGE_ACCEPTANCE_TIMEOUT_MS = 8_000L
internal const val MESSAGE_ACCEPTANCE_RETRY_MS = 3_000L
internal const val LARGE_ACCEPTANCE_TIMEOUT_MS = 180_000L

/** A transient rejection is not a permanent failure. The server may already
 * have accepted the same stable ID for another device. Retain it in outbox. */
internal fun retryableMessageRejection(reason: String): Boolean = reason in setOf(
    "storage", "queue-full", "file-storage-full", "offline", "push-failed",
)

internal fun retryableChunkRejection(reason: String): Boolean =
    retryableMessageRejection(reason) || reason in setOf("network", "busy", "expired-or-unavailable")

internal fun isOutgoingPending(message: Message): Boolean =
    message.fromMe && message.status == MsgStatus.SENDING

internal enum class RejectionAction { IGNORE, DEFER, FAIL }

internal fun outgoingRejectionAction(status: MsgStatus?, reason: String): RejectionAction = when {
    status != MsgStatus.SENDING -> RejectionAction.IGNORE
    retryableMessageRejection(reason) -> RejectionAction.DEFER
    else -> RejectionAction.FAIL
}

/** Each group member has independent acceptance, and a genuine delivery ACK
 * also proves acceptance for that member. Never demote delivered messages. */
internal fun applyGroupAcceptance(message: Message, recipient: String, members: Collection<String>, me: String?, delivered: Boolean): Message {
    if (!message.fromMe || recipient !in members || recipient == me) return message
    val accepted = message.acceptedBy + recipient
    val receipts = if (delivered) message.deliveredBy + recipient else message.deliveredBy
    val peers = members.filter { it != me }
    val status = when {
        message.status == MsgStatus.DELIVERED || peers.all { it in receipts } -> MsgStatus.DELIVERED
        peers.all { it in accepted || it in receipts } -> MsgStatus.SENT
        else -> message.status
    }
    return message.copy(acceptedBy = accepted, deliveredBy = receipts, status = status)
}

/** A socket enqueue is not acceptance. Keep a monotonic first-send deadline
 * for the stable message id. A small envelope may retry once on the same
 * transport before reconnect; large uploads wait for their longer deadline. */
internal class AcceptanceWatchdog(
    private val timeoutMs: Long = MESSAGE_ACCEPTANCE_TIMEOUT_MS,
    private val retryMs: Long = MESSAGE_ACCEPTANCE_RETRY_MS,
) {
    private data class Attempt(val deadline: Long, val retryAt: Long, var retried: Boolean = false)
    private val deadlines = HashMap<Pair<String, String>, Attempt>()
    private data class Rejection(val retryAt: Long, val delayMs: Long)
    private val rejected = HashMap<Pair<String, String>, Rejection>()

    /** Explicit temporary backpressure must not cause reconnect storms. Retry
     * after 2, 4, 8, 16, 32, 64, 128, 256, then at most every 5 min.
     * Stable per-ID jitter spreads queue load without changing identity. */
    @Synchronized fun defer(message: Pair<String, String>, nowMs: Long) {
        deadlines.remove(message)
        val old = rejected[message]
        // Duplicate replies within the same backoff do not extend the delay.
        if (old != null && nowMs < old.retryAt) return
        val wait = minOf(300_000L, (old?.delayMs ?: 1_000L) * 2)
        val jitter = (message.hashCode().toLong() and 0xffffL) % (wait / 8 + 1)
        rejected[message] = Rejection(nowMs + wait + jitter, wait)
    }

    @Synchronized fun note(message: Pair<String, String>, nowMs: Long, limitMs: Long = timeoutMs) {
        if (nowMs < (rejected[message]?.retryAt ?: Long.MIN_VALUE)) return
        deadlines.putIfAbsent(message, Attempt(nowMs + limitMs, nowMs + retryMs))
    }
    @Synchronized fun pending(message: Pair<String, String>): Boolean = deadlines.containsKey(message)
    /** Cheap non-mutating check before reserving a bounded send slot. */
    @Synchronized fun mayBegin(message: Pair<String, String>, nowMs: Long, small: Boolean): Boolean {
        if (nowMs < (rejected[message]?.retryAt ?: Long.MIN_VALUE)) return false
        val attempt = deadlines[message] ?: return true
        return small && !attempt.retried && nowMs >= attempt.retryAt && nowMs < attempt.deadline
    }
    @Synchronized fun beginIfAllowed(message: Pair<String, String>, nowMs: Long, small: Boolean): Boolean {
        if (!mayBegin(message, nowMs, small)) return false
        deadlines[message]?.retried = true
        return true
    }
    @Synchronized fun forget(message: Pair<String, String>) {
        deadlines.remove(message)
        rejected.remove(message)
    }
    @Synchronized fun forgetDeadline(message: Pair<String, String>) { deadlines.remove(message) }
    @Synchronized fun expired(
        stillPending: Set<Pair<String, String>>, nowMs: Long,
        active: Set<Pair<String, String>> = emptySet(),
    ): Boolean {
        deadlines.keys.retainAll(stillPending)
        rejected.keys.retainAll(stillPending)
        return deadlines.any { (message, attempt) -> message !in active && nowMs >= attempt.deadline }
    }
    @Synchronized fun clear() { deadlines.clear() }
    /** A genuine network change may expedite deferred sends. A watchdog restart
     * or ordinary FCM wake cannot erase explicit server backpressure. */
    @Synchronized fun networkChanged() { rejected.clear() }
}
