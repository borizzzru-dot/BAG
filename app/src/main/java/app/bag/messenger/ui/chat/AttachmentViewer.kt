package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.net.Uri
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.call.LocalCallCompanion
import app.bag.messenger.ui.call.LocalCallCompanionViewer
import app.bag.messenger.ui.call.CallCompanionStrip
import app.bag.messenger.ui.call.FloatingCallVideo
import app.bag.messenger.ui.call.AttachmentSoundPolicy
import app.bag.messenger.ui.call.attachmentSoundPolicy
import app.bag.messenger.ui.common.LocalCalls
import app.bag.messenger.ui.common.LocalGroupCalls
import app.bag.messenger.data.Attachment
import app.bag.messenger.data.AttachmentDownloadState
import app.bag.messenger.data.BoundedImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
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
internal fun AttachmentViewer(
    a: Attachment, file: File?, onDismiss: () -> Unit, toast: (String) -> Unit,
    download: AttachmentDownloadState? = null, onDownload: (() -> Unit)? = null,
    mediaInfo: ChatMediaInfo? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val companion = LocalCallCompanion.current
    val companionViewer = LocalCallCompanionViewer.current
    val singleCall by LocalCalls.current.session.collectAsStateWithLifecycle()
    val groupCall by LocalGroupCalls.current.session.collectAsStateWithLifecycle()
    val callInProgress = singleCall != null || groupCall != null
    DisposableEffect(companion != null) {
        if (companion != null) companionViewer(true)
        onDispose { if (companion != null) companionViewer(false) }
    }
    val result by produceState<AttachmentPresentation?>(null, file?.path, a.kind, a.name, a.mime) {
        value = null
        value = if (file == null) null else withContext(Dispatchers.IO) {
            localAttachmentPresentation(a.kind, a.name, a.mime, file)
        }
    }
    val presentation = result
    val pending = download?.loading == true
    val externalPlaybackAllowed = !callInProgress || presentation?.kind !in setOf(AttachmentPreviewKind.VIDEO, AttachmentPreviewKind.AUDIO)
    var saving by remember(file?.path) { mutableStateOf(false) }
    var saved by remember(file?.path) { mutableStateOf<Uri?>(null) }
    val mime = presentation?.mime ?: safeExternalMime(a.mime)
    val contract = remember(mime) { ActivityResultContracts.CreateDocument(mime) }
    val createDocument = rememberLauncherForActivityResult(contract) { uri ->
        if (uri != null && file != null && !saving) {
            scope.launch {
                saving = true
                try {
                    saved = withContext(Dispatchers.IO) { AttachmentExport.saveDocument(ctx, file, uri) }
                    toast(tr("Файл сохранён"))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { toast(tr("Не удалось сохранить файл")) }
                finally { saving = false }
            }
        }
    }
    val isGallery = presentation?.let { !it.active && (it.kind == AttachmentPreviewKind.IMAGE && it.mime.startsWith("image/") ||
        it.kind == AttachmentPreviewKind.VIDEO && it.mime.startsWith("video/")) } == true
    fun save() {
        val local = file ?: return
        val p = presentation ?: return
        if (saving || pending) return
        if (Build.VERSION.SDK_INT >= 29) {
            scope.launch {
                saving = true
                try {
                    saved = withContext(Dispatchers.IO) {
                        if (Build.VERSION.SDK_INT >= 29) AttachmentExport.saveToPhone(ctx, local, a.name, p) else error("MediaStore unavailable")
                    }
                    toast(if (isGallery) tr("Сохранено в галерею") else tr("Сохранено в загрузки"))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { toast(tr("Не удалось сохранить файл")) }
                finally { saving = false }
            }
        } else createDocument.launch(safeAttachmentExportName(a.name, p))
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            if (companion != null && !companion.video) CallCompanionStrip(companion) { onDismiss(); companion.returnToCall() }
            Box(Modifier.weight(1f).fillMaxWidth()) {
        val localMedia = file != null && file.isFile && !pending && presentation != null &&
            !presentation.active && presentation.mime != "image/gif" && presentation.kind in setOf(AttachmentPreviewKind.IMAGE, AttachmentPreviewKind.VIDEO)
        if (mediaInfo != null && localMedia && file != null && presentation != null) {
            MaterialTheme(colorScheme = darkColorScheme()) { ChatMediaViewer(
                mediaInfo, file, presentation, onDismiss, saving, saved != null,
                onSave = ::save,
                onShare = { openExternal(ctx, a, file, presentation, share = true, toast = toast) },
                onOpenSaved = { saved?.let { openSaved(ctx, it, presentation, toast) } },
                onOpenExternal = { openExternal(ctx, a, file, presentation, share = false, toast = toast) },
                externalPlaybackAllowed = externalPlaybackAllowed,
            ) }
        } else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Закрыть просмотр")) }
                    Column(Modifier.weight(1f)) {
                        Text(tr("Просмотр файла"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(a.name.ifBlank { tr("Вложение") }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
                if (pending || file == null || !file.isFile) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.Description, null, Modifier.size(60.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(readableBytes(a.size), style = MaterialTheme.typography.bodyMedium)
                            if (pending) {
                                val progress = download?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                                if (progress != null) {
                                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                    Text(tr("Загрузка… ⟦1⟧%", (progress * 100).toInt()))
                                } else {
                                    CircularProgressIndicator()
                                    Text(tr("Загрузка…"))
                                }
                                Text(tr("После проверки файл откроется автоматически"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (onDownload != null) {
                                val error = download?.error
                                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                                else Text(if (a.size > ATTACHMENT_AUTO_DOWNLOAD_BYTES) tr("Файл больше 20 МБ. Загрузить для просмотра?")
                                    else tr("Файл ещё не загружен"), style = MaterialTheme.typography.titleMedium)
                                Button(onDownload) { Text(if (error != null) tr("Повторить") else tr("Загрузить")) }
                            } else Text(tr("Файл недоступен. Попросите собеседника отправить его ещё раз."))
                        }
                    }
                } else if (presentation == null) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { PreviewLoading() }
                } else {
                    LaunchedEffect(file.path) { AttachmentHistory.markOpened(ctx, file.path) }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        key(file.path, presentation.kind) {
                            when (presentation.kind) {
                                AttachmentPreviewKind.IMAGE -> ImageFilePreview(file, presentation.mime)
                                AttachmentPreviewKind.VIDEO -> PlaybackPreview(file, video = true)
                                AttachmentPreviewKind.AUDIO -> PlaybackPreview(file, video = false)
                                AttachmentPreviewKind.PDF -> PdfFilePreview(file)
                                AttachmentPreviewKind.TEXT -> TextFilePreview(file)
                                AttachmentPreviewKind.OTHER -> FileDetails(a, file.length(), presentation.active)
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!presentation.active) TextButton(
                            { openExternal(ctx, a, file, presentation, share = false, toast = toast) },
                            Modifier.weight(1.2f), enabled = externalPlaybackAllowed,
                        ) { Text(tr("Открыть в другом приложении"), maxLines = 3) }
                        TextButton(
                            { save() }, Modifier.weight(1.1f), enabled = !saving && saved == null,
                        ) { Text(if (saving) tr("Сохраняю…") else if (isGallery) tr("Сохранить в галерею") else if (Build.VERSION.SDK_INT >= 29) tr("Сохранить в загрузки") else tr("Сохранить файл"), maxLines = 3) }
                        TextButton({ openExternal(ctx, a, file, presentation, share = true, toast = toast) }, Modifier.weight(.8f)) {
                            Text(tr("Поделиться"), maxLines = 2)
                        }
                    }
                    if (saved != null && !presentation.active) TextButton(
                        { saved?.let { openSaved(ctx, it, presentation, toast) } },
                        Modifier.fillMaxWidth(), enabled = externalPlaybackAllowed,
                    ) { Text(tr("Открыть сохранённый файл")) }

                }
            }
        }
            }
        }
        if (companion != null && companion.video) FloatingCallVideo(companion) { onDismiss(); companion.returnToCall() }
        }
    }
}

/** Gallery chrome is always black, independent of the surrounding chat palette.
 * No thumbnail, title or navigation path reads from another conversation. */
@Composable
private fun ChatMediaViewer(
    info: ChatMediaInfo, file: File, presentation: AttachmentPresentation,
    onDismiss: () -> Unit, saving: Boolean, saved: Boolean,
    onSave: () -> Unit, onShare: () -> Unit, onOpenSaved: () -> Unit, onOpenExternal: () -> Unit,
    externalPlaybackAllowed: Boolean,
) {
    val ctx = LocalContext.current
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window) {
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val oldStatus = window?.statusBarColor
        val oldNav = window?.navigationBarColor
        val oldLightStatus = controller?.isAppearanceLightStatusBars
        val oldLightNav = controller?.isAppearanceLightNavigationBars
        window?.statusBarColor = android.graphics.Color.BLACK
        window?.navigationBarColor = android.graphics.Color.BLACK
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            oldStatus?.let { window?.statusBarColor = it }
            oldNav?.let { window?.navigationBarColor = it }
            oldLightStatus?.let { controller?.isAppearanceLightStatusBars = it }
            oldLightNav?.let { controller?.isAppearanceLightNavigationBars = it }
        }
    }
    var controls by remember(file.path) { mutableStateOf(true) }
    var zoomed by remember(file.path) { mutableStateOf(false) }
    var menu by remember(file.path) { mutableStateOf(false) }
    val prev by rememberUpdatedState(info.previous)
    val next by rememberUpdatedState(info.next)
    val isZoomed by rememberUpdatedState(zoomed)
    LaunchedEffect(file.path) { AttachmentHistory.markOpened(ctx, file.path) }
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            if (controls) Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Закрыть просмотр"), tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(info.sender.ifBlank { info.chat }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, color = Color.White,
                        modifier = Modifier.semantics { contentDescription = tr("Просмотр файла: ") + info.sender })
                    val subtitle = if (info.sender == info.chat) info.date else "${info.chat} · ${info.date}"
                    Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .75f))
                }
                if (info.count > 0) Text("${info.index + 1}/${info.count}", color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp))
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Действия с медиа"), tint = Color.White) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(if (saving) tr("Сохраняю…") else tr("Сохранить в галерею")) },
                            enabled = !saving && !saved, onClick = { menu = false; onSave() })
                        if (saved) DropdownMenuItem(text = { Text(tr("Открыть сохранённый файл")) }, enabled = externalPlaybackAllowed, onClick = { menu = false; onOpenSaved() })
                        DropdownMenuItem(text = { Text(tr("Поделиться")) }, onClick = { menu = false; onShare() })
                        DropdownMenuItem(text = { Text(tr("Открыть в другом приложении")) }, enabled = externalPlaybackAllowed, onClick = { menu = false; onOpenExternal() })
                    }
                }
            }
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .semantics {
                        onClick(label = if (controls) tr("Скрыть элементы управления") else tr("Показать элементы управления")) {
                            controls = !controls
                            true
                        }
                    }
                    .pointerInput(file.path) { detectTapGestures { controls = !controls } }
                    .pointerInput(file.path, zoomed) {
                        if (zoomed) return@pointerInput
                        var dx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dx = 0f },
                            onDragCancel = { dx = 0f },
                            onDragEnd = {
                                if (!isZoomed) {
                                    if (dx > 64.dp.toPx()) prev?.invoke()
                                    else if (dx < -64.dp.toPx()) next?.invoke()
                                }
                                dx = 0f
                            },
                        ) { _, amount -> if (!isZoomed) dx += amount }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (presentation.kind == AttachmentPreviewKind.VIDEO)
                    PlaybackPreview(file, video = true, immersive = true, controls = controls)
                else ImageFilePreview(file, presentation.mime) { zoomed = it }
            }
            if (controls && info.caption.isNotBlank()) Text(
                info.caption, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = Color.White,
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            if (controls && (info.previous != null || info.next != null)) Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { info.previous?.invoke() }, enabled = info.previous != null) {
                    Icon(Icons.Default.KeyboardArrowLeft, tr("Предыдущее медиа"), tint = Color.White.copy(alpha = if (info.previous != null) 1f else .3f))
                }
                Text(tr("⟦1⟧ из ⟦2⟧", info.index + 1, info.count), color = Color.White.copy(alpha = .82f))
                IconButton(onClick = { info.next?.invoke() }, enabled = info.next != null) {
                    Icon(Icons.Default.KeyboardArrowRight, tr("Следующее медиа"), tint = Color.White.copy(alpha = if (info.next != null) 1f else .3f))
                }
            }
        }
    }
}

/** Only via the user's explicit button, never automatically when a renderer fails. */
private fun openExternal(ctx: Context, a: Attachment, local: File, presentation: AttachmentPresentation, share: Boolean, toast: (String) -> Unit) {
    if (!share && presentation.active) return
    if (!local.isFile) { toast(tr("Файл недоступен")); return }
    runCatching {
        val f = local.canonicalFile
        require(f.parentFile == File(ctx.filesDir, "att").canonicalFile)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val mime = presentation.mime
        val intent = if (share) Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        intent.clipData = ClipData.newRawUri(a.name, uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(intent, if (share) tr("Поделиться файлом") else tr("Открыть файл"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { toast(tr("Нет приложения для открытия файла")) }
}

private fun openSaved(ctx: Context, uri: Uri, presentation: AttachmentPresentation, toast: (String) -> Unit) {
    if (presentation.active || uri.scheme != "content") return
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, presentation.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(tr("Файл"), uri)
        ctx.startActivity(Intent.createChooser(intent, tr("Открыть сохранённый файл")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { toast(tr("Нет приложения для открытия файла")) }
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
        Text(a.name.ifBlank { tr("Файл") }, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(safeExternalMime(a.mime) + " · " + readableBytes(bytes), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(22.dp))
        Text(tr("Предпросмотр этого формата недоступен"), style = MaterialTheme.typography.titleSmall)
        Text(
            if (active) tr("BAG не запускает программы, установщики и активные документы.")
            else tr("Файл скачан. Его можно открыть в подходящем приложении или переслать."),
            Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun readableBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), tr("%.1f МБ"), bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.getDefault(), tr("%.0f КБ"), bytes / 1024.0)
    else -> tr("⟦1⟧ Б", bytes)
}

private data class LoadResult<T>(val value: T?)
@Composable
private fun PreviewLoading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Text(tr("Открываю вложение…"), Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun PreviewError(label: String) = Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun readOrientedImage(file: File): Bitmap? {
    if (file.length() > 100L * 1024 * 1024) return null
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
private fun ImageFilePreview(file: File, mime: String, onZoomChanged: (Boolean) -> Unit = {}) {
    if (Build.VERSION.SDK_INT >= 28 && mime in setOf("image/gif", "image/webp", "image/avif")) {
        AnimatedImageFilePreview(file, onZoomChanged)
    } else StaticImageFilePreview(file, mime == "image/gif" && Build.VERSION.SDK_INT < 28, onZoomChanged)
}

@Composable
private fun StaticImageFilePreview(file: File, stillOnly: Boolean = false, onZoomChanged: (Boolean) -> Unit = {}) {
    val decoded by produceState<LoadResult<Bitmap>?>(null, file.path) {
        value = withContext(Dispatchers.IO) { LoadResult(runCatching { readOrientedImage(file) }.getOrNull()) }
    }
    val result = decoded
    when {
        result == null -> PreviewLoading()
        result.value == null -> PreviewError(tr("Не удалось открыть изображение. Попробуйте другое приложение."))
        else -> {
            val bitmap = remember(result) { result.value.asImageBitmap() }
            Box(Modifier.fillMaxSize()) {
                ZoomableImage(bitmap, tr("Просмотр изображения"), Modifier.fillMaxSize(), dark = true, onZoomChanged = onZoomChanged)
                if (stillOnly) Text(tr("Показан первый кадр. Анимация доступна в другом приложении."),
                    Modifier.align(Alignment.BottomCenter).background(Color.Black.copy(alpha = .7f)).padding(10.dp), color = Color.White)
            }
        }
    }
}

@androidx.annotation.RequiresApi(28)
@Composable
private fun AnimatedImageFilePreview(file: File, onZoomChanged: (Boolean) -> Unit = {}) {
    val result by produceState<LoadResult<android.graphics.drawable.Drawable>?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            LoadResult(runCatching {
                require(file.length() in 1L..(100L * 1024 * 1024))
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, header, _ ->
                    val w = header.size.width
                    val h = header.size.height
                    require(w in 1..32768 && h in 1..32768 && w.toLong() * h <= 120_000_000L)
                    val ratio = (1200f / maxOf(w, h)).coerceAtMost(1f)
                    if (ratio < 1f) decoder.setTargetSize((w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1))
                }
            }.getOrNull())
        }
    }
    val loaded = result
    val drawable = loaded?.value
    if (loaded == null) { PreviewLoading(); return }
    if (drawable == null) { StaticImageFilePreview(file, stillOnly = true, onZoomChanged = onZoomChanged); return }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val animated = drawable as? AnimatedImageDrawable
    var scale by remember(drawable) { mutableFloatStateOf(1f) }
    var offset by remember(drawable) { mutableStateOf(Offset.Zero) }
    var bounds by remember(drawable) { mutableStateOf(IntSize.Zero) }
    fun clamp(value: Offset, zoom: Float): Offset {
        val w = drawable.intrinsicWidth.coerceAtLeast(1)
        val h = drawable.intrinsicHeight.coerceAtLeast(1)
        if (bounds.width <= 0 || bounds.height <= 0) return Offset.Zero
        val fit = min(bounds.width / w.toFloat(), bounds.height / h.toFloat())
        val dx = ((w * fit * zoom - bounds.width) / 2).coerceAtLeast(0f)
        val dy = ((h * fit * zoom - bounds.height) / 2).coerceAtLeast(0f)
        return Offset(value.x.coerceIn(-dx, dx), value.y.coerceIn(-dy, dy))
    }
    val zoomState = rememberTransformableState { zoom, pan, _ ->
        val next = (scale * zoom).coerceIn(1f, 5f)
        offset = clamp(offset * (next / scale) + pan, next)
        scale = next
        onZoomChanged(next > 1.01f)
    }
    DisposableEffect(drawable, lifecycle) {
        val watcher = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> animated?.start()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> animated?.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(watcher)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) animated?.start()
        onDispose { lifecycle.removeObserver(watcher); animated?.stop() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds().onSizeChanged { bounds = it; offset = clamp(offset, scale) }.transformable(zoomState, canPan = { scale > 1.01f })) {
        AndroidView(
            factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = tr("Просмотр изображения") } },
            update = { view ->
                if (view.drawable !== drawable) {
                    view.setImageDrawable(drawable)
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) animated?.start()
                }
            },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
        )
        if (scale > 1.01f) Surface(Modifier.align(Alignment.TopEnd).padding(8.dp), shape = MaterialTheme.shapes.medium) {
            TextButton({ scale = 1f; offset = Offset.Zero; onZoomChanged(false) }) { Text(tr("Сбросить масштаб")) }
        }
    }
}

@Composable
private fun ZoomableImage(bitmap: ImageBitmap, label: String, modifier: Modifier, dark: Boolean, onZoomChanged: (Boolean) -> Unit = {}) {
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
        onZoomChanged(next > 1.01f)
    }
    Box(modifier.background(if (dark) Color.Black else MaterialTheme.colorScheme.surface).clipToBounds()) {
        Image(
            bitmap, label,
            Modifier.fillMaxSize().onSizeChanged { bounds = it; offset = clamped(offset, scale) }
                .transformable(transformer, canPan = { scale > 1.01f })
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
            TextButton({ scale = 1f; offset = Offset.Zero; onZoomChanged(false) }) { Text(tr("Сбросить масштаб")) }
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
                page == null -> PreviewError(tr("Не удалось открыть PDF (формат повреждён или защищён)"))
                else -> key(index) {
                    val bitmap = remember(page) { page.image.asImageBitmap() }
                    ZoomableImage(bitmap, tr("Страница PDF"), Modifier.fillMaxSize(), dark = false)
                }
            }
        }
        if (page != null) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ index-- }, enabled = index > 0) { Text(tr("Назад")) }
            Text(tr("Страница ") + (index + 1) + tr(" из ") + page.count)
            TextButton({ index++ }, enabled = index + 1 < page.count) { Text(tr("Далее")) }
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
        preview == null -> PreviewError(tr("Не удалось открыть текстовый файл"))
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
            if (preview.content.isBlank()) Text(tr("Пустой текстовый файл")) else Text(preview.content)
            if (preview.truncated) {
                Spacer(Modifier.height(16.dp))
                Text(tr("Показана только начальная часть файла. Для просмотра целиком откройте его в другом приложении."),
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

/** Platform local player. Video starts only after an explicit user-open; audio stays paused. */
@Composable
internal fun PlaybackPreview(file: File, video: Boolean, immersive: Boolean = false, controls: Boolean = true, autoPlay: Boolean = true) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val calls = LocalCalls.current
    val groupCalls = LocalGroupCalls.current
    val activeCall by calls.session.collectAsStateWithLifecycle()
    val activeGroupCall by groupCalls.session.collectAsStateWithLifecycle()
    val callInProgress = activeCall != null || activeGroupCall != null
    val soundPolicy = attachmentSoundPolicy(callInProgress, video)
    // Audio callbacks can arrive before Compose observes a session update;
    // check the live manager state at the point where focus/volume is changed.
    fun currentSoundPolicy() = attachmentSoundPolicy(calls.session.value != null || groupCalls.session.value != null, video)
    val manager = remember(ctx) { ctx.getSystemService(AudioManager::class.java) }
    val mediaAttributes = remember { AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(if (video) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC).build() }
    var surface by remember(file.path) { mutableStateOf<Surface?>(null) }
    var player by remember(file.path) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(file.path) { mutableStateOf(false) }
    var error by remember(file.path) { mutableStateOf(false) }
    var playing by remember(file.path) { mutableStateOf(false) }
    var resumeOnFocusGain by remember(file.path) { mutableStateOf(false) }
    var duration by remember(file.path) { mutableIntStateOf(0) }
    var position by remember(file.path) { mutableIntStateOf(0) }
    var seeking by remember(file.path) { mutableStateOf(false) }
    var ratio by remember(file.path) { mutableFloatStateOf(16f / 9f) }
    var audioFocus by remember(file.path) { mutableStateOf<AudioFocusRequest?>(null) }
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var focusDenied by remember(file.path) { mutableStateOf(false) }
    var autoStarted by remember(file.path) { mutableStateOf(false) }
    var wasProtected by remember(file.path) { mutableStateOf(callInProgress) }
    var videoScale by remember(file.path) { mutableFloatStateOf(1f) }
    var videoOffset by remember(file.path) { mutableStateOf(Offset.Zero) }
    var videoBounds by remember(file.path) { mutableStateOf(IntSize.Zero) }
    fun clampVideo(value: Offset, magnification: Float): Offset {
        if (videoBounds.width <= 0 || videoBounds.height <= 0) return Offset.Zero
        val fittedW = minOf(videoBounds.width.toFloat(), videoBounds.height * ratio)
        val fittedH = fittedW / ratio
        val dx = ((fittedW * magnification - videoBounds.width) / 2f).coerceAtLeast(0f)
        val dy = ((fittedH * magnification - videoBounds.height) / 2f).coerceAtLeast(0f)
        return Offset(value.x.coerceIn(-dx, dx), value.y.coerceIn(-dy, dy))
    }
    val videoZoom = rememberTransformableState { zoom, pan, _ ->
        val next = (videoScale * zoom).coerceIn(1f, 5f)
        videoOffset = clampVideo(videoOffset * (next / videoScale) + pan, next)
        videoScale = next
    }
    fun abandonFocus() {
        // Invalidate our ownership before abandoning, so a delayed callback
        // from an old request cannot pause a new playback session.
        val request = audioFocus
        audioFocus = null
        request?.let { runCatching { manager?.abandonAudioFocusRequest(it) } }
    }
    fun stopSound() {
        if (ready) runCatching { player?.pause() }
        playing = false
        resumeOnFocusGain = false
        abandonFocus()
    }
    // A TextureView's surface may be recreated after the first decoded frame
    // changes its aspect ratio, or when the window is relaid out. The decoder,
    // position and explicit pause intent must outlive such a surface change.
    DisposableEffect(file.path, video) {
        ready = false; error = false; playing = false; resumeOnFocusGain = false; seeking = false; duration = 0; position = 0; focusDenied = false
        var disposed = false
        val p = runCatching { MediaPlayer() }.getOrNull()
        if (p == null) error = true
        if (p != null) {
            player = p
            try {
                p.setAudioAttributes(mediaAttributes)
                if (currentSoundPolicy() != AttachmentSoundPolicy.NORMAL_FOCUS) p.setVolume(0f, 0f)
                if (video) p.setSurface(surface?.takeIf { it.isValid })
                file.inputStream().use { p.setDataSource(it.fd) }
                p.setOnPreparedListener { prepared ->
                    if (!disposed) {
                        // The surface may have arrived while prepareAsync was
                        // in flight. Reattach the current valid output before play.
                        if (video) runCatching { prepared.setSurface(surface?.takeIf { it.isValid }) }
                        duration = runCatching { prepared.duration }.getOrDefault(0).coerceAtLeast(0)
                        ready = true
                        if (video && !autoPlay) runCatching { prepared.seekTo(1) }
                    }
                }
                p.setOnVideoSizeChangedListener { _, w, h ->
                    if (!disposed && w > 0 && h > 0) ratio = (w.toFloat() / h).coerceIn(.1f, 10f)
                }
                p.setOnCompletionListener {
                    if (!disposed) {
                        playing = false; resumeOnFocusGain = false; position = 0
                        runCatching { p.seekTo(0) }; abandonFocus()
                    }
                }
                p.setOnErrorListener { _, _, _ ->
                    if (!disposed) { ready = false; playing = false; resumeOnFocusGain = false; error = true; abandonFocus() }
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
            if (player === p) { player = null; ready = false; playing = false; resumeOnFocusGain = false; abandonFocus() }
        }
    }
    DisposableEffect(lifecycle, file.path) {
        val watcher = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> { resumed = false; stopSound() }
                else -> Unit
            }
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
        if (playing || resumeOnFocusGain) { stopSound(); return }
        if (!resumed || (video && surface?.isValid != true)) return
        abandonFocus()
        when (currentSoundPolicy()) {
            AttachmentSoundPolicy.BLOCK_AUDIO -> return
            AttachmentSoundPolicy.MUTED_VIDEO -> {
                runCatching { p.setVolume(0f, 0f); p.start(); playing = true }
                    .onFailure { error = true; ready = false }
                return
            }
            AttachmentSoundPolicy.NORMAL_FOCUS -> Unit
        }
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(mediaAttributes)
            .setOnAudioFocusChangeListener { change ->
                // AudioManager can deliver callbacks after abandon/reacquire.
                if (audioFocus === request && player === p) {
                    if (currentSoundPolicy() != AttachmentSoundPolicy.NORMAL_FOCUS) {
                        runCatching { p.setVolume(0f, 0f) }
                        abandonFocus()
                        if (!video) stopSound()
                    } else when (change) {
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                            runCatching { p.setVolume(.2f, .2f) }
                        AudioManager.AUDIOFOCUS_GAIN -> {
                            runCatching { p.setVolume(1f, 1f) }
                            if (resumeOnFocusGain && resumed && ready) {
                                resumeOnFocusGain = false
                                runCatching { p.start(); playing = true }
                                    .onFailure { ready = false; error = true; abandonFocus() }
                            }
                        }
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                            if (playing) {
                                runCatching { p.pause() }
                                playing = false
                                resumeOnFocusGain = true
                            }
                        }
                        AudioManager.AUDIOFOCUS_LOSS -> stopSound()
                        else -> Unit
                    }
                }
                Unit
            }
            .build()
        audioFocus = request
        val granted = runCatching { manager?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
            .getOrDefault(false)
        if (!granted) { abandonFocus(); focusDenied = true; return }
        if (currentSoundPolicy() != AttachmentSoundPolicy.NORMAL_FOCUS) {
            abandonFocus()
            if (!video) return
            runCatching { p.setVolume(0f, 0f); p.start(); playing = true }
                .onFailure { error = true; ready = false }
            return
        }
        runCatching { p.setVolume(1f, 1f); p.start(); playing = true }
            .onFailure { error = true; ready = false; abandonFocus() }
    }

    // A call taking priority over existing local playback must release media
    // focus and silence the player. After a call ends, require explicit playback
    // before audio is restored; never surprise the user with an unmute.
    LaunchedEffect(soundPolicy, player, ready) {
        if (soundPolicy != AttachmentSoundPolicy.NORMAL_FOCUS) {
            wasProtected = true
            runCatching { player?.setVolume(0f, 0f) }
            resumeOnFocusGain = false
            abandonFocus()
            if (soundPolicy == AttachmentSoundPolicy.BLOCK_AUDIO) stopSound()
        } else if (wasProtected) {
            wasProtected = false
            autoStarted = true
            stopSound()
        }
    }

    // This screen is only reached through a direct attachment tap or its
    // verified download completion. Never start audio from background state.
    LaunchedEffect(ready, player, video, surface, resumed) {
        if (autoPlay && video && ready && !autoStarted && resumed && surface?.isValid == true) {
            autoStarted = true
            togglePlayback()
        }
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(if (video) Color.Black else MaterialTheme.colorScheme.surface)
                .then(if (video && !immersive) Modifier.clipToBounds().onSizeChanged { videoBounds = it; videoOffset = clampVideo(videoOffset, videoScale) }.transformable(videoZoom) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (video) {
                val width = minOf(maxWidth, maxHeight * ratio)
                AndroidView(
                    factory = { context ->
                        TextureView(context).apply {
                            contentDescription = tr("Просмотр видео")
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                private var output: Surface? = null
                                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                                    val previous = output
                                    output = Surface(texture)
                                    surface = output
                                    // Rebind the same MediaPlayer; do not call prepareAsync,
                                    // seekTo(0) or start again on a surface change.
                                    runCatching { player?.setSurface(output) }
                                    previous?.release()
                                }
                                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) = Unit
                                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                    if (surface === output) {
                                        runCatching { player?.setSurface(null) }
                                        surface = null
                                    }
                                    output?.release()
                                    output = null
                                    return true
                                }
                            }
                        }
                    },
                    modifier = Modifier.width(width).height(width / ratio).graphicsLayer {
                        scaleX = videoScale; scaleY = videoScale; translationX = videoOffset.x; translationY = videoOffset.y
                    },
                )
                if (videoScale > 1.01f) Surface(Modifier.align(Alignment.TopEnd).padding(8.dp), shape = MaterialTheme.shapes.medium) {
                    TextButton({ videoScale = 1f; videoOffset = Offset.Zero }) { Text(tr("Сбросить масштаб")) }
                }
            } else Icon(Icons.Outlined.MusicNote, tr("Аудиофайл"), Modifier.size(108.dp), tint = MaterialTheme.colorScheme.primary)
            if (immersive && controls && ready && !error) {
                FilledIconButton(
                    onClick = ::togglePlayback,
                    enabled = resumed && surface?.isValid == true,
                    modifier = Modifier.size(72.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = .62f), contentColor = Color.White),
                ) {
                    Icon(if (playing || resumeOnFocusGain) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (playing || resumeOnFocusGain) tr("Пауза") else tr("Воспроизвести"), Modifier.size(40.dp))
                }
            }
            if (!ready && !error) CircularProgressIndicator()
            if (error) Text(tr("Не удалось воспроизвести файл"), Modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp),
                color = MaterialTheme.colorScheme.onSurface)
        }
        if (soundPolicy != AttachmentSoundPolicy.NORMAL_FOCUS) Text(
            if (video) tr("Видео без звука во время звонка") else tr("Аудио доступно после звонка"),
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            color = if (immersive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!immersive || controls || error || focusDenied) {
        if (!immersive || error || focusDenied || resumeOnFocusGain) Text(
            if (error) tr("Файл не поддерживается или повреждён")
            else if (!ready) tr("Открываю вложение…")
            else if (focusDenied) tr("Не удалось начать воспроизведение: аудио занято")
            else if (resumeOnFocusGain) tr("Воспроизведение временно приостановлено")
            else if (video) { if (playing) tr("Видео воспроизводится") else tr("Видео готово") }
            else { if (playing) tr("Аудио воспроизводится") else tr("Аудио готово") },
            Modifier.padding(top = 8.dp), color = if (immersive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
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
            colors = if (immersive) SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = .35f)) else SliderDefaults.colors(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(durationLabel(position), modifier = Modifier.semantics {
                contentDescription = tr("Позиция воспроизведения: ") + durationLabel(position)
            }, style = MaterialTheme.typography.bodySmall, color = if (immersive) Color.White else LocalContentColor.current)
            if (!immersive) FilledIconButton(onClick = ::togglePlayback, enabled = ready && resumed && soundPolicy != AttachmentSoundPolicy.BLOCK_AUDIO && (!video || surface?.isValid == true), modifier = Modifier.size(54.dp)) {
                Icon(if (playing || resumeOnFocusGain) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (playing || resumeOnFocusGain) tr("Пауза") else tr("Воспроизвести"), Modifier.size(28.dp))
            }
            Text(durationLabel(duration), style = MaterialTheme.typography.bodySmall,
                color = if (immersive) Color.White else LocalContentColor.current)
        }
        Spacer(Modifier.height(8.dp))
        }
    }
}
