package app.bag.messenger.push

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MessageWakeGateTest {
    private fun MessageWakeGate.msg(now: Long, foreground: Boolean = false, active: Boolean = false) =
        admit(now, callWake = false, foreground = foreground, callActive = active)
    private fun MessageWakeGate.call(now: Long, foreground: Boolean = false, active: Boolean = false) =
        admit(now, callWake = true, foreground = foreground, callActive = active)

    @Test fun firstBackgroundWakeAndServerDelayedRetryProceedButBurstDoesNotResetBackoff() {
        val gate = MessageWakeGate()
        assertTrue(gate.msg(1000L))
        for (now in listOf(1001L, 1002L, 2000L, 999L, 1500L, 19_000L, 20_999L)) {
            assertFalse("Repeated/stale hint at $now", gate.msg(now))
        }
        // Ordinary wake fallback is due 30s after the prior durable attempt.
        assertTrue(gate.msg(31_000L))
        assertFalse(gate.msg(30_999L))
        assertTrue(gate.msg(51_000L))
    }

    @Test fun normalThenHighPreservesTheIndependentForegroundServiceWindow() {
        val gate = MessageWakeGate()
        val normal = gate.disposition(1000L, false, false, false, false)
        assertTrue(normal.runRecovery)
        assertFalse(normal.startForegroundService)
        val highDuplicate = gate.disposition(1001L, false, false, false, true)
        assertFalse(highDuplicate.runRecovery)
        assertTrue(highDuplicate.startForegroundService)
        val urgent = gate.disposition(1002L, true, false, false, true)
        assertTrue(urgent.runRecovery)
        assertTrue(urgent.startForegroundService)
    }

    @Test fun callsRemainIndependentAndNeverConsumeOrWaitForTheMessageLane() {
        val gate = MessageWakeGate()
        assertTrue(gate.msg(1000L))
        // FCM provides no call ID; do not accidentally merge separate calls.
        assertTrue(gate.call(1001L))
        assertTrue(gate.call(1001L))
        assertTrue(gate.call(999L))
        assertFalse(gate.msg(1002L))
        assertTrue(gate.msg(21_000L))
    }

    @Test fun foregroundAndActiveCallWakesPreserveExistingBehaviorAndDoNotConsumeIdleLane() {
        val gate = MessageWakeGate()
        assertTrue(gate.msg(1000L, foreground = true))
        assertTrue(gate.msg(1001L, foreground = true))
        assertTrue(gate.msg(1002L, active = true))
        assertTrue(gate.msg(1003L, active = true))
        assertTrue(gate.msg(1004L))
        assertFalse(gate.msg(1005L))
    }

    @Test fun lateForegroundOrCallStateChangePreventsForcedOnlineRestart() {
        assertTrue(canForceOnlineWakeRestart(true,false,false))
        assertFalse(canForceOnlineWakeRestart(true,true,false))
        assertFalse(canForceOnlineWakeRestart(true,false,true))
        assertFalse(canForceOnlineWakeRestart(false,false,false))
        assertFalse(canForceOnlineWakeRestart(false,true,true))
    }

    @Test fun ordinaryWakeNeverRestartsSocketDuringOutgoingDrainButCallRemainsUrgent() {
        assertFalse(canRestartWhileDraining(false,true))
        assertTrue(canRestartWhileDraining(false,false))
        assertTrue(canRestartWhileDraining(true,true))
        assertTrue(canRestartWhileDraining(true,false))
    }

    @Test fun simultaneousBackgroundHintsAreAdmittedOnlyOnce() {
        val gate = MessageWakeGate()
        val n = AtomicInteger()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val work = (1..32).map {
                pool.submit {
                    start.await()
                    if (gate.msg(1000L)) n.incrementAndGet()
                }
            }
            start.countDown()
            work.forEach { it.get() }
            assertEquals(1, n.get())
        } finally { pool.shutdownNow() }
    }
}
