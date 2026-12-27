package app.bag.messenger

import app.bag.messenger.data.*
import app.bag.messenger.ui.status.otherStoryGroups
import app.bag.messenger.ui.status.storyDurationMs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryExtrasTest {
    private val me = Profile("Аня", "anya_1", "", "tok")
    private val now = System.currentTimeMillis()

    @Test fun commentsStatsReactionsAndRepostSurviveRoundTrip() {
        val s = AppState(
            profile = me,
            stories = listOf(
                Story("s1", "anya_1", "мой", 1, now - 1000),
                Story("s2", "bob_user", "репост", 0, now - 500, "AAAA", "cat_1", 1700000000000L),
            ),
            storyComments = listOf(StoryComment("c1", "s1", "anya_1", "bob_user", "Круто!", now), StoryComment("c2", "s2", "bob_user", "anya_1", "Согласна", now)),
            storyStats = mapOf("s1" to StoryStat(mapOf("bob_user" to 5L, "cat_1" to 7L), mapOf("bob_user" to "❤"))),
            storyMyReact = mapOf("s2" to "🔥"),
            storySeen = setOf("s2"),
            storyHidden = setOf("dan_1"),
            settings = Settings(serverUrl = "wss://x.test", storyViews = false),
        )
        val back = appStateFromJson(JSONObject(s.toJson().toString()), "wss://default")
        assertEquals(s, back)
        assertEquals("cat_1", back.stories[1].repostFrom)
        assertEquals(1700000000000L, back.stories[1].repostTime)
        assertEquals(false, back.settings.storyViews)
    }

    @Test fun oldSaveWithoutStoryExtrasLoadsWithDefaults() {
        val back = appStateFromJson(JSONObject(AppState(profile = me, settings = Settings(serverUrl = "wss://x.test")).toJson().toString()).apply {
            remove("scm"); remove("sst"); remove("smr"); remove("ssn"); remove("shd")
        }, "wss://default")
        assertTrue(back.storyComments.isEmpty() && back.storyStats.isEmpty() && back.storySeen.isEmpty() && back.storyHidden.isEmpty())
        assertTrue(back.settings.storyViews)
    }

    @Test fun unseenFirstHiddenAndExpiredExcluded() {
        val day = 24 * 3600_000L
        val s = AppState(
            profile = me,
            stories = listOf(
                Story("a1", "ann_1", "старое, просмотрено", 0, now - 10_000),
                Story("b1", "bob_user", "новое", 0, now - 20_000),
                Story("c1", "cat_1", "скрыт", 0, now - 5_000),
                Story("d1", "dan_1", "просрочено", 0, now - day - 1_000),
                Story("m1", "anya_1", "мой", 0, now),
            ),
            storySeen = setOf("a1"),
            storyHidden = setOf("cat_1"),
            settings = Settings(serverUrl = "wss://x.test"),
        )
        assertEquals(listOf("bob_user", "ann_1"), otherStoryGroups(s).map { it.first })
        assertEquals(listOf("cat_1"), otherStoryGroups(s, hidden = true).map { it.first })
    }

    @Test fun durationGrowsWithTextButIsBounded() {
        assertEquals(5000, storyDurationMs(""))
        assertTrue(storyDurationMs("x".repeat(100)) > 5000)
        assertEquals(12000, storyDurationMs("x".repeat(1000)))
    }
}
