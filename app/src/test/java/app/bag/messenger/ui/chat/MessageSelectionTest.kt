package app.bag.messenger.ui.chat

import app.bag.messenger.data.Attachment
import app.bag.messenger.data.Message
import app.bag.messenger.data.MsgStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageSelectionTest {
    private fun m(id: String, mine: Boolean = true, status: MsgStatus = MsgStatus.DELIVERED, time: Long = 0L, att: Attachment? = null) =
        Message(id, "chat", mine, "message $id", time, status, att = att)

    @Test fun togglesByIdAndResolvesAgainstCurrentMessages() {
        val ids = toggleSelectedMessage(toggleSelectedMessage(emptySet(), "a"), "b")
        assertEquals(setOf("a", "b"), ids)
        assertEquals(setOf("b"), toggleSelectedMessage(ids, "a"))
        assertEquals(listOf("b", "a"), selectedMessages(listOf(m("a", time = 50), m("c", time = 30), m("b", time = 10)), ids).map { it.id })
        assertEquals(listOf("a"), selectedMessages(listOf(m("a")), ids).map { it.id })
    }

    @Test fun remoteDeletionRequiresEverySelectedMessageToBeMyAcceptedMessage() {
        assertTrue(canDeleteSelectionForEveryone(listOf(m("a"), m("b", status = MsgStatus.SENT)), departed = false))
        assertFalse(canDeleteSelectionForEveryone(listOf(m("a"), m("b", mine = false)), departed = false))
        assertFalse(canDeleteSelectionForEveryone(listOf(m("a", status = MsgStatus.SENDING)), departed = false))
        assertFalse(canDeleteSelectionForEveryone(listOf(m("a", status = MsgStatus.FAILED)), departed = false))
        assertFalse(canDeleteSelectionForEveryone(emptyList(), departed = false))
        assertFalse(canDeleteSelectionForEveryone(listOf(m("a")), departed = true))
    }

    @Test fun textAndPhotoAreEditableButOtherAttachmentsAreNot() {
        assertTrue(canEditSelectedMessage(m("text")))
        assertTrue(canEditSelectedMessage(m("photo", att = Attachment("photo"))))
        assertFalse(canEditSelectedMessage(m("file", att = Attachment("file"))))
        assertFalse(canEditSelectedMessage(m("incoming", mine = false)))
        assertFalse(canEditSelectedMessage(m("queued", status = MsgStatus.SENDING)))
    }
}
