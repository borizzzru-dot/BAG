package app.bag.messenger.push

import org.junit.Assert.*
import org.junit.Test

class WakePolicyTest {
    private fun WakePolicy.msg(
        now: Long, state: WakeConnection = WakeConnection.ONLINE,
        foreground: Boolean = false, active: Boolean = false,
        keepAlive: Boolean = true, account: Boolean = true,
    ) = plan(now,false,state,foreground,active,keepAlive,account)

    private fun WakePolicy.call(
        now: Long, state: WakeConnection = WakeConnection.ONLINE,
        foreground: Boolean = false, active: Boolean = false,
        keepAlive: Boolean = true,
    ) = plan(now,true,state,foreground,active,keepAlive,true)

    @Test fun firstStaleWakeRecoversImmediatelyButBurstDoesNotReopenSocket() {
        val gate = WakePolicy()
        val first = gate.msg(1_000L)
        assertEquals(WakeAction.RECONNECT,first.action)
        assertTrue(first.startBackgroundService)
        for (t in listOf(1001L,1200L,1100L,10_000L,20_999L,900L)) {
            val p = gate.msg(t)
            assertFalse(p.accepted)
            assertFalse(p.startBackgroundService)
        }
        assertEquals(WakeAction.RECONNECT,gate.msg(21_000L).action)
    }

    @Test fun offlineWakeNudgesOnceAndDoesNotOverrideBackoffOrInFlightHandshake() {
        val gate=WakePolicy()
        assertEquals(WakeAction.NUDGE,gate.msg(100L,WakeConnection.OFFLINE).action)
        assertFalse(gate.msg(200L,WakeConnection.OFFLINE).accepted)
        assertFalse(gate.msg(500L,WakeConnection.CONNECTING).accepted)
        val fresh=WakePolicy().msg(100L,WakeConnection.CONNECTING)
        assertTrue(fresh.accepted)
        assertEquals(WakeAction.IGNORE,fresh.action)
        assertTrue(fresh.startBackgroundService)
        // Server's delayed durable wake (30 seconds after first) is not blocked.
        assertEquals(WakeAction.NUDGE,gate.msg(30_100L,WakeConnection.OFFLINE).action)
    }

    @Test fun incomingCallIsUrgentEvenImmediatelyAfterMessageButDuplicateCallsAreBounded() {
        val gate=WakePolicy()
        assertEquals(WakeAction.RECONNECT,gate.msg(100L).action)
        assertEquals(WakeAction.RECONNECT,gate.call(101L).action)
        assertFalse(gate.call(102L).accepted)
        assertFalse(gate.call(99L).accepted)
        assertEquals(WakeAction.NUDGE,gate.call(1101L,WakeConnection.OFFLINE).action)
        assertFalse(gate.msg(1102L).accepted)
    }

    @Test fun foregroundAndEstablishedCallNeverForceAReconnect() {
        val gate=WakePolicy()
        assertFalse(gate.msg(100L,foreground=true).accepted)
        assertFalse(gate.call(110L,foreground=true).accepted)
        assertFalse(gate.msg(120L,active=true).accepted)
        assertFalse(gate.call(130L,active=true).accepted)
        val offlineActive=gate.call(140L,WakeConnection.OFFLINE,active=true)
        assertEquals(WakeAction.NUDGE,offlineActive.action)
        assertFalse(offlineActive.startBackgroundService)
        val visible=gate.msg(150L,WakeConnection.OFFLINE,foreground=true)
        assertEquals(WakeAction.NUDGE,visible.action)
        assertFalse(visible.startBackgroundService)
    }

    @Test fun keepAliveOffHonorsBackgroundMessageSettingButCallGetsTemporaryWake() {
        val gate=WakePolicy()
        assertFalse(gate.msg(100L,WakeConnection.OFFLINE,keepAlive=false).accepted)
        assertFalse(gate.msg(200L,WakeConnection.ONLINE,keepAlive=false).accepted)
        assertFalse(gate.msg(300L,account=false).accepted)
        val call=gate.call(400L,WakeConnection.OFFLINE,keepAlive=false)
        assertEquals(WakeAction.NUDGE,call.action)
        assertTrue(call.startBackgroundService)
        assertTrue(call.temporaryCall)
        val fg=gate.msg(500L,WakeConnection.OFFLINE,foreground=true,keepAlive=false)
        assertEquals(WakeAction.NUDGE,fg.action)
        assertFalse(fg.startBackgroundService)
    }

    @Test fun temporaryCallLeaseNeverDisconnectsActiveCallOrForegroundSocket() {
        assertEquals(CallWakeLeaseEnd.WAIT_FOR_CALL,endCallWakeLease(false,false,true))
        assertEquals(CallWakeLeaseEnd.PERSIST,endCallWakeLease(true,false,false))
        assertEquals(CallWakeLeaseEnd.STOP_SERVICE,endCallWakeLease(false,true,false))
        assertEquals(CallWakeLeaseEnd.DISCONNECT_AND_STOP,endCallWakeLease(false,false,false))
    }
}
