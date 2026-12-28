package app.bag.messenger

import app.bag.messenger.data.Story
import app.bag.messenger.ui.status.StoryDeck
import app.bag.messenger.ui.status.activeStories
import app.bag.messenger.ui.status.cursor
import app.bag.messenger.ui.status.STORY_LIFETIME_MS
import org.junit.Assert.*
import org.junit.Test

class StoryPlaybackTest {
    private fun story(author: String, id: String, time: Long) = Story(id, author, id, 0, time)
    private val a1 = story("a", "a1", 100L)
    private val a2 = story("a", "a2", 200L)
    private val b1 = story("b", "b1", 300L)
    private val b2 = story("b", "b2", 350L)
    private val live = listOf(b2, a2, b1, a1)
    private val deck = StoryDeck(listOf("a", "b", "c"))

    @Test fun chronologicalByAuthorAndStopsAtEnd() {
        val route = mutableListOf(a1.cursor())
        while (true) route.add(deck.next(route.last(), live) ?: break)
        assertEquals(listOf("a1", "a2", "b1", "b2"), route.map { it.sid })
        assertNull(deck.next(b2.cursor(), live))
    }

    @Test fun previousAndSwipeGoToExpectedCard() {
        assertEquals(a2.cursor(), deck.previous(b1.cursor(), live))
        assertEquals(b1.cursor(), deck.switchAuthor(a1.cursor(), 1, live))
        assertEquals(a1.cursor(), deck.switchAuthor(b2.cursor(), -1, live))
        assertNull(deck.switchAuthor(b2.cursor(), 1, live))
    }

    @Test fun disappearingCardContinuesWithoutReplayingEarlierCards() {
        assertEquals(a2, deck.resolve(a1.cursor(), live - a1)?.story)
        assertEquals(b1, deck.resolve(a2.cursor(), live - a2)?.story)
        assertEquals(b1, deck.resolve(a1.cursor(), listOf(b1, b2))?.story)
        assertNull(deck.resolve(b2.cursor(), live - b2))
    }

    @Test fun newCardsFollowCurrentWithoutRefreshingAuthorOrder() {
        val a3 = story("a", "a3", 250L)
        val extra = story("d", "d1", 400L)
        val updated = live + a3 + extra
        assertEquals(a2, deck.resolve(a2.cursor(), updated)?.story)
        assertEquals(a3.cursor(), deck.next(a2.cursor(), updated))
        assertEquals(b1.cursor(), deck.next(a3.cursor(), updated))
        assertNull(deck.next(b2.cursor(), updated))
    }

    @Test fun expirationCutsOffAt24Hours() {
        val now = STORY_LIFETIME_MS + 1000L
        assertEquals(listOf("yes"), activeStories(listOf(
            story("a", "no", 1000L), story("a", "yes", 1001L)
        ), now).map { it.sid })
    }
}
