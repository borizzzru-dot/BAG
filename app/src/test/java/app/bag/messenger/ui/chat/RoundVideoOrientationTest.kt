package app.bag.messenger.ui.chat

import androidx.camera.core.MirrorMode
import org.junit.Assert.assertEquals
import org.junit.Test

class RoundVideoOrientationTest {
    @Test fun frontRecordingUsesCameraXsPreviewMatchingMirrorMode() {
        assertEquals(MirrorMode.MIRROR_MODE_ON_FRONT_ONLY, roundVideoCaptureMirrorMode(true))
    }

    @Test fun rearCameraFallbackNeverMirrorsRecordedFrames() {
        assertEquals(MirrorMode.MIRROR_MODE_OFF, roundVideoCaptureMirrorMode(false))
    }
}
