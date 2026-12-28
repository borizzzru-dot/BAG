package app.bag.messenger.ui.status

import app.bag.messenger.data.AppState
import app.bag.messenger.data.Story

internal const val STORY_LIFETIME_MS = 24 * 3600_000L
internal const val MAX_ACTIVE_STORIES = 8
internal const val MAX_STORY_TEXT = 500
internal const val MAX_STORY_JPEG_BYTES = 110_000
private val orderWithinAuthor = compareBy<Story> { it.time }.thenBy { it.sid }

internal fun activeStories(stories: List<Story>, now: Long = System.currentTimeMillis()): List<Story> =
    stories.filter { it.time > now - STORY_LIFETIME_MS }

/** The launch order is chosen from the feed once, not re-sorted after marking a card seen. */
internal fun otherStoryGroups(state: AppState, hidden: Boolean = false, now: Long = System.currentTimeMillis()): List<Pair<String, List<Story>>> =
    activeStories(state.stories, now).filter { it.authorId != state.profile?.id && (it.authorId in state.storyHidden) == hidden }
        .groupBy { it.authorId }.map { (a, l) -> a to l.sortedWith(orderWithinAuthor) }
        .sortedWith(compareBy<Pair<String, List<Story>>> { g -> g.second.all { it.sid in state.storySeen } }
            .thenByDescending { it.second.last().time }.thenBy { it.first })

/** Text gets reading time; photos without a caption still get five seconds. */
internal fun storyDurationMs(text: String): Int = (4000 + text.length.coerceAtMost(MAX_STORY_TEXT) * 45).coerceIn(5000, 12000)

/** Identity rather than an index: adding/removing a card during playback must not change the current card. */
internal data class StoryCursor(val authorId: String, val sid: String, val time: Long)
internal fun Story.cursor() = StoryCursor(authorId, sid, time)
internal data class StorySelection(val story: Story, val cards: List<Story>, val index: Int)

/**
 * Immutable author itinerary, with the latest cards for those authors. Newly arrived cards of
 * the current/future author are eligible, but authors added to the feed during this session
 * are not appended indefinitely. A cursor whose card expires/deletes advances strictly forward.
 */
internal class StoryDeck(authorIds: List<String>) {
    private val authors = authorIds.distinct()

    fun cards(authorId: String, live: List<Story>): List<Story> =
        live.filter { it.authorId == authorId }.distinctBy { it.sid }.sortedWith(orderWithinAuthor)

    private fun firstFrom(startIndex: Int, live: List<Story>): StorySelection? {
        for (i in startIndex.coerceAtLeast(0) until authors.size) {
            val cards = cards(authors[i], live)
            if (cards.isNotEmpty()) return StorySelection(cards.first(), cards, 0)
        }
        return null
    }

    fun resolve(cursor: StoryCursor, live: List<Story>): StorySelection? {
        val gi = authors.indexOf(cursor.authorId)
        if (gi < 0) return null
        val cards = cards(cursor.authorId, live)
        val exact = cards.indexOfFirst { it.sid == cursor.sid }
        if (exact >= 0) return StorySelection(cards[exact], cards, exact)
        val next = cards.indexOfFirst { it.time > cursor.time || (it.time == cursor.time && it.sid > cursor.sid) }
        return if (next >= 0) StorySelection(cards[next], cards, next) else firstFrom(gi + 1, live)
    }

    fun next(cursor: StoryCursor, live: List<Story>): StoryCursor? {
        val current = resolve(cursor, live) ?: return null
        // A stale cursor has already advanced to its next valid card in resolve().
        if (current.story.sid != cursor.sid || current.story.authorId != cursor.authorId) return current.story.cursor()
        return current.cards.getOrNull(current.index + 1)?.cursor()
            ?: firstFrom(authors.indexOf(current.story.authorId) + 1, live)?.story?.cursor()
    }

    fun previous(cursor: StoryCursor, live: List<Story>): StoryCursor? {
        val current = resolve(cursor, live) ?: return null
        current.cards.getOrNull(current.index - 1)?.let { return it.cursor() }
        for (i in authors.indexOf(current.story.authorId) - 1 downTo 0) {
            cards(authors[i], live).lastOrNull()?.let { return it.cursor() }
        }
        return null
    }

    /** Horizontal swipes navigate authors without traversing their remaining cards. */
    fun switchAuthor(cursor: StoryCursor, direction: Int, live: List<Story>): StoryCursor? {
        val i = authors.indexOf(cursor.authorId)
        if (i < 0) return null
        if (direction > 0) return firstFrom(i + 1, live)?.story?.cursor()
        if (direction < 0) for (j in i - 1 downTo 0) {
            cards(authors[j], live).firstOrNull()?.let { return it.cursor() }
        }
        return null
    }
}
