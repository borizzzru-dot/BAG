package app.bag.messenger.ui.call

internal data class CallDisplayPolicy(
    val immersive: Boolean,
    val showChrome: Boolean,
    val showSelf: Boolean,
    val swap: Boolean,
)

/** Ringing, connecting, audio-only and unavailable remote video always retain controls. */
internal fun callDisplayPolicy(
    activeVideo: Boolean,
    remoteAvailable: Boolean,
    controlsRequested: Boolean,
    localAvailable: Boolean,
    showSelfPreference: Boolean,
    swapRequested: Boolean,
    modalOpen: Boolean = false,
): CallDisplayPolicy {
    val immersive = activeVideo && remoteAvailable && !controlsRequested && !modalOpen
    return CallDisplayPolicy(
        immersive = immersive,
        showChrome = !immersive,
        showSelf = localAvailable && (showSelfPreference || immersive),
        swap = !immersive && localAvailable && remoteAvailable && swapRequested,
    )
}
