package app.bag.messenger.call

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test
import org.webrtc.RtpParameters.DegradationPreference

class CallCoexistencePolicyTest {
    @Test fun cameraPreservesThePriorityShownInSettingsEvenAfterSharing() {
        val camera = mapOf(
            "fps" to DegradationPreference.MAINTAIN_RESOLUTION,
            "res" to DegradationPreference.MAINTAIN_FRAMERATE,
            "balanced" to DegradationPreference.BALANCED,
            "unknown" to DegradationPreference.BALANCED,
        )
        for ((option, expected) in camera) {
            assertEquals(expected, videoDegradation(option, sharing = false))
            assertEquals(DegradationPreference.MAINTAIN_RESOLUTION, videoDegradation(option, sharing = true))
            assertEquals(expected, videoDegradation(option, sharing = false))
        }
    }

    private class Port(override val modern: Boolean) : CallRoutePort {
        var foreignMode: Int? = null
        var ownedMode: Int? = null
        val actions = mutableListOf<String>()
        override val mode get() = foreignMode ?: ownedMode ?: AudioManager.MODE_NORMAL
        override var speaker = false
            set(value) { field = value; actions += "speaker:$value" }
        override var sco = false
            set(value) { field = value; actions += "sco:$value" }
        override fun setMode(value: Int) {
            actions += "mode:$value"
            ownedMode = value.takeUnless { it == AudioManager.MODE_NORMAL }
        }
        override fun clearRoute() { actions += "clear" }
        override fun startSco() { actions += "startSco" }
        override fun stopSco() { actions += "stopSco" }
    }

    @Test fun modernLeaseReleasesOnlySuccessfulOwnRequestsAndReacquires() {
        val p = Port(true)
        val lease = CallAudioRouteLease(p)
        assertTrue(lease.claimMode())
        lease.selectModern { true }
        p.foreignMode = AudioManager.MODE_IN_CALL
        lease.release()
        assertEquals(AudioManager.MODE_IN_CALL, p.mode)
        assertNull(p.ownedMode)
        assertEquals(1, p.actions.count { it == "clear" })
        lease.release()
        assertEquals(1, p.actions.count { it == "clear" })
        assertFalse(lease.claimMode())
        p.foreignMode = null
        assertTrue(lease.claimMode())
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, p.mode)
    }

    @Test fun noModeOrRouteMutationWhilePhoneOwnsAudioOrRequestFailed() {
        val p = Port(true)
        val lease = CallAudioRouteLease(p)
        p.foreignMode = AudioManager.MODE_RINGTONE
        assertFalse(lease.claimMode())
        lease.selectModern { error("must not request route") }
        lease.release()
        assertTrue(p.actions.isEmpty())
        p.foreignMode = null
        assertTrue(lease.claimMode())
        lease.selectModern { false }
        lease.release()
        assertFalse("clear" in p.actions)
    }

    @Test fun legacyNeverRestoresGlobalSpeakerOrScoOverTelephony() {
        val p = Port(false)
        val lease = CallAudioRouteLease(p)
        assertTrue(lease.claimMode())
        lease.selectLegacySpeaker(true)
        p.foreignMode = AudioManager.MODE_IN_CALL
        p.actions.clear()
        lease.release()
        assertEquals(listOf("mode:${AudioManager.MODE_NORMAL}"), p.actions)
        assertEquals(AudioManager.MODE_IN_CALL, p.mode)
    }

    @Test fun legacyOnlyStopsScoItStartedAndRestoresOwnSpeaker() {
        val p = Port(false)
        val lease = CallAudioRouteLease(p)
        p.sco = true // pre-existing Bluetooth session; never adopt/stop
        p.actions.clear()
        assertTrue(lease.claimMode())
        lease.selectLegacyBluetooth()
        lease.release()
        assertFalse("stopSco" in p.actions)
        assertFalse("sco:false" in p.actions)
        p.sco = false
        assertTrue(lease.claimMode())
        p.actions.clear()
        lease.selectLegacyBluetooth()
        lease.release()
        assertTrue("startSco" in p.actions)
        assertTrue("stopSco" in p.actions)
        assertTrue("sco:false" in p.actions)
        assertTrue(lease.claimMode())
        lease.selectLegacySpeaker(true)
        lease.release()
        assertFalse(p.speaker)
    }

    @Test fun mobileReserveAndMissingEstimateNeverUseConfiguredPeak() {
        val mobile = CallNetworkBudget(true, 10_000_000)
        assertEquals(650_000, callVideoTarget(2_500_000, true, mobile, null))
        assertEquals(1_260_000, callVideoTarget(2_500_000, true, mobile, 2_000_000))
        assertEquals(40_000, callVideoTarget(2_500_000, true, mobile, 100_000))
        assertEquals(2_500_000, callVideoTarget(2_500_000, true, mobile, 8_000_000))
    }

    @Test fun goodWifiAndUserCeilingAndOptOutPreserved() {
        val wifi = CallNetworkBudget(false, 30_000_000)
        assertEquals(1_800_000, callVideoTarget(2_500_000, true, wifi, null))
        assertEquals(2_500_000, callVideoTarget(2_500_000, true, wifi, 8_000_000))
        assertEquals(2_500_000, callVideoTarget(2_500_000, false, CallNetworkBudget(true), 40_000))
        assertEquals(300_000, callVideoTarget(300_000, true, wifi, 8_000_000))
    }

    @Test fun mobileGroupSharesFiniteLinkBudgetBetweenLegs() {
        val mobile = CallNetworkBudget(true, 2_000_000)
        val perLeg = callVideoTarget(700_000, true, mobile, 8_000_000, 3)
        assertTrue(perLeg * 3 + 300_000 <= 1_360_000)
        assertTrue(callVideoTarget(700_000, true, mobile, null, 3) < callVideoTarget(700_000, true, mobile, null, 1))
    }
}
