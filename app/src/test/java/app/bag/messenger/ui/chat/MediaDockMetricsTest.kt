package app.bag.messenger.ui.chat

import org.junit.Assert.*
import org.junit.Test

class MediaDockMetricsTest {
    @Test fun phoneUsesCompactCenteredWidthWithoutReducingTouchTargets() {
        val media = mediaDockMetrics(391f, 1f)
        assertEquals(244f, media.widthDp, .001f)
        assertEquals((244f - 14f) / 3f, media.itemWidthDp, .001f)
        assertTrue(media.itemWidthDp >= 48f)
        assertFalse(media.requiresScroll)
        assertTrue(media.widthDp < 391f * .7f)
        assertEquals(48f, MEDIA_DOCK_MIN_TOUCH_DP, .001f)
    }

    @Test fun narrowPhoneStillFitsThreeSingleLineLabels() {
        val media = mediaDockMetrics(260f, 1f)
        assertEquals(244f, media.widthDp, .001f)
        assertTrue(media.itemWidthDp >= 56f)
        assertFalse(media.requiresScroll)
        val tiny = mediaDockMetrics(160f, 1f)
        assertEquals(160f, tiny.widthDp, .001f)
        assertEquals(56f, tiny.itemWidthDp, .001f)
        assertTrue(tiny.requiresScroll)
    }

    @Test fun largeTextExpandsDockOrUsesScrollingInsteadOfWrapping() {
        val roomy = mediaDockMetrics(500f, 1.5f)
        assertEquals(366f, roomy.widthDp, .001f)
        assertTrue(roomy.itemWidthDp >= 84f)
        assertFalse(roomy.requiresScroll)
        val small = mediaDockMetrics(270f, 2f)
        assertEquals(270f, small.widthDp, .001f)
        assertEquals(112f, small.itemWidthDp, .001f)
        assertTrue(small.requiresScroll)
    }

    @Test fun malformedMetricsRemainFiniteAndDoNotShrinkTouchTargets() {
        val media = mediaDockMetrics(Float.NaN, Float.NaN)
        assertTrue(media.widthDp.isFinite())
        assertTrue(media.itemWidthDp >= 48f)
        assertTrue(mediaDockMetrics(0f, 1f).requiresScroll)
    }
}
