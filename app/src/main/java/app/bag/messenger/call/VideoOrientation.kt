package app.bag.messenger.call

/**
 * Camera2Session in WebRTC already removes the Android camera's hardware preview
 * mirror and sensor rotation before exposing a VideoFrame. In particular, the
 * SurfaceTexture matrix is a texture-coordinate transform (it may include an
 * OpenGL Y-axis inversion), not an indication that the image is mirrored.
 *
 * Camera frames therefore go to the VideoSource untouched, for both local
 * previews and encoders. Reflection is a viewer-only presentation preference.
 * Never apply it to the source, a transmitted stream or a screen share.
 */
internal enum class VideoContent {
    LOCAL_FRONT, LOCAL_BACK, REMOTE_CAMERA, SCREEN_SHARE,
}

internal fun localCameraContent(frontFacing: Boolean): VideoContent =
    if (frontFacing) VideoContent.LOCAL_FRONT else VideoContent.LOCAL_BACK

internal fun remoteVideoContent(screenSharing: Boolean): VideoContent =
    if (screenSharing) VideoContent.SCREEN_SHARE else VideoContent.REMOTE_CAMERA

internal fun shouldMirrorPreview(
    content: VideoContent,
    mirrorSelf: Boolean,
    mirrorRemote: Boolean,
): Boolean = when (content) {
    VideoContent.LOCAL_FRONT -> mirrorSelf
    VideoContent.REMOTE_CAMERA -> mirrorRemote
    VideoContent.LOCAL_BACK, VideoContent.SCREEN_SHARE -> false
}
