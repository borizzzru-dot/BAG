package app.bag.messenger.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MainChromeMetricsTest {
    @Test fun bottomCapsuleIsTenPercentNarrowerThanUpperOne() {
        assertEquals((360f - 20f) * .9f, mainNavigationWidth(360f, true, 3f, 2f), .01f)
        assertEquals(360f * .9f, mainNavigationWidth(360f, false, 3f, 2f), .01f)
    }

    @Test fun fourTouchAreasWinOverPercentageOnVeryNarrowScreens() {
        val available = 225f
        val width = mainNavigationWidth(available, true, 3f, 2f)
        assertTrue(width <= available)
        assertTrue((width - 6f - 6f) / 4f >= MIN_ACTION_TOUCH_DP)
    }

    @Test fun heightMatchesUpperAtEveryGlassScale() {
        for (factor in listOf(.85f, 1f, 1.2f)) {
            val top = MAIN_TOP_BAR_HEIGHT_DP * factor
            val pad = 3f * factor
            assertEquals(top, mainNavigationItemHeight(top, pad) + pad * 2f, .01f)
            assertTrue(mainNavigationItemHeight(top, pad) >= MIN_ACTION_TOUCH_DP)
        }
    }

    @Test fun profileKeepsAllThreeAcrossOnStandardPhones() {
        assertEquals(ProfileActionLayout.THREE_COLUMNS, profileActionLayout(328f, 61f))
        assertEquals(ProfileActionLayout.THREE_COLUMNS, profileActionLayout(288f, 61f))
    }

    @Test fun profileAdaptsOnlyWhenActualMeasuredLabelCannotFit() {
        assertEquals(ProfileActionLayout.FULL_WIDTH_ROWS, profileActionLayout(260f, 82f))
        assertEquals(ProfileActionLayout.FULL_WIDTH_ROWS, profileActionLayout(288f, 125f))
        assertEquals(ProfileActionLayout.FULL_WIDTH_COLUMNS, profileActionLayout(152f, 127f))
    }
}
