package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val artColors = listOf(
    AndroidColor.TRANSPARENT to "Прозрачный",
    0xff087e82.toInt() to "Бирюзовый", 0xff5b45a8.toInt() to "Фиолетовый",
    0xfff0a33a.toInt() to "Золотой", 0xffdf527e.toInt() to "Розовый",
    AndroidColor.WHITE to "Белый", AndroidColor.BLACK to "Чёрный",
)

@Composable
internal fun CustomMediaEditor(kind: CustomArtKind, store: CustomMediaStore, onClose: () -> Unit, onSaved: (CustomBagArt, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(kind) { mutableStateOf("") }
    var caption by remember(kind) { mutableStateOf("") }
    var photo by remember(kind) { mutableStateOf<Bitmap?>(null) }
    var frames by remember(kind) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var delayCs by remember(kind) { mutableIntStateOf(35) }
    var bg by remember(kind) { mutableIntStateOf(AndroidColor.TRANSPARENT) }
    var brush by remember(kind) { mutableIntStateOf(0xff087e82.toInt()) }
    var round by remember(kind) { mutableStateOf(kind == CustomArtKind.EMOJI) }
    var zoom by remember(kind) { mutableFloatStateOf(1f) }
    var panX by remember(kind) { mutableFloatStateOf(0f) }
    var panY by remember(kind) { mutableFloatStateOf(0f) }
    var drawing by remember(kind) { mutableStateOf(false) }
    var strokes by remember(kind) { mutableStateOf<List<ArtStroke>>(emptyList()) }
    var strokeActive by remember(kind) { mutableStateOf(false) }
    var busy by remember(kind) { mutableStateOf(false) }
    var error by remember(kind) { mutableStateOf<String?>(null) }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true; error = null
            try {
                val bitmap = withContext(Dispatchers.IO) { loadArtworkPhoto(ctx, uri) } ?: kotlin.error(tr("Не удалось прочитать фото"))
                photo = bitmap; zoom = 1f; panX = 0f; panY = 0f
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = tr("Не удалось прочитать фото. Попробуйте JPEG или PNG.") }
            finally { busy = false }
        }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) { uris ->
        if (uris.isNotEmpty() && !busy) scope.launch {
            busy = true; error = null
            try {
                if (uris.size < 2) kotlin.error(tr("Выберите не менее двух фото"))
                frames = withContext(Dispatchers.IO) { loadArtworkFrames(ctx, uris) }
                delayCs = 35
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = tr("Выберите от 2 до 8 читаемых фотографий.") }
            finally { busy = false }
        }
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true; error = null
            try {
                frames = withContext(Dispatchers.IO) { loadArtworkVideo(ctx, uri) }
                delayCs = 12
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = tr("Не удалось прочитать видеокадры. Попробуйте короткое MP4 или несколько фото.") }
            finally { busy = false }
        }
    }
    val spec = StaticArtSpec(caption, bg, round, zoom, panX, panY, strokes)
    val ready = if (kind == CustomArtKind.GIF) frames.size >= 2 else photo != null || caption.isNotBlank() || strokes.isNotEmpty()
    fun save(send: Boolean) {
        if (busy || !ready) return
        scope.launch {
            busy = true; error = null
            try {
                val item = withContext(Dispatchers.IO) {
                    val bytes = if (kind == CustomArtKind.GIF) encodeArtworkGif(frames, delayCs) else encodeStaticArt(kind, photo, spec)
                    store.save(kind, name, bytes)
                } ?: kotlin.error(tr("Коллекция заполнена"))
                onSaved(item, send)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = tr("Не удалось сохранить. Проверьте свободное место и удалите ненужные элементы коллекции, если она заполнена.") }
            finally { busy = false }
        }
    }

    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose, enabled = !busy) { Icon(Icons.Default.Close, tr("Закрыть редактор")) }
                    Text(tr("Создать ⟦1⟧", tr(kind.title)), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                HorizontalDivider()
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    OutlinedTextField(name, { name = it.take(48) }, label = { Text(tr("Название в коллекции")) },
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    if (kind == CustomArtKind.GIF) {
                        Text(tr("Из 2–8 фотографий или первых 2,5 секунд видео. Без звука, только выбранные вами файлы."),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                enabled = !busy, modifier = Modifier.weight(1f)) { Text(tr("Выбрать фото")) }
                            OutlinedButton({ pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                                enabled = !busy, modifier = Modifier.weight(1f)) { Text(tr("Выбрать видео")) }
                        }
                        GifDraftPreview(frames, delayCs)
                        if (frames.isNotEmpty()) {
                            Text(tr("Кадров: ⟦1⟧ · Длительность: ⟦2⟧ с", frames.size, (frames.size * delayCs) / 100f))
                            Text(tr("Скорость: ⟦1⟧ мс/кадр", delayCs * 10), style = MaterialTheme.typography.labelMedium)
                            Slider(value = delayCs.toFloat(), onValueChange = { delayCs = it.toInt() }, valueRange = 8f..100f, enabled = !busy)
                        }
                    } else {
                        if (kind == CustomArtKind.EMOJI) Text(tr("Авторский эмодзи отправляется отдельной маленькой картинкой. Обычные эмодзи по-прежнему добавляются в текст."),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                enabled = !busy, modifier = Modifier.weight(1f)) { Text(tr("Выбрать фото")) }
                            if (photo != null) TextButton({ photo = null; zoom = 1f; panX = 0f; panY = 0f }, enabled = !busy) { Text(tr("Убрать фото")) }
                        }
                        StaticDraftPreview(photo, spec, drawing && !busy, brush,
                            onPan = { dx, dy -> if (photo != null && !busy) {
                                panX = (panX + dx).coerceIn(-1f, 1f); panY = (panY + dy).coerceIn(-1f, 1f)
                            } },
                            onStrokeStart = { point ->
                                strokeActive = drawing && strokes.size < 40 && !busy
                                if (strokeActive) strokes = strokes + ArtStroke(listOf(point), brush)
                            },
                            onStrokeMove = { point ->
                                if (strokeActive && drawing && strokes.isNotEmpty() && !busy && strokes.last().points.size < 512) {
                                    strokes = strokes.dropLast(1) + strokes.last().copy(points = strokes.last().points + point)
                                }
                            })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Круглая форма"))
                            Switch(checked = round, onCheckedChange = { round = it }, enabled = !busy)
                        }
                        if (photo != null) {
                            Text(tr("Масштаб фото · перетащите фото в рамке"), style = MaterialTheme.typography.labelMedium)
                            Slider(zoom, { zoom = it }, valueRange = 1f..3f, enabled = !busy)
                        }
                        OutlinedTextField(caption, { caption = it.take(40) }, label = { Text(tr("Текст или эмодзи поверх")) },
                            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                        Text(tr("Фон"), style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.Start))
                        ArtColorRow(bg, artColors.map { it.first to tr(it.second) }, !busy) { bg = it }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = drawing, onClick = { drawing = !drawing }, label = { Text(tr("Рисовать")) }, enabled = !busy)
                            TextButton({ strokes = strokes.dropLast(1) }, enabled = !busy && strokes.isNotEmpty()) { Text(tr("Отменить штрих")) }
                        }
                        if (drawing) ArtColorRow(brush, artColors.drop(1).map { it.first to tr(it.second) }, !busy) { brush = it }
                        if (!ready) Text(tr("Добавьте фото, текст или попробуйте нарисовать изображение."),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (busy) CircularProgressIndicator(Modifier.size(30.dp))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ save(false) }, enabled = ready && !busy, modifier = Modifier.weight(1f)) { Text(tr("Сохранить")) }
                    Button({ save(true) }, enabled = ready && !busy, modifier = Modifier.weight(1.4f)) { Text(tr("Сохранить и отправить")) }
                }
            }
        }
    }
}

@Composable
private fun ArtColorRow(selectedColor: Int, choices: List<Pair<Int, String>>, enabled: Boolean, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        choices.forEach { (color, label) ->
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(if (selectedColor == color) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                    .padding(3.dp).clip(CircleShape)
                    .background(if (color == AndroidColor.TRANSPARENT) MaterialTheme.colorScheme.surface else Color(color))
                    .semantics { contentDescription = label; selected = selectedColor == color }
                    .clickable(enabled = enabled) { onSelect(color) },
                contentAlignment = Alignment.Center,
            ) { if (color == AndroidColor.TRANSPARENT) Text("∅", color = MaterialTheme.colorScheme.onSurface) }
        }
    }
}

@Composable
private fun StaticDraftPreview(
    photo: Bitmap?, spec: StaticArtSpec, drawing: Boolean, brush: Int,
    onPan: (Float, Float) -> Unit, onStrokeStart: (ArtPoint) -> Unit, onStrokeMove: (ArtPoint) -> Unit,
) {
    val latestPan by rememberUpdatedState(onPan)
    val latestStart by rememberUpdatedState(onStrokeStart)
    val latestMove by rememberUpdatedState(onStrokeMove)
    Canvas(
        Modifier.size(216.dp).clip(RoundedCornerShape(16.dp)).clipToBounds()
            .semantics { contentDescription = tr("Предпросмотр изображения") }
            .pointerInput(drawing, brush, photo) {
                fun normalized(x: Float, y: Float) = ArtPoint((x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                    (y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f))
                detectDragGestures(onDragStart = { point ->
                    if (drawing) latestStart(normalized(point.x, point.y))
                }) { change, delta ->
                    change.consume()
                    if (drawing) latestMove(normalized(change.position.x, change.position.y))
                    else latestPan(delta.x * 2f / size.width.coerceAtLeast(1), delta.y * 2f / size.height.coerceAtLeast(1))
                }
            }
    ) {
        val cell = size.width / 12f
        for (row in 0..11) for (col in 0..11) drawRect(
            color = if ((row + col) % 2 == 0) Color(0xffe2e5ea) else Color(0xfff5f6f8),
            topLeft = androidx.compose.ui.geometry.Offset(col * cell, row * cell),
            size = androidx.compose.ui.geometry.Size(cell, cell),
        )
        drawIntoCanvas { drawStaticArt(it.nativeCanvas, size.width, photo, spec) }
    }
}

@Composable
private fun GifDraftPreview(frames: List<Bitmap>, delayCs: Int) {
    var index by remember(frames) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(frames, delayCs, lifecycle) {
        if (frames.isNotEmpty()) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(delayCs * 10L)
                index = (index + 1) % frames.size
            }
        }
    }
    Box(Modifier.size(216.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center) {
        val frame = frames.getOrNull(index)
        if (frame != null) {
            val bitmap = remember(frame) { frame.asImageBitmap() }
            Image(bitmap, tr("Предпросмотр GIF"), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else Text(tr("Предпросмотр GIF"))
    }
}
