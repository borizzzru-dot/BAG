package app.bag.messenger

import app.bag.messenger.data.*
import org.junit.Assert.*
import org.junit.Test

class ShareMediaPolicyTest {
    @Test fun acceptsOnlyMediaAndCompatibleTopLevel() {
        assertTrue(ShareMediaPolicy.accepts("IMAGE/*", "image/jpeg"))
        assertTrue(ShareMediaPolicy.accepts("video/mp4", "video/quicktime"))
        assertTrue(ShareMediaPolicy.accepts("*/*", "image/webp"))
        assertFalse(ShareMediaPolicy.accepts("image/*", "video/mp4"))
        assertFalse(ShareMediaPolicy.accepts("*/*", "application/pdf"))
        assertFalse(ShareMediaPolicy.accepts("image/*", "image/*"))
        assertFalse(ShareMediaPolicy.accepts("image/*", null))
        assertFalse(ShareMediaPolicy.accepts("text/plain", "image/jpeg"))
        assertFalse(ShareMediaPolicy.accepts("image/*", "image/not a mime"))
    }

    @Test fun recipientsAreDeduplicatedAndLeftGroupsExcluded() {
        val state = AppState(
            settings = Settings("wss://example.invalid"),
            profile = Profile("Me", "me", "", "dummy"),
            chats = listOf(
                Chat("friend", lastTime = 20),
                Chat("g-active", members = listOf("friend", "me"), lastTime = 15),
                Chat("g-left", members = listOf("me", "friend")),
                Chat("g-unknown", members = listOf("friend")),
            ),
            contacts = listOf(Contact("other", "Other"), Contact("friend", "Friend")),
            departedGroups = setOf("g-left"),
        )
        assertEquals(listOf("me", "friend", "g-active", "other"), ShareMediaPolicy.recipientIds(state))
        assertTrue(ShareMediaPolicy.recipientIds(state.copy(profile = null)).isEmpty())
    }
}
