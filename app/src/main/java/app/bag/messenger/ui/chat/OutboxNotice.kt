package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import app.bag.messenger.net.ConnState

/** Normal durable acceptance uses the existing per-message clock icon.
 * Connection issues remain visible; this never changes delivery status. */
internal fun outboxNotice(connection: ConnState, pending: Int): String? = if (pending <= 0) null else when (connection) {
    ConnState.OFFLINE -> tr("Нет связи с сервером · в очереди: ⟦1⟧", pending)
    ConnState.CONNECTING -> tr("Подключение к серверу · в очереди: ⟦1⟧", pending)
    ConnState.ONLINE -> null
}
