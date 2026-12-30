package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.bag.messenger.data.Attachment
import kotlinx.coroutines.delay
import java.io.File

internal data class ChatMediaInfo(
    val sender: String,
    val chat: String,
    val date: String,
    val index: Int,
    val count: Int,
    val caption: String = "",
    val previous: (() -> Unit)? = null,
    val next: (() -> Unit)? = null,
)

internal fun galleryEligibleAttachment(a: Attachment): Boolean =
    a.kind in setOf("photo", "file") && a.name != "location-map.png" &&
        !a.name.startsWith("bag-sticker_") && !a.name.startsWith("bag-emoji_") &&
        !isActiveAttachment(a.name, a.mime) && attachmentPresentation(a.kind, a.name, a.mime).mime != "image/gif"

internal fun galleryMediaCandidate(a: Attachment): Boolean {
    if (!galleryEligibleAttachment(a)) return false
    return attachmentPresentation(a.kind, a.name, a.mime).kind in setOf(AttachmentPreviewKind.IMAGE, AttachmentPreviewKind.VIDEO)
}

internal fun mostVisibleVideo(
    viewportStart: Int, viewportEnd: Int, items: List<VisibleVideoItem>,
): String? {
    val center = (viewportStart + viewportEnd) / 2L
    return items.asSequence().filter { item ->
        val visible = (minOf(item.offset + item.size, viewportEnd) - maxOf(item.offset, viewportStart)).coerceAtLeast(0)
        item.size > 0 && visible.toLong() * 4 >= item.size.toLong() * 3
    }.minByOrNull { kotlin.math.abs(it.offset.toLong() + it.size / 2 - center) }?.id
}

internal data class VisibleVideoItem(val id: String, val offset: Int, val size: Int)

internal const val INLINE_VIDEO_LIMIT_BYTES = 12L * 1024 * 1024
internal const val INLINE_VIDEO_LIMIT_MS = 8_000L

internal data class InlineVideoMeta(val thumbnail: Bitmap?, val durationMs: Long, val width: Int, val height: Int) {
    fun permitsPreview(bytes: Long): Boolean =
        bytes in 1..INLINE_VIDEO_LIMIT_BYTES && durationMs in 1..120_000L &&
            width in 1..1280 && height in 1..1280 && width.toLong() * height <= 1_048_576L
}

/** No full-resolution video frame allocation on old devices. A malformed file
 * simply gets a play icon and must be opened explicitly in the viewer. */
internal fun readInlineVideoMeta(file: File): InlineVideoMeta? = runCatching {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(file.path)
        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rotation == 90 || rotation == 270) { val old = w; w = h; h = old }
        val frame = if (Build.VERSION.SDK_INT >= 27 && w in 1..8192 && h in 1..8192)
            r.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                (320f * w / maxOf(w, h)).toInt().coerceAtLeast(1),
                (320f * h / maxOf(w, h)).toInt().coerceAtLeast(1))
        else null
        InlineVideoMeta(frame, duration, w, h)
    } finally { runCatching { r.release() } }
}.getOrNull()

internal fun inlineVideoDuration(ms: Long): String {
    val sec = ms.coerceAtLeast(0) / 1000
    return if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60)
    else "%d:%02d".format(sec / 60, sec % 60)
}

private fun permitsAutomaticVideo(context: Context): Boolean = runCatching {
    val power = context.getSystemService(PowerManager::class.java)
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    power != null && connectivity != null && !power.isPowerSaveMode &&
        connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED
}.getOrDefault(false)

/** Foreground-only and disabled under Android's data/power saver. */
@Composable
internal fun inlineVideoEnvironmentAllowed(): Boolean {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var allowed by remember(ctx) { mutableStateOf(permitsAutomaticVideo(ctx)) }
    DisposableEffect(ctx, lifecycle) {
        val listener = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) { resumed = true; allowed = permitsAutomaticVideo(ctx) }
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) resumed = false
        }
        lifecycle.addObserver(listener)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { allowed = permitsAutomaticVideo(ctx) }
        }
        val filter = IntentFilter().apply {
            addAction(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        val registered = runCatching { ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }.isSuccess
        onDispose {
            lifecycle.removeObserver(listener)
            if (registered) runCatching { ctx.unregisterReceiver(receiver) }
        }
    }
    return resumed && allowed
}

/**
 * One controlled decoder is composed only for the chosen mostly-visible
 * message. It reads the existing private local file, does not request audio
 * focus, never downloads, and is silent before preparation and start.
 * Teardown occurs on scroll/modal/background/timeout via disposal.
 */
@Composable
internal fun MutedInlineVideo(file: File, aspect: Float, modifier: Modifier = Modifier, onFinished: () -> Unit) {
    var surface by remember(file.path) { mutableStateOf<Surface?>(null) }
    var rendering by remember(file.path) { mutableStateOf(false) }
    val finish by rememberUpdatedState(onFinished)
    DisposableEffect(file.path, surface) {
        val output = surface
        var disposed = false
        val player = if (output?.isValid == true) runCatching { MediaPlayer() }.getOrNull() else null
        if (output != null && player == null) finish()
        if (player != null) {
            try {
                player.setVolume(0f, 0f)
                player.setSurface(output)
                file.inputStream().use { player.setDataSource(it.fd) }
                player.setOnPreparedListener {
                    if (!disposed) runCatching { it.setVolume(0f, 0f); it.start() }.onFailure { finish() }
                }
                player.setOnInfoListener { _, what, _ ->
                    if (!disposed && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) rendering = true
                    false
                }
                player.setOnCompletionListener { if (!disposed) finish() }
                player.setOnErrorListener { _, _, _ -> if (!disposed) finish(); true }
                player.prepareAsync()
            } catch (_: Exception) { finish() }
        }
        onDispose {
            disposed = true
            runCatching { player?.release() }
        }
    }
    // An unresponsive decoder is also bounded; no looping or preloading.
    LaunchedEffect(file.path) { delay(INLINE_VIDEO_LIMIT_MS); finish() }
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                isOpaque = false
                fun crop() {
                    if (width <= 0 || height <= 0 || !aspect.isFinite() || aspect <= 0f) return
                    val viewportAspect = width.toFloat() / height
                    val sx = (aspect / viewportAspect).coerceAtLeast(1f)
                    val sy = (viewportAspect / aspect).coerceAtLeast(1f)
                    setTransform(Matrix().apply { setScale(sx, sy, width / 2f, height / 2f) })
                }
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var output: Surface? = null
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                        output?.release()
                        output = Surface(texture)
                        surface = output
                        rendering = false
                        crop()
                    }
                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) = crop()
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        if (surface === output) surface = null
                        output?.release(); output = null
                        rendering = false
                        return true
                    }
                }
            }
        },
        update = { it.contentDescription = if (rendering) tr("Автопредпросмотр видео без звука") else null },
        modifier = modifier,
    )
}
