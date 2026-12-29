package app.bag.messenger.ui.chat

/** Media picker dock geometry only. Values in dp, independent of Compose. */
internal data class MediaDockMetrics(
    val widthDp: Float,
    val itemWidthDp: Float,
    val requiresScroll: Boolean,
)

internal const val MEDIA_DOCK_MIN_TOUCH_DP = 48f
internal const val MEDIA_DOCK_INNER_PADDING_DP = 4f
internal const val MEDIA_DOCK_GAP_DP = 3f

/** At normal font scale the three tabs occupy a centered 244dp capsule.
 * Larger text expands the capsule while narrow split-screen windows scroll
 * rather than squeezing individual targets below 48dp. */
internal fun mediaDockMetrics(availableWidthDp: Float, fontScale: Float): MediaDockMetrics {
    val available = if (availableWidthDp.isFinite()) availableWidthDp.coerceAtLeast(0f) else 244f
    val scale = if (fontScale.isFinite()) fontScale.coerceIn(1f, 2.5f) else 1f
    val target = 244f * scale
    val width = minOf(available, target)
    val horizontalChrome = MEDIA_DOCK_INNER_PADDING_DP * 2 + MEDIA_DOCK_GAP_DP * 2
    val fitted = (width - horizontalChrome) / 3f
    // Keep the full Russian «Стикеры» label comfortable at 10sp, even
    // on narrow windows and with the system font enlarged. Scroll instead
    // of allowing a two-line label or narrowing the hit area.
    val minimumWidth = maxOf(MEDIA_DOCK_MIN_TOUCH_DP, 56f * scale)
    return MediaDockMetrics(width, maxOf(minimumWidth, fitted), fitted < minimumWidth)
}
