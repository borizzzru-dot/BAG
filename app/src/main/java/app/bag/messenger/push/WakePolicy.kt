package app.bag.messenger.push

/** FCM wake is only a hint; durable server delivery remains authoritative.
 * Elapsed time is monotonic, independent of wall-clock changes. One gate per
 * application process prevents delayed non-collapsed messages from repeatedly
 * tearing down a healthy TLS connection or defeating Signaling's backoff.
 * Calls have their own short lane and never wait behind ordinary msg wakes. */
internal enum class WakeConnection { OFFLINE, CONNECTING, ONLINE }
internal enum class WakeAction { IGNORE, NUDGE, RECONNECT }
internal data class WakePlan(
    val accepted: Boolean = false,
    val action: WakeAction = WakeAction.IGNORE,
    val startBackgroundService: Boolean = false,
    val temporaryCall: Boolean = false,
)

internal enum class CallWakeLeaseEnd { WAIT_FOR_CALL, PERSIST, STOP_SERVICE, DISCONNECT_AND_STOP }
internal fun endCallWakeLease(keepAlive: Boolean, foreground: Boolean, callActive: Boolean): CallWakeLeaseEnd = when {
    callActive -> CallWakeLeaseEnd.WAIT_FOR_CALL
    keepAlive -> CallWakeLeaseEnd.PERSIST
    foreground -> CallWakeLeaseEnd.STOP_SERVICE
    else -> CallWakeLeaseEnd.DISCONNECT_AND_STOP
}

internal class WakePolicy {
    private var lastMessage: Long? = null
    private var lastCall: Long? = null

    @Synchronized
    fun plan(
        now: Long,
        call: Boolean,
        connection: WakeConnection,
        foreground: Boolean,
        callActive: Boolean,
        keepAlive: Boolean,
        hasAccount: Boolean,
    ): WakePlan {
        if (!hasAccount) return WakePlan()
        if (!foreground && !keepAlive && !call && !callActive) return WakePlan()
        // A connected call/visible chat already uses the normal socket.
        // An offline call may expedite its existing retry but is not restarted.
        if ((foreground || callActive) && connection != WakeConnection.OFFLINE) return WakePlan()

        val last = if (call) lastCall else lastMessage
        val interval = if (call) CALL_WAKE_MS else MESSAGE_WAKE_MS
        if (last != null && (now < last || now - last < interval)) return WakePlan()
        if (call) lastCall = now else lastMessage = now

        val action = when (connection) {
            WakeConnection.OFFLINE -> WakeAction.NUDGE
            WakeConnection.CONNECTING -> WakeAction.IGNORE
            WakeConnection.ONLINE -> WakeAction.RECONNECT
        }
        return WakePlan(
            accepted = true,
            action = action,
            startBackgroundService = !foreground && !callActive && (keepAlive || call),
            temporaryCall = call && !keepAlive && !foreground && !callActive,
        )
    }

    companion object {
        const val MESSAGE_WAKE_MS = 20_000L
        const val CALL_WAKE_MS = 1_000L
        const val TEMPORARY_CALL_MS = 60_000L
    }
}
