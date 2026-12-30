package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Forward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bag.messenger.data.Message
import app.bag.messenger.data.MsgStatus
import app.bag.messenger.ui.theme.GlassTopAppBar

/** A stable snapshot of the exact message IDs the user chose to delete. */
internal data class DeleteSelection(val ids: Set<String>, val preferEveryone: Boolean = false)

internal fun toggleSelectedMessage(ids: Set<String>, id: String): Set<String> =
    if (id in ids) ids - id else ids + id

/** Resolve selection against current state, in chronological order, never by list positions. */
internal fun selectedMessages(messages: List<Message>, ids: Set<String>): List<Message> =
    messages.filter { it.id in ids }.sortedBy { it.time }

internal fun canDeleteSelectionForEveryone(messages: List<Message>, departed: Boolean): Boolean =
    !departed && messages.isNotEmpty() && messages.all {
        it.fromMe && (it.status == MsgStatus.SENT || it.status == MsgStatus.DELIVERED)
    }

internal fun canEditSelectedMessage(m: Message): Boolean =
    m.fromMe && (m.status == MsgStatus.SENT || m.status == MsgStatus.DELIVERED) &&
        m.text.isNotBlank() && app.bag.messenger.data.parseBagLocation(m.text) == null &&
        KlipyReference.parse(m.text) == null && (m.att == null || m.att.kind == "photo")

/**
 * Observe the Initial pass at the entire bubble, before nested photo, file,
 * poll and playback buttons. A short tap or scroll is not consumed; a stationary
 * long press opens the contextual menu and consumes the remainder, preventing the
 * child from launching its ordinary click action when the finger is lifted.
 */
@Composable
internal fun Modifier.messageLongPress(enabled: Boolean, onLongPress: () -> Unit): Modifier {
    val active by rememberUpdatedState(enabled)
    val longAction by rememberUpdatedState(onLongPress)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!active) return@awaitEachGesture
            val long = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                    if (!change.pressed || event.changes.count { it.pressed } != 1 ||
                        (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        return@withTimeoutOrNull false
                    }
                    // A child that already claimed a drag (e.g. a scrubber)
                    // must keep its normal gesture. Initial pass itself doesn't
                    // see Main-pass consumption until we deliberately observe it.
                    val final = awaitPointerEvent(PointerEventPass.Final)
                    val current = final.changes.firstOrNull { it.id == down.id }
                    if (current == null || (current.isConsumed &&
                        (current.position - down.position).getDistance() > 1f)) {
                        return@withTimeoutOrNull false
                    }
                }
                @Suppress("UNREACHABLE_CODE") false
            } == null
            if (long && active) {
                longAction()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }
}

@Composable
internal fun MessageSelectionBar(
    messages: List<Message>,
    departed: Boolean,
    pinnedId: String?,
    onClose: () -> Unit,
    onCopy: () -> Unit,
    onForward: () -> Unit,
    onDelete: () -> Unit,
    onReply: (Message) -> Unit,
    onEdit: (Message) -> Unit,
    onRetry: (Message) -> Unit,
    onPin: (Message) -> Unit,
    onRemind: (Message) -> Unit,
    onReact: (Message, String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val single = messages.singleOrNull()
    GlassTopAppBar(
        compact = true,
        navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, tr("Снять выделение")) } },
        title = {
            Text(messages.size.toString(), Modifier.semantics { contentDescription = tr("Выбрано: ⟦1⟧", messages.size) },
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        actions = {
            IconButton(onCopy, enabled = messages.isNotEmpty()) { Icon(Icons.Default.ContentCopy, tr("Копировать выбранные")) }
            IconButton(onForward, enabled = messages.isNotEmpty() && messages.none { it.status == MsgStatus.FAILED }) {
                Icon(Icons.Default.Forward, tr("Переслать выбранные"))
            }
            IconButton(onDelete, enabled = messages.isNotEmpty()) { Icon(Icons.Default.Delete, tr("Удалить выбранные")) }
            if (single != null) Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Действия с сообщением")) }
                DropdownMenu(menu, { menu = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    if (single.status != MsgStatus.FAILED && !departed) {
                        Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { emoji ->
                                TextButton({ menu = false; onReact(single, emoji) }, Modifier.size(42.dp), contentPadding = PaddingValues(0.dp)) { Text(emoji) }
                            }
                        }
                        DropdownMenuItem({ Text(tr("Ответить")) }, { menu = false; onReply(single) })
                        if (single.status != MsgStatus.SENDING && single.status != MsgStatus.FAILED)
                            DropdownMenuItem({ Text(if (pinnedId == single.id) tr("Открепить") else tr("Закрепить")) }, { menu = false; onPin(single) })
                        if (canEditSelectedMessage(single))
                            DropdownMenuItem({ Text(tr("Изменить")) }, { menu = false; onEdit(single) })
                    }
                    if (single.fromMe && single.status in setOf(MsgStatus.SENDING, MsgStatus.FAILED) && !departed) {
                        DropdownMenuItem({ Text(tr("Повторить отправку")) }, { menu = false; onRetry(single) })
                    }
                    if (single.status != MsgStatus.FAILED)
                        DropdownMenuItem({ Text(tr("Напомнить")) }, { menu = false; onRemind(single) })
                }
            }
        },
    )
}

@Composable
internal fun DeleteSelectedDialog(
    messages: List<Message>,
    departed: Boolean,
    preferEveryone: Boolean,
    onDismiss: () -> Unit,
    onDelete: (Boolean) -> Unit,
) {
    val canEveryone = canDeleteSelectionForEveryone(messages, departed)
    var everyone by remember(preferEveryone, canEveryone) { mutableStateOf(preferEveryone && canEveryone) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Удалить сообщения?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("Выбрано: ⟦1⟧. Это действие нельзя отменить.", messages.size))
                Row(Modifier.fillMaxWidth().selectable(!everyone, role = Role.RadioButton) { everyone = false }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(!everyone, onClick = null)
                    Text(tr("Только у меня"), Modifier.weight(1f))
                }
                if (canEveryone) Row(Modifier.fillMaxWidth().selectable(everyone, role = Role.RadioButton) { everyone = true }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(everyone, onClick = null)
                    Text(tr("У всех участников"), Modifier.weight(1f))
                }
                Text(if (everyone && canEveryone) tr("Будет отправлен запрос на удаление у собеседника.")
                    else tr("Копии сообщений на других устройствах не удаляются."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (!canEveryone) Text(tr("Удаление у всех доступно только для своих уже отправленных сообщений."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { onDelete(everyone && canEveryone) }, enabled = messages.isNotEmpty()) {
                Text(tr("Удалить"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("Отмена")) } },
    )
}
