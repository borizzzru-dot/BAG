package app.bag.messenger.ui.chat

import app.bag.messenger.data.Message
import app.bag.messenger.data.MsgStatus
import org.junit.Assert.*
import org.junit.Test

class AnchoredMessageMenuPolicyTest {
    private val viewport = MenuBounds(0, 90, 360, 680)
    private fun space(anchor: MenuBounds, mine: Boolean = false, wantedHeight: Int = 350, view: MenuBounds = viewport) =
        anchoredMenuSpace(view, anchor, mine, desiredWidth = 282, desiredHeight = wantedHeight,
            margin = 8, gap = 7)

    @Test fun topBubbleOpensBelowWithoutCoveringHeaderOrMessage() {
        val a = MenuBounds(12, 110, 170, 175)
        val s = space(a)
        assertEquals(MenuSide.BELOW, s.side)
        assertEquals(12, s.x)
        assertTrue(s.yForHeight(350) >= a.bottom + 7)
        assertTrue(s.yForHeight(350) + 350 <= viewport.bottom - 8)
    }

    @Test fun bottomMineBubbleOpensAboveAlignedRight() {
        val a = MenuBounds(200, 605, 346, 655)
        val s = space(a, mine = true)
        assertEquals(MenuSide.ABOVE, s.side)
        assertEquals(346 - 282, s.x)
        assertTrue(s.yForHeight(350) >= viewport.top + 8)
        assertTrue(s.yForHeight(350) + 350 <= a.top - 7)
    }

    @Test fun crowdedLandscapeUsesBoundedScrollablePanel() {
        val v = MenuBounds(18, 39, 302, 175)
        val s = space(MenuBounds(20, 45, 298, 170), wantedHeight = 420, view = v)
        assertEquals(v.width - 16, s.width)
        assertEquals(v.height - 16, s.maxHeight)
        assertTrue(s.yForHeight(s.maxHeight) >= v.top + 8)
        assertTrue(s.yForHeight(s.maxHeight) + s.maxHeight <= v.bottom - 8)
    }

    @Test fun oversizedMessageStillAllowsActionsWithoutTouchingComposer() {
        val s = space(MenuBounds(8, 100, 350, 660), wantedHeight = 430)
        assertTrue(s.maxHeight <= viewport.height - 16)
        assertTrue(s.yForHeight(s.maxHeight) + s.maxHeight <= viewport.bottom - 8)
    }

    @Test fun tallPhotoDoesNotTrapActionsInShortAdjacentSpace() {
        val a = MenuBounds(12, 280, 280, 550)
        val s = space(a, wantedHeight = 430)
        assertEquals(viewport.height - 16, s.maxHeight)
        assertEquals(viewport.top + 8, s.yForHeight(430))
        assertTrue(s.yForHeight(430) + 430 <= viewport.bottom - 8)
    }

    @Test fun layoutAdaptsToLandscapeAndLargeFontWithoutShrinkingTouchTargets() {
        val portrait = messageMenuLayout(344, 580, 7, true, 1f)
        assertEquals(1, portrait.columns)
        assertTrue(portrait.desiredHeight >= 7 * 48)
        val landscape = messageMenuLayout(720, 320, 7, true, 1f)
        assertEquals(2, landscape.columns)
        assertTrue(landscape.desiredHeight <= 320)
        val large = messageMenuLayout(344, 480, 7, true, 2f)
        assertEquals(344, large.width)
        assertEquals(1, large.columns)
        assertTrue(large.desiredHeight > 480)
        val narrow = messageMenuLayout(224, 250, 7, true, 1.3f)
        assertEquals(224, narrow.width)
        assertEquals(1, narrow.columns)
        assertTrue(narrow.desiredHeight > 250)
        val actions = messageMenuActions(msg(), false, null, true)
        assertEquals(actions, visibleFirstMenuActions(actions, false))
        val ordered = visibleFirstMenuActions(actions, true)
        assertEquals(listOf(MessageMenuAction.SELECT, MessageMenuAction.DELETE), ordered.take(2))
        assertEquals(actions.size, ordered.size)
        assertEquals(actions.toSet(), ordered.toSet())
    }

    private fun msg(mine: Boolean = true, status: MsgStatus = MsgStatus.DELIVERED) =
        Message("a", "chat", mine, "hello", 1L, status)

    @Test fun permittedActionsRespectOwnershipStatusAndDepartedChat() {
        val sent = msg()
        val all = messageMenuActions(sent, departed = false, pinnedId = "a", attachmentAvailable = true)
        assertTrue(MessageMenuAction.EDIT in all)
        assertTrue(MessageMenuAction.UNPIN in all)
        assertFalse(MessageMenuAction.PIN in all)
        val incoming = messageMenuActions(msg(false), false, null, false)
        assertFalse(MessageMenuAction.EDIT in incoming)
        assertFalse(MessageMenuAction.FORWARD in incoming)
        assertTrue(MessageMenuAction.REPLY in incoming)
        assertEquals(listOf(MessageMenuAction.RETRY, MessageMenuAction.COPY, MessageMenuAction.SELECT, MessageMenuAction.DELETE),
            messageMenuActions(msg(status = MsgStatus.FAILED), false, null, true))
        val pending = msg(status = MsgStatus.SENDING)
        assertTrue(MessageMenuAction.RETRY in messageMenuActions(pending, false, null, true))
        assertFalse(MessageMenuAction.RETRY in messageMenuActions(pending, true, null, true))
        assertFalse(MessageMenuAction.RETRY in messageMenuActions(msg(mine = false, status = MsgStatus.SENDING), false, null, true))
        assertFalse(MessageMenuAction.RETRY in all)
        val departed = messageMenuActions(sent, true, null, true)
        assertFalse(MessageMenuAction.REPLY in departed)
        assertFalse(MessageMenuAction.EDIT in departed)
        assertFalse(MessageMenuAction.PIN in departed)
        assertTrue(MessageMenuAction.SELECT in departed)
        assertTrue(MessageMenuAction.DELETE in departed)
        assertFalse(messageMenuCanReact(sent, true))
        assertFalse(messageMenuCanReact(msg(status = MsgStatus.FAILED), false))
        assertTrue(messageMenuCanReact(sent, false))
    }

    @Test fun providerGifHasReportActionWithoutAnEditActionOrRawPreview() {
        val ref = KlipyReference("https://static.klipy.com/ii/test/a.gif", "fixture", "Fixture title", "Fixture creator")
        val message = msg().copy(text = ref.message())
        val actions = messageMenuActions(message, false, null, true)
        assertTrue(MessageMenuAction.REPORT_GIF in actions)
        assertFalse(MessageMenuAction.EDIT in actions)
        assertEquals("GIF", message.preview())
        assertFalse(MessageMenuAction.REPORT_GIF in messageMenuActions(msg(), false, null, true))
    }
}
