package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Forward
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bag.messenger.ui.theme.LocalGlass
import kotlin.math.roundToInt

internal data class OpenMessageMenu(val id: String, val anchor: Rect)

private fun rectRelativeTo(rect: Rect, host: Rect): MenuBounds =
    MenuBounds((rect.left - host.left).roundToInt(), (rect.top - host.top).roundToInt(),
        (rect.right - host.left).roundToInt(), (rect.bottom - host.top).roundToInt())

private val menuReactions = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

/** A modal overlay within chat, clipped to the measured viewport (never system bars or composer). */
@Composable
internal fun AnchoredMessageMenu(
    anchor: Rect,
    viewport: Rect,
    host: Rect,
    mine: Boolean,
    actions: List<MessageMenuAction>,
    reactions: Boolean,
    onDismiss: () -> Unit,
    onAction: (MessageMenuAction) -> Unit,
    onReact: (String) -> Unit,
) {
    BackHandler { onDismiss() }
    val glass = LocalGlass.current != null
    val shape = RoundedCornerShape(22.dp)
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (glass) .96f else 1f)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (glass) .72f else .36f))
    val density = LocalDensity.current
    val viewportWidth = with(density) { viewport.width.toDp().value.toInt() - 16 }.coerceAtLeast(0)
    val viewportHeight = with(density) { viewport.height.toDp().value.toInt() - 16 }.coerceAtLeast(0)
    val sizing = messageMenuLayout(viewportWidth, viewportHeight, actions.size, reactions, density.fontScale)
    val crowded = sizing.desiredHeight > viewportHeight
    val orderedActions = visibleFirstMenuActions(actions, crowded)
    // On narrow screens or enlarged font settings the labels matter more than
    // duplicate decorative icons. Keep the labels untruncated and tappable.
    val showIcons = sizing.width / sizing.columns >= 180 * density.fontScale
    Box(Modifier.fillMaxSize()) {
        // Dim everything except the exact tapped bubble; the scrim consumes
        // all input outside the panel (including toolbar and composer).
        Box(Modifier.matchParentSize().drawBehind {
            val l = (maxOf(anchor.left, viewport.left) - host.left).coerceIn(0f, size.width)
            val t = (maxOf(anchor.top, viewport.top) - host.top).coerceIn(0f, size.height)
            val r = (minOf(anchor.right, viewport.right) - host.left).coerceIn(l, size.width)
            val b = (minOf(anchor.bottom, viewport.bottom) - host.top).coerceIn(t, size.height)
            val dim = Color.Black.copy(alpha = .34f)
            drawRect(dim, size = Size(size.width, t))
            drawRect(dim, topLeft = Offset(0f, b), size = Size(size.width, size.height - b))
            drawRect(dim, topLeft = Offset(0f, t), size = Size(l, b - t))
            drawRect(dim, topLeft = Offset(r, t), size = Size(size.width - r, b - t))
        }.clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = onDismiss)
            .semantics { contentDescription = tr("Закрыть меню сообщения") })
        // Measure content under the available space, then choose its precise
        // y-position. A short viewport scrolls the menu itself, not the chat.
        Layout(content = {
            Column(
                Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Final).changes.forEach { if (!it.isConsumed) it.consume() }
                    }
                }.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (reactions && !crowded) MenuReactionRow(fill, border, onReact)
                Surface(shape = shape, color = fill, border = border, shadowElevation = 8.dp) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        for (row in orderedActions.chunked(sizing.columns)) {
                            Row(Modifier.fillMaxWidth()) {
                                for (action in row) {
                                    val (label, icon) = messageMenuPresentation(action)
                                    val color = if (action == MessageMenuAction.DELETE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                    Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) { onAction(action) }
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (showIcons) Icon(icon, null, Modifier.size(22.dp), tint = color)
                                        Text(label, Modifier.weight(1f), color = color, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                if (row.size < sizing.columns) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                // Very short split-screen/landscape viewports cannot show every
                // row at once. Selection and deletion are first; reactions stay
                // reachable by the same scroll instead of stealing their space.
                if (reactions && crowded) MenuReactionRow(fill, border, onReact)
            }
        }, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
            val requestedViewport = rectRelativeTo(viewport, host)
            val usable = MenuBounds(requestedViewport.left.coerceIn(0, constraints.maxWidth),
                requestedViewport.top.coerceIn(0, constraints.maxHeight),
                requestedViewport.right.coerceIn(0, constraints.maxWidth),
                requestedViewport.bottom.coerceIn(0, constraints.maxHeight))
            val target = rectRelativeTo(anchor, host)
            val plan = anchoredMenuSpace(usable, target, mine, sizing.width.dp.roundToPx(), sizing.desiredHeight.dp.roundToPx(),
                8.dp.roundToPx(), 7.dp.roundToPx())
            val item = measurables.single().measure(Constraints(minWidth = plan.width, maxWidth = plan.width, maxHeight = plan.maxHeight))
            layout(constraints.maxWidth, constraints.maxHeight) {
                item.place(plan.x, plan.yForHeight(item.height))
            }
        }
    }
}

@Composable
private fun MenuReactionRow(fill: Color, border: BorderStroke, onReact: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(32.dp), color = fill, border = border, shadowElevation = 5.dp) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            menuReactions.forEach { e ->
                IconButton({ onReact(e) }, modifier = Modifier.size(48.dp)) {
                    Text(e, fontSize = 23.sp, modifier = Modifier.semantics { contentDescription = tr("Реакция ⟦1⟧", e) })
                }
            }
        }
    }
}

private fun messageMenuPresentation(action: MessageMenuAction): Pair<String, ImageVector> = when (action) {
    MessageMenuAction.REPLY -> tr("Ответить") to Icons.Default.Reply
    MessageMenuAction.COPY -> tr("Копировать") to Icons.Default.ContentCopy
    MessageMenuAction.FORWARD -> tr("Переслать") to Icons.Default.Forward
    MessageMenuAction.PIN -> tr("Закрепить") to Icons.Default.PushPin
    MessageMenuAction.UNPIN -> tr("Открепить") to Icons.Default.PushPin
    MessageMenuAction.EDIT -> tr("Изменить") to Icons.Default.Edit
    MessageMenuAction.REMIND -> tr("Напомнить") to Icons.Default.Schedule
    MessageMenuAction.RETRY -> tr("Повторить отправку") to Icons.Default.Refresh
    MessageMenuAction.REPORT_GIF -> tr("Пожаловаться на GIF") to Icons.Default.Flag
    MessageMenuAction.SELECT -> tr("Выбрать") to Icons.Default.CheckBox
    MessageMenuAction.DELETE -> tr("Удалить") to Icons.Default.Delete
}
