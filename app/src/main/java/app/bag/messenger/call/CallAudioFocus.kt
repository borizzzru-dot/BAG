package app.bag.messenger.call

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/** The call is authorised independently of its Activity; media follows system audio focus. */
internal enum class CallAudioState(val enabled: Boolean, val playoutVolume: Double) {
    IDLE(false, 0.0), STARTING(false, 0.0), WAITING(false, 0.0),
    HELD(true, 1.0), DUCKED(true, 0.25), PAUSED(false, 0.0), LOST(false, 0.0), DENIED(false, 0.0),
}

internal fun callAudioFocusChange(state: CallAudioState, change: Int): CallAudioState = when (state) {
    CallAudioState.IDLE, CallAudioState.LOST, CallAudioState.DENIED -> state
    else -> when (change) {
        AudioManager.AUDIOFOCUS_GAIN -> CallAudioState.HELD
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
            if (state.enabled) CallAudioState.DUCKED else state
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> CallAudioState.PAUSED
        AudioManager.AUDIOFOCUS_LOSS -> CallAudioState.LOST
        else -> state
    }
}

internal fun canRetryCallAudio(state: CallAudioState, serviceReady: Boolean): Boolean =
    serviceReady && state in setOf(CallAudioState.LOST, CallAudioState.DENIED)

/**
 * One request per ongoing call. API 35 refuses requests from a background app
 * without a foreground service, so wait until CallService actually promotes
 * itself. Accept delayed focus (phone call etc.) and restore tracks on GAIN.
 * A navigation/notification duck must not mute microphone and playback outright.
 * Never reacquire permanent loss in the background or against system priority.
 * All calls and callbacks are on the main thread.
 */
internal class CallAudioFocus(
    private val audio: AudioManager,
    private val onState: (CallAudioState) -> Unit,
    private val unavailable: () -> Unit,
) {
    private var state = CallAudioState.IDLE
    private var ready = false
    private var request: AudioFocusRequest? = null
    private var generation = 0L

    fun prepare() {
        stop()
        change(CallAudioState.STARTING)
    }

    fun serviceReady() {
        if (ready || state != CallAudioState.STARTING) return
        ready = true
        acquire()
    }

    /** A user returns to the call or deliberately adjusts its audio controls. */
    fun foreground() {
        if (canRetryCallAudio(state, ready)) acquire()
    }

    fun stop() {
        ready = false
        releaseRequest()
        change(CallAudioState.IDLE)
    }

    private fun change(next: CallAudioState) {
        if (next != state) {
            state = next
            onState(next)
        }
    }

    private fun releaseRequest() {
        generation++
        request?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        request = null
    }

    private fun acquire() {
        if (!ready || state == CallAudioState.IDLE) return
        releaseRequest()
        val epoch = generation
        change(CallAudioState.WAITING)
        val outcome = runCatching {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener({ event ->
                    if (ready && generation == epoch) {
                        val next = callAudioFocusChange(state, event)
                        change(next)
                        if (next == CallAudioState.LOST) {
                            releaseRequest()
                            unavailable()
                        }
                    }
                }, Handler(Looper.getMainLooper()))
                .build()
            request = req
            audio.requestAudioFocus(req)
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        when (outcome) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> change(CallAudioState.HELD)
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> Unit // GAIN will arrive later
            else -> {
                releaseRequest()
                change(CallAudioState.DENIED)
                unavailable()
            }
        }
    }
}
