package app.bag.messenger.data

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Admit a bounded number of parked senders instead of dropping every attempt
 * above the active limit until the next maintenance tick. A permit release
 * wakes the oldest waiter. Overflow still lives in the encrypted outbox.
 */
internal class DispatchLane(parallelism: Int, waiting: Int) {
    private val admission = Semaphore(parallelism + waiting)
    private val workers = Semaphore(parallelism)

    suspend fun tryRun(block: suspend () -> Unit): Boolean {
        if (!admission.tryAcquire()) return false
        try {
            workers.withPermit { block() }
            return true
        } finally {
            admission.release()
        }
    }
}

/** One direct text sample in RAM only. No content, contact names or logs.
 * Durations are cumulative from the Send action. A receipt can arrive before
 * server acceptance. Do not substitute either for the other. */
internal data class SendTimes(
    val startedOnline: Boolean,
    val admitted: Long? = null,
    val saved: Long? = null,
    val queued: Long? = null,
    val accepted: Long? = null,
    val delivered: Long? = null,
    val attempts: Int = 0,
)

internal class SendTimer {
    private var sample: Pair<String, String>? = null
    private var start = 0L
    private var times: SendTimes? = null

    @Synchronized fun begin(peer: String, id: String, now: Long, online: Boolean) {
        sample = peer to id
        start = now
        times = SendTimes(online)
    }

    enum class Stage { ADMITTED, SAVED, QUEUED, ACCEPTED, DELIVERED }

    @Synchronized fun note(peer: String, id: String, stage: Stage, now: Long) {
        if (sample?.first != peer || sample?.second != id) return
        val t = times ?: return
        val ms = now - start
        if (ms < 0) return
        times = when (stage) {
            Stage.ADMITTED -> t.copy(admitted = t.admitted ?: ms, attempts = t.attempts + 1)
            Stage.SAVED -> t.copy(saved = t.saved ?: ms)
            Stage.QUEUED -> t.copy(queued = t.queued ?: ms)
            Stage.ACCEPTED -> t.copy(accepted = t.accepted ?: ms)
            Stage.DELIVERED -> t.copy(delivered = t.delivered ?: ms)
        }
    }

    @Synchronized fun read(now: Long): SendTimes? {
        if (now - start !in 0L..600_000L) clear()
        return times
    }

    @Synchronized fun clear() {
        sample = null
        times = null
    }
}
