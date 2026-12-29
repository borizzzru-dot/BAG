package app.bag.messenger.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedEmojiTest {
    @Test fun recognizesCompleteEmojiClustersOnly() {
        val cases = mapOf(
            "😀" to 1, "❤️" to 1, "👍🏽" to 1, "👨‍👩‍👧‍👦" to 1,
            "🇷🇺" to 1, "1️⃣" to 1, "⭐" to 1, "✨" to 1,
            "🤩❤️👋" to 3, " 👍🏽  🥳 " to 2, "©️" to 1,
            "abc" to 0, "Привет 😀" to 0, "123" to 0, "©" to 0,
            "😀😀😀😀" to 0, "😀\n😀" to 0, "😀‍" to 0, "🏻" to 0,
            "🇷" to 0, "❤︎" to 0, "  " to 0, "" to 0,
        )
        for ((text, expected) in cases) assertEquals("classification of $text", expected, animatedEmojiCount(text))
        LiveEmojis.forEach { assertEquals(it, 1, animatedEmojiCount(it)) }
    }

    @Test fun boundedOneShotBudgetPreventsReplayingVisibleRows() {
        val budget = EmojiMotionBudget(historyLimit = 4, chatLimit = 2)
        assertTrue(budget.begin("chat:1"))
        assertTrue(budget.begin("chat:2"))
        assertFalse(budget.begin("chat:3")) // cap concurrent effects, even if many rows compose at once
        assertFalse(budget.begin("chat:1"))
        assertTrue(budget.begin(null)) // independent, single picker glyph
        assertFalse(budget.begin(null))
        budget.end(null)
        assertTrue(budget.begin(null))
        budget.end(null)
        budget.end("chat:1")
        assertFalse(budget.begin("chat:3")) // a row skipped earlier does not replay on scroll
        assertTrue(budget.begin("chat:4"))
        budget.end("chat:4")
        budget.end("chat:2")
        assertTrue(budget.begin("chat:5"))
        budget.end("chat:5")
        assertTrue(budget.begin("chat:1")) // oldest entry evicted: strictly bounded memory
        budget.end("chat:1")
    }
}
