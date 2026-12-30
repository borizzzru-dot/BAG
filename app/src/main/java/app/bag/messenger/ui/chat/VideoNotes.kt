package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.bag.messenger.data.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Видеокружок в чате: круг 236 dp с первым кадром. Плашка длительности снизу слева, время и галочки снизу справа
 * (приходят из чата в footer), метка пересылки сбоку. Касание открывает кружок по центру экрана.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun VideoNoteBubble(
    a: Attachment, onMissing: () -> Unit,
    fwd: String? = null, mine: Boolean = true, footer: (@Composable () -> Unit)? = null, onLong: () -> Unit = {},
) {
    val f = a.path?.let { File(it) }?.takeIf { it.exists() }
    if (f == null) { Text(tr("Видео недоступно"), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Played.load(ctx) }
    var open by remember { mutableStateOf(false) }
    val thumb by produceState<ImageBitmap?>(null, a.path) {
        value = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(f.path)
                val frame = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320)
                else {
                    val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    if (w in 1..1920 && h in 1..1920) r.getFrameAtTime(0) else null
                }
                frame?.asImageBitmap()
            } catch (_: Exception) { null } finally { runCatching { r.release() } }
        }
    }
    val dur by produceState(0, a.path) { value = mediaDurationMs(f.path) }
    Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (fwd != null) ForwardChip(fwd, Modifier.padding(bottom = 6.dp))
        Box(Modifier.widthIn(max = 236.dp).fillMaxWidth().aspectRatio(1f)) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
                    .combinedClickable(onClick = { Played.mark(ctx, a.path); open = true }, onLongClick = onLong),
                contentAlignment = Alignment.Center,
            ) {
                thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                Icon(Icons.Default.PlayArrow, tr("Воспроизвести видеосообщение"), Modifier.size(44.dp), tint = Color.White)
            }
            NoteChip(Modifier.align(Alignment.BottomStart).padding(start = 4.dp)) {
                Text(clock(dur / 1000), color = Color.White, fontSize = 12.sp)
                if (!Played.has(a.path)) UnplayedDot(Color.White)
            }
            if (footer != null) Box(Modifier.align(Alignment.BottomEnd).padding(end = 4.dp)) { footer() }
        }
    }
    if (open) VideoNoteViewer(f.path) { open = false }
}

private fun fitCrop(tv: TextureView, vw: Int, vh: Int) {
    val w = tv.width.toFloat(); val h = tv.height.toFloat()
    if (vw <= 0 || vh <= 0 || w == 0f) return
    val m = Matrix()
    m.setScale(if (vw > vh) vw.toFloat() / vh else 1f, if (vh > vw) vh.toFloat() / vw else 1f, w / 2, h / 2)
    tv.setTransform(m)
}

/** Просмотр кружка по центру экрана: тап — пауза/пуск, проведение пальцем по кружку — перемотка, кольцо показывает прогресс. */
@Composable
fun VideoNoteViewer(path: String, onDismiss: () -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        val mp = remember { MediaPlayer() }
        var playing by remember { mutableStateOf(false) }
        var pos by remember { mutableIntStateOf(0) }
        var total by remember { mutableIntStateOf(0) }
        DisposableEffect(Unit) { onDispose { runCatching { mp.release() } } }
        LaunchedEffect(playing) { while (playing) { pos = runCatching { mp.currentPosition }.getOrDefault(pos); delay(40) } }
        fun seek(ms: Int) {
            val t = ms.coerceIn(0, maxOf(total, 0))
            runCatching { if (Build.VERSION.SDK_INT >= 26) mp.seekTo(t.toLong(), MediaPlayer.SEEK_CLOSEST) else mp.seekTo(t) }
            pos = t
        }
        val ring = Color.White
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            val diameter = minOf(320.dp, (maxWidth - 24.dp).coerceAtLeast(80.dp), (maxHeight - 80.dp).coerceAtLeast(80.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(diameter)
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = {
                                if (playing) { runCatching { mp.pause() }; playing = false }
                                else { if (total > 0 && pos >= total - 150) seek(0); runCatching { mp.start() }; playing = true }
                            })
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                if (total > 0) seek((change.position.x / size.width * total).toInt())
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        factory = { c ->
                            TextureView(c).apply {
                                outlineProvider = object : ViewOutlineProvider() {
                                    override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) }
                                }
                                clipToOutline = true
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                        val tv = this@apply
                                        runCatching {
                                            val surface = Surface(st)
                                            try { mp.setSurface(surface) } finally { surface.release() }
                                            mp.setDataSource(path)
                                            mp.setOnVideoSizeChangedListener { _, vw, vh -> fitCrop(tv, vw, vh) }
                                            mp.setOnPreparedListener { total = it.duration; it.start(); playing = true }
                                            mp.setOnCompletionListener { playing = false; pos = total }
                                            mp.prepareAsync()
                                        }
                                    }
                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                }
                            }
                        },
                        modifier = Modifier.size((diameter - 24.dp).coerceAtLeast(56.dp)),
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        val sw = 5.dp.toPx()
                        val d = size.minDimension - sw
                        val tl = Offset(sw / 2, sw / 2)
                        drawArc(ring.copy(alpha = 0.28f), 0f, 360f, false, tl, Size(d, d), style = Stroke(sw))
                        if (total > 0) drawArc(ring, -90f, 360f * pos / total, false, tl, Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
                    }
                    if (!playing) Icon(Icons.Default.PlayArrow, null, Modifier.size(64.dp), tint = Color.White.copy(alpha = 0.9f))
                }
                Text(
                    durationText(pos / 1000) + " / " + durationText(total / 1000),
                    Modifier.padding(top = 14.dp), color = Color.White, style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
