package app.bag.messenger.ui.chat

import org.junit.Assert.*
import org.junit.Test

class MediaPreviewPolicyTest {
    @Test fun acceptOnlyConcreteImageVideoMime() {
        assertEquals("image/jpeg", previewMediaMime(" IMAGE/JPEG "))
        assertEquals("video/mp4", previewMediaMime("video/mp4; test=value"))
        assertNull(previewMediaMime("image/svg+xml"))
        assertNull(previewMediaMime("image/*"))
        assertNull(previewMediaMime("application/pdf"))
        assertNull(previewMediaMime(null))
    }

    @Test fun preserveAnimatedImagesAndOriginalVideos() {
        assertTrue(editablePreviewMime("image/jpeg"))
        assertTrue(editablePreviewMime("image/png"))
        assertFalse(editablePreviewMime("image/gif"))
        assertFalse(editablePreviewMime("image/apng"))
        assertFalse(editablePreviewMime("video/mp4"))
    }

    @Test fun rotateAndCropKeepDeterministicGeometry() {
        assertEquals(0, normalizePreviewRotation(360))
        assertEquals(270, normalizePreviewRotation(-90))
        assertEquals(90, normalizePreviewRotation(450))
        assertEquals(800 to 800, previewCropSize(1200, 800, true))
        assertEquals(800 to 1200, previewCropSize(800, 1200, false))
    }
}
