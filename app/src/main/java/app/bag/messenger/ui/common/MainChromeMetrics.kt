package app.bag.messenger.ui.common

internal const val MAIN_TOP_BAR_HEIGHT_DP = 52f
internal const val MAIN_GLASS_TOP_INSET_DP = 12f
internal const val MAIN_CHROME_PADDING_DP = 2f
internal const val MAIN_NAV_WIDTH_FRACTION = .90f
internal const val MAIN_NAV_HEIGHT_MULTIPLIER = 1.15f
internal const val MAIN_NAV_TAB_COUNT = 4
internal const val MIN_ACTION_TOUCH_DP = 48f

/** The lower capsule is 90% of the upper one, except where minimum touch size needs more room. */
internal fun mainNavigationWidth(
    availableDp: Float,
    glass: Boolean,
    innerPaddingDp: Float,
    gapDp: Float,
): Float {
    val available = availableDp.coerceAtLeast(0f)
    val upperWidth = (available - if (glass) 2f * MAIN_GLASS_TOP_INSET_DP else 0f).coerceAtLeast(0f)
    val minimum = MAIN_NAV_TAB_COUNT * MIN_ACTION_TOUCH_DP +
        2f * innerPaddingDp.coerceAtLeast(0f) + (MAIN_NAV_TAB_COUNT - 1) * gapDp.coerceAtLeast(0f)
    return maxOf(upperWidth * MAIN_NAV_WIDTH_FRACTION, minimum).coerceAtMost(available)
}

/** Match the compact search capsule, preserving the actual 48dp icon/touch minimum. */
internal fun mainChromeHeight(scaledHeightDp: Float, innerPaddingDp: Float): Float =
    maxOf(scaledHeightDp, MIN_ACTION_TOUCH_DP + 2f * innerPaddingDp.coerceAtLeast(0f))

/** Lower capsule is 15% thicker than the measured compact search capsule at every glass scale. */
internal fun mainNavigationBarHeight(topHeightDp: Float): Float =
    topHeightDp * MAIN_NAV_HEIGHT_MULTIPLIER

/** Preserve the full-height independent target while keeping existing capsule padding. */
internal fun mainNavigationItemHeight(navigationHeightDp: Float, innerPaddingDp: Float): Float =
    (navigationHeightDp - 2f * innerPaddingDp.coerceAtLeast(0f)).coerceAtLeast(MIN_ACTION_TOUCH_DP)

internal const val PROFILE_ACTION_GAP_DP = 8f
internal const val PROFILE_ACTION_HORIZONTAL_PADDING_DP = 7f
internal const val PROFILE_ACTION_ICON_DP = 19f
internal const val PROFILE_ACTION_ICON_GAP_DP = 6f

internal enum class ProfileActionLayout { THREE_COLUMNS, FULL_WIDTH_ROWS, FULL_WIDTH_COLUMNS }

/** Use actual measured text width, including the device's font scale and typeface. */
internal fun profileActionLayout(availableDp: Float, longestLabelDp: Float): ProfileActionLayout {
    val label = longestLabelDp.coerceAtLeast(0f)
    val padding = 2f * PROFILE_ACTION_HORIZONTAL_PADDING_DP
    val compactWidth = maxOf(MIN_ACTION_TOUCH_DP, label + padding)
    return when {
        (availableDp - 2f * PROFILE_ACTION_GAP_DP) / 3f >= compactWidth -> ProfileActionLayout.THREE_COLUMNS
        availableDp >= label + padding + PROFILE_ACTION_ICON_DP + PROFILE_ACTION_ICON_GAP_DP -> ProfileActionLayout.FULL_WIDTH_ROWS
        else -> ProfileActionLayout.FULL_WIDTH_COLUMNS
    }
}
