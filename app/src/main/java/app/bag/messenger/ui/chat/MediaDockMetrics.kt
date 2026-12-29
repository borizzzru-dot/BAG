package app.bag.messenger.ui.chat

import app.bag.messenger.ui.common.MAIN_CHROME_PADDING_DP
import app.bag.messenger.ui.common.MAIN_TOP_BAR_HEIGHT_DP
import app.bag.messenger.ui.common.MIN_ACTION_TOUCH_DP
import app.bag.messenger.ui.common.mainNavigationBarHeight
import app.bag.messenger.ui.common.mainNavigationItemHeight
import app.bag.messenger.ui.common.mainNavigationWidth

/** Measured dock metrics shared with the main navigation capsule. */
internal data class MediaDockMetrics(
    val widthDp: Float,
    val itemWidthDp: Float,
    val heightDp: Float,
    val itemHeightDp: Float,
    val requiresScroll: Boolean,
)

internal const val MEDIA_DOCK_MIN_TOUCH_DP = MIN_ACTION_TOUCH_DP
internal const val MEDIA_DOCK_GAP_DP = 2f

/** Use the same lower navigation width and height in every palette. Large
 * fonts keep the full labels by scrolling on a narrow window, not wrapping. */
internal fun mediaDockMetrics(
    availableWidthDp: Float,
    fontScale: Float,
    glass: Boolean = false,
    navigationHeightDp: Float = mainNavigationBarHeight(MAIN_TOP_BAR_HEIGHT_DP),
    innerPaddingDp: Float = MAIN_CHROME_PADDING_DP,
): MediaDockMetrics {
    val available = if (availableWidthDp.isFinite()) availableWidthDp.coerceAtLeast(0f) else 360f
    val scale = if (fontScale.isFinite()) fontScale.coerceIn(1f, 2.5f) else 1f
    val padding = if (innerPaddingDp.isFinite()) innerPaddingDp.coerceAtLeast(0f) else MAIN_CHROME_PADDING_DP
    val height = if (navigationHeightDp.isFinite()) maxOf(navigationHeightDp, MIN_ACTION_TOUCH_DP + padding * 2f)
        else maxOf(mainNavigationBarHeight(MAIN_TOP_BAR_HEIGHT_DP), MIN_ACTION_TOUCH_DP + padding * 2f)
    val width = mainNavigationWidth(available, glass, padding, MEDIA_DOCK_GAP_DP)
    val fitted = (width - padding * 2f - MEDIA_DOCK_GAP_DP * 2f) / 3f
    val minimumWidth = maxOf(MEDIA_DOCK_MIN_TOUCH_DP, 56f * scale)
    return MediaDockMetrics(width, maxOf(minimumWidth, fitted), height,
        mainNavigationItemHeight(height, padding), fitted < minimumWidth)
}

/** The chat text capsule and round action have the same base height. Leave real
 * writing room, even on a split-screen window with an optional hands-free icon. */
internal data class ChatComposerMetrics(
    val heightDp: Float,
    val actionDp: Float,
    val gapDp: Float,
    val panelPaddingDp: Float,
    val textPaddingDp: Float,
    val compactTools: Boolean,
    val directLock: Boolean,
)

internal fun chatComposerMetrics(
    availableWidthDp: Float,
    navigationHeightDp: Float,
    fontScale: Float = 1f,
): ChatComposerMetrics {
    val width = if (availableWidthDp.isFinite()) availableWidthDp.coerceAtLeast(0f) else 360f
    val height = if (navigationHeightDp.isFinite()) navigationHeightDp.coerceAtLeast(MIN_ACTION_TOUCH_DP)
        else mainNavigationBarHeight(MAIN_TOP_BAR_HEIGHT_DP)
    // Keep a 44dp writing lane at ordinary and narrow sizes. The only
    // fallback is an explicit overflow menu containing the same actions.
    val scale = if (fontScale.isFinite()) fontScale.coerceIn(1f, 2.5f) else 1f
    val textMinimum = 44f * scale
    val comfortable = width >= height + 7f + 2f * 5f + 2f * 4f + 2f * MIN_ACTION_TOUCH_DP + textMinimum
    val gap = if (comfortable) 7f else 3f
    val panelPadding = if (comfortable) 5f else 2f
    val textPadding = if (comfortable) 4f else 2f
    val fixedChrome = gap + 2f * panelPadding + 2f * textPadding
    val compact = width < height + fixedChrome + 2f * MIN_ACTION_TOUCH_DP + textMinimum
    val directLock = !compact && width >= height + fixedChrome + 3f * MIN_ACTION_TOUCH_DP + textMinimum
    // At an extreme split width, preserve the touch minimum and text space
    // before the circular action's preferred visual diameter.
    val action = minOf(height, maxOf(MIN_ACTION_TOUCH_DP,
        width - fixedChrome - (if (compact) 1f else 2f) * MIN_ACTION_TOUCH_DP - textMinimum))
    return ChatComposerMetrics(height, action, gap, panelPadding, textPadding, compact, directLock)
}
