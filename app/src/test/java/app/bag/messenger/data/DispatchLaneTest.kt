package app.bag.messenger.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DispatchLaneTest {
    @Test fun ninthSendWakesAsSoonAsOneOfEightFinishes() = runBlocking {
        val lane = DispatchLane(8, 24)
        val gates = List(8) { CompletableDeferred<Unit>() }
        val busy = gates.map { gate ->
            async(start = CoroutineStart.UNDISPATCHED) { lane.tryRun { gate.await() } }
        }
        val ninth = async(start = CoroutineStart.UNDISPATCHED) { lane.tryRun { } }
        assertFalse(ninth.isCompleted)
        gates.first().complete(Unit)
        // No watchdog tick, no polling.
        assertTrue(withTimeout(1000) { ninth.await() })
        gates.forEach { it.complete(Unit) }
        busy.forEach { assertTrue(it.await()) }
    }

    @Test fun backlogIsBoundedAndCancellationReleasesBothPermits() = runBlocking {
        val lane = DispatchLane(1, 1)
        val gate = CompletableDeferred<Unit>()
        val active = async(start = CoroutineStart.UNDISPATCHED) { lane.tryRun { gate.await() } }
        val parked = async(start = CoroutineStart.UNDISPATCHED) { lane.tryRun { fail("cancelled") } }
        assertFalse(lane.tryRun { fail("overflow") })
        parked.cancelAndJoin()
        val next = async(start = CoroutineStart.UNDISPATCHED) { lane.tryRun { } }
        active.cancelAndJoin()
        assertTrue(withTimeout(1000) { next.await() })
        assertTrue(lane.tryRun { })
    }

    @Test fun busyQueueRechecksBackoffOnHandoff() = runBlocking {
        val lane = DispatchLane(1, 1)
        val watchdog = AcceptanceWatchdog()
        val key = "peer" to "id"
        val gate = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { lane.tryRun { gate.await() } }
        assertTrue(watchdog.mayBegin(key, 0, true))
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            lane.tryRun { assertFalse(watchdog.beginIfAllowed(key, 10, true)) }
        }
        watchdog.defer(key, 1)
        gate.complete(Unit)
        assertTrue(first.await())
        assertTrue(second.await())
    }

    @Test fun noFalseAcceptanceAndNoPreviousSampleLeak() {
        val t = SendTimer()
        t.begin("peer","one",100,false)
        t.note("peer","one",SendTimer.Stage.ADMITTED,1100)
        t.note("peer","one",SendTimer.Stage.SAVED,1140)
        t.note("peer","one",SendTimer.Stage.QUEUED,1145)
        t.note("other","one",SendTimer.Stage.ACCEPTED,1155)
        t.note("peer","one",SendTimer.Stage.DELIVERED,1600)
        assertEquals(SendTimes(false,1000L,1040L,1045L,null,1500L,1), t.read(1600))
        t.note("peer","one",SendTimer.Stage.ACCEPTED,1610)
        t.note("peer","one",SendTimer.Stage.ACCEPTED,3010)
        assertEquals(1510L, t.read(3010)?.accepted)
        t.begin("peer","two",3020,true)
        t.note("peer","one",SendTimer.Stage.DELIVERED,3030)
        assertEquals(SendTimes(true), t.read(3030))
        assertNull(t.read(604000))
        t.begin("peer","three",605000,true)
        t.clear()
        assertNull(t.read(605001))
    }
}
