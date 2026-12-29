package app.bag.messenger.call

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test

class CallAudioFocusTest {
    @Test fun transientDuckDoesNotMuteEitherDirection() {
        val duck = callAudioFocusChange(CallAudioState.HELD, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(duck.enabled)
        assertEquals(0.25, duck.playoutVolume, 0.0)
        val restored = callAudioFocusChange(duck, AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(restored.enabled)
        assertEquals(1.0, restored.playoutVolume, 0.0)
    }

    @Test fun exclusiveTransientLossSilencesUntilGain() {
        val paused = callAudioFocusChange(CallAudioState.HELD, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(paused.enabled)
        assertEquals(0.0, paused.playoutVolume, 0.0)
        assertEquals(paused, callAudioFocusChange(paused, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertEquals(CallAudioState.HELD, callAudioFocusChange(paused, AudioManager.AUDIOFOCUS_GAIN))
    }

    @Test fun delayedGainAndPermanentLossRespectServiceAndUserAction() {
        assertFalse(CallAudioState.WAITING.enabled)
        assertEquals(CallAudioState.HELD, callAudioFocusChange(CallAudioState.WAITING, AudioManager.AUDIOFOCUS_GAIN))
        val lost = callAudioFocusChange(CallAudioState.HELD, AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(lost.enabled)
        assertEquals(lost, callAudioFocusChange(lost, AudioManager.AUDIOFOCUS_GAIN))
        assertFalse(canRetryCallAudio(lost, false))
        assertTrue(canRetryCallAudio(lost, true))
        assertTrue(canRetryCallAudio(CallAudioState.DENIED, true))
        assertFalse(canRetryCallAudio(CallAudioState.WAITING, true))
        assertFalse(canRetryCallAudio(CallAudioState.HELD, true))
        assertFalse(canRetryCallAudio(CallAudioState.IDLE, true))
    }

    @Test fun staleCallbackCannotEnableIdleCall() {
        assertEquals(CallAudioState.IDLE, callAudioFocusChange(CallAudioState.IDLE, AudioManager.AUDIOFOCUS_GAIN))
    }
}
