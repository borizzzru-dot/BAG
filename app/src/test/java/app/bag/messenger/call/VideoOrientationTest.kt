package app.bag.messenger.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOrientationTest {
    @Test fun defaultShowsEveryVideoWithoutMirror() {
        for (content in VideoContent.entries) {
            assertFalse(shouldMirrorPreview(content, mirrorSelf = false, mirrorRemote = false))
        }
    }

    @Test fun selfMirrorIsLimitedToFrontCameraPreview() {
        assertTrue(shouldMirrorPreview(localCameraContent(true), mirrorSelf = true, mirrorRemote = false))
        assertFalse(shouldMirrorPreview(localCameraContent(false), mirrorSelf = true, mirrorRemote = false))
        assertFalse(shouldMirrorPreview(remoteVideoContent(false), mirrorSelf = true, mirrorRemote = false))
    }

    @Test fun remoteMirrorDoesNotChangeLocalCameraOrSharedScreen() {
        assertTrue(shouldMirrorPreview(remoteVideoContent(false), mirrorSelf = false, mirrorRemote = true))
        assertFalse(shouldMirrorPreview(localCameraContent(true), mirrorSelf = false, mirrorRemote = true))
        assertFalse(shouldMirrorPreview(remoteVideoContent(true), mirrorSelf = false, mirrorRemote = true))
    }

    @Test fun bothPreferencesNeverReflectBackCameraOrSharedScreen() {
        assertTrue(shouldMirrorPreview(VideoContent.LOCAL_FRONT, true, true))
        assertTrue(shouldMirrorPreview(VideoContent.REMOTE_CAMERA, true, true))
        assertFalse(shouldMirrorPreview(VideoContent.LOCAL_BACK, true, true))
        assertFalse(shouldMirrorPreview(VideoContent.SCREEN_SHARE, true, true))
    }

    @Test fun contentIdentitySurvivesSwapRotationAndPictureInPicture() {
        val local = localCameraContent(true)
        val remote = remoteVideoContent(true)
        // Swapping windows must not swap their reflection policy.
        val before = listOf(remote, local).map { shouldMirrorPreview(it, true, true) }
        val swapped = listOf(local, remote).map { shouldMirrorPreview(it, true, true) }
        assertEquals(listOf(false, true), before)
        assertEquals(before.reversed(), swapped)
        // Picture-in-picture uses the remote content of the same call.
        assertFalse(shouldMirrorPreview(remote, true, true))
    }
}
