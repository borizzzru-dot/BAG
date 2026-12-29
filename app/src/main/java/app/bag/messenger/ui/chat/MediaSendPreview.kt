@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.bag.messenger.ui.chat

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A local-only editor. Confirming sends the selected media to the already chosen chat.
 * Captions are ordinary BAG text attached to the corresponding message.
 */
@Composable
internal fun MediaSendPreview(
    batch: PreviewBatch,
    recipient: String,
    canSend: () -> Boolean,
    onDismiss: () -> Unit,
    onFinished: (Int, Int) -> Unit,
    send: (uri: Uri, mime: String, compressPhoto: Boolean, caption: String) -> Boolean,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val selected = remember(batch) { mutableStateListOf<PreviewMedia>().apply { addAll(batch.media) } }
    val edits = remember(batch) { mutableStateMapOf<PreviewMedia, PictureEdits>() }
    val originals = remember(batch) { mutableStateMapOf<PreviewMedia, Boolean>().apply { batch.media.forEach { put(it, batch.defaultOriginal) } } }
    val captions = remember(batch) { mutableStateMapOf<PreviewMedia, String>() }
    var index by remember(batch) { mutableIntStateOf(0) }
    var drawing by remember(batch) { mutableStateOf(false) }
    var adjusting by remember(batch) { mutableStateOf(false) }
    var busy by remember(batch) { mutableStateOf(false) }
    var problem by remember(batch) { mutableStateOf<String?>(null) }
    var progress by remember(batch) { mutableIntStateOf(0) }
    val item = selected.getOrNull(index) ?: return
    val edit = edits[item] ?: PictureEdits()
    val editable = editablePreviewMime(item.mime)
    val original = originals[item] == true || !editable
    val bitmap by produceState<android.graphics.Bitmap?>(null, item, edit.rotation, edit.square, edit.brightness) {
        value = null
        if (item.mime.startsWith("image/")) value = withContext(Dispatchers.IO) {
            runCatching { renderPreviewImage(item, edit.copy(strokes = emptyList()), 1600, false) }.getOrNull()
        }
    }
    val latestSend by rememberUpdatedState(send)
    val latestCanSend by rememberUpdatedState(canSend)
    fun sendAll() {
        if (busy || !latestCanSend()) return
        keyboard?.hide(); focus.clearFocus()
        busy = true; problem = null; progress = 0
        val chosen = selected.toList()
        val specifications = chosen.map { media ->
            Triple(media, edits[media] ?: PictureEdits(), captions[media].orEmpty())
        }
        val hd = originals.toMap()
        scope.launch {
            var count = 0
            try {
                for ((media, modification, caption) in specifications) {
                    if (!latestCanSend()) break
                    val accepted = withContext(Dispatchers.IO) {
                        try {
                            val changed = editablePreviewMime(media.mime) && modification.changed
                            val edited = if (changed) writeEditedPreview(media, modification) else null
                            if (changed && edited == null) return@withContext false
                            val file = edited ?: media.file
                            val mime = if (edited != null) "image/jpeg" else media.mime
                            val compress = editablePreviewMime(media.mime) && hd[media] != true
                            if (!latestCanSend()) return@withContext false
                            latestSend(previewUri(ctx, file), mime, compress, caption)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { false }
                    }
                    if (accepted) count++
                    progress++
                }
                // Never re-send the successful items automatically. Partial failures
                // return to chat with the exact queued count.
                onFinished(count, chosen.size)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                problem = "Не удалось завершить отправку. Проверьте переписку."
                onFinished(count, chosen.size)
            } finally { busy = false }
        }
    }
    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false,
            decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 10.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss, enabled = !busy) { Icon(Icons.Default.Close, "Отменить отправку", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(recipient, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text("Предпросмотр · ${index+1}/${selected.size}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    if (editable) TextButton(onClick = { originals[item] = !original }, enabled = !busy) {
                        Text(if (original) "HD ✓" else "HD", color = Color.White)
                    }
                }
                if (selected.size > 1) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        selected.forEachIndexed { i, _ ->
                            TextButton(onClick = { index = i; drawing = false; adjusting = false }, enabled = !busy) {
                                Text(if (i == index) "[${i+1}]" else "${i+1}", color = Color.White)
                            }
                        }
                        TextButton(onClick = {
                            selected.removeAt(index); index = index.coerceAtMost(selected.lastIndex)
                            drawing = false; adjusting = false
                        }, enabled = !busy) { Text("Убрать", color = Color.LightGray) }
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val photo = bitmap
                    if (item.mime.startsWith("video/")) {
                        key(item) { PreviewVideo(item) }
                    } else if (photo != null) {
                        val ratio = photo.width.toFloat() / photo.height.coerceAtLeast(1)
                        val width = minOf(maxWidth, maxHeight * ratio)
                        val height = width / ratio
                        Box(Modifier.width(width).height(height)) {
                            Image(photo.asImageBitmap(), "Фото перед отправкой", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            val active = remember(item) { mutableStateListOf<PreviewPoint>() }
                            val latestEdit by rememberUpdatedState(edit)
                            Canvas(Modifier.fillMaxSize().then(if (drawing && editable && !busy)
                                Modifier.pointerInput(item) {
                                    fun point(p: Offset) = PreviewPoint((p.x/size.width.coerceAtLeast(1)).coerceIn(0f,1f),
                                        (p.y/size.height.coerceAtLeast(1)).coerceIn(0f,1f))
                                    detectDragGestures(
                                        onDragStart = { active.clear(); active.add(point(it)) },
                                        onDragEnd = {
                                            if (active.size > 1) edits[item] = latestEdit.copy(strokes = latestEdit.strokes + listOf(active.toList()))
                                            active.clear()
                                        },
                                        onDragCancel = { active.clear() },
                                    ) { change, _ ->
                                        change.consume()
                                        if (active.size < 800) active.add(point(change.position))
                                    }
                                } else Modifier)) {
                                (edit.strokes + listOf(active.toList())).forEach { stroke ->
                                    stroke.zipWithNext().forEach { (a,b) ->
                                        drawLine(Color(0xFFFF4242), Offset(a.x*size.width,a.y*size.height),
                                            Offset(b.x*size.width,b.y*size.height),
                                            strokeWidth = minOf(size.width,size.height)*.018f, cap = StrokeCap.Round)
                                    }
                                }
                            }
                        }
                    } else Text("Предпросмотр недоступен. Оригинал можно отправить файлом.", color = Color.LightGray)
                }
                if (editable && bitmap != null) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { edits[item] = edit.copy(rotation = normalizePreviewRotation(edit.rotation + 90)) },
                            enabled = !busy && edit.strokes.isEmpty()) { Text("Повернуть", color = Color.White) }
                        TextButton(onClick = { edits[item] = edit.copy(square = !edit.square) },
                            enabled = !busy && edit.strokes.isEmpty()) { Text(if (edit.square) "Полное фото" else "Квадрат", color = Color.White) }
                        TextButton(onClick = { drawing = !drawing; adjusting = false }, enabled = !busy && edit.strokes.size < 30) {
                            Text(if (drawing) "Готово" else "Рисовать", color = Color.White)
                        }
                        TextButton(onClick = { adjusting = !adjusting; drawing = false }, enabled = !busy) { Text("Яркость", color = Color.White) }
                        TextButton(onClick = { edits[item] = PictureEdits(); drawing = false; adjusting = false },
                            enabled = !busy && edit.changed) { Text("Сбросить", color = Color.White) }
                    }
                    if (adjusting) Slider(edit.brightness, { edits[item] = edit.copy(brightness = it) },
                        valueRange = -1f..1f, enabled = !busy, modifier = Modifier.fillMaxWidth().height(36.dp))
                }
                Text(
                    when {
                        !editable -> "Оригинал · до 100 МБ"
                        original && edit.changed -> "HD после правок · до 2048 px"
                        original -> "Оригинал без сжатия · до 100 МБ"
                        bitmap == null -> "Для этого формата выберите HD (оригинал)"
                        else -> "Стандарт · сжатое фото до 1280 px"
                    }, color = Color.LightGray, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                )
                if (busy) {
                    LinearProgressIndicator(progress = { progress.toFloat()/selected.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                    Text("Подготовка: $progress/${selected.size}", color = Color.LightGray)
                }
                problem?.let { Text(it, color = Color(0xffff8888)) }
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        captions[item].orEmpty(), { captions[item] = it.take(MAX_MEDIA_CAPTION) },
                        label = { Text("Подпись") }, maxLines = 3, enabled = !busy,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedLabelColor = Color.White, unfocusedLabelColor = Color.LightGray,
                            focusedBorderColor = Color.White, unfocusedBorderColor = Color.Gray,
                            cursorColor = Color.White),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledIconButton(onClick = ::sendAll, enabled = !busy && canSend() && (!editable || bitmap != null || original)) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Отправить медиа")
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewVideo(item: PreviewMedia) {
    val ctx = LocalContext.current
    var failed by remember(item) { mutableStateOf(false) }
    var playing by remember(item) { mutableStateOf(false) }
    var ready by remember(item) { mutableStateOf(false) }
    val view = remember(item) {
        VideoView(ctx).apply {
            setVideoURI(Uri.fromFile(item.file))
            val controller = MediaController(ctx)
            controller.setAnchorView(this)
            setMediaController(controller)
            setOnPreparedListener { ready = true; seekTo(1) }
            setOnCompletionListener { playing = false }
            setOnErrorListener { _,_,_ -> failed = true; true }
        }
    }
    DisposableEffect(view) { onDispose { view.stopPlayback(); view.setMediaController(null) } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (!failed) {
            AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
            Button(onClick = {
                if (view.isPlaying) { view.pause(); playing = false }
                else { view.start(); playing = true }
            }, enabled = ready, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)) {
                Text(if (playing) "Пауза" else "Воспроизвести предпросмотр")
            }
        } else Text("Видео не поддерживается этим устройством. Можно отправить оригинал.", color = Color.LightGray)
    }
}
