package app.bag.messenger.ui.call

/** TextureView is the size of its slot. EglRenderer draws the whole rotated
 * frame; a centred transform undoes the slot's non-uniform scaling. */
internal data class VideoFit(val scaleX: Float, val scaleY: Float)

internal fun fitVideo(frameW: Int, frameH: Int, slotW: Int, slotH: Int): VideoFit? {
    if (frameW <= 0 || frameH <= 0 || slotW <= 0 || slotH <= 0) return null
    val ratio = frameW.toDouble() * slotH / (frameH.toDouble() * slotW)
    return if (ratio >= 1.0) VideoFit(1f, (1.0 / ratio).toFloat())
    else VideoFit(ratio.toFloat(), 1f)
}
