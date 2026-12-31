package app.bag.messenger.ui.more

import org.junit.Assert.*
import org.junit.Test

class ProfileRowsTest {
    @Test fun gridAndListReachFooterWithAtMostOnePixelDifference() {
        for (rows in listOf(2, 4)) for (height in 0..2600) {
            val sizes = profileRowHeights(height, 136, 21, rows)
            assertTrue(sizes.min() >= 136)
            assertTrue(sizes.max() - sizes.min() <= 1)
            assertEquals(maxOf(height, 136 * rows + 21 * (rows - 1)), sizes.sum() + 21 * (rows - 1))
        }
    }

    @Test fun longBioAndLargeFontsCanScrollWithoutShrinkingTheTiles() {
        assertArrayEquals(intArrayOf(202, 202, 202, 202), profileRowHeights(-70, 202, 20, 4))
    }
}
