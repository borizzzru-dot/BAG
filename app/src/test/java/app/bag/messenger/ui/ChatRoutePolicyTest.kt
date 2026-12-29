package app.bag.messenger.ui

import org.junit.Assert.*
import org.junit.Test

class ChatRoutePolicyTest {
    @Test fun anyTransitionOwningChatComposerMustBeAtomic() {
        for (other in listOf("chats", "contacts", "profile", "settings", "peer/{id}", "chat/{id}", null)) {
            assertTrue(requiresAtomicComposerTransition("chat/{id}", other))
            assertTrue(requiresAtomicComposerTransition(other, "chat/{id}"))
        }
    }
    @Test fun otherRoutesKeepTheirTransitions() {
        assertFalse(requiresAtomicComposerTransition("chats", "contacts"))
        assertFalse(requiresAtomicComposerTransition("profile", "set/{key}"))
        assertFalse(requiresAtomicComposerTransition("archive", "calls"))
        assertFalse(requiresAtomicComposerTransition(null, "chats"))
        assertFalse(isComposerDestination("chats"))
    }
}
