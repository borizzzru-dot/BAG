package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Attachment
import kotlinx.coroutines.delay
import java.io.File

/** Жест «удерживать»: onStart при нажатии, onEnd(cancel) при отпускании (cancel — если сдвинули влево больше порога). */
fun Modifier.holdToRecord(cancelDistancePx: Float, onStart: () -> Boolean, onDrag: (Float) -> Unit, onEnd: (Boolean) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!onStart()) {
                // нет разрешения / идёт звонок — дожидаемся отпускания
                do { val e = awaitPointerEvent(); } while (e.changes.any { it.pressed })
                return@awaitEachGesture
            }
            var dx = 0f
            do {
                val e = awaitPointerEvent(PointerEventPass.Main)
                val c = e.changes.firstOrNull() ?: break
                dx = c.position.x - down.position.x
                onDrag(dx)
                c.consume()
            } while (e.changes.any { it.pressed })
            onEnd(dx < -cancelDistancePx)
        }
    }

/** Запись голоса: AAC в m4a, моно, 24 кбит/с (минута ≈ 180 КБ). */
class VoiceRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private var pausedAt = 0L
    private var pausedTotal = 0L
    private var paused = false
    fun elapsedMs(): Long = if (rec == null) 0L else
        ((if (paused) pausedAt else android.os.SystemClock.elapsedRealtime()) - startedAt - pausedTotal).coerceAtLeast(0L)
    fun pause(): Boolean {
        val r = rec ?: return false
        if (paused) return true
        return runCatching {
            r.pause()
            pausedAt = android.os.SystemClock.elapsedRealtime()
            paused = true
            true
        }.getOrDefault(false)
    }
    fun resume(): Boolean {
        val r = rec ?: return false
        if (!paused) return true
        return runCatching {
            r.resume()
            pausedTotal += android.os.SystemClock.elapsedRealtime() - pausedAt
            paused = false
            true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun start(): Boolean = runCatching {
        val f = File(ctx.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
        rec = r; file = f
        paused = false; pausedAt = 0L; pausedTotal = 0L
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioChannels(1); r.setAudioSamplingRate(16000); r.setAudioEncodingBitRate(24000)
        r.setMaxDuration(MAX_MS.toInt())
        r.setOutputFile(f.absolutePath)
        r.prepare(); r.start()
        startedAt = android.os.SystemClock.elapsedRealtime()
        true
    }.getOrElse { file?.delete(); file = null; release(); false }

    /** Возвращает записанный файл и длительность в мс; null — отмена или слишком коротко. */
    fun stop(cancel: Boolean): Pair<File, Long>? {
        val r = rec ?: return null
        val f = file
        val dur = elapsedMs()
        val ok = runCatching { r.stop() }.isSuccess
        release()
        if (cancel || !ok || f == null || dur < 700) { f?.delete(); return null }
        return f to dur
    }

    private fun release() { runCatching { rec?.release() }; rec = null; paused = false; pausedTotal = 0L; pausedAt = 0L; file = null }

    companion object { const val MAX_MS = 120_000L }
}

/** CameraX round video. Recording output stays private until explicit Send in the review stage. */
class VideoNoteController(private val ctx: Context) {
    private val transaction = RoundVideoTransaction()
    internal var phase by mutableStateOf(transaction.phase)
        private set
    var draft by mutableStateOf<File?>(null)
        private set
    var started by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val seconds = mutableIntStateOf(0)
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var capture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var file: File? = null
    private var bindRequested = false
    private var finalized = false
    private var stopIssued = false
    private var millis = 0L

    private fun publish() { phase = transaction.phase }
    private fun releaseOwned() {
        val p = provider
        val ownPreview = preview
        val ownCapture = capture
        runCatching {
            if (p != null && ownPreview != null && ownCapture != null) p.unbind(ownPreview, ownCapture)
            else if (p != null && ownPreview != null) p.unbind(ownPreview)
            else if (p != null && ownCapture != null) p.unbind(ownCapture)
        }
        preview = null; capture = null; provider = null
    }

    fun bind(owner: LifecycleOwner, view: PreviewView) {
        if (bindRequested || transaction.phase != RoundVideoPhase.CAPTURING) return
        bindRequested = true
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            if (transaction.phase != RoundVideoPhase.CAPTURING || finalized) return@addListener
            runCatching {
                val p = future.get()
                if (transaction.phase != RoundVideoPhase.CAPTURING) return@addListener
                provider = p
                val pr = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                    .setTargetVideoEncodingBitRate(600_000).build()
                val front = p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                // PreviewView mirrors CameraX's front camera by default, while
                // VideoCapture does not. Encode the same reflection into the MP4
                // itself, so review, sent bubble, recipient and external player
                // all show the view that the sender approved. Never mirror the
                // rear camera or apply a second reflection during playback.
                val vc = VideoCapture.Builder(recorder)
                    .setMirrorMode(roundVideoCaptureMirrorMode(front))
                    .build()
                preview = pr; capture = vc
                p.bindToLifecycle(owner, selector, pr, vc)
                startRecording()
            }.onFailure { finish(null, tr("Не удалось включить камеру")) }
        }, ContextCompat.getMainExecutor(ctx))
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val vc = capture ?: return
        if (transaction.phase != RoundVideoPhase.CAPTURING) { finish(null); return }
        runCatching {
            val f = File.createTempFile("bag_vnote_", ".mp4", ctx.cacheDir)
            file = f
            recording = vc.output.prepareRecording(ctx, FileOutputOptions.Builder(f).build()).withAudioEnabled()
                .start(ContextCompat.getMainExecutor(ctx)) { event ->
                    when (event) {
                        is VideoRecordEvent.Start -> {
                            if (transaction.phase == RoundVideoPhase.CAPTURING) started = true
                        }
                        is VideoRecordEvent.Status -> {
                            millis = event.recordingStats.recordedDurationNanos / 1_000_000L
                            seconds.intValue = (millis / 1000L).toInt().coerceAtMost(MAX_SEC)
                            if (millis >= MAX_SEC * 1000L) review()
                        }
                        is VideoRecordEvent.Finalize -> {
                            millis = event.recordingStats.recordedDurationNanos / 1_000_000L
                            seconds.intValue = (millis / 1000L).toInt().coerceAtMost(MAX_SEC)
                            val valid = !event.hasError() && millis >= 350L && f.isFile && f.length() in 1..2_000_000L
                            finish(if (valid) f else null, if (event.hasError()) tr("Не удалось сохранить видеокружок") else tr("Видеокружок слишком короткий или превышает 2 МБ"))
                        }
                        else -> Unit
                    }
                }
        }.onFailure { finish(null, tr("Не удалось начать запись видеокружка")) }
    }

    /** Stop and prepare a preview, not an outgoing message. */
    fun review() {
        if (!transaction.requestReview()) return
        publish()
        stopCapture()
    }

    fun cancel() {
        if (!transaction.cancel()) return
        draft?.delete(); draft = null
        publish()
        stopCapture()
    }

    private fun stopCapture() {
        val r = recording
        recording = null
        if (r != null) {
            // Finalize may still arrive after cancel. The transaction gates the result.
            stopIssued = true
            runCatching { r.stop() }.onFailure { finish(null, tr("Не удалось завершить запись")) }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (!finalized) finish(null, tr("Камера не завершила запись вовремя"))
            }, 5000L)
        } else if (!finalized && !stopIssued) {
            // Do not wait indefinitely for a camera that has not bound yet.
            finish(null, tr("Камера ещё не успела начать запись"))
        }
    }

    private fun finish(result: File?, failure: String? = null) {
        if (finalized) {
            if (result != draft && transaction.phase != RoundVideoPhase.SENT) result?.delete()
            return
        }
        finalized = true
        recording = null
        started = false
        val wasCancelled = transaction.phase == RoundVideoPhase.CANCELLED
        val keep = transaction.finalized(result != null)
        if (keep) draft = result else {
            result?.delete()
            file?.delete()
            if (!wasCancelled) error = failure ?: tr("Запись видеокружка не завершилась")
        }
        file = null
        releaseOwned()
        publish()
    }

    /** A READY file is transferred once. Cancelled and unfinished clips cannot be sent. */
    fun takeForSend(): File? {
        val clip = draft?.takeIf { it.isFile } ?: return null
        if (!transaction.claimSend()) return null
        draft = null
        publish()
        return clip
    }

    companion object { const val MAX_SEC = 15 }
}

/** Camera preview fits the measured circle supplied by the chat viewport. */
@Composable
fun VideoNotePreview(controller: VideoNoteController, owner: LifecycleOwner, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(CircleShape).background(androidx.compose.ui.graphics.Color.Black)
            .border(3.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.92f), CircleShape)
            .semantics { contentDescription = tr("Предпросмотр видеокружка") },
    ) {
        androidx.compose.runtime.key(controller) {
            AndroidView(
                factory = { c ->
                    PreviewView(c).apply {
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        outlineProvider = object : android.view.ViewOutlineProvider() {
                            override fun getOutline(v: android.view.View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
                        }
                        clipToOutline = true
                        controller.bind(owner, this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

fun durationText(sec: Int): String = "%d:%02d".format(sec / 60, sec % 60)

/** Голосовое сообщение: кнопка воспроизведения и время. */
@Composable
fun VoiceBubble(a: Attachment, onMissing: () -> Unit, fwd: String? = null) {
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    val player = remember(a.path) { arrayOfNulls<MediaPlayer>(1) }
    DisposableEffect(a.path) { onDispose { runCatching { player[0]?.release() }; player[0] = null } }
    LaunchedEffect(playing) {
        while (playing) { pos = player[0]?.currentPosition ?: 0; delay(200) }
    }
    val appCtx = LocalContext.current
    LaunchedEffect(Unit) { app.bag.messenger.data.Transcriber.load(appCtx) }
    val tKey = a.path?.let { app.bag.messenger.data.Transcriber.key(it) }
    val texts by app.bag.messenger.data.Transcriber.texts.collectAsStateWithLifecycle()
    val busy by app.bag.messenger.data.Transcriber.busy.collectAsStateWithLifecycle()
    val dl by app.bag.messenger.data.Transcriber.download.collectAsStateWithLifecycle()
    var askModel by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        app.bag.messenger.data.Transcriber.errors.collect { android.widget.Toast.makeText(appCtx, it, android.widget.Toast.LENGTH_LONG).show() }
    }
    val transcript = tKey?.let { texts[it] }
    val working = tKey != null && tKey in busy
    if (askModel) androidx.compose.material3.AlertDialog(
        onDismissRequest = { askModel = false },
        title = { Text(tr("Расшифровка голосовых")) },
        text = { Text(tr("Текст распознаётся на самом телефоне, звук никуда не отправляется. Один раз нужно скачать языковую модель (около ⟦1⟧ МБ). Для распаковки нужно около 200 МБ свободного места. Лучше по Wi‑Fi. Распознаются записи не длиннее 10 минут.", app.bag.messenger.data.Transcriber.MODEL_MB)) },
        confirmButton = { androidx.compose.material3.TextButton({ askModel = false; a.path?.let { app.bag.messenger.data.Transcriber.request(appCtx, it) } }) { Text(tr("Скачать и расшифровать")) } },
        dismissButton = { androidx.compose.material3.TextButton({ askModel = false }) { Text(tr("Отмена")) } },
    )
    LaunchedEffect(Unit) { Played.load(appCtx) }
    val dur by androidx.compose.runtime.produceState(0, a.path) { value = a.path?.takeIf { File(it).exists() }?.let { mediaDurationMs(it) } ?: 0 }
    Column {
    Row(Modifier.clickable {
        val f = a.path?.let { File(it) }?.takeIf { it.exists() }
        if (f == null) { onMissing(); return@clickable }
        if (playing) { runCatching { player[0]?.pause() }; playing = false; return@clickable }
        val mp = player[0] ?: MediaPlayer().also { m ->
            m.setDataSource(f.path); m.prepare(); total = m.duration
            m.setOnCompletionListener { playing = false; pos = 0; it.seekTo(0) }
            player[0] = m
        }
        mp.start(); playing = true
        Played.mark(appCtx, a.path)
    }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        Column(Modifier.padding(start = 10.dp)) {
            Waveform(a.path.orEmpty(), if (total <= 0) 0f else pos / total.toFloat(), Modifier.size(width = 118.dp, height = 26.dp))
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val shown = if (playing) pos else if (total > 0) total else dur
                Text(
                    if (shown > 0) clock(shown / 1000) else tr("Голосовое сообщение"),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!Played.has(a.path) && a.path != null) UnplayedDot(MaterialTheme.colorScheme.primary)
            }
        }
        if (fwd != null) ForwardChip(fwd, Modifier.padding(start = 10.dp).align(Alignment.Top))
    }
    if (a.path != null && File(a.path).exists()) {
        if (transcript != null) {
            Text(transcript, Modifier.padding(top = 6.dp).widthIn(max = 240.dp), style = MaterialTheme.typography.bodyMedium)
            Text(
                tr("Скрыть расшифровку"), Modifier.clickable { app.bag.messenger.data.Transcriber.clear(appCtx, a.path) }.padding(top = 2.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
            )
        } else if (working) {
            Text(
                if (dl != null) tr("Скачиваю модель: ⟦1⟧%", dl) else tr("Расшифровываю…"), Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.material3.TextButton({ app.bag.messenger.data.Transcriber.cancel(a.path) }) { Text(tr("Отменить")) }
        } else {
            Text(
                tr("Aa Расшифровать"),
                Modifier.clickable {
                    if (app.bag.messenger.data.Transcriber.modelReady(appCtx)) app.bag.messenger.data.Transcriber.request(appCtx, a.path) else askModel = true
                }.padding(top = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            )
        }
    }
    }
}

/** Tap switches microphone / round-video mode; hold starts recording. A left swipe cancels. */
@Composable
fun Modifier.pressToRecord(
    cancelDistancePx: Float, onToggle: () -> Unit, onStart: () -> Boolean,
    onDrag: (Float) -> Unit, onEnd: (Boolean) -> Unit,
    onLock: () -> Boolean = { false },
): Modifier {
    val toggle = androidx.compose.runtime.rememberUpdatedState(onToggle)
    val start = androidx.compose.runtime.rememberUpdatedState(onStart)
    val drag = androidx.compose.runtime.rememberUpdatedState(onDrag)
    val end = androidx.compose.runtime.rememberUpdatedState(onEnd)
    val lock = androidx.compose.runtime.rememberUpdatedState(onLock)
    return pointerInput(cancelDistancePx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            val tapped = withTimeoutOrNull(250L) {
                do {
                    val e = awaitPointerEvent()
                    if (e.changes.none { it.pressed }) return@withTimeoutOrNull true
                } while (true)
                @Suppress("UNREACHABLE_CODE")
                false
            }
            if (tapped == true) {
                toggle.value()
                return@awaitEachGesture
            }
            if (!start.value()) {
                do { val event = awaitPointerEvent() } while (event.changes.any { it.pressed })
                return@awaitEachGesture
            }
            var dx = 0f
            var finished = false
            var locked = false
            var cancelled = false
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    dx = change.position.x - down.position.x
                    drag.value(dx)
                    change.consume()
                    when (recordGesture(dx, change.position.y - down.position.y, cancelDistancePx)) {
                        RecordGesture.CANCEL -> {
                            cancelled = true
                            break
                        }
                        RecordGesture.LOCK -> {
                            locked = lock.value()
                            if (locked) break
                        }
                        RecordGesture.WAIT -> Unit
                    }
                } while (event.changes.any { it.pressed })
                finished = true
            } finally {
                if (!locked) end.value(!finished || cancelled)
            }
        }
    }
}
