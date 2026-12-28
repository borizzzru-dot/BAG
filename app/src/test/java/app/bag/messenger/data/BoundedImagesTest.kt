package app.bag.messenger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoundedImagesTest {
    @Test fun smallImageNeedsNoScaling() {
        assertEquals(1, BoundedImages.sampleSize(192, 192, 256))
    }
    @Test fun largeImageGetsPowerOfTwoSampling() {
        assertEquals(8, BoundedImages.sampleSize(4000, 3000, 800))
        assertEquals(4, BoundedImages.sampleSize(1025, 800, 512))
    }
    @Test fun invalidAndOversizedImagesAreRejected() {
        assertNull(BoundedImages.sampleSize(-1, 100, 256))
        assertNull(BoundedImages.sampleSize(Int.MAX_VALUE, 1, 256))
        assertNull(BoundedImages.sampleSize(16000, 16000, 256))
        assertNull(BoundedImages.sampleSize(100, 100, 0))
    }
}
