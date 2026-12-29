package app.bag.messenger.ui.call

import org.junit.Assert.*
import org.junit.Test

class CallChatMediaPolicyTest {
    @Test fun minimizeAndSystemPipAreSeparate() {
        assertTrue(fullCallVisible(true, false, false))
        assertFalse(fullCallVisible(true, true, false))
        assertTrue(fullCallVisible(true, true, true))
        assertFalse(fullCallVisible(true, true, false))
        assertFalse(fullCallVisible(false, false, true))
    }

    @Test fun explicitMediaAllowedInCompanionChatOnly() {
        assertTrue(allowAttachmentOpen(false, false, false, false, false))
        assertTrue(allowAttachmentOpen(false, false, true, true, false))
        assertFalse(allowAttachmentOpen(false, false, true, false, false))
        assertFalse(allowAttachmentOpen(false, false, true, true, true))
        assertFalse(allowAttachmentOpen(true, false, true, true, false))
        assertFalse(allowAttachmentOpen(false, true, true, true, false))
    }

    @Test fun mediaNeverRequestsAudioFocusDuringAnOngoingCall() {
        assertEquals(AttachmentSoundPolicy.MUTED_VIDEO, attachmentSoundPolicy(true, true))
        assertEquals(AttachmentSoundPolicy.BLOCK_AUDIO, attachmentSoundPolicy(true, false))
        assertEquals(AttachmentSoundPolicy.NORMAL_FOCUS, attachmentSoundPolicy(false, true))
        assertEquals(AttachmentSoundPolicy.NORMAL_FOCUS, attachmentSoundPolicy(false, false))
    }
}
