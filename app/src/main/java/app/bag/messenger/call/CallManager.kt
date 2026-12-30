package app.bag.messenger.call

import app.bag.messenger.i18n.tr

import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.media.Ringtone
import android.media.RingtoneManager
import androidx.core.content.ContextCompat
import app.bag.messenger.BuildConfig
import app.bag.messenger.Notifier
import app.bag.messenger.data.BagRepository
import app.bag.messenger.data.CallLog
import app.bag.messenger.data.CallResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.AudioRecordDataCallback
import org.webrtc.audio.JavaAudioDeviceModule
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

private const val MAX_VIDEO_BPS = 2_500_000

enum class Phase { RINGING, CONNECTING, ACTIVE }

/** Обработка голоса из настроек: эхо, шум, автоусиление. [voice] = false — режим показа экрана со звуком устройства (оставляем только эхоподавление). */
internal fun voiceConstraints(s: app.bag.messenger.data.Settings, voice: Boolean = true): MediaConstraints = MediaConstraints().apply {
    mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", s.callAec.toString()))
    mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", (voice && s.callNs).toString()))
    mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", (voice && s.callAgc).toString()))
    mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", voice.toString()))
}

data class CallSession(
    val peerId: String,
    val video: Boolean,
    val incoming: Boolean,
    val phase: Phase,
    val startedAt: Long? = null,
    val micOn: Boolean = true,
    val camOn: Boolean = true,
    val speakerOn: Boolean = false,
    val note: String? = null,
    val ice: String = "",
    /** p2p — прямое соединение, relay — через TURN-сервер. */
    val route: String = "",
    /** Подключена Bluetooth-гарнитура. */
    val btAvailable: Boolean = false,
    /** Звук и микрофон сейчас идут через Bluetooth-гарнитуру. */
    val btOn: Boolean = false,
    /** Показываю экран своего устройства собеседнику. */
    val sharing: Boolean = false,
    /** Вместе с экраном передаётся звук устройства. */
    val shareAudio: Boolean = false,
    /** Собеседник показывает свой экран. */
    val peerSharing: Boolean = false,
    /** Дополнительное шифрование кадров: "" — SRTP, "pending" — проверяем, "on" — подтверждено. */
    val enc: String = "",
)

private open class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) {}
    override fun onSetFailure(e: String?) {}
}

/**
 * Прямые (peer-to-peer) аудио/видео звонки поверх WebRTC.
 * Сервер сигналинга пересылает только SDP/ICE; медиапоток идёт напрямую между устройствами
 * и шифруется DTLS-SRTP. STUN используется лишь для определения внешнего адреса.
 */
class CallManager(private val app: Context, private val repo: BagRepository, private val scope: CoroutineScope) {

    val eglBase: EglBase by lazy { EglBase.create() }

    private val _session = MutableStateFlow<CallSession?>(null)
    val session: StateFlow<CallSession?> = _session.asStateFlow()
    fun sessionIdentity(): String? = generation.toString().takeIf { _session.value != null }
    private val _localVideo = MutableStateFlow<VideoTrack?>(null)
    val localVideo: StateFlow<VideoTrack?> = _localVideo.asStateFlow()
    private val _remoteVideo = MutableStateFlow<VideoTrack?>(null)
    val remoteVideo: StateFlow<VideoTrack?> = _remoteVideo.asStateFlow()
    /** Качество связи в активном звонке (раз в 2 секунды); level == 0, пока данных нет. */
    private val _quality = MutableStateFlow(LinkQuality())
    val quality: StateFlow<LinkQuality> = _quality.asStateFlow()
    private var qualityJob: Job? = null
    /** Сейчас включена фронтальная камера: «зеркало для себя» относится только к ней. */
    private val _front = MutableStateFlow(true)
    val frontCam: StateFlow<Boolean> = _front.asStateFlow()
    /** Шифрование кадров (только между Android-устройствами): ключ, ждущий подтверждения, и сам модуль. */
    @Volatile private var crypt: FrameCrypt? = null
    private var cryptKey: ByteArray? = null
    private var pendingXk: ByteArray? = null
    private var cryptJob: Job? = null
    private var meter = LinkMeter()
    private val _lastEnded = MutableStateFlow<String?>(null)
    /** Идёт ли групповой звонок (задаёт GroupCallManager): пока он идёт, одиночный начать и принять нельзя. */
    @Volatile var groupBusy: () -> Boolean = { false }
    /** Короткое сообщение об окончании звонка («Абонент не в сети» и т.п.) для показа в UI. */
    val lastEnded: StateFlow<String?> = _lastEnded.asStateFlow()
    fun consumeEnded() { _lastEnded.value = null }

    private var factory: PeerConnectionFactory? = null
    @Volatile private var pc: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var audioSender: RtpSender? = null
    private var screenCapturer: ProjectionCapturer? = null
    private var projection: MediaProjection? = null
    private var mixer: ScreenAudioMixer? = null
    @Volatile private var mixerRef: ScreenAudioMixer? = null
    private var pendingShare: Pair<Int, Intent>? = null
    private var screenBps = 4_000_000
    private var screenSource: VideoSource? = null
    private var screenTrack: VideoTrack? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var screenOnlySender = false
    private var tuneJob: Job? = null
    private var speakerWanted: Boolean? = null
    private var btWanted = true
    private var deviceCb: AudioDeviceCallback? = null
    private var capturer: CameraVideoCapturer? = null
    private var surfaceHelper: SurfaceTextureHelper? = null

    // cid is authenticated inside the encrypted signaling body. Legacy Windows peers
    // omit it; once a peer demonstrates support we never accept an unscoped signal.
    private var callId = ""
    private var peerHasCallId = false
    private var peerDevice: String? = null
    @Volatile private var generation = 0L
    private var sdpLock = Mutex()
    private var negotiationJob: Job? = null
    private var negotiationPending = false
    private var iceRestartPending = false
    private var initialSdpSent = false
    private val outgoingIce = mutableListOf<IceCandidate>()
    private val completedCalls = LinkedHashMap<String, Long>()
    private var pendingOfferSdp: String? = null
    private val pendingIce = mutableListOf<Pair<String?, IceCandidate>>()
    private var remoteDescSet = false
    private var ringtone: Ringtone? = null
    private var incomingSilenced = false
    private var audioPrepared = false
    private var timeoutJob: Job? = null
    private var disconnectJob: Job? = null
    private var connectJob: Job? = null
    private var restartAttempts = 0
    private var focused = false
    private var playoutVolume = 0.0
    private var communicationListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private var proximityLock: PowerManager.WakeLock? = null
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val routeLease = CallAudioRouteLease(audioManager)
    private var requestedFocus = CallAudioState.IDLE
    private var audioRouteRetry: Job? = null
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private val callAudioFocus = CallAudioFocus(audioManager, ::onFocusChanged) {
        _lastEnded.value = tr("Звуковой канал временно занят другим приложением")
    }

    init {
        scope.launch { repo.callSignals.collect { runCatching { onSignal(it) } } }
    }

    private fun cameraAllowed(): Boolean = ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun microphoneAllowed(): Boolean = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun resetSession(id: String = UUID.randomUUID().toString(), scoped: Boolean = false, device: String? = null) {
        generation++
        selectedFront = null
        callId = id
        peerHasCallId = scoped
        peerDevice = device
        sdpLock = Mutex()
        initialSdpSent = false
        outgoingIce.clear()
        negotiationPending = false
        iceRestartPending = false
    }

    private fun isCurrent(epoch: Long, p: PeerConnection? = null) =
        generation == epoch && _session.value != null && (p == null || pc === p)

    private fun signal(type: String, to: String, id: String = callId, device: String? = peerDevice) =
        JSONObject().put("type", type).put("to", to).apply {
            if (id.isNotEmpty()) put("cid", id)
            if (!device.isNullOrEmpty()) put("toDevice", device)
        }

    private fun matches(m: JSONObject, bindDevice: Boolean = false): Boolean {
        val id = m.optString("cid")
        if (id.isNotEmpty() && id != callId || peerHasCallId && id.isEmpty()) return false
        val target = m.optString("toDevice")
        if (target.isNotEmpty() && repo.myDeviceId?.let { it != target } == true) return false
        val device = m.optString("fromDevice").ifBlank { null }
        if (peerDevice != null && device != null && device != peerDevice) return false
        if (bindDevice) {
            if (id.isNotEmpty()) peerHasCallId = true
            if (peerDevice == null) peerDevice = device
        }
        return true
    }

    private fun rememberCompleted(id: String = callId) {
        if (id.isEmpty()) return
        val now = System.currentTimeMillis()
        completedCalls.entries.removeAll { now - it.value > 3 * 60_000 }
        completedCalls[id] = now
        while (completedCalls.size > 256) completedCalls.remove(completedCalls.keys.first())
    }

    private fun sendIce(c: IceCandidate, peerId: String) {
        repo.sendCall(signal("ice", peerId).put("sdpMid", c.sdpMid).put("sdpMLineIndex", c.sdpMLineIndex).put("candidate", c.sdp))
    }

    private fun publishInitial(o: JSONObject): Boolean {
        if (!repo.sendCall(o)) return false
        initialSdpSent = true
        val peer = o.optString("to")
        outgoingIce.forEach { sendIce(it, peer) }
        outgoingIce.clear()
        return true
    }

    // ------------------------------------------------------------------ публичное API
    fun startCall(peerId: String, video: Boolean) {
        if (_session.value != null || groupBusy()) return
        if (!repo.state.value.settings.webrtcCalls) { _lastEnded.value = tr("Звонки по WebRTC отключены в настройках"); return }
        if (!microphoneAllowed()) { _lastEnded.value = tr("Нет доступа к микрофону"); return }
        resetSession()
        val epoch = generation
        val cam = video && repo.state.value.settings.vidStartCam && cameraAllowed()
        _session.value = CallSession(peerId, video, incoming = false, phase = Phase.RINGING, camOn = cam)
        cryptKey = if (repo.state.value.settings.callEnc) newCallKey() else null
        if (CallService.start(app, cam).isFailure) return fail(tr("Не удалось запустить службу звонка"))
        prepareAudio()
        if (runCatching { createPeer(video) }.isFailure) return fail(tr("Не удалось создать соединение"))
        val p = pc ?: return fail(tr("Не удалось начать звонок"))
        negotiationJob = scope.launch {
            try {
                withTimeout(15000) {
                    sdpLock.withLock {
                        val d = p.makeOffer()
                        if (!isCurrent(epoch, p)) return@withLock
                        p.setLocal(d)
                        if (!isCurrent(epoch, p)) return@withLock
                        val offer = signal("call-offer", peerId).put("sdp", d.description).put("video", video)
                        cryptKey?.let { offer.put("xk2", encodeCallKey(it)) }
                        if (!publishInitial(offer)) finish(tr("Нет соединения с сервером"), CallResult.FAILED)
                    }
                }
            } catch (e: CancellationException) { if (isCurrent(epoch, p) && e is kotlinx.coroutines.TimeoutCancellationException) finish(tr("Не удалось согласовать звонок"), CallResult.FAILED) }
            catch (e: Exception) { if (isCurrent(epoch, p)) finish(tr("Ошибка звонка"), CallResult.FAILED) }
        }
        timeoutJob = scope.launch { delay(45_000); if (isCurrent(epoch) && _session.value?.phase == Phase.RINGING) hangUp(tr("Нет ответа"), CallResult.MISSED) }
    }

    /** Вызывается после выдачи разрешений на микрофон (и камеру для видео). */
    fun accept() {
        val s = _session.value ?: return
        val offer = pendingOfferSdp ?: return
        if (!s.incoming || s.phase != Phase.RINGING) return
        if (!microphoneAllowed()) { _lastEnded.value = tr("Нет доступа к микрофону"); return }
        val epoch = generation
        stopRingtone(); Notifier.cancelIncomingCall(app)
        timeoutJob?.cancel()
        notifyOtherDevices(s.peerId)
        val cam = s.video && repo.state.value.settings.vidStartCam && cameraAllowed()
        _session.value = s.copy(phase = Phase.CONNECTING, camOn = cam)
        startConnectTimeout()
        if (CallService.start(app, cam).isFailure) return fail(tr("Не удалось запустить службу звонка"))
        prepareAudio()
        if (runCatching { createPeer(s.video) }.isFailure) return fail(tr("Не удалось создать соединение"))
        val p = pc ?: return fail(tr("Не удалось принять звонок"))
        val withEnc = pendingXk?.let { startCrypt(it) } == true
        pendingXk = null
        negotiationJob = scope.launch {
            try {
                withTimeout(15000) {
                    sdpLock.withLock {
                        p.setRemote(SessionDescription(SessionDescription.Type.OFFER, offer))
                        if (!isCurrent(epoch, p)) return@withLock
                        remoteDescSet = true; drainIce()
                        val d = p.makeAnswer()
                        if (!isCurrent(epoch, p)) return@withLock
                        p.setLocal(d)
                        if (!isCurrent(epoch, p)) return@withLock
                        val ans = signal("call-answer", s.peerId).put("sdp", d.description)
                        if (withEnc) ans.put("xa2", 1)
                        if (!publishInitial(ans)) finish(tr("Нет соединения с сервером"), CallResult.FAILED)
                    }
                }
            } catch (e: CancellationException) { if (isCurrent(epoch, p) && e is kotlinx.coroutines.TimeoutCancellationException) finish(tr("Не удалось согласовать звонок"), CallResult.FAILED) }
            catch (e: Exception) { if (isCurrent(epoch, p)) finish(tr("Ошибка соединения"), CallResult.FAILED) }
        }
    }

    fun decline() {
        val s = _session.value ?: return
        repo.sendCall(signal("call-reject", s.peerId))
        if (s.incoming && s.phase == Phase.RINGING) notifyOtherDevices(s.peerId)
        finish(null, CallResult.DECLINED)
    }

    fun hangUp(note: String? = null, result: CallResult = CallResult.DONE) {
        val s = _session.value ?: return
        if (s.incoming && s.phase == Phase.RINGING) { decline(); return }
        repo.sendCall(signal("call-end", s.peerId))
        finish(note, if (s.startedAt != null) CallResult.DONE else result)
    }

    fun toggleMic() {
        val s = _session.value ?: return
        val m = mixer
        if (m != null && s.sharing) m.micMuted = s.micOn   // звук устройства продолжает идти при выключенном микрофоне
        else audioTrack?.setEnabled(!s.micOn && focused)
        _session.value = s.copy(micOn = !s.micOn)
        if (!s.micOn) callAudioFocus.foreground()
    }

    fun toggleCamera() {
        val s = _session.value ?: return
        if (s.camOn) {
            videoTrack?.setEnabled(false)
            _session.value = s.copy(camOn = false)
            stopCapture()
            CallService.start(app, false, share = s.sharing)
        } else if (cameraAllowed()) {
            if (CallService.start(app, true, share = s.sharing).isFailure) {
                _lastEnded.value = tr("Не удалось включить камеру")
                return
            }
            _session.value = s.copy(camOn = true)
            restartCamera()
        } else _lastEnded.value = tr("Нет доступа к камере")
    }

    /** Счётчик перезапусков камеры: по нему экран пересоздаёт окно своего видео. */
    private val _cameraEpoch = MutableStateFlow(0)
    val cameraEpoch: StateFlow<Int> = _cameraEpoch.asStateFlow()
    private var camW = 1280; private var camH = 720; private var camFps = 30
    private var restartJob: Job? = null

    private var captureGeneration = 0L
    private var selectedFront: Boolean? = null

    private fun stopCapture() {
        captureGeneration++
        restartJob?.cancel(); restartJob = null
        val cap = capturer
        capturer = null
        runCatching { cap?.stopCapture() }
        runCatching { cap?.dispose() }
    }

    /** Камеру отобрала система или поток завис: перезапуск только для живой сессии с включённой камерой. */
    fun restartCamera() {
        if (_session.value?.camOn != true || !cameraAllowed()) return
        val src = videoSource ?: return
        val helper = surfaceHelper ?: return
        if (videoTrack == null) return
        stopCapture()
        val epoch = generation
        val captureEpoch = captureGeneration
        restartJob = scope.launch {
            delay(250)
            if (!isCurrent(epoch) || captureEpoch != captureGeneration || _session.value?.camOn != true || videoSource !== src || surfaceHelper !== helper) return@launch
            val cap = createCameraCapturer(captureEpoch)
            if (cap == null) { cameraFailed(epoch); return@launch }
            capturer = cap
            runCatching {
                cap.initialize(helper, app, src.capturerObserver)
                cap.startCapture(camW, camH, camFps)
                videoTrack?.setEnabled(true)
            }.onFailure { cameraFailed(epoch) }
            _cameraEpoch.value = _cameraEpoch.value + 1
        }
    }

    private fun cameraFailed(epoch: Long) {
        if (!isCurrent(epoch)) return
        stopCapture()
        videoTrack?.setEnabled(false)
        _session.value = _session.value?.copy(camOn = false)
        _lastEnded.value = tr("Камера недоступна")
        _session.value?.let { CallService.start(app, false, it.sharing) }
    }

    /** Приложение вернулось на передний план: если идёт видеозвонок с включённой камерой, проверяем и оживляем камеру. */
    fun onForeground() {
        val s = _session.value ?: return
        callAudioFocus.foreground()
        if (s.video && s.camOn && videoTrack != null && !s.sharing) restartCamera()
    }

    private fun cameraEvents(captureEpoch: Long) = object : CameraVideoCapturer.CameraEventsHandler {
        private fun failCapture() { scope.launch {
            if (captureEpoch == captureGeneration && _session.value?.camOn == true) cameraFailed(generation)
        } }
        override fun onCameraError(e: String?) { failCapture() }
        override fun onCameraDisconnected() { failCapture() }
        override fun onCameraFreezed(e: String?) { failCapture() }
        override fun onCameraOpening(name: String?) {}
        override fun onFirstFrameAvailable() {}
        override fun onCameraClosed() {}
    }

    private fun createCameraCapturer(captureEpoch: Long): CameraVideoCapturer? {
        if (!cameraAllowed()) return null
        val en = Camera2Enumerator(app)
        val wantFront = selectedFront ?: (repo.state.value.settings.vidFacing != "back")
        val name = en.deviceNames.firstOrNull { if (wantFront) en.isFrontFacing(it) else en.isBackFacing(it) }
            ?: en.deviceNames.firstOrNull() ?: return null
        val cap = en.createCapturer(name, cameraEvents(captureEpoch)) ?: return null
        selectedFront = en.isFrontFacing(name)
        _front.value = selectedFront == true
        return cap
    }

    private fun videoCfg(): Triple<Int, Int, Int> {
        val c = repo.state.value.settings
        val (w, h) = when (c.vidRes) { "480" -> 854 to 480; "1080" -> 1920 to 1080; else -> 1280 to 720 }
        return Triple(w, h, c.vidFps.coerceIn(10, 60))
    }

    private fun maxVideoBps() = repo.state.value.settings.vidMaxKbps.coerceIn(300, 8000) * 1000
    private fun initialVideoBudget(top: Int) = callVideoTarget(top, repo.state.value.settings.vidAdaptive, readCallNetworkBudget(app), null)

    private fun degradation() = when (repo.state.value.settings.vidDegrade) {
        "res" -> RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
        "balanced" -> RtpParameters.DegradationPreference.BALANCED
        else -> RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
    }

    fun switchCamera() {
        val cap = capturer ?: return
        val epoch = captureGeneration
        cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                scope.launch {
                    if (capturer !== cap || captureGeneration != epoch) return@launch
                    selectedFront = isFrontCamera
                    _front.value = isFrontCamera
                }
            }
            override fun onCameraSwitchError(error: String?) {}
        })
    }

    /** Включить камеру посреди звонка (в том числе в аудиозвонке). */
    fun enableCamera() {
        val s = _session.value ?: return
        val p = pc ?: return
        val f = factory ?: return
        if (s.phase != Phase.ACTIVE || !cameraAllowed()) return
        if (videoTrack != null) { if (!s.camOn) toggleCamera(); return }
        if (screenOnlySender) stopScreenShare()
        if (CallService.start(app, true).isFailure) { _lastEnded.value = tr("Не удалось включить камеру"); return }
        _session.value = s.copy(video = true, camOn = true)
        if (runCatching { startCamera(f, p) }.isFailure || videoTrack == null) {
            if (crypt != null) hangUp(tr("Не удалось защитить видеодорожку"), CallResult.FAILED) else cameraFailed(generation)
            return
        }
        updateProximity()
        renegotiate()
    }

    /**
     * Показ экрана. [resultCode]/[data] — ответ системного запроса MediaProjection. Параметры берутся из настроек:
     * качество (720/1080/исходное), частота кадров и звук устройства.
     */
    fun startScreenShare(resultCode: Int, data: Intent) {
        val s = _session.value ?: return
        if (s.phase != Phase.ACTIVE || screenTrack != null || pendingShare != null) return
        pendingShare = resultCode to data
        // MediaProjection можно получать только из сервиса переднего плана нужного типа: ждём, пока он поднимется
        if (CallService.start(app, s.camOn, share = true).isFailure) {
            onShareServiceFailed()
            return
        }
        val request = pendingShare
        scope.launch {
            delay(3000)
            if (pendingShare === request) onShareServiceFailed()
        }
    }

    /** CallService has actually called startForeground, not just been scheduled. */
    fun onCallServiceReady() { callAudioFocus.serviceReady() }

    fun onForegroundServiceFailed() {
        val s = _session.value ?: return
        if (!s.incoming || s.phase != Phase.RINGING) hangUp(tr("Не удалось запустить службу звонка: проверьте разрешения"), CallResult.FAILED)
    }

    fun onShareServiceFailed() {
        if (pendingShare == null) return
        pendingShare = null
        _lastEnded.value = tr("Не удалось запустить службу показа экрана")
        _session.value?.let { CallService.start(app, it.camOn) }
    }

    /** Сервис переднего плана с типом mediaProjection запущен — можно начинать захват. */
    fun onShareServiceReady() {
        val (code, data) = pendingShare ?: return
        pendingShare = null
        val s = _session.value ?: return
        val p = pc ?: return
        val f = factory ?: return
        val cfg = repo.state.value.settings
        runCatching {
            val mpm = app.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(code, data) ?: error(tr("нет MediaProjection"))
            // обязательно до создания виртуального дисплея (Android 14+)
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { scope.launch { stopScreenShare() } }
            }, Handler(Looper.getMainLooper()))
            projection = proj

            val fps = cfg.shareFps.coerceIn(5, 60)
            screenBps = when {
                cfg.shareRes == "720" -> if (fps > 30) 3_500_000 else 2_500_000
                cfg.shareRes == "1080" -> if (fps > 30) 6_000_000 else 4_000_000
                else -> if (fps > 30) 9_000_000 else 6_000_000
            }
            val cap = ProjectionCapturer(app, proj, cfg.shareRes)
            val helper = SurfaceTextureHelper.create("bag-screen", eglBase.eglBaseContext)
            val src = f.createVideoSource(true)
            cap.initialize(helper, app, src.capturerObserver)
            cap.startCapture(0, 0, fps)
            val track = f.createVideoTrack("bag-screen", src)
            screenCapturer = cap; screenHelper = helper; screenSource = src; screenTrack = track

            // звук устройства (Android 10+)
            var withAudio = false
            if (cfg.shareAudio && Build.VERSION.SDK_INT >= 29 && androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                _lastEnded.value = tr("Нет доступа к записи звука: разрешите микрофон в настройках приложения, иначе звук устройства не передать")
            } else if (cfg.shareAudio && Build.VERSION.SDK_INT >= 29) {
                val m = ScreenAudioMixer()
                if (m.start(proj)) {
                    // выключенный микрофон не должен глушить звук устройства: трек остаётся включённым, а голос обнуляем в миксере
                    m.micMuted = !s.micOn
                    if (!s.micOn) audioTrack?.setEnabled(focused)
                    mixer = m; mixerRef = m; withAudio = true
                    // через несколько секунд проверяем, идёт ли звук, и честно говорим, если нет
                    scope.launch {
                        delay(7000)
                        if (mixer === m) {
                            if (m.mixCalls == 0) _lastEnded.value = tr("Звук устройства не передаётся: аудиомодуль не запросил данные. Переподключите показ экрана")
                            else if (m.peak < 50) _lastEnded.value = tr("Звук устройства пока не слышен: включите воспроизведение. Некоторые приложения запрещают захват своего звука")
                        }
                    }
                } else _lastEnded.value = tr("Звук устройства захватить не удалось — показываем только экран")
            }

            val old = videoSender
            if (old != null) old.setTrack(track, false)
            else { videoSender = p.addTrack(track, listOf("bag-s0")); screenOnlySender = true; check(crypt?.attachSender(videoSender) != false) }
            videoSender?.let { snd ->
                val params = snd.parameters
                params.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                params.encodings.forEach { it.maxBitrateBps = initialVideoBudget(screenBps); it.minBitrateBps = null; it.maxFramerate = fps; it.networkPriority = 1; it.bitratePriority = 1.0 }
                snd.parameters = params
            }
            startTuning()
            _session.value = _session.value?.copy(sharing = true, video = true, shareAudio = withAudio)
            sendShareFlag(s.peerId, true)
            if (screenOnlySender) renegotiate()
        }.onFailure {
            val unprotected = crypt != null && screenOnlySender
            stopScreenShare()
            if (unprotected) hangUp(tr("Не удалось защитить демонстрацию экрана"), CallResult.FAILED)
            else _lastEnded.value = tr("Не удалось показать экран")
        }
    }

    private fun sendShareFlag(peerId: String, on: Boolean) {
        repo.sendCall(signal("call-sdp", peerId).put("share", on))
    }

    /** Single serialized negotiation path for camera/share changes and ICE restart. */
    private fun renegotiate(iceRestart: Boolean = false) {
        val p = pc ?: return
        val epoch = generation
        negotiationPending = true
        iceRestartPending = iceRestartPending || iceRestart
        scope.launch {
            try {
                withTimeout(15000) {
                    sdpLock.withLock {
                        if (!isCurrent(epoch, p) || !negotiationPending || !remoteDescSet ||
                            p.signalingState() != PeerConnection.SignalingState.STABLE) return@withLock
                        val restart = iceRestartPending
                        negotiationPending = false; iceRestartPending = false
                        val d = p.makeOffer(restart)
                        if (!isCurrent(epoch, p)) return@withLock
                        p.setLocal(d)
                        if (!isCurrent(epoch, p)) return@withLock
                        val s = _session.value ?: return@withLock
                        if (!repo.sendCall(signal("call-sdp", s.peerId).put("sdpType", "offer").put("sdp", d.description))) {
                            finish(tr("Нет соединения с сервером"), CallResult.FAILED)
                        }
                    }
                }
            } catch (e: CancellationException) { if (isCurrent(epoch, p) && e is kotlinx.coroutines.TimeoutCancellationException) finish(tr("Ошибка согласования звонка"), CallResult.FAILED) }
            catch (e: Exception) { if (isCurrent(epoch, p)) finish(tr("Ошибка согласования звонка"), CallResult.FAILED) }
        }
    }

    fun stopScreenShare(refreshService: Boolean = true) {
        pendingShare = null
        val was = screenTrack != null || screenCapturer != null || projection != null
        if (!was) return
        val s = _session.value
        runCatching { videoSender?.setTrack(if (screenOnlySender) null else videoTrack, false) }
        screenOnlySender = false
        mixerRef = null
        val hadMixer = mixer != null
        runCatching { mixer?.stop() }
        mixer = null
        
        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenTrack?.dispose() }
        runCatching { screenSource?.dispose() }
        runCatching { screenHelper?.dispose() }
        runCatching { projection?.stop() }
        screenCapturer = null; screenTrack = null; screenSource = null; screenHelper = null; projection = null
        runCatching {
            videoSender?.let { snd ->
                val params = snd.parameters
                params.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
                params.encodings.forEach { it.maxBitrateBps = initialVideoBudget(maxVideoBps()); it.minBitrateBps = null; it.maxFramerate = camFps; it.networkPriority = 1; it.bitratePriority = 1.0 }
                snd.parameters = params
            }
        }
        if (s != null) {
            // если во время показа микрофон был «выключен» только в миксере — теперь выключаем сам трек
            if (!s.micOn) audioTrack?.setEnabled(false)
            _session.value = _session.value?.copy(sharing = false, shareAudio = false)
            if (refreshService) {
                sendShareFlag(s.peerId, false)
                CallService.start(app, s.camOn)
            }
        }
    }

    /**
     * Обработка голоса WebRTC (шумоподавление, АРУ) принимает музыку и звуки из игр за шум и портит их.
     * Пока идёт показ экрана со звуком устройства, оставляем только эхоподавление и подмену дорожки без пересогласования;
     * после показа возвращаем полный набор обработки.
     */
    private fun swapAudioProcessing(voiceMode: Boolean) {
        val f = factory ?: return
        val snd = audioSender ?: return
        val enabled = audioTrack?.enabled() ?: false
        val c = voiceConstraints(repo.state.value.settings, voiceMode)
        runCatching {
            val src = f.createAudioSource(c)
            val tr = f.createAudioTrack(if (voiceMode) "bag-a0" else "bag-a1", src)
            tr.setEnabled(enabled)
            snd.setTrack(tr, false)
            val oldT = audioTrack; val oldS = audioSource
            audioTrack = tr; audioSource = src
            runCatching { oldT?.dispose() }; runCatching { oldS?.dispose() }
        }
    }

    /** Кнопка динамика: громкая связь вкл/выкл (при этом звук уходит с гарнитуры на телефон). */
    fun toggleSpeaker() {
        val s = _session.value ?: return
        speakerWanted = !s.speakerOn
        btWanted = false
        callAudioFocus.foreground()
        applyRoute()
    }

    /** Кнопка Bluetooth: переключить звук между гарнитурой и телефоном. */
    fun toggleBluetooth() {
        val s = _session.value ?: return
        if (!s.btAvailable) return
        btWanted = !s.btOn
        if (!btWanted) speakerWanted = speakerWanted ?: s.video
        applyRoute()
    }

    // ------------------------------------------------------------------ сигналинг
    /** Звонок принят/отклонён здесь — на остальных моих устройствах звонок прекращает звонить. */
    private fun notifyOtherDevices(peer: String) {
        val me = repo.myId ?: return
        repo.sendCall(signal("call-taken", me, device = null).put("peer", peer))
    }

    private suspend fun onSignal(m: JSONObject) {
        val from = m.optString("from")
        if (m.has("gid")) return
        val id = m.optString("cid")
        if (id.length > 64) return
        when (m.optString("type")) {
            "call-taken" -> {
                if (from != repo.myId) return
                val s = _session.value ?: return
                if (s.incoming && s.phase == Phase.RINGING && s.peerId == m.optString("peer") &&
                    (if (peerHasCallId) id == callId else id.isEmpty() || id == callId)) {
                    rememberCompleted()
                    _session.value = null
                    timeoutJob?.cancel()
                    stopRingtone(); Notifier.cancelIncomingCall(app)
                    pendingOfferSdp = null
                    releaseMedia()
                }
            }
            "call-offer" -> {
                if (from.isBlank() || from == repo.myId || id in completedCalls) return
                val sdp = m.optString("sdp").takeIf { it.isNotEmpty() && it.length <= 262144 } ?: return
                val device = m.optString("fromDevice").ifBlank { null }
                fun reject(reason: String) {
                    if (repo.devices.value.size <= 1) repo.sendCall(signal("call-reject", from, id, device).put("reason", reason))
                }
                if (!repo.state.value.settings.webrtcCalls) { reject("disabled"); return }
                var glare = false
                val cur = _session.value
                if (cur != null && cur.peerId == from && id.isNotEmpty() && id == callId) return
                if (cur != null && !cur.incoming && cur.peerId == from && cur.phase == Phase.RINGING) {
                    // Deterministic glare resolution; stale callbacks cannot affect the new call.
                    if ((repo.myId ?: "") < from) return
                    rememberCompleted()
                    timeoutJob?.cancel()
                    _session.value = null
                    releaseMedia()
                    CallService.stop(app)
                    glare = true
                } else if (cur != null || groupBusy()) { reject("busy"); return }
                val video = m.optBoolean("video")
                resetSession(id, id.isNotEmpty(), device)
                val epoch = generation
                pendingOfferSdp = sdp
                pendingXk = if (repo.state.value.settings.callEnc) decodeCallKey(m.optString("xk2")) else null
                pendingIce.clear(); remoteDescSet = false
                _session.value = CallSession(from, video, incoming = true, phase = Phase.RINGING, camOn = false)
                if (glare) { accept(); return }
                if (repo.state.value.settings.notifyCalls) {
                    startRingtone()
                    if (!repo.appInForeground) Notifier.incomingCall(app, repo.nameOf(from), video)
                }
                timeoutJob = scope.launch { delay(45_000); if (isCurrent(epoch) && _session.value?.phase == Phase.RINGING) finish(null, CallResult.MISSED) }
            }
            "call-answer" -> {
                val s = _session.value ?: return
                val p = pc ?: return
                val answer = m.optString("sdp").takeIf { it.isNotEmpty() && it.length <= 262144 } ?: return
                if (from != s.peerId || s.incoming || s.phase != Phase.RINGING || !matches(m, bindDevice = true)) return
                val epoch = generation
                timeoutJob?.cancel()
                _session.value = s.copy(phase = Phase.CONNECTING)
                startConnectTimeout()
                if (m.optInt("xa2") == 1 && cryptKey?.let { startCrypt(it) } != true) {
                    hangUp(tr("Не удалось включить согласованное шифрование кадров"), CallResult.FAILED)
                    return
                }
                cryptKey = null
                try {
                    withTimeout(15000) { sdpLock.withLock {
                        if (!isCurrent(epoch, p)) return@withLock
                        p.setRemote(SessionDescription(SessionDescription.Type.ANSWER, answer))
                        if (!isCurrent(epoch, p)) return@withLock
                        remoteDescSet = true; drainIce()
                    } }
                } catch (e: Exception) { if (isCurrent(epoch, p)) finish(tr("Ошибка соединения"), CallResult.FAILED) }
            }
            "call-sdp" -> {
                val s = _session.value ?: return
                val p = pc ?: return
                if (from != s.peerId || !matches(m) || s.phase == Phase.RINGING) return
                if (m.has("share")) {
                    _session.value = s.copy(peerSharing = m.optBoolean("share"))
                    if (!m.has("sdp")) return
                }
                if (!remoteDescSet) return
                val sdp = m.optString("sdp").takeIf { it.isNotEmpty() && it.length <= 262144 } ?: return
                val type = m.optString("sdpType")
                if (type != "offer" && type != "answer") return
                val epoch = generation
                try {
                    withTimeout(15000) { sdpLock.withLock {
                        if (!isCurrent(epoch, p)) return@withLock
                        val state = p.signalingState()
                        if (type == "offer") {
                            if (state != PeerConnection.SignalingState.STABLE) {
                                // Perfect negotiation: the higher account ID yields on glare.
                                if ((repo.myId ?: "") < from || state != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return@withLock
                                p.setLocal(SessionDescription(SessionDescription.Type.ROLLBACK, ""))
                                negotiationPending = true
                            }
                            p.setRemote(SessionDescription(SessionDescription.Type.OFFER, sdp))
                            if (!isCurrent(epoch, p)) return@withLock
                            val d = p.makeAnswer()
                            if (!isCurrent(epoch, p)) return@withLock
                            p.setLocal(d)
                            if (!isCurrent(epoch, p)) return@withLock
                            repo.sendCall(signal("call-sdp", s.peerId).put("sdpType", "answer").put("sdp", d.description))
                        } else if (state == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                            p.setRemote(SessionDescription(SessionDescription.Type.ANSWER, sdp))
                        }
                    } }
                    if (isCurrent(epoch, p) && negotiationPending) renegotiate()
                } catch (e: Exception) { if (isCurrent(epoch, p)) _lastEnded.value = tr("Не удалось обновить параметры звонка") }
            }
            "ice" -> {
                val s = _session.value ?: return
                if (from != s.peerId || !matches(m)) return
                val candidate = m.optString("candidate").takeIf { it.isNotEmpty() && it.length <= 8192 } ?: return
                val index = m.optInt("sdpMLineIndex", -1)
                if (index < 0) return
                val c = IceCandidate(m.optString("sdpMid"), index, candidate)
                if (remoteDescSet && pc != null) runCatching { pc?.addIceCandidate(c) }
                else if (pendingIce.size < 256) pendingIce.add(m.optString("fromDevice").ifBlank { null } to c)
            }
            "call-end" -> {
                val s = _session.value ?: return
                if (from != s.peerId || !matches(m)) return
                val result = if (s.incoming && s.phase == Phase.RINGING) CallResult.MISSED else CallResult.DONE
                finish(if (result == CallResult.MISSED) null else tr("Собеседник завершил звонок"), result)
            }
            "call-reject" -> {
                val s = _session.value ?: return
                if (from != s.peerId || s.phase != Phase.RINGING || !matches(m)) return
                val reason = m.optString("reason")
                finish(
                    when (reason) { "busy" -> tr("Абонент занят"); "disabled" -> tr("У абонента отключены звонки"); else -> tr("Звонок отклонён") },
                    CallResult.DECLINED,
                )
            }
            "undelivered" -> {
                val s = _session.value ?: return
                if (m.optString("to") == s.peerId && !s.incoming && s.phase == Phase.RINGING && matches(m)) {
                    finish(tr("Абонент не в сети"), CallResult.MISSED)
                }
            }
        }
    }

    private fun drainIce() {
        pendingIce.forEach { (fromDevice, candidate) ->
            if (peerDevice == null || fromDevice == null || fromDevice == peerDevice) runCatching { pc?.addIceCandidate(candidate) }
        }
        pendingIce.clear()
    }

    // ------------------------------------------------------------------ WebRTC
    /** Общая фабрика WebRTC для групповых звонков (один модуль звука на приложение). */
    internal fun sharedFactory(): PeerConnectionFactory = ensureFactory()

    private fun ensureFactory(): PeerConnectionFactory {
        factory?.let { return it }
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
        // свой модуль звука: через него подмешиваем звук устройства при показе экрана
        val cs = repo.state.value.settings
        val adm = JavaAudioDeviceModule.builder(app)
            // шумоподавление и эхоподавление: программные WebRTC (как в Windows) или встроенные в телефон; читается один раз при запуске
            .setUseHardwareNoiseSuppressor(cs.callHwNs)
            .setUseHardwareAcousticEchoCanceler(cs.callHwAec)
            .setAudioRecordDataCallback(object : AudioRecordDataCallback {
                override fun onAudioDataRecorded(audioFormat: Int, channelCount: Int, sampleRate: Int, audioBuffer: java.nio.ByteBuffer) {
                    mixerRef?.mix(audioBuffer, sampleRate, channelCount)
                }
            })
            .createAudioDeviceModule()
        val f = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        factory = f
        return f
    }

    private fun createPeer(video: Boolean) {
        val f = ensureFactory()
        val servers = mutableListOf(
            PeerConnection.IceServer.builder(BuildConfig.STUN_URL).createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        )
        repo.turn?.let { t ->
            val arr = t.optJSONArray("urls")
            val urls = if (arr == null) emptyList() else (0 until arr.length()).map { arr.getString(it) }
            if (urls.isNotEmpty()) {
                servers += PeerConnection.IceServer.builder(urls)
                    .setUsername(t.optString("username")).setPassword(t.optString("credential")).createIceServer()
            }
        }
        val cfg = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
            iceCandidatePoolSize = 2
        }
        val peer = f.createPeerConnection(cfg, observer(generation)) ?: return
        pc = peer
        val audioConstraints = voiceConstraints(repo.state.value.settings)
        audioSource = f.createAudioSource(audioConstraints)
        audioTrack = f.createAudioTrack("bag-a0", audioSource).also {
            it.setEnabled(focused)
            audioSender = peer.addTrack(it, listOf("bag-s0"))
        }
        configureVoicePriority(audioSender)
        crypt?.attachSender(audioSender)
        if (video) startCamera(f, peer)
    }

    private fun startCamera(f: PeerConnectionFactory, peer: PeerConnection) {
        surfaceHelper = SurfaceTextureHelper.create("bag-capture", eglBase.eglBaseContext)
        val src = f.createVideoSource(false)
        // WebRTC Camera2Session already normalizes sensor rotation and front-camera reflection.
        // Keep its texture transform intact for both preview and transmission.
        videoSource = src
        val (vw, vh, vf) = videoCfg()
        camW = vw; camH = vh; camFps = vf
        val track = f.createVideoTrack("bag-v0", src)
        track.setEnabled(false)
        videoTrack = track
        val sender = peer.addTrack(track, listOf("bag-s0"))
        videoSender = sender
        check(crypt?.attachSender(sender) != false)
        runCatching {
            val params = sender.parameters
            params.degradationPreference = degradation()
            params.encodings.forEach {
                it.maxBitrateBps = initialVideoBudget(maxVideoBps()); it.minBitrateBps = null; it.maxFramerate = vf
                it.networkPriority = 1
                it.bitratePriority = 1.0
            }
            sender.parameters = params
        }
        startTuning()
        _localVideo.value = track
        if (_session.value?.camOn == true) restartCamera()
    }

    /** Как в VAV: раз в 4 секунды смотрим доступную исходящую полосу и подстраиваем потолок битрейта под неё. */
    private fun startTuning() {
        tuneJob?.cancel()
        tuneJob = scope.launch {
            delay(3000)
            while (true) {
                tuneOnce()
                delay(4000)
            }
        }
    }

    /**
     * Дополнительный слой объявляется активным только после установки всех
     * имеющихся шифраторов и подтверждения расшифровки кадра. После согласования
     * не отключаем защиту молча: длительная ошибка завершает звонок.
     */
    private fun startCrypt(key: ByteArray): Boolean {
        val f = factory ?: return false
        val c = runCatching { FrameCrypt(f, key) }.getOrNull() ?: return false
        if (!c.attachSender(audioSender) || !c.attachSender(videoSender)) { c.dispose(); return false }
        val receiversOk = pc?.receivers?.all { c.attachReceiver(it) } ?: true
        if (!receiversOk) { c.dispose(); return false }
        crypt = c
        _session.value = _session.value?.copy(enc = "pending")
        val epoch = generation
        cryptJob?.cancel()
        cryptJob = scope.launch {
            while (crypt === c && isCurrent(epoch)) {
                delay(1000)
                if (!isCurrent(epoch) || crypt !== c) break
                if (c.failingFor(6000)) {
                    hangUp(tr("Не удалось расшифровать кадры; звонок завершён без отключения защиты"), CallResult.FAILED)
                    break
                }
                if (c.decrypted) _session.value = _session.value?.copy(enc = "on")
            }
        }
        return true
    }

    /** Раз в 2 секунды читаем статистику соединения для индикатора качества связи. */
    private fun startQuality() {
        if (qualityJob?.isActive == true) return
        meter = LinkMeter()
        qualityJob = scope.launch {
            while (true) {
                delay(2000)
                val p = pc ?: continue
                runCatching {
                    p.getStats { report: RTCStatsReport ->
                        if (pc === p) _quality.value = meter.update(LinkMeter.read(report), System.currentTimeMillis())
                    }
                }
            }
        }
    }

    private fun tuneOnce() {
        val p = pc ?: return
        val sender = videoSender ?: return
        p.getStats { report: RTCStatsReport ->
            if (pc !== p || videoSender !== sender) return@getStats
            val avail = availableRtpBudget(report)
            val top = if (screenTrack != null) screenBps else maxVideoBps()
            val target = callVideoTarget(top, repo.state.value.settings.vidAdaptive, readCallNetworkBudget(app), avail)
            runCatching {
                val params = sender.parameters
                var changed = false
                params.encodings.forEach {
                    val cur = it.maxBitrateBps?.toLong()
                    // не дёргаем кодек из-за мелких колебаний
                    if (cur == null || kotlin.math.abs(cur - target.toLong()) > target / 10) { it.maxBitrateBps = target; changed = true }
                }
                if (changed) sender.parameters = params
            }
        }
    }

    private fun observer(epoch: Long) = object : PeerConnection.Observer {
        override fun onIceCandidate(c: IceCandidate) {
            scope.launch {
                if (!isCurrent(epoch)) return@launch
                val peerId = _session.value?.peerId ?: return@launch
                if (initialSdpSent) sendIce(c, peerId)
                else if (outgoingIce.size < 256) outgoingIce.add(c)
            }
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            scope.launch {
                if (!isCurrent(epoch)) return@launch
                _session.value?.let { _session.value = it.copy(ice = state.name.lowercase()) }
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> {
                        disconnectJob?.cancel(); connectJob?.cancel()
                        restartAttempts = 0
                        val s = _session.value ?: return@launch
                        if (s.startedAt == null) {
                            _session.value = s.copy(phase = Phase.ACTIVE, startedAt = System.currentTimeMillis())
                            updateProximity()
                        }
                        launch { delay(2500); if (isCurrent(epoch)) probeRoute() }
                        startQuality()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        // кратковременная потеря сети: даём шанс восстановиться, затем перезапускаем ICE
                        disconnectJob?.cancel()
                        disconnectJob = launch {
                            delay(3000); if (isCurrent(epoch)) restartIce()
                            delay(17_000); if (isCurrent(epoch)) hangUp(tr("Соединение потеряно"), CallResult.FAILED)
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        val s = _session.value ?: return@launch
                        if (s.startedAt != null) {
                            restartIce()
                            disconnectJob?.cancel()
                            disconnectJob = launch { delay(20_000); if (isCurrent(epoch)) hangUp(tr("Соединение потеряно"), CallResult.FAILED) }
                        } else {
                            finish(tr("Не удалось установить соединение: сеть блокирует прямой канал. Проверьте TURN-сервер"), CallResult.FAILED)
                        }
                    }
                    else -> {}
                }
            }
        }

        override fun onTrack(t: RtpTransceiver) {
            if (!isCurrent(epoch)) return
            // Attach synchronously before frames are decoded, retaining generation protection.
            val receiver = t.receiver
            if (crypt?.attachReceiver(receiver) == false) scope.launch {
                if (isCurrent(epoch)) hangUp(tr("Не удалось включить шифрование кадров"), CallResult.FAILED)
            }
            val tr = receiver.track()
            if (tr is AudioTrack) scope.launch { if (isCurrent(epoch)) configureRemoteAudio(tr) }
            if (tr is VideoTrack) scope.launch {
                if (!isCurrent(epoch)) return@launch
                _remoteVideo.value = tr
                _session.value?.let { if (!it.video) { _session.value = it.copy(video = true, camOn = false); updateProximity() } }
            }
        }

        override fun onSignalingChange(s: PeerConnection.SignalingState) {}
        override fun onIceConnectionReceivingChange(b: Boolean) {}
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
        override fun onAddStream(s: MediaStream) {}
        override fun onRemoveStream(s: MediaStream) {}
        override fun onDataChannel(d: DataChannel) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {}
    }

    private fun startConnectTimeout() {
        connectJob?.cancel()
        val epoch = generation
        connectJob = scope.launch {
            delay(30_000)
            val s = _session.value
            if (isCurrent(epoch) && s != null && s.startedAt == null) finish(tr("Не удалось установить соединение. Проверьте интернет у обоих телефонов"), CallResult.FAILED)
        }
    }

    /** Перезапуск ICE (смена сети Wi‑Fi ↔ мобильная). Инициирует только звонивший. */
    private fun restartIce() {
        val s = _session.value ?: return
        if (s.incoming || restartAttempts >= 4) return
        restartAttempts++
        renegotiate(iceRestart = true)
    }

    /** Узнаём, идёт ли звонок напрямую (host/srflx) или через TURN-сервер (relay). */
    private fun probeRoute() {
        val p = pc ?: return
        p.getStats { report: RTCStatsReport ->
            val map = report.statsMap
            val pair = map.values.firstOrNull {
                it.type == "candidate-pair" && it.members["state"] == "succeeded" && it.members["nominated"] == true
            } ?: return@getStats
            val local = map[pair.members["localCandidateId"] as? String]?.members?.get("candidateType") as? String
            val remote = map[pair.members["remoteCandidateId"] as? String]?.members?.get("candidateType") as? String
            val route = if (local == "relay" || remote == "relay") "relay" else "p2p"
            scope.launch { if (pc === p) _session.value?.let { _session.value = it.copy(route = route) } }
        }
    }

    /** Экран гаснет у уха во время аудиозвонка (датчик приближения). */
    @Suppress("DEPRECATION")
    private fun updateProximity() {
        val s = _session.value
        val phoneEarpiece = runCatching {
            if (Build.VERSION.SDK_INT >= 31) audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            else !audioManager.isSpeakerphoneOn && !audioManager.isBluetoothScoOn && !wiredPresent()
        }.getOrDefault(false)
        val need = s != null && !s.video && phoneEarpiece && !s.btOn && s.phase == Phase.ACTIVE
        runCatching {
            if (need) {
                if (proximityLock == null) {
                    val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
                    if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                        proximityLock = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "bag:proximity")
                    }
                }
                proximityLock?.takeIf { !it.isHeld }?.acquire(4 * 3600_000L)
            } else {
                proximityLock?.takeIf { it.isHeld }?.release()
            }
        }
    }

    // ------------------------------------------------------------------ завершение
    private fun fail(note: String) { hangUp(note, CallResult.FAILED) }

    private fun finish(note: String?, result: CallResult) {
        val s = _session.value ?: return
        rememberCompleted()
        _session.value = null
        timeoutJob?.cancel(); disconnectJob?.cancel(); connectJob?.cancel()
        stopRingtone(); Notifier.cancelIncomingCall(app)
        releaseMedia()
        CallService.stop(app)
        val dur = s.startedAt?.let { ((System.currentTimeMillis() - it) / 1000).toInt() } ?: 0
        repo.addCallLog(CallLog(s.peerId, s.incoming, s.video, result, System.currentTimeMillis(), dur))
        _lastEnded.value = note
    }

    private fun releaseMedia() {
        generation++
        negotiationJob?.cancel(); negotiationJob = null
        stopCapture()
        stopScreenShare(refreshService = false)
        tuneJob?.cancel(); tuneJob = null; videoSender = null
        qualityJob?.cancel(); qualityJob = null; _quality.value = LinkQuality()
        cryptJob?.cancel(); cryptJob = null
        crypt?.dispose(); crypt = null; cryptKey = null; pendingXk = null
        runCatching { pc?.close() }
        runCatching { pc?.dispose() }
        runCatching { surfaceHelper?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        pc = null; capturer = null; surfaceHelper = null; videoTrack = null; videoSource = null
        audioTrack = null; audioSource = null; audioSender = null
        _localVideo.value = null; _remoteVideo.value = null
        pendingOfferSdp = null; pendingIce.clear(); remoteDescSet = false; restartAttempts = 0
        outgoingIce.clear(); initialSdpSent = false; negotiationPending = false; iceRestartPending = false
        updateProximity()
        restoreAudio()
    }

    // ------------------------------------------------------------------ звук
    @Suppress("DEPRECATION")
    private fun prepareAudio() {
        audioPrepared = true
        callAudioFocus.prepare()
        val epoch = generation
        speakerWanted = null
        btWanted = true
        // гарнитуру подключили/отключили посреди звонка — переключаем звук сразу
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                if (added.any { isBt(it) }) btWanted = true
                applyRoute()
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { applyRoute() }
        }
        deviceCb = cb
        runCatching { audioManager.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper())) }
        if (Build.VERSION.SDK_INT >= 31) runCatching {
            val listener = AudioManager.OnCommunicationDeviceChangedListener {
                if (isCurrent(epoch)) refreshActualRoute()
            }
            communicationListener = listener
            val mode = AudioManager.OnModeChangedListener { if (isCurrent(epoch) && requestedFocus.enabled) applyFocusRoute() }
            modeListener = mode
            audioManager.addOnModeChangedListener(app.mainExecutor, mode)
            audioManager.addOnCommunicationDeviceChangedListener(java.util.concurrent.Executor { Handler(Looper.getMainLooper()).post(it) }, listener)
        }
    }

    private fun onFocusChanged(state: CallAudioState) {
        requestedFocus = state
        audioRouteRetry?.cancel(); audioRouteRetry = null
        applyFocusRoute()
    }

    private fun applyFocusRoute() {
        val s = _session.value
        val mayUse = s != null && requestedFocus.enabled && routeLease.claimMode()
        focused = mayUse
        playoutVolume = if (mayUse) requestedFocus.playoutVolume else 0.0
        if (mayUse) applyRoute()
        runCatching { audioTrack?.setEnabled(mayUse && (s?.micOn == true || mixer != null)) }
        pc?.receivers?.forEach { receiver -> (receiver.track() as? AudioTrack)?.let(::configureRemoteAudio) }
        if (!mayUse) routeLease.release()
        if (s != null && requestedFocus.enabled && (!mayUse || Build.VERSION.SDK_INT < 31) && audioRouteRetry?.isActive != true) {
            // GAIN can be delivered slightly before Phone relinquishes its mode.
            // Never claim the radio's audio mode; retry only while focus is ours.
            val epoch = generation
            audioRouteRetry = scope.launch {
                while (isCurrent(epoch) && requestedFocus.enabled && (!focused || Build.VERSION.SDK_INT < 31)) {
                    delay(500)
                    val safe = runCatching { callCanClaimCommunicationMode(audioManager.mode) }.getOrDefault(false)
                    if (isCurrent(epoch) && requestedFocus.enabled && (!focused || !safe)) applyFocusRoute()
                }
            }
        }
    }

    private fun configureRemoteAudio(track: AudioTrack) {
        runCatching { track.setVolume(playoutVolume) }
        runCatching { track.setEnabled(focused) }
    }

    private fun isBt(d: AudioDeviceInfo): Boolean = when (d.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> true
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID -> Build.VERSION.SDK_INT >= 31
        else -> false
    }

    private fun btDevice(): AudioDeviceInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            audioManager.availableCommunicationDevices.firstOrNull { isBt(it) }
        } else {
            val outs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ?: outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        }
    }.getOrNull()

    private fun wiredPresent(): Boolean = runCatching {
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }.getOrDefault(false)

    /**
     * Выбор устройства звука: гарнитура Bluetooth (звук и её микрофон) → иначе проводные наушники →
     * иначе динамик (видеозвонок) или разговорный динамик (аудиозвонок). Звук и микрофон идут через одно устройство.
     */
    @Suppress("DEPRECATION")
    private fun applyRoute() {
        val s0 = _session.value ?: return
        if (!focused) return
        runCatching {
            val bt = btDevice()
            val useBt = bt != null && btWanted
            var speaker = false
            if (useBt) {
                if (Build.VERSION.SDK_INT >= 31) {
                    routeLease.selectModern { audioManager.setCommunicationDevice(bt!!) }
                } else {
                    routeLease.selectLegacyBluetooth()
                }
            } else {
                speaker = speakerWanted ?: (s0.video && !wiredPresent())
                if (Build.VERSION.SDK_INT >= 31) {
                    val list = audioManager.availableCommunicationDevices
                    val target = if (speaker) list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    else list.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
                        ?: list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    routeLease.selectModern(target?.let { device -> { audioManager.setCommunicationDevice(device) } })
                } else {
                    routeLease.selectLegacySpeaker(speaker)
                }
            }
        }
        refreshActualRoute()
    }

    @Suppress("DEPRECATION")
    private fun refreshActualRoute() {
        val cur = _session.value ?: return
        runCatching {
            val bt = btDevice()
            val device = if (Build.VERSION.SDK_INT >= 31) audioManager.communicationDevice else null
            val speaker = if (Build.VERSION.SDK_INT >= 31) device?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else audioManager.isSpeakerphoneOn
            val bluetooth = if (Build.VERSION.SDK_INT >= 31) device?.let { isBt(it) } == true else audioManager.isBluetoothScoOn
            _session.value = cur.copy(speakerOn = speaker, btAvailable = bt != null, btOn = bluetooth)
        }
        updateProximity()
    }

    @Suppress("DEPRECATION")
    private fun restoreAudio() {
        if (!audioPrepared) return
        audioPrepared = false
        callAudioFocus.stop()
        requestedFocus = CallAudioState.IDLE
        audioRouteRetry?.cancel(); audioRouteRetry = null
        if (Build.VERSION.SDK_INT >= 31) runCatching { modeListener?.let { audioManager.removeOnModeChangedListener(it) } }
        modeListener = null
        runCatching { deviceCb?.let { audioManager.unregisterAudioDeviceCallback(it) } }
        deviceCb = null
        if (Build.VERSION.SDK_INT >= 31) runCatching { communicationListener?.let { audioManager.removeOnCommunicationDeviceChangedListener(it) } }
        communicationListener = null
        focused = false
        playoutVolume = 0.0
        routeLease.release()
    }

    private fun startRingtone() {
        incomingSilenced = false
        runCatching {
            ringtone = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.also { it.play() }
        }
    }

    /** Silence only an unanswered incoming call; it can still be accepted or declined. */
    fun silenceIncomingRingtone(): Boolean {
        val s = _session.value ?: return false
        if (!s.incoming || s.phase != Phase.RINGING) return false
        stopRingtone()
        if (!incomingSilenced && repo.state.value.settings.notifyCalls) {
            incomingSilenced = true
            Notifier.silenceIncomingCall(app, repo.nameOf(s.peerId), s.video)
        }
        return true
    }

    private fun stopRingtone() { runCatching { ringtone?.stop() }; ringtone = null }
}
