package app.bag.messenger.ui.chat

import app.bag.messenger.ui.common.MAIN_CHROME_PADDING_DP
import app.bag.messenger.ui.common.MAIN_TOP_BAR_HEIGHT_DP
import app.bag.messenger.ui.common.mainChromeHeight
import app.bag.messenger.ui.common.mainNavigationBarHeight
import app.bag.messenger.ui.common.mainNavigationWidth
import org.junit.Assert.*
import org.junit.Test

class MediaDockMetricsTest {
    @Test fun normalPhoneMatchesMainDockWidthAndHeightInBothThemeFamilies() {
        for (glass in listOf(false, true)) {
            val media = mediaDockMetrics(391f, 1f, glass)
            val main = mainNavigationWidth(391f, glass, 2f, 2f)
            assertEquals(main, media.widthDp, .001f)
            assertEquals((main - 8f) / 3f, media.itemWidthDp, .001f)
            assertEquals(59.8f, media.heightDp, .001f)
            assertEquals(55.8f, media.itemHeightDp, .001f)
            assertTrue(media.itemWidthDp >= 48f)
            assertFalse(media.requiresScroll)
        }
    }

    @Test fun narrowPhoneStillFitsThreeSingleLineLabels() {
        val media = mediaDockMetrics(260f, 1f)
        assertEquals(234f, media.widthDp, .001f)
        assertTrue(media.itemWidthDp >= 56f)
        assertFalse(media.requiresScroll)
        val tiny = mediaDockMetrics(160f, 1f)
        assertEquals(160f, tiny.widthDp, .001f)
        assertEquals(56f, tiny.itemWidthDp, .001f)
        assertTrue(tiny.requiresScroll)
    }

    @Test fun largeTextKeepsWholeLabelsOrUsesScrollingInsteadOfWrapping() {
        val roomy = mediaDockMetrics(500f, 1.5f)
        assertEquals(450f, roomy.widthDp, .001f)
        assertTrue(roomy.itemWidthDp >= 84f)
        assertFalse(roomy.requiresScroll)
        val small = mediaDockMetrics(270f, 2f)
        assertEquals(243f, small.widthDp, .001f)
        assertEquals(112f, small.itemWidthDp, .001f)
        assertTrue(small.requiresScroll)
    }

    @Test fun scaledGlassComposerMatchesTopWhileMediaMatchesTallerNavigation() {
        for (scale in listOf(.85f, 1f, 1.2f)) {
            val padding = MAIN_CHROME_PADDING_DP * scale
            val top = mainChromeHeight(MAIN_TOP_BAR_HEIGHT_DP * scale, padding)
            val bottom = mainNavigationBarHeight(top)
            val media = mediaDockMetrics(391f, 1f, true, bottom, padding)
            val composer = chatComposerMetrics(371f, top)
            assertEquals(bottom, media.heightDp, .001f)
            assertEquals(bottom, media.itemHeightDp + 2f * padding, .001f)
            assertEquals(top, composer.heightDp, .001f)
            assertEquals(top, composer.actionDp, .001f)
            assertTrue(composer.heightDp < media.heightDp)
            assertTrue(media.itemHeightDp >= 48f)
        }
    }

    @Test fun composerKeepsSeparateControlsAndTypingSpaceOnOrdinaryWidths() {
        val normal = chatComposerMetrics(371f, 52f)
        assertFalse(normal.compactTools)
        assertTrue(normal.directLock)
        assertEquals(52f, normal.heightDp, .001f)
        assertEquals(52f, normal.actionDp, .001f)
        assertEquals(7f, normal.gapDp, .001f)
        val narrow = chatComposerMetrics(240f, 52f)
        assertFalse(narrow.compactTools)
        assertFalse(narrow.directLock)
        assertEquals(52f, narrow.actionDp, .001f)
    }

    @Test fun extremeNarrowOrLargeFontUsesActionMenuBeforeCrushingTheDraft() {
        val narrow = chatComposerMetrics(180f, 52f)
        assertTrue(narrow.compactTools)
        assertFalse(narrow.directLock)
        assertEquals(52f, narrow.actionDp, .001f)
        val largeFont = chatComposerMetrics(230f, 52f, 2f)
        assertTrue(largeFont.compactTools)
        assertFalse(largeFont.directLock)
        assertTrue(largeFont.actionDp >= 48f)
        assertTrue(230f - largeFont.actionDp - largeFont.gapDp -
            2f * largeFont.panelPaddingDp - 2f * largeFont.textPaddingDp - 48f >= 88f)
        val extreme = chatComposerMetrics(150f, 52f)
        assertTrue(extreme.compactTools)
        assertEquals(48f, extreme.actionDp, .001f)
    }

    @Test fun malformedMetricsRemainFiniteAndDoNotShrinkTouchTargets() {
        val media = mediaDockMetrics(Float.NaN, Float.NaN)
        assertTrue(media.widthDp.isFinite())
        assertTrue(media.itemWidthDp >= 48f)
        assertTrue(mediaDockMetrics(0f, 1f).requiresScroll)
        assertEquals(MAIN_TOP_BAR_HEIGHT_DP, chatComposerMetrics(Float.NaN, Float.NaN).actionDp, .001f)
    }
}
