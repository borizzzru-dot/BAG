package app.bag.messenger.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMediaTest {
    @Test fun photosStillUsePhotoEncoding() {
        assertEquals("photo", galleryAttachmentKind("image/jpeg"))
        assertEquals("photo", galleryAttachmentKind(" IMAGE/PNG "))
    }

    @Test fun videosUseOriginalFileProtocol() {
        assertEquals("file", galleryAttachmentKind("video/mp4"))
        assertEquals("file", galleryAttachmentKind("video/quicktime"))
        assertTrue(isVideoMime("VIDEO/MP4"))
        assertFalse(isVideoMime("image/png"))
    }

    @Test fun genericProvidersDoNotDecodeVideoAsPhoto() {
        assertEquals("file", galleryAttachmentKind(null))
        assertEquals("file", galleryAttachmentKind("application/octet-stream"))
        assertFalse(isVideoMime(null))
    }
}
