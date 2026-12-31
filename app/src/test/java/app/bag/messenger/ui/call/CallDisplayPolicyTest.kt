package app.bag.messenger.ui.call

import org.junit.Assert.assertEquals
import org.junit.Test

class CallDisplayPolicyTest {
    @Test fun immersiveRetainsSelectedLocalCamera() {
        assertEquals(CallDisplayPolicy(true, false, true, true),
            callDisplayPolicy(true, true, false, true, false, true))
    }
    @Test fun tappingTheStageOnlyTogglesChrome() {
        for (swap in listOf(false, true)) {
            for (visible in listOf(true, false, true)) {
                val state = callDisplayPolicy(true, true, visible, true, true, swap)
                assertEquals(swap, state.swap)
                assertEquals(visible, state.showChrome)
            }
        }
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
