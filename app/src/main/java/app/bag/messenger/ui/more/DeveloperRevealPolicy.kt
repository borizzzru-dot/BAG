package app.bag.messenger.ui.more

/** UI discovery only; the server still authorizes every developer session. */
internal const val DEVELOPER_LOGO_TAPS = 10

internal fun nextDeveloperLogoTap(previous: Int): Int =
    (previous.coerceIn(0, DEVELOPER_LOGO_TAPS) + 1).coerceAtMost(DEVELOPER_LOGO_TAPS)

internal fun isDeveloperButtonVisible(logoTaps: Int): Boolean = logoTaps >= DEVELOPER_LOGO_TAPS
