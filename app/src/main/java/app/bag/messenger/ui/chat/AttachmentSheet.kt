package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

internal const val ATTACHMENT_SHEET_INITIAL = .60f
internal const val ATTACHMENT_SHEET_FULL = 1f

/** One finite gesture maps to one anchor. Scrolling the attachment body never controls the sheet. */
internal fun attachmentSheetSnap(anchor: Float, dragY: Float, threshold: Float): Float =
    when {
        dragY <= -threshold -> ATTACHMENT_SHEET_FULL
        dragY >= threshold -> if (anchor >= ATTACHMENT_SHEET_FULL) ATTACHMENT_SHEET_INITIAL else 0f
        else -> anchor
    }

/**
 * Bottom-anchored window rather than an anchored ModalBottomSheet nested-scroll
 * consumer. Its handle owns only vertical resizing; grid/list flings are
 * ordinary independent scroll, eliminating the old competing-settle bounce.
 * Default portrait opens at 60%, expanded is 100% of usable screen; the IME
 * temporarily makes the sheet take the remaining area.
 */
@Composable
internal fun ExpandableAttachmentSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var anchor by remember { mutableStateOf(ATTACHMENT_SHEET_INITIAL) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    var entered by remember { mutableStateOf(false) }
    val dismissLatest by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) { entered = true }
    val enter by animateFloatAsState(if (entered) 0f else 1f, tween(250), label = "pickerEnter")
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val density = LocalDensity.current
        val imeOpen = WindowInsets.ime.getBottom(density) > 0
        // Full-screen Dialogs can report a smaller status-bar inset than the
        // notification shade's touch region near a display cutout. Keep the
        // attachment handle clear of both drawing and system gesture insets.
        BoxWithConstraints(Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Top))
            .imePadding()) {
            val available = maxHeight
            val fullForIme = imeOpen || available < 360.dp
            val availablePx = with(density) { available.toPx().coerceAtLeast(1f) }
            val threshold = with(density) { 54.dp.toPx() }
            val displayFraction by animateFloatAsState(
                if (fullForIme) 1f else dragFraction ?: anchor,
                if (dragFraction != null) snap() else tween(225),
                label = "pickerHeight",
            )
            val sheetHeight = available * displayFraction.coerceIn(0f, 1f)
            val anchorLatest by rememberUpdatedState(anchor)
            val fullLatest by rememberUpdatedState(fullForIme)
            if (sheetHeight < available) {
                Box(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().height(available - sheetHeight)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { dismissLatest() }
                        .semantics { contentDescription = tr("Закрыть вложения") },
                )
            }
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheetHeight)
                    .offset { IntOffset(0, (availablePx * enter).roundToInt()) },
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                    // Leave a small top margin before the actual 48dp handle.
                    // Its visible center must be below Android's shade gesture.
                    Spacer(Modifier.height(8.dp))
                    val expand = anchor < ATTACHMENT_SHEET_FULL
                    val handleAction = if (expand) tr("Развернуть панель до 100%") else tr("Свернуть панель до 60%")
                    Box(
                        Modifier.fillMaxWidth().height(48.dp)
                            .pointerInput(availablePx, threshold) {
                                var delta = 0f
                                var start = ATTACHMENT_SHEET_INITIAL
                                detectVerticalDragGestures(
                                    onDragStart = { delta = 0f; start = anchorLatest },
                                    onVerticalDrag = { change, dy ->
                                        change.consume()
                                        delta += dy
                                        if (!fullLatest) dragFraction = (start - delta / availablePx).coerceIn(.45f, 1f)
                                    },
                                    onDragCancel = { dragFraction = null; delta = 0f },
                                    onDragEnd = {
                                        val next = attachmentSheetSnap(start, delta, threshold)
                                        dragFraction = null
                                        delta = 0f
                                        if (next == 0f) dismissLatest() else anchor = next
                                    },
                                )
                            }.semantics {
                                contentDescription = handleAction
                                onClick(label = handleAction) { anchor = if (expand) 1f else .60f; true }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.width(40.dp).height(4.dp).background(
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f), CircleShape))
                    }
                    content()
                }
            }
        }
    }
}
