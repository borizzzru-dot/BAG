package app.bag.messenger.ui.chat

import app.bag.messenger.net.ConnState

/** Normal durable acceptance uses the existing per-message clock icon.
 * Connection issues remain visible; this never changes delivery status. */
internal fun outboxNotice(connection: ConnState, pending: Int): String? = if (pending <= 0) null else when (connection) {
    ConnState.OFFLINE -> "Нет связи с сервером · в очереди: $pending"
    ConnState.CONNECTING -> "Подключение к серверу · в очереди: $pending"
    ConnState.ONLINE -> null
}
