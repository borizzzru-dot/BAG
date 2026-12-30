package app.bag.messenger.call

import app.bag.messenger.i18n.tr

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.media.Ringtone
import android.media.RingtoneManager
import android.util.Base64
import app.bag.messenger.BuildConfig
import app.bag.messenger.Notifier
import app.bag.messenger.data.BagRepository
import app.bag.messenger.data.CallLog
import app.bag.messenger.data.CallResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.security.SecureRandom
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

const val GROUP_MAX = 6
private const val RING_MS = 45_000L
private const val CONNECT_MS = 30_000L

enum class GPhase { RINGING, ACTIVE }
enum class LegState { CONNECTING, CONNECTED, WEAK }

/** Один собеседник в групповом звонке. [video] — его видео, показываем только пока кадры реально идут. */
data class GroupPeer(val id: String, val state: LegState, val video: VideoTrack?, val sharing: Boolean)

data class GroupSession(
    val gid: String,
    val incoming: Boolean,
    val from: String,
    val video: Boolean,
    val phase: GPhase,
    val members: List<String>,
    /** Приглашены, но ещё не ответили. */
    val pending: List<String>,
    val peers: List<GroupPeer>,
    val micOn: Boolean = true,
    val camOn: Boolean = false,
    val speakerOn: Boolean = true,
    val startedAt: Long? = null,
    /** Мы показываем свой экран всем участникам. */
    val sharing: Boolean = false,
)

private open class GSdp : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) {}
    override fun onSetFailure(e: String?) {}
}

internal suspend fun PeerConnection.makeOffer(iceRestart: Boolean = false): SessionDescription = suspendCancellableCoroutine { c ->
    val cs = MediaConstraints()
    if (iceRestart) cs.mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
    createOffer(object : GSdp() {
        override fun onCreateSuccess(d: SessionDescription) { c.resume(d) }
        override fun onCreateFailure(e: String?) { c.resumeWithException(IllegalStateException(e ?: "createOffer")) }
    }, cs)
}

internal suspend fun PeerConnection.makeAnswer(): SessionDescription = suspendCancellableCoroutine { c ->
    createAnswer(object : GSdp() {
        override fun onCreateSuccess(d: SessionDescription) { c.resume(d) }
        override fun onCreateFailure(e: String?) { c.resumeWithException(IllegalStateException(e ?: "createAnswer")) }
    }, MediaConstraints())
}

internal suspend fun PeerConnection.setLocal(d: SessionDescription) = suspendCancellableCoroutine<Unit> { c ->
    setLocalDescription(object : GSdp() {
        override fun onSetSuccess() { c.resume(Unit) }
        override fun onSetFailure(e: String?) { c.resumeWithException(IllegalStateException(e ?: "setLocal")) }
    }, d)
}

internal suspend fun PeerConnection.setRemote(d: SessionDescription) = suspendCancellableCoroutine<Unit> { c ->
    setRemoteDescription(object : GSdp() {
        override fun onSetSuccess() { c.resume(Unit) }
        override fun onSetFailure(e: String?) { c.resumeWithException(IllegalStateException(e ?: "setRemote")) }
    }, d)
}

/**
 * Групповые звонки BAG (совместимы с Windows-версией): полная сетка «каждый с каждым», по одному WebRTC-соединению на пару.
 * Сигналы идут теми же зашифрованными call-* сообщениями, что и обычный звонок, но с полем gid (id комнаты):
 *  call-offer {gid, g:'inv', members, video} — приглашение (без SDP);  call-sdp {gid, g:'join'} — «я вошёл»;
 *  call-sdp {gid, g:'sdp', d:{type,sdp}};  ice {gid, …};  call-sdp {gid, g:'add', who};  call-sdp {gid, g:'share', on};  call-end / call-reject {gid}.
 * Согласование «идеальное» (perfect negotiation): вежливая сторона — с большим id. Первым предлагает SDP тот, кто уже в комнате.
 * Шифрование кадров поверх DTLS-SRTP (его поддерживает Windows-версия) здесь не используется: Android отвечает без него.
 */
class GroupCallManager(
    private val app: Context,
    private val repo: BagRepository,
    private val scope: CoroutineScope,
    private val calls: CallManager,
) {
    private val memberId = Regex("[a-z0-9_]{4,20}")
    private val groupId = Regex("[A-Za-z0-9_-]{1,128}")
    private val completed = LinkedHashMap<String, Long>()
    private val inviteJobs = HashMap<String, Job>()
    private val _session = MutableStateFlow<GroupSession?>(null)
    val session: StateFlow<GroupSession?> = _session.asStateFlow()
    private val _localVideo = MutableStateFlow<VideoTrack?>(null)
    val localVideo: StateFlow<VideoTrack?> = _localVideo.asStateFlow()
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Короткие сообщения для показа пользователю («Иван вышел из звонка»). */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    val active: Boolean get() = g != null
    val eglBase get() = calls.eglBase

    private class G(
        val gid: String, val incoming: Boolean, val from: String, val video: Boolean,
        var phase: GPhase, val members: LinkedHashSet<String>, val pending: LinkedHashSet<String>,
    ) {
        var startedAt: Long? = null
        var micOn = true
        var speakerOn = true
        var speakerWanted: Boolean? = null
        var selectedFront: Boolean? = null
        val earlyIce = HashMap<String, MutableList<IceCandidate>>()
        val invitedEver = LinkedHashSet(members)
    }

    private class Leg(val id: Long, val peer: String, val pc: PeerConnection, val polite: Boolean) {
        val neg = Mutex()
        var remoteSet = false
        val iceQ = mutableListOf<IceCandidate>()
        val outgoingIce = mutableListOf<IceCandidate>()
        var localSdpSent = false
        var restarted = false
        var state = LegState.CONNECTING
        var remoteVideo: VideoTrack? = null
        var videoLive = false
        var lastFrames = -1L
        var sharing = false
        var videoTx: RtpTransceiver? = null
        var timer: Job? = null
        var weakJob: Job? = null
        val meter = LinkMeter()
    }

    private var g: G? = null
    private val legs = LinkedHashMap<String, Leg>()
    private var legSeq = 0L
    private var ringJob: Job? = null
    private var statsJob: Job? = null
    private val _front = MutableStateFlow(true)
    val frontCam: StateFlow<Boolean> = _front.asStateFlow()

    /** Качество связи по каждому участнику (ключ — id собеседника). */
    private val _quality = MutableStateFlow<Map<String, LinkQuality>>(emptyMap())
    val quality: StateFlow<Map<String, LinkQuality>> = _quality.asStateFlow()

    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var surfaceHelper: SurfaceTextureHelper? = null

    // показ экрана: один захват на всех участников (сам звук устройства в группе не передаётся, как и в Windows-версии)
    private var projection: MediaProjection? = null
    private var screenCapturer: ProjectionCapturer? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var screenSource: VideoSource? = null
    private var screenTrack: VideoTrack? = null
    private var pendingShare: Pair<Int, Intent>? = null
    private var shareFps = 15

    private var ringtone: Ringtone? = null
    private var incomingSilenced = false
    private var audioPrepared = false
    private var focused = false
    private var playoutVolume = 0.0
    private var deviceCb: android.media.AudioDeviceCallback? = null
    private var communicationListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private var cameraRestart: Job? = null
    private var captureEpoch = 0L
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val routeLease = CallAudioRouteLease(audioManager)
    private var requestedFocus = CallAudioState.IDLE
    private var audioRouteRetry: Job? = null
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private val callAudioFocus = CallAudioFocus(audioManager, ::onFocusChanged) { notice(tr("Звуковой канал временно занят другим приложением")) }

    init {
        scope.launch { repo.callSignals.collect { runCatching { onSignal(it) } } }
        calls.groupBusy = { g != null }
    }

    private fun me() = repo.myId ?: ""
    private fun cameraAllowed() = ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun micAllowed() = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun rememberRoom(gid: String) {
        val now = System.currentTimeMillis()
        completed.entries.removeAll { now - it.value > 3 * 60_000 }
        completed[gid] = now
        while (completed.size > 256) completed.remove(completed.keys.first())
    }

    private fun cancelInvite(cur: G, peer: String) {
        cur.pending.remove(peer)
        inviteJobs.remove(peer)?.cancel()
        cur.earlyIce.remove(peer)
    }

    private fun checkEmpty(cur: G, note: String = tr("Никто не присоединился")) {
        if (g === cur && cur.phase == GPhase.ACTIVE && cur.pending.isEmpty() && legs.isEmpty()) leave(note)
        else publish()
    }

    private fun armInvite(cur: G, peer: String, timeout: Long = RING_MS) {
        inviteJobs.remove(peer)?.cancel()
        cur.pending.add(peer)
        inviteJobs[peer] = scope.launch {
            delay(timeout)
            if (g !== cur || peer !in cur.pending) return@launch
            inviteJobs.remove(peer)
            cur.pending.remove(peer)
            cur.earlyIce.remove(peer)
            cur.members.remove(peer)
            repo.sendCall(JSONObject().put("type", "call-end").put("to", peer).put("gid", cur.gid))
            notice(tr("Нет ответа: ") + repo.nameOf(peer))
            checkEmpty(cur)
        }
    }
    private fun notice(t: String) { _notices.tryEmit(t) }
    private fun newGid(): String {
        val b = ByteArray(9).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(b, Base64.NO_WRAP).replace(Regex("[+/=]"), "x")
    }

    private fun publish() {
        val cur = g
        if (cur == null) { _session.value = null; return }
        _session.value = GroupSession(
            gid = cur.gid, incoming = cur.incoming, from = cur.from, video = cur.video, phase = cur.phase,
            members = cur.members.toList(), pending = cur.pending.toList(),
            peers = legs.values.map { GroupPeer(it.peer, it.state, if (it.videoLive) it.remoteVideo else null, it.sharing) },
            micOn = cur.micOn, camOn = videoTrack != null, speakerOn = cur.speakerOn, startedAt = cur.startedAt,
            sharing = screenTrack != null,
        )
    }

    // ------------------------------------------------------------------ публичное API
    /** Название для экрана: имя группового чата с таким же составом, иначе «Групповой звонок». */
    fun titleFor(members: Collection<String>): String {
        val set = members.toSet() + me()
        val chat = repo.state.value.chats.firstOrNull { it.isGroup && it.members.toSet() == set }
        return chat?.title?.takeIf { it.isNotBlank() } ?: tr("Групповой звонок")
    }

    fun start(ids: List<String>, video: Boolean) {
        if (g != null || calls.session.value != null) { notice(tr("Уже идёт звонок")); return }
        if (!repo.state.value.settings.webrtcCalls) { notice(tr("Звонки по WebRTC отключены в настройках")); return }
        val list = ids.map { it.trim() }.filter { memberId.matches(it) && it != me() }.distinct().take(GROUP_MAX - 1)
        if (list.isEmpty()) { notice(tr("Выберите участников")); return }
        val cur = G(newGid(), false, me(), video, GPhase.ACTIVE, LinkedHashSet(list), LinkedHashSet(list))
        g = cur
        val cam = video && repo.state.value.settings.vidStartCam && cameraAllowed()
        if (!micAllowed() || CallService.start(app, cam).isFailure || !openLocalMedia(cam)) {
            teardown(); notice(tr("Не удалось запустить звонок: проверьте доступ к микрофону")); return
        }
        prepareAudio()
        publish()
        val room = JSONArray(listOf(me()) + list)
        var sent = 0
        for (id in list) {
            if (repo.sendCall(JSONObject().put("type", "call-offer").put("to", id).put("gid", cur.gid).put("g", "inv").put("members", room).put("video", video))) {
                sent++; armInvite(cur, id)
            } else cur.pending.remove(id)
        }
        if (sent == 0) { teardown(); notice(tr("Нет соединения с сервером")); return }
        publish()
    }

    /** Пригласить ещё одного человека в идущий звонок. */
    fun invite(id: String): Boolean {
        val cur = g ?: return false
        if (cur.phase != GPhase.ACTIVE || cur.members.size + 1 >= GROUP_MAX || !memberId.matches(id) || id in cur.members || id == me()) return false
        cur.members.add(id)
        cur.invitedEver.add(id)
        val room = JSONArray(listOf(me()) + cur.members.toList())
        for (peer in legs.keys) repo.sendCall(JSONObject().put("type", "call-sdp").put("to", peer).put("gid", cur.gid).put("g", "add").put("who", JSONArray(listOf(id))))
        if (!repo.sendCall(JSONObject().put("type", "call-offer").put("to", id).put("gid", cur.gid).put("g", "inv").put("members", room).put("video", cur.video))) {
            cur.members.remove(id); return false
        }
        armInvite(cur, id)
        publish()
        return true
    }

    fun accept(withCam: Boolean = true) {
        val cur = g ?: return
        if (cur.phase != GPhase.RINGING) return
        stopRingtone(); Notifier.cancelIncomingCall(app); ringJob?.cancel()
        val cam = cur.video && withCam && repo.state.value.settings.vidStartCam && cameraAllowed()
        if (!micAllowed() || CallService.start(app, cam).isFailure || !openLocalMedia(cam)) {
            notice(tr("Не удалось запустить звонок: проверьте доступ к микрофону")); decline(); return
        }
        cur.phase = GPhase.ACTIVE
        repo.sendCall(JSONObject().put("type", "call-taken").put("to", me()).put("gid", cur.gid).put("peer", cur.from))
        for (id in cur.members) if (id != me()) {
            if (repo.sendCall(JSONObject().put("type", "call-sdp").put("to", id).put("gid", cur.gid).put("g", "join"))) armInvite(cur, id, CONNECT_MS)
        }
        prepareAudio()
        checkEmpty(cur, tr("Никого нет в звонке"))
    }

    fun decline() {
        val cur = g ?: return
        if (cur.phase == GPhase.RINGING) {
            repo.sendCall(JSONObject().put("type", "call-reject").put("to", cur.from).put("gid", cur.gid))
            repo.sendCall(JSONObject().put("type", "call-taken").put("to", me()).put("gid", cur.gid).put("peer", cur.from))
            logCall(cur, CallResult.DECLINED)
        }
        teardown()
    }

    fun leave(note: String? = null) {
        val cur = g ?: return
        if (cur.phase == GPhase.RINGING) { decline(); return }
        for (id in (legs.keys + cur.pending + cur.members).toSet()) repo.sendCall(JSONObject().put("type", "call-end").put("to", id).put("gid", cur.gid))
        // исходящий звонок, на который никто не ответил, записывается как «нет ответа»
        logCall(cur, if (!cur.incoming && cur.startedAt == null) CallResult.MISSED else CallResult.DONE)
        teardown()
        if (note != null) notice(note)
    }

    fun toggleMic() {
        val cur = g ?: return
        cur.micOn = !cur.micOn
        audioTrack?.setEnabled(cur.micOn && focused)
        if (cur.micOn) callAudioFocus.foreground()
        publish()
    }

    fun toggleCamera() {
        val cur = g ?: return
        if (cur.phase != GPhase.ACTIVE) return
        if (videoTrack != null) {
            stopCamera()
            CallService.start(app, false, share = screenTrack != null)
        } else if (!cameraAllowed() || CallService.start(app, true, share = screenTrack != null).isFailure) {
            notice(tr("Нет доступа к камере"))
        } else runCatching { startCamera() }.onFailure { stopCamera(); notice(tr("Камера недоступна")) }
        publish()
    }

    fun switchCamera() {
        val cap = capturer ?: return
        val cur = g ?: return
        val epoch = captureEpoch
        cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                scope.launch {
                    if (g !== cur || capturer !== cap || captureEpoch != epoch) return@launch
                    cur.selectedFront = isFrontCamera
                    _front.value = isFrontCamera
                }
            }
            override fun onCameraSwitchError(error: String?) {}
        })
    }

    // ------------------------------------------------------------------ показ экрана
    private fun sendShare(peer: String, on: Boolean) {
        val cur = g ?: return
        repo.sendCall(JSONObject().put("type", "call-sdp").put("to", peer).put("gid", cur.gid).put("g", "share").put("on", on))
    }

    /** Общий потолок исходящего потока экрана делится между участниками: каждому он кодируется отдельно. */
    private fun shareBps(): Int {
        val total = when (repo.state.value.settings.shareRes) { "720" -> 3_000_000; "1080" -> 5_000_000; else -> 6_000_000 }
        return (total / legs.size.coerceAtLeast(1)).coerceIn(600_000, 3_000_000)
    }

    /** [resultCode]/[data] — ответ системного запроса MediaProjection (см. MainActivity). */
    fun startScreenShare(resultCode: Int, data: Intent) {
        val cur = g ?: return
        if (cur.phase != GPhase.ACTIVE || screenTrack != null || pendingShare != null) return
        pendingShare = resultCode to data
        // MediaProjection можно получить только из сервиса переднего плана нужного типа: ждём, пока он поднимется
        if (CallService.start(app, videoTrack != null, share = true).isFailure) {
            onShareServiceFailed(); return
        }
        val request = pendingShare
        scope.launch { delay(3000); if (pendingShare === request) onShareServiceFailed() }
    }

    fun onCallServiceReady() { callAudioFocus.serviceReady() }

    fun onForegroundServiceFailed() {
        val cur = g ?: return
        if (cur.phase == GPhase.ACTIVE) leave(tr("Не удалось запустить службу звонка: проверьте разрешения"))
    }

    fun onShareServiceFailed() {
        if (pendingShare == null) return
        pendingShare = null
        notice(tr("Не удалось запустить службу показа экрана"))
        if (g != null) CallService.start(app, videoTrack != null)
    }

    fun onShareServiceReady() {
        val (code, data) = pendingShare ?: return
        pendingShare = null
        val cur = g ?: return
        val f = calls.sharedFactory()
        val cfg = repo.state.value.settings
        runCatching {
            val mpm = app.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(code, data) ?: error(tr("нет MediaProjection"))
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { scope.launch { stopScreenShare() } }
            }, Handler(Looper.getMainLooper()))
            projection = proj
            shareFps = cfg.shareFps.coerceIn(5, 30)
            val cap = ProjectionCapturer(app, proj, cfg.shareRes)
            val helper = SurfaceTextureHelper.create("bag-gscreen", calls.eglBase.eglBaseContext)
            val src = f.createVideoSource(true)
            cap.initialize(helper, app, src.capturerObserver)
            cap.startCapture(0, 0, shareFps)
            val track = f.createVideoTrack("bag-gscreen", src)
            screenCapturer = cap; screenHelper = helper; screenSource = src; screenTrack = track
            for (leg in legs.values) { runCatching { leg.videoTx?.sender?.setTrack(track, false) }; tuneSenders(leg) }
            for (peer in legs.keys) sendShare(peer, true)
            publish()
        }.onFailure {
            stopScreenShare()
            notice(tr("Не удалось показать экран"))
        }
    }

    fun stopScreenShare(refreshService: Boolean = true) {
        pendingShare = null
        if (screenTrack == null && screenCapturer == null && projection == null) return
        for (leg in legs.values) runCatching { leg.videoTx?.sender?.setTrack(videoTrack, false) }
        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenTrack?.dispose() }
        runCatching { screenSource?.dispose() }
        runCatching { screenHelper?.dispose() }
        runCatching { projection?.stop() }
        screenCapturer = null; screenTrack = null; screenSource = null; screenHelper = null; projection = null
        for (leg in legs.values) tuneSenders(leg)
        val cur = g
        if (cur != null) {
            for (peer in legs.keys) sendShare(peer, false)
            if (refreshService) CallService.start(app, videoTrack != null)   // тип сервиса снова без mediaProjection
            publish()
        }
    }

    fun toggleSpeaker() {
        val cur = g ?: return
        cur.speakerWanted = !cur.speakerOn
        callAudioFocus.foreground()
        applyRoute()
        publish()
    }

    /** Приложение вернулось на передний план: камеру могла отобрать система — оживляем захват. */
    fun onForeground() {
        if (g != null) callAudioFocus.foreground()
        if (g != null && videoTrack != null) restartCapture()
    }

    // ------------------------------------------------------------------ локальные медиа
    private fun openLocalMedia(video: Boolean): Boolean {
        val f = calls.sharedFactory()
        val constraints = voiceConstraints(repo.state.value.settings)
        return runCatching {
            audioSource = f.createAudioSource(constraints)
            audioTrack = f.createAudioTrack("bag-ga0", audioSource).also { it.setEnabled(false) }
            if (video) startCamera()
            true
        }.getOrDefault(false)
    }

    private fun camEvents(epoch: Long) = object : CameraVideoCapturer.CameraEventsHandler {
        private fun failed() { scope.launch {
            if (epoch != captureEpoch || g == null || capturer == null) return@launch
            stopCamera()
            CallService.start(app, false, share = screenTrack != null)
            publish(); notice(tr("Камера недоступна"))
        } }
        override fun onCameraError(e: String?) { failed() }
        override fun onCameraDisconnected() { failed() }
        override fun onCameraFreezed(e: String?) { failed() }
        override fun onCameraOpening(name: String?) {}
        override fun onFirstFrameAvailable() {}
        override fun onCameraClosed() {}
    }

    private fun createCapturer(epoch: Long): CameraVideoCapturer? {
        val en = Camera2Enumerator(app)
        val cur = g ?: return null
        val wantFront = cur.selectedFront ?: (repo.state.value.settings.vidFacing != "back")
        val name = en.deviceNames.firstOrNull { if (wantFront) en.isFrontFacing(it) else en.isBackFacing(it) }
            ?: en.deviceNames.firstOrNull() ?: return null
        val cap = en.createCapturer(name, camEvents(epoch)) ?: return null
        _front.value = en.isFrontFacing(name)
        cur.selectedFront = _front.value
        return cap
    }

    // В группе исходящее видео уходит каждому участнику отдельно, поэтому оно скромнее, чем в обычном звонке
    private fun startCamera() {
        if (videoTrack != null || !cameraAllowed()) return
        val f = calls.sharedFactory()
        val cap = createCapturer(++captureEpoch) ?: run { notice(tr("Камера недоступна")); return }
        capturer = cap
        surfaceHelper = SurfaceTextureHelper.create("bag-gcapture", calls.eglBase.eglBaseContext)
        val src = f.createVideoSource(cap.isScreencast)
        // WebRTC already provides a camera frame in correct, unmirrored orientation.
        videoSource = src
        cap.initialize(surfaceHelper, app, src.capturerObserver)
        cap.startCapture(640, 360, 24)
        val track = f.createVideoTrack("bag-gv0", src)
        videoTrack = track
        _localVideo.value = track
        // пока идёт показ экрана, камера не вытесняет его: она вернётся в звонок, когда показ закончится
        if (screenTrack == null) for (leg in legs.values) { runCatching { leg.videoTx?.sender?.setTrack(track, false) }; tuneSenders(leg) }
    }

    private fun stopCamera() {
        captureEpoch++
        cameraRestart?.cancel(); cameraRestart = null
        if (screenTrack == null) for (leg in legs.values) runCatching { leg.videoTx?.sender?.setTrack(null, false) }
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        runCatching { surfaceHelper?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        capturer = null; surfaceHelper = null; videoTrack = null; videoSource = null
        _localVideo.value = null
    }

    private fun restartCapture() {
        val cap = capturer ?: return
        cameraRestart?.cancel()
        val epoch = captureEpoch
        runCatching { cap.stopCapture() }
        cameraRestart = scope.launch {
            delay(250)
            if (g != null && epoch == captureEpoch && videoTrack != null && capturer === cap && cameraAllowed()) {
                runCatching { cap.startCapture(640, 360, 24) }.onFailure { stopCamera(); publish(); notice(tr("Камера недоступна")) }
            }
        }
    }

    private fun tuneSenders(leg: Leg, estimateBps: Long? = null) {
        val sharing = screenTrack != null
        val top = if (sharing) shareBps() else 700_000
        val budget = callVideoTarget(top, repo.state.value.settings.vidAdaptive, readCallNetworkBudget(app),
            estimateBps, legs.size.coerceAtLeast(1))
        for (s in leg.pc.senders) {
            if (s.track()?.kind() == MediaStreamTrack.AUDIO_TRACK_KIND) {
                configureVoicePriority(s)
                continue
            }
            if (s.track()?.kind() != MediaStreamTrack.VIDEO_TRACK_KIND) continue
            runCatching {
                val p = s.parameters
                val degradation = if (sharing) RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION else RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
                val fps = if (sharing) shareFps else 24
                var changed = p.degradationPreference != degradation
                p.degradationPreference = degradation
                p.encodings.forEach {
                    val previous = it.maxBitrateBps
                    if (previous == null || kotlin.math.abs(previous - budget) > budget / 10 ||
                        it.minBitrateBps != null || it.maxFramerate != fps || it.networkPriority != 1 || it.bitratePriority != 1.0) {
                        it.maxBitrateBps = budget; it.minBitrateBps = null; it.maxFramerate = fps
                        it.networkPriority = 1; it.bitratePriority = 1.0; changed = true
                    }
                }
                if (changed) s.parameters = p
            }
        }
    }

    private fun releaseMedia() {
        stopScreenShare(refreshService = false)
        stopCamera()
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        audioTrack = null; audioSource = null
    }

    // ------------------------------------------------------------------ соединения
    private fun rtcConfig(): PeerConnection.RTCConfiguration {
        val servers = mutableListOf(
            PeerConnection.IceServer.builder(BuildConfig.STUN_URL).createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        )
        repo.turn?.let { t ->
            val arr = t.optJSONArray("urls")
            val urls = if (arr == null) emptyList() else (0 until arr.length()).map { arr.getString(it) }
            if (urls.isNotEmpty()) {
                servers += PeerConnection.IceServer.builder(urls).setUsername(t.optString("username")).setPassword(t.optString("credential")).createIceServer()
            }
        }
        return PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
        }
    }

    private fun makeLeg(peer: String): Leg? {
        val cur = g ?: return null
        val f = calls.sharedFactory()
        val id = ++legSeq
        val obs = object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                scope.launch {
                    val leg = legs[peer]?.takeIf { it.id == id } ?: return@launch
                    if (g !== cur) return@launch
                    if (leg.localSdpSent) sendIce(cur.gid, peer, c)
                    else if (leg.outgoingIce.size < 256) leg.outgoingIce.add(c)
                }
            }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) { scope.launch { onIce(peer, id, state) } }
            override fun onTrack(t: RtpTransceiver) {
                val tr = t.receiver.track()
                if (tr is AudioTrack) scope.launch { if (g === cur && legs[peer]?.id == id) configureRemoteAudio(tr) }
                if (tr is VideoTrack) scope.launch { legs[peer]?.takeIf { it.id == id }?.let { it.remoteVideo = tr; publish() } }
            }
            override fun onRenegotiationNeeded() { scope.launch { legs[peer]?.takeIf { it.id == id }?.let { negotiate(it) } } }
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
            override fun onAddStream(s: MediaStream) {}
            override fun onRemoveStream(s: MediaStream) {}
            override fun onDataChannel(d: DataChannel) {}
            override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {}
        }
        val pc = f.createPeerConnection(rtcConfig(), obs) ?: return null
        val leg = Leg(id, peer, pc, polite = me() > peer)
        legs[peer] = leg
        cur.earlyIce.remove(peer)?.let { leg.iceQ.addAll(it) }
        cancelInvite(cur, peer)
        leg.timer = scope.launch {
            delay(CONNECT_MS + 15_000)
            if (legs[peer]?.id == id && legs[peer]?.state != LegState.CONNECTED) { notice(tr("Не удалось соединиться с ⟦1⟧", repo.nameOf(peer))); dropLeg(peer) }
        }
        startStats()
        return leg
    }

    /** Мы уже в комнате, а собеседник сообщил «я вошёл»: создаём соединение и предлагаем SDP первыми. */
    private fun ensureLegAsOfferer(peer: String) {
        if (legs.containsKey(peer)) return // duplicate join is idempotent
        val leg = makeLeg(peer) ?: return
        val init = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
        // добавление трансиверов запускает onRenegotiationNeeded → negotiate → offer
        val a = audioTrack
        if (a != null) leg.pc.addTransceiver(a, init) else leg.pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, init)
        val v = screenTrack ?: videoTrack
        leg.videoTx = if (v != null) leg.pc.addTransceiver(v, init) else leg.pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, init)
        tuneSenders(leg)
    }

    private fun negotiate(leg: Leg, iceRestart: Boolean = false) {
        scope.launch {
            leg.neg.withLock {
                val cur = g ?: return@withLock
                if (legs[leg.peer] !== leg) return@withLock
                if (leg.pc.signalingState() != PeerConnection.SignalingState.STABLE) return@withLock
                try {
                    val offer = leg.pc.makeOffer(iceRestart)
                    if (leg.pc.signalingState() != PeerConnection.SignalingState.STABLE) return@withLock   // чужое предложение успело раньше
                    leg.pc.setLocal(offer)
                    if (g !== cur || legs[leg.peer] !== leg) return@withLock
                    sendSdp(leg, cur.gid, offer)
                } catch (e: Exception) { /* согласование повторится при следующем событии */ }
            }
        }
    }

    private fun sendIce(gid: String, peer: String, c: IceCandidate) {
        repo.sendCall(JSONObject().put("type", "ice").put("to", peer).put("gid", gid).put("sdpMid", c.sdpMid)
            .put("sdpMLineIndex", c.sdpMLineIndex).put("candidate", c.sdp))
    }

    private fun sendSdp(leg: Leg, gid: String, d: SessionDescription) {
        if (repo.sendCall(
            JSONObject().put("type", "call-sdp").put("to", leg.peer).put("gid", gid).put("g", "sdp")
                .put("d", JSONObject().put("type", d.type.canonicalForm()).put("sdp", d.description))
        )) {
            leg.localSdpSent = true
            leg.outgoingIce.forEach { sendIce(gid, leg.peer, it) }
            leg.outgoingIce.clear()
        } else notice(tr("Нет соединения для согласования звонка"))
    }

    private suspend fun onDescription(from: String, m: JSONObject) {
        val d = m.optJSONObject("d") ?: return
        val type = d.optString("type")
        val sdp = d.optString("sdp")
        if (sdp.isEmpty() || sdp.length > 262144 || (type != "offer" && type != "answer")) return
        var leg = legs[from]
        if (leg == null) {
            if (type != "offer") return
            leg = makeLeg(from) ?: return
        }
        val lg = leg
        lg.neg.withLock {
            val cur = g ?: return
            if (legs[from] !== lg) return
            val pc = lg.pc
            if (type == "answer" && pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return
            val collision = type == "offer" && pc.signalingState() != PeerConnection.SignalingState.STABLE
            if (!lg.polite && collision) return                       // невежливая сторона игнорирует встречное предложение
            try {
                if (collision) pc.setLocal(SessionDescription(SessionDescription.Type.ROLLBACK, ""))   // вежливая уступает
                pc.setRemote(SessionDescription(if (type == "offer") SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER, sdp))
                if (g !== cur || legs[from] !== lg) return
                lg.remoteSet = true
                for (c in lg.iceQ.toList()) runCatching { pc.addIceCandidate(c) }
                lg.iceQ.clear()
                if (type == "offer") {
                    attachLocalToAnswerer(lg)
                    val ans = pc.makeAnswer()
                    if (g !== cur || legs[from] !== lg) return
                    pc.setLocal(ans)
                    if (g !== cur || legs[from] !== lg) return
                    sendSdp(lg, cur.gid, ans)
                }
            } catch (e: Exception) { /* неудачное согласование: соединение либо восстановится, либо будет закрыто по таймеру */ }
        }
    }

    /** Отвечаем сразу с отправкой своих треков (как на Windows). */
    private fun attachLocalToAnswerer(leg: Leg) {
        for (t in leg.pc.transceivers) {
            runCatching {
                t.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
                when (t.mediaType) {
                    MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO -> audioTrack?.let { t.sender.setTrack(it, false) }
                    MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO -> { leg.videoTx = t; (screenTrack ?: videoTrack)?.let { t.sender.setTrack(it, false) } }
                    else -> {}
                }
            }
        }
        tuneSenders(leg)
    }

    private fun onIce(peer: String, id: Long, state: PeerConnection.IceConnectionState) {
        val leg = legs[peer]?.takeIf { it.id == id } ?: return
        val cur = g ?: return
        when (state) {
            PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> {
                leg.timer?.cancel(); leg.weakJob?.cancel()
                leg.state = LegState.CONNECTED
                if (cur.startedAt == null) { cur.startedAt = System.currentTimeMillis(); applyRoute() }
                cancelInvite(cur, peer)
                if (screenTrack != null) sendShare(peer, true)   // присоединившийся позже должен узнать, что идёт показ экрана
                publish()
            }
            PeerConnection.IceConnectionState.DISCONNECTED -> {
                leg.state = LegState.WEAK; publish()
                leg.weakJob?.cancel()
                leg.weakJob = scope.launch {
                    delay(15_000)
                    if (legs[peer]?.id == id && legs[peer]?.state == LegState.WEAK) { notice(tr("Связь с ⟦1⟧ потеряна", repo.nameOf(peer))); dropLeg(peer) }
                }
            }
            PeerConnection.IceConnectionState.FAILED -> {
                if (!leg.restarted) { leg.restarted = true; negotiate(leg, iceRestart = true) }
                else { notice(tr("Связь с ⟦1⟧ потеряна", repo.nameOf(peer))); dropLeg(peer) }
            }
            else -> {}
        }
    }

    private fun dropLeg(peer: String, quiet: Boolean = false) {
        val leg = legs.remove(peer) ?: return
        leg.timer?.cancel(); leg.weakJob?.cancel()
        _quality.update { it - peer }
        scope.launch { runCatching { leg.pc.close() }; runCatching { leg.pc.dispose() } }
        if (quiet) return
        publish()
        val cur = g ?: return
        checkEmpty(cur, if (cur.startedAt != null) tr("Все участники вышли") else tr("Никто не присоединился"))
    }

    /** Раз в 2 секунды смотрим, идут ли кадры от собеседника: если нет (камеру выключили), показываем аватар, а не застывший кадр. */
    private fun startStats() {
        if (statsJob?.isActive == true) return
        statsJob = scope.launch {
            while (g != null) {
                delay(2000)
                for (leg in legs.values.toList()) {
                    runCatching {
                        leg.pc.getStats { report: RTCStatsReport ->
                            val frames = report.statsMap.values
                                .filter { it.type == "inbound-rtp" && (it.members["kind"] ?: it.members["mediaType"]) == "video" }
                                .sumOf { (it.members["framesDecoded"] as? Number)?.toLong() ?: 0L }
                            if (leg.state != LegState.CONNECTING && legs[leg.peer] === leg) {
                                val q = leg.meter.update(LinkMeter.read(report), System.currentTimeMillis())
                                _quality.update { it + (leg.peer to q) }
                            }
                            scope.launch {
                                val live = leg.lastFrames >= 0 && frames > leg.lastFrames
                                leg.lastFrames = frames
                                if (live != leg.videoLive && legs[leg.peer] === leg) { leg.videoLive = live; publish() }
                                if (legs[leg.peer] === leg) tuneSenders(leg, availableRtpBudget(report))
                            }
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ сигналы
    private suspend fun onSignal(m: JSONObject) {
        if (!m.has("gid")) return
        val type = m.optString("type")
        val from = m.optString("from")
        val gid = m.optString("gid")
        if (type == "call-offer" && m.optString("g") == "inv") { onInvite(m); return }
        if (type == "call-taken" && from == me()) {
            val c = g
            if (c != null && c.gid == gid && c.from == m.optString("peer") && c.phase == GPhase.RINGING) teardown()
            return
        }
        val cur = g ?: return
        if (gid != cur.gid) return
        if (type == "undelivered") {
            val target = m.optString("to")
            if (target in cur.pending) {
                cancelInvite(cur, target)
                cur.members.remove(target)
                notice(repo.nameOf(target) + tr(" недоступен"))
                checkEmpty(cur)
            }
            return
        }
        // All room updates, including add/end/reject, must originate from a member.
        if (from !in cur.members) return
        when (type) {
            "call-reject" -> {
                if (from !in cur.pending) return
                cancelInvite(cur, from)
                cur.members.remove(from)
                notice(repo.nameOf(from) + if (m.optString("reason") == "busy") tr(" занят") else tr(" отклонил(а) звонок"))
                checkEmpty(cur)
            }
            "call-end" -> {
                if (cur.phase == GPhase.RINGING && from == cur.from) {
                    logCall(cur, CallResult.MISSED)
                    teardown()
                    return
                }
                cancelInvite(cur, from)
                // Reject subsequent stale join/SDP from a departed participant until invited again.
                cur.members.remove(from)
                if (legs.containsKey(from)) { notice(repo.nameOf(from) + tr(" вышел(а) из звонка")); dropLeg(from) }
                else checkEmpty(cur)
            }
            "ice" -> {
                val candidate = m.optString("candidate").takeIf { it.isNotEmpty() && it.length <= 8192 } ?: return
                val index = m.optInt("sdpMLineIndex", -1)
                if (index < 0) return
                val c = IceCandidate(m.optString("sdpMid"), index, candidate)
                val leg = legs[from]
                if (leg == null) {
                    val q = cur.earlyIce.getOrPut(from) { mutableListOf() }
                    if (q.size < 128) q.add(c)
                } else if (!leg.remoteSet) {
                    if (leg.iceQ.size < 256) leg.iceQ.add(c)
                } else runCatching { leg.pc.addIceCandidate(c) }
            }
            "call-sdp" -> onGroupSdp(cur, from, m)
        }
    }

    private suspend fun onGroupSdp(cur: G, from: String, m: JSONObject) {
        if (cur.phase != GPhase.ACTIVE || from !in cur.members) return
        when (m.optString("g")) {
            "add" -> {
                // Invited (not yet joined) users cannot expand the room.
                if (legs[from] == null) return
                val who = m.optJSONArray("who") ?: return
                if (who.length() > GROUP_MAX - 1) return
                val ids = (0 until who.length()).map { who.optString(it) }.distinct()
                if (ids.any { !memberId.matches(it) }) return
                val added = ids.filter { it != me() && it !in cur.members }
                if (cur.members.size + 1 + added.size > GROUP_MAX) return
                for (id in added) { cur.members.add(id); cur.invitedEver.add(id); armInvite(cur, id) }
                publish()
            }
            "join" -> { if (from in cur.pending || legs.containsKey(from)) ensureLegAsOfferer(from); publish() }
            "share" -> { legs[from]?.let { it.sharing = m.optBoolean("on"); publish() } }
            "sdp" -> onDescription(from, m)
        }
    }

    private fun onInvite(m: JSONObject) {
        val from = m.optString("from")
        val gid = m.optString("gid")
        if (!groupId.matches(gid) || !memberId.matches(from) || from == me() || gid in completed) return
        fun reject(reason: String) { repo.sendCall(JSONObject().put("type", "call-reject").put("to", from).put("gid", gid).put("reason", reason)) }
        val cur = g
        if (cur != null) { if (cur.gid != gid && repo.devices.value.size <= 1) reject("busy"); return }
        if (calls.session.value != null) { if (repo.devices.value.size <= 1) reject("busy"); return }
        if (!repo.state.value.settings.webrtcCalls) { if (repo.devices.value.size <= 1) reject("disabled"); return }
        val arr = m.optJSONArray("members") ?: return
        if (arr.length() !in 2..GROUP_MAX) return
        val ids = (0 until arr.length()).map { arr.optString(it) }
        if (ids.any { !memberId.matches(it) } || from !in ids || me() !in ids || ids.distinct().size != ids.size) return
        val members = LinkedHashSet(ids.filter { it != me() })
        val video = m.optBoolean("video")
        val c = G(gid, true, from, video, GPhase.RINGING, members, LinkedHashSet())
        g = c
        publish()
        if (repo.state.value.settings.notifyCalls) {
            startRingtone()
            if (!repo.appInForeground) Notifier.incomingCall(app, titleFor(members) + " · " + repo.nameOf(from), video, group = true)
        }
        ringJob?.cancel()
        ringJob = scope.launch {
            delay(RING_MS)
            if (g === c && c.phase == GPhase.RINGING) { logCall(c, CallResult.MISSED); teardown() }
        }
    }

    // ------------------------------------------------------------------ завершение
    private fun logCall(c: G, result: CallResult) {
        val dur = c.startedAt?.let { ((System.currentTimeMillis() - it) / 1000).toInt() } ?: 0
        // в журнале групповой звонок записывается на групповой чат (имя и аватар группы, по нажатию — повторный звонок всем);
        // если подходящего чата нет, то на того, кто начал звонок (для исходящего — на первого приглашённого)
        val set = c.invitedEver.toSet() + me()
        val chatId = repo.state.value.chats.firstOrNull { it.isGroup && it.members.toSet() == set }?.id
        val peer = chatId ?: if (c.incoming) c.from else c.invitedEver.firstOrNull { it != me() } ?: return
        repo.addCallLog(CallLog(peer, c.incoming, c.video, result, System.currentTimeMillis(), dur))
    }

    private fun teardown() {
        g?.let { rememberRoom(it.gid) }
        ringJob?.cancel(); statsJob?.cancel(); statsJob = null
        inviteJobs.values.forEach { it.cancel() }; inviteJobs.clear()
        stopRingtone(); Notifier.cancelIncomingCall(app)
        for (peer in legs.keys.toList()) dropLeg(peer, quiet = true)
        _quality.value = emptyMap()
        releaseMedia()
        val wasActive = g?.phase == GPhase.ACTIVE
        g = null
        publish()
        CallService.stop(app)
        if (wasActive) restoreAudio()
    }

    // ------------------------------------------------------------------ звук
    private fun startRingtone() {
        incomingSilenced = false
        runCatching { ringtone = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.also { it.play() } }
    }

    fun silenceIncomingRingtone(): Boolean {
        val cur = g ?: return false
        if (!cur.incoming || cur.phase != GPhase.RINGING) return false
        stopRingtone()
        if (!incomingSilenced && repo.state.value.settings.notifyCalls) {
            incomingSilenced = true
            Notifier.silenceIncomingCall(app, titleFor(cur.members) + " · " + repo.nameOf(cur.from), cur.video, group = true)
        }
        return true
    }

    private fun stopRingtone() { runCatching { ringtone?.stop() }; ringtone = null }

    @Suppress("DEPRECATION")
    private fun prepareAudio() {
        val cur = g ?: return
        audioPrepared = true
        callAudioFocus.prepare()
        cur.speakerWanted = null
        val cb = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { if (g === cur) { applyRoute(); publish() } }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { if (g === cur) { applyRoute(); publish() } }
        }
        deviceCb = cb
        runCatching { audioManager.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper())) }
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching {
            val listener = AudioManager.OnCommunicationDeviceChangedListener {
                if (g === cur) { refreshActualRoute(); publish() }
            }
            communicationListener = listener
            val mode = AudioManager.OnModeChangedListener { if (g === cur && requestedFocus.enabled) applyFocusRoute() }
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
        val cur = g
        val mayUse = cur != null && requestedFocus.enabled && routeLease.claimMode()
        focused = mayUse
        playoutVolume = if (mayUse) requestedFocus.playoutVolume else 0.0
        if (mayUse) { applyRoute(); publish() }
        runCatching { audioTrack?.setEnabled(cur?.micOn == true && mayUse) }
        for (leg in legs.values) leg.pc.receivers.forEach { (it.track() as? AudioTrack)?.let(::configureRemoteAudio) }
        if (!mayUse) routeLease.release()
        if (cur != null && requestedFocus.enabled && (!mayUse || Build.VERSION.SDK_INT < 31) && audioRouteRetry?.isActive != true) {
            audioRouteRetry = scope.launch {
                while (g === cur && requestedFocus.enabled && (!focused || Build.VERSION.SDK_INT < 31)) {
                    delay(500)
                    val safe = runCatching { callCanClaimCommunicationMode(audioManager.mode) }.getOrDefault(false)
                    if (g === cur && requestedFocus.enabled && (!focused || !safe)) applyFocusRoute()
                }
            }
        }
    }

    private fun configureRemoteAudio(track: AudioTrack) {
        runCatching { track.setVolume(playoutVolume) }
        runCatching { track.setEnabled(focused) }
    }

    /** Гарнитура (Bluetooth или проводная) важнее; иначе громкая связь или разговорный динамик. */
    @Suppress("DEPRECATION")
    private fun applyRoute() {
        val cur = g ?: return
        if (!focused) return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val list = audioManager.availableCommunicationDevices
                val bt = list.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_HEARING_AID
                }
                val wired = list.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
                val target = if (cur.speakerWanted == true) list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    else bt ?: wired ?: if (cur.speakerWanted != false) list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    else list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                routeLease.selectModern(target?.let { device -> { audioManager.setCommunicationDevice(device) } })
            } else {
                routeLease.selectLegacySpeaker(cur.speakerWanted ?: !audioManager.isWiredHeadsetOn)
            }
        }
        refreshActualRoute()
    }

    @Suppress("DEPRECATION")
    private fun refreshActualRoute() {
        val cur = g ?: return
        runCatching {
            cur.speakerOn = if (android.os.Build.VERSION.SDK_INT >= 31)
                audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            else audioManager.isSpeakerphoneOn
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreAudio() {
        if (!audioPrepared) return
        audioPrepared = false
        callAudioFocus.stop()
        requestedFocus = CallAudioState.IDLE
        audioRouteRetry?.cancel(); audioRouteRetry = null
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { modeListener?.let { audioManager.removeOnModeChangedListener(it) } }
        modeListener = null
        runCatching { deviceCb?.let { audioManager.unregisterAudioDeviceCallback(it) } }
        deviceCb = null
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { communicationListener?.let { audioManager.removeOnCommunicationDeviceChangedListener(it) } }
        communicationListener = null
        focused = false
        playoutVolume = 0.0
        routeLease.release()
    }
}
