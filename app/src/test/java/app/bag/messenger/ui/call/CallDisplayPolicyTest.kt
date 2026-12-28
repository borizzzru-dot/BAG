package app.bag.messenger.ui.call

import org.junit.Assert.assertEquals
import org.junit.Test

class CallDisplayPolicyTest {
    @Test fun immersiveRemoteIsFullscreenAndSelfRemainsSmall() {
        assertEquals(CallDisplayPolicy(true, false, true, false),
            callDisplayPolicy(true, true, false, true, false, true))
    }
    @Test fun tappingAgainRestoresChromeAndUsualSelfPreference() {
        assertEquals(CallDisplayPolicy(false, true, false, false),
            callDisplayPolicy(true, true, true, true, false, false))
    }
    @Test fun incomingAudioAndConnectingNeverHideControls() {
        assertEquals(CallDisplayPolicy(false, true, true, false),
            callDisplayPolicy(false, false, false, true, true, false))
    }
    @Test fun noRemoteTrackOrOpenDialogKeepsChrome() {
        assertEquals(false, callDisplayPolicy(true, false, false, true, true, false).immersive)
        assertEquals(false, callDisplayPolicy(true, true, false, true, true, false, modalOpen = true).immersive)
    }
    @Test fun cameraDisabledNeverFabricatesSelfPreview() {
        assertEquals(CallDisplayPolicy(true, false, false, false),
            callDisplayPolicy(true, true, false, false, true, true))
    }
}
