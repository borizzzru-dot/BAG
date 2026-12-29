package app.bag.messenger.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IncomingReceiptCommitTest {
    @Test fun persistOneCombinedSnapshotBeforeReceipt() = runBlocking {
        val events = mutableListOf<String>()
        val ok = commitIncomingReceipt(
            mark = { events += "mark" },
            persist = { events += "persist"; true },
            rollback = { events += "rollback" },
            receipt = { events += "receipt"; true },
        )
        assertTrue(ok)
        assertEquals(listOf("mark","persist","receipt"), events)
    }

    @Test fun failedPersistenceNeverEmitsReceiptAndAllowsReplay() = runBlocking {
        val events = mutableListOf<String>()
        val ok = commitIncomingReceipt(
            mark = { events += "mark" },
            persist = { events += "persist"; false },
            rollback = { events += "rollback" },
            receipt = { events += "receipt"; true },
        )
        assertFalse(ok)
        assertEquals(listOf("mark","persist","rollback"), events)
    }

    @Test fun failedReceiptKeepsDurablyCommittedIdForReplay() = runBlocking {
        val events = mutableListOf<String>()
        val ok = commitIncomingReceipt(
            mark = { events += "mark" },
            persist = { events += "persist"; true },
            rollback = { events += "rollback" },
            receipt = { events += "receipt"; false },
        )
        assertFalse(ok)
        assertEquals(listOf("mark","persist","receipt"), events)
    }
}
