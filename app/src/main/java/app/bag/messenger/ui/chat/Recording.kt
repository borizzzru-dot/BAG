package app.bag.messenger.ui.chat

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

/** Запись видеокружка через CameraX: фронтальная камера, 640×480, ≤ 15 с, чтобы уложиться в лимит вложения. */
class VideoNoteController(private val ctx: Context) {
    private var provider: ProcessCameraProvider? = null
    private var capture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var file: File? = null
    private var cancelled = false
    private var stopRequested = false
    private var finished = false
    val seconds = mutableIntStateOf(0)
    var onResult: (File?) -> Unit = {}

    fun bind(owner: LifecycleOwner, view: PreviewView) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            runCatching {
                val p = future.get(); provider = p
                if (stopRequested) { finish(null); return@addListener }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                    .setTargetVideoEncodingBitRate(600_000).build()
                val vc = VideoCapture.withOutput(recorder)
                val sel = if (p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                p.unbindAll()
                p.bindToLifecycle(owner, sel, preview, vc)
                capture = vc
                startRecording()
            }.onFailure { finish(null) }
        }, ContextCompat.getMainExecutor(ctx))
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val vc = capture ?: return
        val f = File(ctx.cacheDir, "vnote_${System.currentTimeMillis()}.mp4").also { file = it }
        recording = vc.output.prepareRecording(ctx, FileOutputOptions.Builder(f).build()).withAudioEnabled()
            .start(ContextCompat.getMainExecutor(ctx)) { ev ->
                when (ev) {
                    is VideoRecordEvent.Status -> {
                        val sec = (ev.recordingStats.recordedDurationNanos / 1_000_000_000L).toInt()
                        seconds.intValue = sec
                        if (sec >= MAX_SEC) stop(false)
                    }
                    is VideoRecordEvent.Finalize -> finish(if (cancelled || ev.hasError()) null else f)
                    else -> {}
                }
            }
        if (stopRequested) stop(cancelled)
    }

    /** Отпустили кнопку: отправить (cancel = false) или выбросить запись. */
    fun stop(cancel: Boolean) {
        cancelled = cancelled || cancel
        stopRequested = true
        val r = recording
        if (r != null) { recording = null; r.stop() }
        else if (capture == null && provider != null) finish(null)   // камера ещё не успела стартовать
    }

    private fun finish(result: File?) {
        if (finished) return
        finished = true
        runCatching { provider?.unbindAll() }
        if (result == null) file?.delete()
        onResult(result)
    }

    companion object { const val MAX_SEC = 15 }
}

/** Круглый предпросмотр видеокружка: изображение строго внутри круга, без прямоугольных краёв. */
@Composable
fun VideoNotePreview(controller: VideoNoteController, owner: LifecycleOwner, modifier: Modifier = Modifier) {
    Box(
        modifier.size(240.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.Black)
            .border(3.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.9f), CircleShape),
    ) {
        AndroidView(
            factory = { c ->
                PreviewView(c).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    // Compose-обрезка не действует на видеоповерхность — обрезаем саму вьюху по овалу
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: android.view.View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
                    }
                    clipToOutline = true
                    controller.bind(owner, this)
                }
            },
            modifier = Modifier.size(240.dp),
        )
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
        title = { Text("Расшифровка голосовых") },
        text = { Text("Текст распознаётся на самом телефоне, звук никуда не отправляется. Один раз нужно скачать языковую модель (около ${app.bag.messenger.data.Transcriber.MODEL_MB} МБ). Для распаковки нужно около 200 МБ свободного места. Лучше по Wi‑Fi. Распознаются записи не длиннее 10 минут.") },
        confirmButton = { androidx.compose.material3.TextButton({ askModel = false; a.path?.let { app.bag.messenger.data.Transcriber.request(appCtx, it) } }) { Text("Скачать и расшифровать") } },
        dismissButton = { androidx.compose.material3.TextButton({ askModel = false }) { Text("Отмена") } },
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
                    if (shown > 0) clock(shown / 1000) else "Голосовое сообщение",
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
                "Скрыть расшифровку", Modifier.clickable { app.bag.messenger.data.Transcriber.clear(appCtx, a.path) }.padding(top = 2.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
            )
        } else if (working) {
            Text(
                if (dl != null) "Скачиваю модель: $dl%" else "Расшифровываю…", Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.material3.TextButton({ app.bag.messenger.data.Transcriber.cancel(a.path) }) { Text("Отменить") }
        } else {
            Text(
                "Aa Расшифровать",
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
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    dx = change.position.x - down.position.x
                    drag.value(dx)
                    change.consume()
                    if (!locked && dx > -cancelDistancePx && change.position.y - down.position.y < -cancelDistancePx * .8f) {
                        locked = lock.value()
                        if (locked) break
                    }
                } while (event.changes.any { it.pressed })
                finished = true
            } finally {
                if (!locked) end.value(!finished || dx < -cancelDistancePx)
            }
        }
    }
}
