package app.bag.messenger.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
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
private const val MIN_VIDEO_BPS = 250_000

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
    /** Шифрование кадров: "" — нет, "on" — включено, "off" — отключено из-за ошибки расшифровки. */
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
    private var crypt: FrameCrypt? = null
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
    private var pc: PeerConnection? = null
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

    private var pendingOfferSdp: String? = null
    private val pendingIce = mutableListOf<IceCandidate>()
    private var remoteDescSet = false
    private var ringtone: Ringtone? = null
    private var timeoutJob: Job? = null
    private var disconnectJob: Job? = null
    private var connectJob: Job? = null
    private var restartAttempts = 0
    private var focusRequest: AudioFocusRequest? = null
    private var proximityLock: PowerManager.WakeLock? = null
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    init {
        scope.launch { repo.callSignals.collect { onSignal(it) } }
    }

    // ------------------------------------------------------------------ публичное API
    fun startCall(peerId: String, video: Boolean) {
        if (_session.value != null || groupBusy()) return
        if (!repo.state.value.settings.webrtcCalls) { _lastEnded.value = "Звонки по WebRTC отключены в настройках"; return }
        _session.value = CallSession(peerId, video, incoming = false, phase = Phase.RINGING, camOn = video)
        cryptKey = if (repo.state.value.settings.callEnc) newCallKey() else null
        prepareAudio()
        CallService.start(app, video)
        createPeer(video)
        val p = pc ?: return fail("Не удалось начать звонок")
        p.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(d: SessionDescription) {
                p.setLocalDescription(SdpAdapter(), d)
                val offer = JSONObject().put("type", "call-offer").put("to", peerId).put("sdp", d.description).put("video", video)
                cryptKey?.let { offer.put("xk2", encodeCallKey(it)) }
                if (!repo.sendCall(offer)) {
                    scope.launch { finish("Нет соединения с сервером", CallResult.FAILED) }
                }
            }
            override fun onCreateFailure(e: String?) { scope.launch { finish("Ошибка звонка", CallResult.FAILED) } }
        }, MediaConstraints())
        timeoutJob = scope.launch { delay(45_000); if (_session.value?.phase == Phase.RINGING) hangUp("Нет ответа", CallResult.MISSED) }
    }

    /** Вызывается после выдачи разрешений на микрофон (и камеру для видео). */
    fun accept() {
        val s = _session.value ?: return
        val offer = pendingOfferSdp ?: return
        if (!s.incoming || s.phase != Phase.RINGING) return
        stopRingtone(); Notifier.cancelIncomingCall(app)
        timeoutJob?.cancel()
        notifyOtherDevices(s.peerId)
        _session.value = s.copy(phase = Phase.CONNECTING, camOn = s.video)
        startConnectTimeout()
        prepareAudio()
        CallService.start(app, s.video)
        createPeer(s.video)
        val p = pc ?: return fail("Не удалось принять звонок")
        // собеседник прислал ключ шифрования кадров и у нас оно включено: подключаем до применения его предложения
        val withEnc = pendingXk?.let { startCrypt(it) } == true
        pendingXk = null
        p.setRemoteDescription(object : SdpAdapter() {
            override fun onSetSuccess() {
                scope.launch { remoteDescSet = true; drainIce() }
                p.createAnswer(object : SdpAdapter() {
                    override fun onCreateSuccess(d: SessionDescription) {
                        p.setLocalDescription(SdpAdapter(), d)
                        val ans = JSONObject().put("type", "call-answer").put("to", s.peerId).put("sdp", d.description)
                        if (withEnc) ans.put("xa2", 1)
                        repo.sendCall(ans)
                    }
                }, MediaConstraints())
            }
            override fun onSetFailure(e: String?) { scope.launch { finish("Ошибка соединения", CallResult.FAILED) } }
        }, SessionDescription(SessionDescription.Type.OFFER, offer))
    }

    fun decline() {
        val s = _session.value ?: return
        repo.sendCall(JSONObject().put("type", "call-reject").put("to", s.peerId))
        if (s.incoming && s.phase == Phase.RINGING) notifyOtherDevices(s.peerId)
        scope.launch { finish(null, CallResult.DECLINED) }
    }

    fun hangUp(note: String? = null, result: CallResult = CallResult.DONE) {
        val s = _session.value ?: return
        if (s.incoming && s.phase == Phase.RINGING) { decline(); return }
        repo.sendCall(JSONObject().put("type", "call-end").put("to", s.peerId))
        scope.launch { finish(note, if (s.startedAt != null) CallResult.DONE else result) }
    }

    fun toggleMic() {
        val s = _session.value ?: return
        val m = mixer
        if (m != null && s.sharing) m.micMuted = s.micOn   // звук устройства продолжает идти при выключенном микрофоне
        else audioTrack?.setEnabled(!s.micOn)
        _session.value = s.copy(micOn = !s.micOn)
    }

    fun toggleCamera() {
        val s = _session.value ?: return
        videoTrack?.setEnabled(!s.camOn)
        _session.value = s.copy(camOn = !s.camOn)
        // при включении всегда перезапускаем захват: система могла отобрать камеру, пока приложение было свёрнуто
        if (!s.camOn) restartCamera()
    }

    /** Счётчик перезапусков камеры: по нему экран пересоздаёт окно своего видео. */
    private val _cameraEpoch = MutableStateFlow(0)
    val cameraEpoch: StateFlow<Int> = _cameraEpoch.asStateFlow()
    private var camW = 1280; private var camH = 720; private var camFps = 30
    private var restartJob: Job? = null

    /** Камеру отобрала система (приложение долго было в фоне) или поток завис: поднимаем захват заново, дорожка остаётся той же. */
    fun restartCamera() {
        val src = videoSource ?: return
        val helper = surfaceHelper ?: return
        if (videoTrack == null) return
        restartJob?.cancel()
        restartJob = scope.launch {
            runCatching { capturer?.stopCapture() }
            runCatching { capturer?.dispose() }
            capturer = null
            delay(250)
            val cap = createCameraCapturer() ?: return@launch
            capturer = cap
            runCatching {
                cap.initialize(helper, app, src.capturerObserver)
                cap.startCapture(camW, camH, camFps)
                videoTrack?.setEnabled(_session.value?.camOn != false)
            }
            _cameraEpoch.value = _cameraEpoch.value + 1
        }
    }

    /** Приложение вернулось на передний план: если идёт видеозвонок с включённой камерой, проверяем и оживляем камеру. */
    fun onForeground() {
        val s = _session.value ?: return
        if (s.video && s.camOn && videoTrack != null && !s.sharing) restartCamera()
    }

    private val camEvents = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(e: String?) { scope.launch { delay(500); restartCamera() } }
        override fun onCameraDisconnected() { scope.launch { delay(500); restartCamera() } }
        override fun onCameraFreezed(e: String?) { scope.launch { restartCamera() } }
        override fun onCameraOpening(name: String?) {}
        override fun onFirstFrameAvailable() {}
        override fun onCameraClosed() {}
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val en = Camera2Enumerator(app)
        val wantBack = repo.state.value.settings.vidFacing == "back"
        val name = en.deviceNames.firstOrNull { if (wantBack) en.isBackFacing(it) else en.isFrontFacing(it) }
            ?: en.deviceNames.firstOrNull() ?: return null
        _front.value = en.isFrontFacing(name)
        return en.createCapturer(name, camEvents)
    }

    private fun videoCfg(): Triple<Int, Int, Int> {
        val c = repo.state.value.settings
        val (w, h) = when (c.vidRes) { "480" -> 854 to 480; "1080" -> 1920 to 1080; else -> 1280 to 720 }
        return Triple(w, h, c.vidFps.coerceIn(10, 60))
    }

    private fun maxVideoBps() = repo.state.value.settings.vidMaxKbps.coerceIn(300, 8000) * 1000

    private fun degradation() = when (repo.state.value.settings.vidDegrade) {
        "res" -> RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
        "balanced" -> RtpParameters.DegradationPreference.BALANCED
        else -> RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
    }

    fun switchCamera() {
        capturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) { _front.value = isFrontCamera }
            override fun onCameraSwitchError(error: String?) {}
        })
    }

    /** Включить камеру посреди звонка (в том числе в аудиозвонке): добавляем видеодорожку и пересогласуем соединение. */
    fun enableCamera() {
        val s = _session.value ?: return
        val p = pc ?: return
        val f = factory ?: return
        if (s.phase != Phase.ACTIVE) return
        if (videoTrack != null) { if (!s.camOn) toggleCamera(); return }
        if (screenOnlySender) stopScreenShare()   // камера заменяет показ экрана, которому отдельная камера не нужна
        CallService.start(app, true)   // тип сервиса переднего плана должен включать камеру
        startCamera(f, p)
        if (videoTrack == null) { _lastEnded.value = "Камера недоступна"; return }
        _session.value = s.copy(video = true, camOn = true)
        updateProximity()
        p.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(d: SessionDescription) {
                p.setLocalDescription(SdpAdapter(), d)
                repo.sendCall(JSONObject().put("type", "call-sdp").put("to", s.peerId).put("sdpType", "offer").put("sdp", d.description))
            }
        }, MediaConstraints())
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
        CallService.start(app, s.video, share = true)
        scope.launch {
            delay(3000)
            if (pendingShare != null) onShareServiceReady()   // запасной срок, если сервис не ответил
        }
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
            val proj = mpm.getMediaProjection(code, data) ?: error("нет MediaProjection")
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
                _lastEnded.value = "Нет доступа к записи звука: разрешите микрофон в настройках приложения, иначе звук устройства не передать"
            } else if (cfg.shareAudio && Build.VERSION.SDK_INT >= 29) {
                val m = ScreenAudioMixer()
                if (m.start(proj)) {
                    // выключенный микрофон не должен глушить звук устройства: трек остаётся включённым, а голос обнуляем в миксере
                    m.micMuted = !s.micOn
                    if (!s.micOn) audioTrack?.setEnabled(true)
                    mixer = m; mixerRef = m; withAudio = true
                    // через несколько секунд проверяем, идёт ли звук, и честно говорим, если нет
                    scope.launch {
                        delay(7000)
                        if (mixer === m) {
                            if (m.mixCalls == 0) _lastEnded.value = "Звук устройства не передаётся: аудиомодуль не запросил данные. Переподключите показ экрана"
                            else if (m.peak < 50) _lastEnded.value = "Звук устройства пока не слышен: включите воспроизведение. Некоторые приложения запрещают захват своего звука"
                        }
                    }
                } else _lastEnded.value = "Звук устройства захватить не удалось — показываем только экран"
            }

            val old = videoSender
            if (old != null) old.setTrack(track, false)
            else { videoSender = p.addTrack(track, listOf("bag-s0")); screenOnlySender = true; crypt?.attachSender(videoSender) }
            videoSender?.let { snd ->
                val params = snd.parameters
                params.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                params.encodings.forEach { it.maxBitrateBps = screenBps; it.maxFramerate = fps; it.networkPriority = 3 }
                snd.parameters = params
            }
            startTuning()
            _session.value = _session.value?.copy(sharing = true, video = true, shareAudio = withAudio)
            sendShareFlag(s.peerId, true)
            if (screenOnlySender) renegotiate(p, s.peerId)
        }.onFailure {
            stopScreenShare()
            _lastEnded.value = "Не удалось показать экран"
        }
    }

    private fun sendShareFlag(peerId: String, on: Boolean) {
        repo.sendCall(JSONObject().put("type", "call-sdp").put("to", peerId).put("share", on))
    }

    private fun renegotiate(p: PeerConnection, peerId: String) {
        p.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(d: SessionDescription) {
                p.setLocalDescription(SdpAdapter(), d)
                repo.sendCall(JSONObject().put("type", "call-sdp").put("to", peerId).put("sdpType", "offer").put("sdp", d.description))
            }
        }, MediaConstraints())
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
                params.encodings.forEach { it.maxBitrateBps = maxVideoBps(); it.maxFramerate = camFps }
                snd.parameters = params
            }
        }
        if (s != null) {
            // если во время показа микрофон был «выключен» только в миксере — теперь выключаем сам трек
            if (!s.micOn) audioTrack?.setEnabled(false)
            _session.value = _session.value?.copy(sharing = false, shareAudio = false)
            if (refreshService) {
                sendShareFlag(s.peerId, false)
                CallService.start(app, s.video)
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
        val enabled = audioTrack?.enabled() ?: true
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
        repo.sendCall(JSONObject().put("type", "call-taken").put("to", me).put("peer", peer))
    }

    private fun onSignal(m: JSONObject) {
        val from = m.optString("from")
        // Сигналы с полем gid относятся к групповому звонку — ими занимается GroupCallManager
        if (m.has("gid")) return
        when (m.optString("type")) {
            "call-taken" -> {
                if (from != repo.myId) return
                val s = _session.value ?: return
                if (s.incoming && s.phase == Phase.RINGING && s.peerId == m.optString("peer")) {
                    timeoutJob?.cancel()
                    stopRingtone(); Notifier.cancelIncomingCall(app)
                    pendingOfferSdp = null
                    _session.value = null
                }
            }
            "call-offer" -> {
                if (!repo.state.value.settings.webrtcCalls) {
                    if (repo.devices.value.size <= 1) repo.sendCall(JSONObject().put("type", "call-reject").put("to", from).put("reason", "disabled"))
                    return
                }
                var glare = false
                val cur = _session.value
                if (cur != null && !cur.incoming && cur.peerId == from && cur.phase == Phase.RINGING) {
                    // встречные вызовы одновременно: звонящим остаётся тот, у кого id «меньше»
                    if ((repo.myId ?: "") < from) return
                    timeoutJob?.cancel()
                    releaseMedia()
                    _session.value = null
                    glare = true
                } else if (cur != null || groupBusy()) {
                    // при нескольких устройствах ответить может другое — не отбиваем звонок
                    if (repo.devices.value.size <= 1) repo.sendCall(JSONObject().put("type", "call-reject").put("to", from).put("reason", "busy"))
                    return
                }
                val video = m.optBoolean("video")
                pendingOfferSdp = m.getString("sdp")
                pendingXk = if (repo.state.value.settings.callEnc) decodeCallKey(m.optString("xk2")) else null
                pendingIce.clear(); remoteDescSet = false
                _session.value = CallSession(from, video, incoming = true, phase = Phase.RINGING, camOn = video)
                if (glare) { accept(); return }
                if (repo.state.value.settings.notifyCalls) {
                    startRingtone()
                    if (!repo.appInForeground) Notifier.incomingCall(app, repo.nameOf(from), video)
                }
                timeoutJob = scope.launch { delay(45_000); if (_session.value?.phase == Phase.RINGING) finish(null, CallResult.MISSED) }
            }
            "call-answer" -> {
                val s = _session.value ?: return
                if (from != s.peerId || s.incoming) return
                timeoutJob?.cancel()
                _session.value = s.copy(phase = Phase.CONNECTING)
                startConnectTimeout()
                // собеседник подтвердил шифрование кадров (xa2): включаем до применения ответа, чтобы первые кадры уже шли зашифрованными
                if (m.optInt("xa2") == 1) cryptKey?.let { startCrypt(it) }
                cryptKey = null
                pc?.setRemoteDescription(object : SdpAdapter() {
                    override fun onSetSuccess() { scope.launch { remoteDescSet = true; drainIce() } }
                    override fun onSetFailure(e: String?) { scope.launch { finish("Ошибка соединения", CallResult.FAILED) } }
                }, SessionDescription(SessionDescription.Type.ANSWER, m.getString("sdp")))
            }
            "call-sdp" -> {
                val s = _session.value ?: return
                val p = pc ?: return
                if (from != s.peerId) return
                if (m.has("share")) {
                    val on = m.optBoolean("share")
                    _session.value = s.copy(peerSharing = on)
                    if (!m.has("sdp")) return
                }
                if (!remoteDescSet) return
                val sdp = m.optString("sdp").ifEmpty { return }
                if (m.optString("sdpType") == "offer") {
                    p.setRemoteDescription(object : SdpAdapter() {
                        override fun onSetSuccess() {
                            p.createAnswer(object : SdpAdapter() {
                                override fun onCreateSuccess(d: SessionDescription) {
                                    p.setLocalDescription(SdpAdapter(), d)
                                    repo.sendCall(JSONObject().put("type", "call-sdp").put("to", s.peerId).put("sdpType", "answer").put("sdp", d.description))
                                }
                            }, MediaConstraints())
                        }
                    }, SessionDescription(SessionDescription.Type.OFFER, sdp))
                } else {
                    p.setRemoteDescription(SdpAdapter(), SessionDescription(SessionDescription.Type.ANSWER, sdp))
                }
            }
            "ice" -> {
                val s = _session.value ?: return
                if (from != s.peerId) return
                val c = IceCandidate(m.optString("sdpMid"), m.optInt("sdpMLineIndex"), m.getString("candidate"))
                if (remoteDescSet && pc != null) pc?.addIceCandidate(c) else pendingIce.add(c)
            }
            "call-end" -> {
                val s = _session.value ?: return
                if (from != s.peerId) return
                val result = if (s.incoming && s.phase == Phase.RINGING) CallResult.MISSED else CallResult.DONE
                scope.launch { finish(if (result == CallResult.MISSED) null else "Собеседник завершил звонок", result) }
            }
            "call-reject" -> {
                val s = _session.value ?: return
                if (from != s.peerId) return
                val reason = m.optString("reason")
                scope.launch {
                    finish(
                        when (reason) { "busy" -> "Абонент занят"; "disabled" -> "У абонента отключены звонки"; else -> "Звонок отклонён" },
                        CallResult.DECLINED,
                    )
                }
            }
            "undelivered" -> {
                val s = _session.value ?: return
                if (m.optString("to") == s.peerId && !s.incoming && s.phase == Phase.RINGING) {
                    scope.launch { finish("Абонент не в сети", CallResult.MISSED) }
                }
            }
        }
    }

    private fun drainIce() {
        pendingIce.forEach { pc?.addIceCandidate(it) }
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
        val peer = f.createPeerConnection(cfg, observer) ?: return
        pc = peer
        val audioConstraints = voiceConstraints(repo.state.value.settings)
        audioSource = f.createAudioSource(audioConstraints)
        audioTrack = f.createAudioTrack("bag-a0", audioSource).also { audioSender = peer.addTrack(it, listOf("bag-s0")) }
        crypt?.attachSender(audioSender)
        if (video) {
            startCamera(f, peer)
            if (!repo.state.value.settings.vidStartCam) {   // «начинать звонок с выключенной камерой»
                videoTrack?.setEnabled(false)
                _session.value = _session.value?.copy(camOn = false)
            }
        }
    }

    private fun startCamera(f: PeerConnectionFactory, peer: PeerConnection) {
        val cap = createCameraCapturer() ?: return
        capturer = cap
        surfaceHelper = SurfaceTextureHelper.create("bag-capture", eglBase.eglBaseContext)
        val src = f.createVideoSource(cap.isScreencast)
        if (!cap.isScreencast) src.setVideoProcessor(MirrorFixProcessor())
        videoSource = src
        cap.initialize(surfaceHelper, app, src.capturerObserver)
        val (vw, vh, vf) = videoCfg()
        camW = vw; camH = vh; camFps = vf
        cap.startCapture(vw, vh, vf)
        val track = f.createVideoTrack("bag-v0", src)
        videoTrack = track
        val sender = peer.addTrack(track, listOf("bag-s0"))
        videoSender = sender
        crypt?.attachSender(sender)
        runCatching {
            val params = sender.parameters
            params.degradationPreference = degradation()
            params.encodings.forEach {
                it.maxBitrateBps = maxVideoBps(); it.minBitrateBps = MIN_VIDEO_BPS; it.maxFramerate = vf
                it.networkPriority = 3  // высокий
                it.bitratePriority = 4.0
            }
            sender.parameters = params
        }
        startTuning()
        _localVideo.value = track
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
     * Включает шифрование кадров ключом [key]. Возвращает false, если модуль не удалось создать (тогда звонок идёт как обычно).
     * Если расшифровка не получается дольше 6 секунд (ключ не подошёл, собеседник шлёт кадры без шифрования), возвращаемся к обычным кадрам.
     */
    private fun startCrypt(key: ByteArray): Boolean {
        val f = factory ?: return false
        val c = runCatching { FrameCrypt(f, key) }.getOrNull() ?: return false
        crypt = c
        c.attachSender(audioSender); c.attachSender(videoSender)
        _session.value = _session.value?.copy(enc = "on")
        cryptJob?.cancel()
        cryptJob = scope.launch {
            while (crypt === c) {
                delay(2000)
                if (c.failingFor(6000)) {
                    c.disable()
                    _session.value = _session.value?.copy(enc = "off")
                    break
                }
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
                        _quality.value = meter.update(LinkMeter.read(report), System.currentTimeMillis())
                    }
                }
            }
        }
    }

    private fun tuneOnce() {
        val p = pc ?: return
        val sender = videoSender ?: return
        p.getStats { report: RTCStatsReport ->
            val pair = report.statsMap.values.firstOrNull {
                it.type == "candidate-pair" && it.members["state"] == "succeeded" && it.members["nominated"] == true
            }
            val avail = (pair?.members?.get("availableOutgoingBitrate") as? Number)?.toLong()
            val top = (if (screenTrack != null) screenBps else maxVideoBps()).toLong()
            val target = if (repo.state.value.settings.vidAdaptive && avail != null && avail > 0) (avail * 0.85).toLong().coerceIn(MIN_VIDEO_BPS.toLong(), top) else top
            runCatching {
                val params = sender.parameters
                var changed = false
                params.encodings.forEach {
                    val cur = it.maxBitrateBps?.toLong()
                    // не дёргаем кодек из-за мелких колебаний
                    if (cur == null || kotlin.math.abs(cur - target) > target / 10) { it.maxBitrateBps = target.toInt(); changed = true }
                }
                if (changed) sender.parameters = params
            }
        }
    }

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(c: IceCandidate) {
            val peerId = _session.value?.peerId ?: return
            repo.sendCall(
                JSONObject().put("type", "ice").put("to", peerId).put("sdpMid", c.sdpMid)
                    .put("sdpMLineIndex", c.sdpMLineIndex).put("candidate", c.sdp)
            )
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            scope.launch {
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
                        launch { delay(2500); probeRoute() }
                        startQuality()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        // кратковременная потеря сети: даём шанс восстановиться, затем перезапускаем ICE
                        disconnectJob?.cancel()
                        disconnectJob = launch {
                            delay(3000); restartIce()
                            delay(17_000); hangUp("Соединение потеряно", CallResult.FAILED)
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        val s = _session.value ?: return@launch
                        if (s.startedAt != null) {
                            restartIce()
                            disconnectJob?.cancel()
                            disconnectJob = launch { delay(20_000); hangUp("Соединение потеряно", CallResult.FAILED) }
                        } else {
                            finish("Не удалось установить соединение: сеть блокирует прямой канал. Проверьте TURN-сервер", CallResult.FAILED)
                        }
                    }
                    else -> {}
                }
            }
        }

        override fun onTrack(t: RtpTransceiver) {
            crypt?.attachReceiver(t.receiver)
            val tr = t.receiver.track()
            if (tr is VideoTrack) {
                _remoteVideo.value = tr
                // собеседник включил камеру в аудиозвонке — переходим в видеорежим
                scope.launch { _session.value?.let { if (!it.video) { _session.value = it.copy(video = true, camOn = false); updateProximity() } } }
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
        connectJob = scope.launch {
            delay(30_000)
            val s = _session.value
            if (s != null && s.startedAt == null) finish("Не удалось установить соединение. Проверьте интернет у обоих телефонов", CallResult.FAILED)
        }
    }

    /** Перезапуск ICE (смена сети Wi‑Fi ↔ мобильная). Инициирует только звонивший. */
    private fun restartIce() {
        val s = _session.value ?: return
        val p = pc ?: return
        if (s.incoming || restartAttempts >= 4) return
        restartAttempts++
        val c = MediaConstraints().apply { mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true")) }
        p.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(d: SessionDescription) {
                p.setLocalDescription(SdpAdapter(), d)
                repo.sendCall(JSONObject().put("type", "call-sdp").put("to", s.peerId).put("sdpType", "offer").put("sdp", d.description))
            }
        }, c)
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
            scope.launch { _session.value?.let { _session.value = it.copy(route = route) } }
        }
    }

    /** Экран гаснет у уха во время аудиозвонка (датчик приближения). */
    @Suppress("DEPRECATION")
    private fun updateProximity() {
        val s = _session.value
        val need = s != null && !s.video && !s.speakerOn && s.phase == Phase.ACTIVE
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
    private fun fail(note: String) { scope.launch { finish(note, CallResult.FAILED) } }

    private fun finish(note: String?, result: CallResult) {
        val s = _session.value ?: return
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
        stopScreenShare(refreshService = false)
        tuneJob?.cancel(); tuneJob = null; videoSender = null
        qualityJob?.cancel(); qualityJob = null; _quality.value = LinkQuality()
        cryptJob?.cancel(); cryptJob = null
        crypt?.dispose(); crypt = null; cryptKey = null; pendingXk = null
        runCatching { capturer?.stopCapture() }
        runCatching { pc?.close() }
        runCatching { pc?.dispose() }
        runCatching { capturer?.dispose() }
        runCatching { surfaceHelper?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        pc = null; capturer = null; surfaceHelper = null; videoTrack = null; videoSource = null
        audioTrack = null; audioSource = null; audioSender = null
        _localVideo.value = null; _remoteVideo.value = null
        pendingOfferSdp = null; pendingIce.clear(); remoteDescSet = false; restartAttempts = 0
        updateProximity()
        restoreAudio()
    }

    // ------------------------------------------------------------------ звук
    @Suppress("DEPRECATION")
    private fun prepareAudio() {
        runCatching {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                ).build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        }
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        speakerWanted = null
        btWanted = true
        applyRoute()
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
        runCatching {
            val bt = btDevice()
            val useBt = bt != null && btWanted
            var speaker = false
            if (useBt) {
                if (Build.VERSION.SDK_INT >= 31) {
                    audioManager.setCommunicationDevice(bt!!)
                } else {
                    audioManager.isSpeakerphoneOn = false
                    if (!audioManager.isBluetoothScoOn) { audioManager.startBluetoothSco() }
                    audioManager.isBluetoothScoOn = true
                }
            } else {
                if (Build.VERSION.SDK_INT < 31 && audioManager.isBluetoothScoOn) {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                }
                speaker = speakerWanted ?: (s0.video && !wiredPresent())
                if (Build.VERSION.SDK_INT >= 31) {
                    val list = audioManager.availableCommunicationDevices
                    val target = if (speaker) list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    else list.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
                        ?: list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    if (target != null) audioManager.setCommunicationDevice(target) else audioManager.clearCommunicationDevice()
                } else {
                    audioManager.isSpeakerphoneOn = speaker
                }
            }
            val cur = _session.value ?: return
            _session.value = cur.copy(speakerOn = speaker, btAvailable = bt != null, btOn = useBt)
        }
        updateProximity()
    }

    @Suppress("DEPRECATION")
    private fun restoreAudio() {
        runCatching { focusRequest?.let { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
        runCatching { deviceCb?.let { audioManager.unregisterAudioDeviceCallback(it) } }
        deviceCb = null
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) audioManager.clearCommunicationDevice()
            else if (audioManager.isBluetoothScoOn) { audioManager.isBluetoothScoOn = false; audioManager.stopBluetoothSco() }
        }
        audioManager.isSpeakerphoneOn = false
        audioManager.mode = AudioManager.MODE_NORMAL
    }

    private fun startRingtone() {
        runCatching {
            ringtone = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.also { it.play() }
        }
    }

    private fun stopRingtone() { runCatching { ringtone?.stop() }; ringtone = null }
}
