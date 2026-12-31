package app.bag.messenger.ui.call

import org.junit.Assert.*
import org.junit.Test

class VideoFitTest {
    @Test fun rotationOfPeerDoesNotCropOnPortraitPhone() {
        val wide = fitVideo(1280, 720, 1080, 2400)!!
        assertEquals(1f, wide.scaleX, 0f)
        assertEquals(607.5f, 2400f * wide.scaleY, .001f)
        val tall = fitVideo(720, 1280, 1080, 2400)!!
        assertEquals(1920f, 2400f * tall.scaleY, .001f)
        assertEquals(wide, fitVideo(1280, 720, 1080, 2400))
    }

    @Test fun normalImmersivePipAndThumbnailKeepEveryEdge() {
        val slots = listOf(1080 to 2100, 1080 to 2400, 2400 to 1080,
            320 to 180, 99 to 160, 144 to 90, 68 to 78, 480 to 480)
        for ((w, h) in slots) {
            for ((fw, fh) in listOf(1280 to 720, 720 to 1280, 640 to 480, 480 to 640, 1080 to 2400)) {
                val fit = fitVideo(fw, fh, w, h)!!
                val x = w * fit.scaleX
                val y = h * fit.scaleY
                assertTrue(x > 0f && y > 0f && x <= w && y <= h)
                assertTrue(x == w.toFloat() || y == h.toFloat())
                assertEquals(fw.toFloat() / fh, x / y, .00001f)
            }
        }
    }

    @Test fun waitForBothSizes() {
        assertNull(fitVideo(0, 720, 1080, 2400))
        assertNull(fitVideo(720, 1280, 0, 0))
        assertEquals(VideoFit(1f, 1f), fitVideo(1920, 1080, 320, 180))
    }
}
