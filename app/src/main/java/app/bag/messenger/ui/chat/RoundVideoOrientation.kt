package app.bag.messenger.ui.chat

import androidx.camera.core.MirrorMode

/**
 * Round video has a different policy from video calls: the MP4 must match
 * CameraX PreviewView, which mirrors the front lens and not the rear lens.
 * Use CameraX's encoder-side mirror mode, not a UI scaleX or a metadata flag.
 *
 * The WebRTC self/remote preview preferences are intentionally not used here:
 * changing a local call preview setting must not alter a saved message.
 */
internal fun roundVideoCaptureMirrorMode(frontFacing: Boolean): Int =
    if (frontFacing) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF
