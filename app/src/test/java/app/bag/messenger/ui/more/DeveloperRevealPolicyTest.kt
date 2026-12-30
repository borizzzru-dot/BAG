package app.bag.messenger.ui.more

import org.junit.Assert.*
import org.junit.Test

class DeveloperRevealPolicyTest {
    @Test fun logoRevealsButtonOnlyOnTenthTap() {
        var count = 0
        for (i in 1..9) {
            count = nextDeveloperLogoTap(count)
            assertEquals(i, count)
            assertFalse(isDeveloperButtonVisible(count))
        }
        count = nextDeveloperLogoTap(count)
        assertEquals(10, count)
        assertTrue(isDeveloperButtonVisible(count))
    }

    @Test fun extraTapsKeepButtonVisibleAndCountBounded() {
        var count = DEVELOPER_LOGO_TAPS
        repeat(100) { count = nextDeveloperLogoTap(count) }
        assertEquals(DEVELOPER_LOGO_TAPS, count)
        assertTrue(isDeveloperButtonVisible(count))
        assertFalse(isDeveloperButtonVisible(0))
        assertEquals(1, nextDeveloperLogoTap(-100))
        assertEquals(DEVELOPER_LOGO_TAPS, nextDeveloperLogoTap(Int.MAX_VALUE))
    }
}
