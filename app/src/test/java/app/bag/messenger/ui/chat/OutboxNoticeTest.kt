package app.bag.messenger.ui.chat

import app.bag.messenger.net.ConnState
import org.junit.Assert.*
import org.junit.Test

class OutboxNoticeTest {
    @Test fun ordinaryPendingNeverShowsWaitingBanner() {
        assertNull(outboxNotice(ConnState.ONLINE, 1))
        assertNull(outboxNotice(ConnState.ONLINE, 100))
    }
    @Test fun actualConnectionProblemsRemainVisible() {
        assertEquals("Нет связи с сервером · в очереди: 3",outboxNotice(ConnState.OFFLINE,3))
        assertEquals("Подключение к серверу · в очереди: 3",outboxNotice(ConnState.CONNECTING,3))
        for(state in ConnState.entries) assertNull(outboxNotice(state,0))
    }
}
