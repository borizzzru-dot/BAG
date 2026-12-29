package app.bag.messenger.ui.chat

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.bag.messenger.data.Attachment
import app.bag.messenger.data.BoundedImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.min

/**
 * The caller obtains [file] from AttachmentStore.fileOf (canonical private path).
 * No network URI, WebView, embedded scripts, plugin or installation is invoked.
 * Unrecognised formats expose metadata and explicit share/external-view controls.
 */
@Composable
internal fun AttachmentViewer(a: Attachment, file: File?, onDismiss: () -> Unit, toast: (String) -> Unit) {
    val ctx = LocalContext.current
    val kind = remember(a.kind, a.name, a.mime) { attachmentPreviewKind(a.kind, a.name, a.mime) }
    val active = remember(a.name, a.mime) { isActiveAttachment(a.name, a.mime) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Закрыть просмотр") }
                    Column(Modifier.weight(1f)) {
                        Text("Просмотр файла", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(a.name.ifBlank { "Вложение" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
                if (file == null || !file.isFile) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Файл недоступен")
                    }
                } else {
                    LaunchedEffect(file.path) { AttachmentHistory.markOpened(ctx, file.path) }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        key(file.path, kind) {
                            when (kind) {
                                AttachmentPreviewKind.IMAGE -> ImageFilePreview(file)
                                AttachmentPreviewKind.VIDEO -> PlaybackPreview(file, video = true)
                                AttachmentPreviewKind.AUDIO -> PlaybackPreview(file, video = false)
                                AttachmentPreviewKind.PDF -> PdfFilePreview(file)
                                AttachmentPreviewKind.TEXT -> TextFilePreview(file)
                                AttachmentPreviewKind.OTHER -> FileDetails(a, file.length(), active)
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!active) TextButton(
                            { openExternal(ctx, a, file, share = false, toast = toast) },
                            Modifier.weight(1f),
                        ) { Text("Открыть в другом приложении", maxLines = 2) }
                        TextButton(
                            { openExternal(ctx, a, file, share = true, toast = toast) },
                            Modifier.weight(0.8f),
                        ) {
                            Icon(Icons.Default.Share, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp)); Text("Поделиться")
                        }
                    }
                }
            }
        }
    }
}

/** Only via the user's explicit button, never automatically when a renderer fails. */
private fun openExternal(ctx: Context, a: Attachment, local: File, share: Boolean, toast: (String) -> Unit) {
    if (!share && isActiveAttachment(a.name, a.mime)) return
    if (!local.isFile) { toast("Файл недоступен"); return }
    runCatching {
        // Revalidate canonical containment immediately before granting temporary access.
        val f = local.canonicalFile
        require(f.parentFile == File(ctx.filesDir, "att").canonicalFile)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val mime = safeExternalMime(a.mime)
        val intent = if (share) Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        intent.clipData = ClipData.newRawUri(a.name, uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(intent, if (share) "Поделиться файлом" else "Открыть файл")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { toast("Нет приложения для открытия файла") }
}

@Composable
private fun FileDetails(a: Attachment, bytes: Long, active: Boolean) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Default.Description, null, Modifier.size(76.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(a.name.ifBlank { "Файл" }, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(safeExternalMime(a.mime) + " · " + readableBytes(bytes), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(22.dp))
        Text("Предпросмотр этого формата недоступен", style = MaterialTheme.typography.titleSmall)
        Text(
            if (active) "BAG не запускает программы, установщики и активные документы."
            else "Файл скачан. Его можно открыть в подходящем приложении или переслать.",
            Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun readableBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f МБ", bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.getDefault(), "%.0f КБ", bytes / 1024.0)
    else -> "$bytes Б"
}

private data class LoadResult<T>(val value: T?)
@Composable
private fun PreviewLoading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Text("Открываю вложение…", Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun PreviewError(label: String) = Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun readOrientedImage(file: File): Bitmap? {
    if (file.length() > 64L * 1024 * 1024) return null
    val original = BoundedImages.decodeFile(file.path, 2048) ?: return null
    val rotation = runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix().apply {
        when (rotation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
        }
    }
    if (matrix.isIdentity) return original
    val rotated = runCatching { Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, true) }
        .getOrDefault(original)
    if (rotated !== original) original.recycle()
    return rotated
}

@Composable
private fun ImageFilePreview(file: File) {
    val decoded by produceState<LoadResult<Bitmap>?>(null, file.path) {
        value = withContext(Dispatchers.IO) { LoadResult(runCatching { readOrientedImage(file) }.getOrNull()) }
    }
    val result = decoded
    when {
        result == null -> PreviewLoading()
        result.value == null -> PreviewError("Не удалось открыть изображение")
        else -> {
            val bitmap = remember(result) { result.value.asImageBitmap() }
            ZoomableImage(bitmap, "Просмотр изображения", Modifier.fillMaxSize(), dark = true)
        }
    }
}

@Composable
private fun ZoomableImage(bitmap: ImageBitmap, label: String, modifier: Modifier, dark: Boolean) {
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var bounds by remember(bitmap) { mutableStateOf(IntSize.Zero) }
    fun clamped(value: Offset, magnification: Float): Offset {
        if (bounds.width <= 0 || bounds.height <= 0) return Offset.Zero
        val fit = min(bounds.width / bitmap.width.toFloat(), bounds.height / bitmap.height.toFloat())
        val dx = ((bitmap.width * fit * magnification - bounds.width) / 2).coerceAtLeast(0f)
        val dy = ((bitmap.height * fit * magnification - bounds.height) / 2).coerceAtLeast(0f)
        return Offset(value.x.coerceIn(-dx, dx), value.y.coerceIn(-dy, dy))
    }
    val transformer = rememberTransformableState { zoom, pan, _ ->
        val next = (scale * zoom).coerceIn(1f, 5f)
        offset = clamped(offset * (next / scale) + pan, next)
        scale = next
    }
    Box(modifier.background(if (dark) Color.Black else MaterialTheme.colorScheme.surface).clipToBounds()) {
        Image(
            bitmap, label,
            Modifier.fillMaxSize().onSizeChanged { bounds = it; offset = clamped(offset, scale) }
                .transformable(transformer)
                .graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                },
            contentScale = ContentScale.Fit,
        )
        if (scale > 1.01f) Surface(
            Modifier.align(Alignment.TopEnd).padding(8.dp),
            shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            TextButton({ scale = 1f; offset = Offset.Zero }) { Text("Сбросить масштаб") }
        }
    }
}

private data class PdfPagePreview(val image: Bitmap, val count: Int)

private fun renderPdf(file: File, index: Int): PdfPagePreview? = runCatching {
    if (file.length() > 64L * 1024 * 1024) return@runCatching null
    val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e }
    renderer.use {
        val count = it.pageCount
        if (index !in 0 until count) return@runCatching null
        it.openPage(index).use { page ->
            if (page.width !in 1..100_000 || page.height !in 1..100_000) return@runCatching null
            val s = 1600f / maxOf(page.width, page.height)
            val bitmap = Bitmap.createBitmap((page.width * s).toInt().coerceAtLeast(1),
                (page.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                PdfPagePreview(bitmap, count)
            } catch (e: Exception) { bitmap.recycle(); throw e }
        }
    }
}.getOrNull()

@Composable
private fun PdfFilePreview(file: File) {
    var index by remember(file.path) { mutableIntStateOf(0) }
    val decoded by produceState<LoadResult<PdfPagePreview>?>(null, file.path, index) {
        value = null
        value = withContext(Dispatchers.IO) { LoadResult(renderPdf(file, index)) }
    }
    val result = decoded
    val page = result?.value
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                result == null -> PreviewLoading()
                page == null -> PreviewError("Не удалось открыть PDF (формат повреждён или защищён)")
                else -> key(index) {
                    val bitmap = remember(page) { page.image.asImageBitmap() }
                    ZoomableImage(bitmap, "Страница PDF", Modifier.fillMaxSize(), dark = false)
                }
            }
        }
        if (page != null) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ index-- }, enabled = index > 0) { Text("Назад") }
            Text("Страница " + (index + 1) + " из " + page.count)
            TextButton({ index++ }, enabled = index + 1 < page.count) { Text("Далее") }
        }
    }
}

@Composable
private fun TextFilePreview(file: File) {
    val decoded by produceState<LoadResult<TextAttachmentPreview>?>(null, file.path) {
        value = withContext(Dispatchers.IO) { LoadResult(readTextAttachment(file)) }
    }
    val result = decoded
    val preview = result?.value
    when {
        result == null -> PreviewLoading()
        preview == null -> PreviewError("Не удалось открыть текстовый файл")
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
            if (preview.content.isBlank()) Text("Пустой текстовый файл") else Text(preview.content)
            if (preview.truncated) {
                Spacer(Modifier.height(16.dp))
                Text("Показана только начальная часть файла. Для просмотра целиком откройте его в другом приложении.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun durationLabel(ms: Int): String {
    val sec = ms.coerceAtLeast(0) / 1000
    return if (sec >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
    else String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)
}

/** Platform local player, no autoplay, no streaming, no WebView. */
@Composable
private fun PlaybackPreview(file: File, video: Boolean) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val manager = remember(ctx) { ctx.getSystemService(AudioManager::class.java) }
    val mediaAttributes = remember { AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(if (video) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC).build() }
    var surface by remember(file.path) { mutableStateOf<Surface?>(null) }
    var player by remember(file.path) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(file.path) { mutableStateOf(false) }
    var error by remember(file.path) { mutableStateOf(false) }
    var playing by remember(file.path) { mutableStateOf(false) }
    var duration by remember(file.path) { mutableIntStateOf(0) }
    var position by remember(file.path) { mutableIntStateOf(0) }
    var seeking by remember(file.path) { mutableStateOf(false) }
    var ratio by remember(file.path) { mutableFloatStateOf(16f / 9f) }
    var audioFocus by remember(file.path) { mutableStateOf<AudioFocusRequest?>(null) }
    var focusDenied by remember(file.path) { mutableStateOf(false) }
    fun abandonFocus() {
        audioFocus?.let { req -> runCatching { manager?.abandonAudioFocusRequest(req) } }
        audioFocus = null
    }
    fun stopSound() {
        if (ready) runCatching { player?.pause() }
        playing = false
        abandonFocus()
    }
    DisposableEffect(file.path, video, surface) {
        ready = false; error = false; playing = false; seeking = false; duration = 0; position = 0; focusDenied = false
        var disposed = false
        val output = surface
        val canPrepare = !video || output?.isValid == true
        val p = if (canPrepare) runCatching { MediaPlayer() }.getOrNull() else null
        if (canPrepare && p == null) error = true
        if (p != null) {
            player = p
            try {
                p.setAudioAttributes(mediaAttributes)
                if (video) p.setSurface(output)
                file.inputStream().use { p.setDataSource(it.fd) }
                p.setOnPreparedListener { prepared ->
                    if (!disposed) {
                        duration = runCatching { prepared.duration }.getOrDefault(0).coerceAtLeast(0)
                        ready = true
                    }
                }
                p.setOnVideoSizeChangedListener { _, w, h ->
                    if (!disposed && w > 0 && h > 0) ratio = (w.toFloat() / h).coerceIn(.1f, 10f)
                }
                p.setOnCompletionListener {
                    if (!disposed) {
                        playing = false; position = 0
                        runCatching { p.seekTo(0) }; abandonFocus()
                    }
                }
                p.setOnErrorListener { _, _, _ ->
                    if (!disposed) { ready = false; playing = false; error = true; abandonFocus() }
                    true
                }
                p.prepareAsync()
            } catch (_: Exception) {
                error = true; ready = false
            }
        }
        onDispose {
            disposed = true
            runCatching { p?.release() }
            if (player === p) { player = null; ready = false; playing = false; abandonFocus() }
        }
    }
    DisposableEffect(lifecycle, file.path) {
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) stopSound()
        }
        lifecycle.lifecycle.addObserver(watcher)
        onDispose { lifecycle.lifecycle.removeObserver(watcher) }
    }
    LaunchedEffect(player, ready) {
        val p = player
        if (ready && p != null) while (true) {
            delay(250)
            if (!seeking) position = runCatching { p.currentPosition }.getOrDefault(position).coerceIn(0, duration.coerceAtLeast(0))
        }
    }
    fun togglePlayback() {
        val p = player ?: return
        if (!ready) return
        focusDenied = false
        if (playing) { stopSound(); return }
        abandonFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(mediaAttributes)
            .setOnAudioFocusChangeListener { change ->
                if (change < 0) stopSound()
            }
            .build()
        val granted = runCatching { manager?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
            .getOrDefault(false)
        if (!granted) { focusDenied = true; return }
        audioFocus = request
        runCatching { p.start(); playing = true }.onFailure { error = true; ready = false; abandonFocus() }
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(if (video) Color.Black else MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            if (video) {
                val width = minOf(maxWidth, maxHeight * ratio)
                AndroidView(
                    factory = { context ->
                        SurfaceView(context).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) { surface = holder.surface }
                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                                override fun surfaceDestroyed(holder: SurfaceHolder) { surface = null }
                            })
                        }
                    },
                    modifier = Modifier.width(width).height(width / ratio),
                )
            } else Icon(Icons.Outlined.MusicNote, "Аудиофайл", Modifier.size(108.dp), tint = MaterialTheme.colorScheme.primary)
            if (!ready && !error) CircularProgressIndicator()
            if (error) Text("Не удалось воспроизвести файл", Modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp),
                color = MaterialTheme.colorScheme.onSurface)
        }
        Text(
            if (error) "Файл не поддерживается или повреждён"
            else if (!ready) "Открываю вложение…"
            else if (focusDenied) "Не удалось начать воспроизведение: аудио занято"
            else if (video) { if (playing) "Видео воспроизводится" else "Видео готово" }
            else { if (playing) "Аудио воспроизводится" else "Аудио готово" },
            Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            value = position.toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
            onValueChange = { next -> seeking = true; position = next.toInt() },
            onValueChangeFinished = {
                if (ready) runCatching { player?.seekTo(position) }
                seeking = false
            },
            valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            enabled = ready && duration > 0,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(durationLabel(position), style = MaterialTheme.typography.bodySmall)
            FilledIconButton(onClick = ::togglePlayback, enabled = ready, modifier = Modifier.size(54.dp)) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (playing) "Пауза" else "Воспроизвести", Modifier.size(28.dp))
            }
            Text(durationLabel(duration), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
    }
}
