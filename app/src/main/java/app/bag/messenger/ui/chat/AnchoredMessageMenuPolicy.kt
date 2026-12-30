package app.bag.messenger.ui.chat

import app.bag.messenger.data.Message
import app.bag.messenger.data.MsgStatus

internal enum class MessageMenuAction { REPLY, COPY, FORWARD, PIN, UNPIN, EDIT, REMIND, RETRY, REPORT_GIF, SELECT, DELETE }

internal fun messageMenuActions(
    message: Message,
    departed: Boolean,
    pinnedId: String?,
    attachmentAvailable: Boolean,
): List<MessageMenuAction> = buildList {
    val failed = message.status == MsgStatus.FAILED
    if (!departed) {
        if (message.fromMe && message.status in setOf(MsgStatus.SENDING, MsgStatus.FAILED)) add(MessageMenuAction.RETRY)
        if (!failed) add(MessageMenuAction.REPLY)
    }
    add(MessageMenuAction.COPY)
    if (!failed && attachmentAvailable) add(MessageMenuAction.FORWARD)
    if (!departed && !failed && message.status != MsgStatus.SENDING)
        add(if (pinnedId == message.id) MessageMenuAction.UNPIN else MessageMenuAction.PIN)
    if (!departed && canEditSelectedMessage(message)) add(MessageMenuAction.EDIT)
    if (!failed) add(MessageMenuAction.REMIND)
    if (!failed && message.att == null && KlipyReference.parse(message.text) != null) add(MessageMenuAction.REPORT_GIF)
    add(MessageMenuAction.SELECT)
    add(MessageMenuAction.DELETE)
}

internal fun messageMenuCanReact(message: Message, departed: Boolean): Boolean =
    !departed && message.status != MsgStatus.FAILED

internal data class MenuBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

internal enum class MenuSide { ABOVE, BELOW }

/** All dimensions are physical pixels, relative to the same chat host. */
internal data class AnchoredMenuSpace(
    val x: Int,
    val width: Int,
    val maxHeight: Int,
    val side: MenuSide,
    val topLimit: Int,
    val bottomLimit: Int,
    val anchorEdge: Int,
) {
    fun yForHeight(height: Int): Int {
        val h = height.coerceIn(0, maxHeight)
        val wanted = if (side == MenuSide.ABOVE) anchorEdge - h else anchorEdge
        return wanted.coerceIn(topLimit, (bottomLimit - h).coerceAtLeast(topLimit))
    }
}

/**
 * Prefer a complete adjacent menu. If neither side fits, use the whole safe
 * viewport rather than hiding the last actions in a tiny adjacent scroll area.
 * Overlap with the bubble is permitted in this case; never overlap the toolbar or composer.
 */
internal fun anchoredMenuSpace(
    viewport: MenuBounds,
    anchor: MenuBounds,
    mine: Boolean,
    desiredWidth: Int,
    desiredHeight: Int,
    margin: Int,
    gap: Int,
): AnchoredMenuSpace {
    val horizontalMargin = margin.coerceIn(0, viewport.width / 2)
    val verticalMargin = margin.coerceIn(0, viewport.height / 2)
    val left = viewport.left + horizontalMargin
    val right = viewport.right - horizontalMargin
    val top = viewport.top + verticalMargin
    val bottom = viewport.bottom - verticalMargin
    val width = desiredWidth.coerceIn(0, (right - left).coerceAtLeast(0))
    val x = (if (mine) anchor.right - width else anchor.left).coerceIn(left, (right - width).coerceAtLeast(left))
    val aboveEdge = (anchor.top - gap).coerceIn(top, bottom)
    val belowEdge = (anchor.bottom + gap).coerceIn(top, bottom)
    val above = aboveEdge - top
    val below = bottom - belowEdge
    val side = when {
        below >= desiredHeight -> MenuSide.BELOW
        above >= desiredHeight -> MenuSide.ABOVE
        above >= below -> MenuSide.ABOVE
        else -> MenuSide.BELOW
    }
    val available = if (side == MenuSide.ABOVE) above else below
    val fullHeight = (bottom - top).coerceAtLeast(0)
    val height = if (available >= desiredHeight) available else fullHeight
    return AnchoredMenuSpace(x, width, height, side, top, bottom,
        if (side == MenuSide.ABOVE) aboveEdge else belowEdge)
}

/** Menu sizing in dp. Use two columns only if both can accommodate scaled labels.
 * Reactions use a separate horizontally scrollable row. */
internal data class MessageMenuLayout(val width: Int, val columns: Int, val desiredHeight: Int)

internal fun messageMenuLayout(widthDp: Int, heightDp: Int, actions: Int, reactions: Boolean, fontScale: Float): MessageMenuLayout {
    val scale = fontScale.coerceAtLeast(1f)
    val row = maxOf(48, kotlin.math.ceil(40 * scale + 8).toInt())
    val overhead = 8 + if (reactions) 61 else 0
    val oneColumnHeight = actions * row + overhead
    val columns = if (heightDp < oneColumnHeight && widthDp >= (440 * scale).toInt()) 2 else 1
    val width = minOf(widthDp, ((if (columns == 2) 460 else 304) * scale).toInt()).coerceAtLeast(0)
    return MessageMenuLayout(width, columns, (actions + columns - 1) / columns * row + overhead)
}
/** If even the full viewport is too short, keep selection/deletion in the first
 * reachable row(s), and let the remainder of the list scroll naturally. */
internal fun visibleFirstMenuActions(actions: List<MessageMenuAction>, constrained: Boolean): List<MessageMenuAction> =
    if (!constrained) actions else actions.filter { it == MessageMenuAction.SELECT || it == MessageMenuAction.DELETE } +
        actions.filterNot { it == MessageMenuAction.SELECT || it == MessageMenuAction.DELETE }
