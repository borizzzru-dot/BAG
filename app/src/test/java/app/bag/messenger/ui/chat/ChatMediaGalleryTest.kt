package app.bag.messenger.ui.chat

import app.bag.messenger.data.Attachment
import app.bag.messenger.data.AppState
import app.bag.messenger.data.Settings
import app.bag.messenger.data.appStateFromJson
import app.bag.messenger.data.toJson
import org.junit.Assert.*
import org.junit.Test

class ChatMediaGalleryTest {
    @Test fun localGalleryIncludesOnlyPassivePhotoAndVideoCandidates() {
        assertTrue(galleryMediaCandidate(Attachment("photo", "picture.jpg", "image/jpeg")))
        assertTrue(galleryMediaCandidate(Attachment("file", "movie.mp4", "video/mp4")))
        assertFalse(galleryMediaCandidate(Attachment("file", "document.pdf", "application/pdf")))
        assertFalse(galleryMediaCandidate(Attachment("file", "installer.apk", "video/mp4")))
        assertFalse(galleryMediaCandidate(Attachment("photo", "location-map.png", "image/png")))
        assertFalse(galleryMediaCandidate(Attachment("photo", "bag-sticker_1.png", "image/png")))
        assertFalse(galleryMediaCandidate(Attachment("photo", "gif.gif", "image/gif")))
        assertFalse(galleryMediaCandidate(Attachment("vnote", "circle.mp4", "video/mp4")))
    }

    @Test fun oneMostlyVisibleVideoNearestViewportCenter() {
        assertEquals("middle", mostVisibleVideo(0, 600, listOf(
            VisibleVideoItem("clipped", -100, 150),
            VisibleVideoItem("upper", 0, 170),
            VisibleVideoItem("middle", 210, 180),
            VisibleVideoItem("lower", 440, 160)
        )))
        assertNull(mostVisibleVideo(0, 300, listOf(
            VisibleVideoItem("offscreen", 350, 120),
            VisibleVideoItem("partly-visible", 260, 100),
            VisibleVideoItem("invalid", 100, 0)
        )))
    }

    @Test fun disabledAutoplayPersistsAcrossRestart() {
        val server = "wss://example.invalid"
        val settings = Settings(serverUrl = server, inlineVideoAutoplay = false)
        val restored = appStateFromJson(AppState(settings = settings).toJson(), server)
        assertFalse(restored.settings.inlineVideoAutoplay)
    }

    @Test fun previewStrictlyLimitsInputBytesDurationAndDimensions() {
        assertTrue(InlineVideoMeta(null, 60_000, 120, 160).permitsPreview(1024))
        assertFalse(InlineVideoMeta(null, 60_000, 1920, 1080).permitsPreview(1024))
        assertFalse(InlineVideoMeta(null, 60_000, 0, 160).permitsPreview(1024))
        assertFalse(InlineVideoMeta(null, 130_000, 120, 160).permitsPreview(1024))
        assertFalse(InlineVideoMeta(null, 5_000, 120, 160).permitsPreview(INLINE_VIDEO_LIMIT_BYTES + 1))
        assertEquals("1:00", inlineVideoDuration(60_000))
    }
}
