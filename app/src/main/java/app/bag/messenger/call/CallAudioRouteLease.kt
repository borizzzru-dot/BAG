package app.bag.messenger.call

import android.media.AudioManager
import android.os.Build

/** Only undo requests made by this BAG call, never restore snapshots of
 * another application's global audio mode or force MODE_IN_CALL. */
internal interface CallRoutePort {
    val modern: Boolean
    val mode: Int
    var speaker: Boolean
    var sco: Boolean
    fun setMode(value: Int)
    fun clearRoute()
    fun startSco()
    fun stopSco()
}

@Suppress("DEPRECATION")
private class AndroidCallRoutePort(private val manager: AudioManager) : CallRoutePort {
    override val modern get() = Build.VERSION.SDK_INT >= 31
    override val mode get() = manager.mode
    override var speaker: Boolean
        get() = manager.isSpeakerphoneOn
        set(value) { manager.isSpeakerphoneOn = value }
    override var sco: Boolean
        get() = manager.isBluetoothScoOn
        set(value) { manager.isBluetoothScoOn = value }
    override fun setMode(value: Int) { manager.mode = value }
    override fun clearRoute() { if (Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice() }
    override fun startSco() { manager.startBluetoothSco() }
    override fun stopSco() { manager.stopBluetoothSco() }
}

internal fun callCanClaimCommunicationMode(mode: Int): Boolean =
    mode == AudioManager.MODE_NORMAL || mode == AudioManager.MODE_IN_COMMUNICATION

internal class CallAudioRouteLease(private val port: CallRoutePort) {
    constructor(manager: AudioManager) : this(AndroidCallRoutePort(manager))

    private var modeOwned = false
    private var routeOwned = false
    private var speakerBefore: Boolean? = null
    private var speakerLast: Boolean? = null
    private var scoStarted = false
    private var scoEnabledByUs = false

    /** Android's mode stack tracks the requesting process. MODE_NORMAL
     * removes that process's request, revealing the platform/phone owner. */
    fun claimMode(): Boolean {
        if (!runCatching { callCanClaimCommunicationMode(port.mode) }.getOrDefault(false)) return false
        if (!modeOwned) modeOwned = runCatching { port.setMode(AudioManager.MODE_IN_COMMUNICATION) }.isSuccess
        return modeOwned && runCatching { callCanClaimCommunicationMode(port.mode) }.getOrDefault(false)
    }

    fun selectModern(request: (() -> Boolean)?) {
        if (!port.modern || !modeOwned || !runCatching { callCanClaimCommunicationMode(port.mode) }.getOrDefault(false)) return
        if (request == null) {
            clearModern()
        } else if (runCatching { request() }.getOrDefault(false)) routeOwned = true
    }

    private fun clearModern() {
        if (routeOwned) {
            if (runCatching { port.clearRoute() }.isSuccess) routeOwned = false
        }
    }

    fun selectLegacySpeaker(on: Boolean) {
        if (port.modern || !modeOwned || !runCatching { port.mode == AudioManager.MODE_IN_COMMUNICATION }.getOrDefault(false)) return
        stopLegacySco(true)
        setSpeaker(on)
    }

    fun selectLegacyBluetooth() {
        if (port.modern || !modeOwned || !runCatching { port.mode == AudioManager.MODE_IN_COMMUNICATION }.getOrDefault(false)) return
        setSpeaker(false)
        // Never stop or adopt a SCO session which was already active for
        // another client; only release a start requested by BAG.
        runCatching {
            if (!port.sco && !scoStarted) {
                port.startSco()
                scoStarted = true
                port.sco = true
                scoEnabledByUs = true
            }
        }
    }

    private fun setSpeaker(on: Boolean) {
        runCatching {
            if (port.speaker != on) {
                if (speakerBefore == null) speakerBefore = port.speaker
                port.speaker = on
                speakerLast = on
            }
        }
    }

    private fun stopLegacySco(safeGlobalRoute: Boolean) {
        if (scoEnabledByUs && safeGlobalRoute) runCatching { port.sco = false }
        if (scoStarted) runCatching { port.stopSco() }
        scoEnabledByUs = false
        scoStarted = false
    }

    fun release() {
        if (port.modern) clearModern()
        else {
            // Legacy speaker/SCO flags may be global on OEMs. Do not change
            // these if Android has already handed the mode to telephony.
            val safe = modeOwned && runCatching { port.mode == AudioManager.MODE_IN_COMMUNICATION }.getOrDefault(false)
            stopLegacySco(safe)
            if (safe && speakerBefore != null && speakerLast != null) runCatching {
                if (port.speaker == speakerLast) port.speaker = speakerBefore!!
            }
            speakerBefore = null; speakerLast = null
        }
        if (modeOwned && runCatching { port.setMode(AudioManager.MODE_NORMAL) }.isSuccess) modeOwned = false
    }
}
