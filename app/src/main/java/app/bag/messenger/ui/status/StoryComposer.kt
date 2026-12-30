@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.status

import app.bag.messenger.i18n.tr

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.net.ConnState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val paletteNames = listOf("Фиолетовый", "Лагуна", "Рассвет", "Летний", "Ночь", "Бирюзовый", "Терракота", "Океан", "Слива", "Графит")

@Composable
internal fun ComposeStory(onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val conn by repo.connection.collectAsStateWithLifecycle()
    val policy by repo.storyPolicyConfirmed.collectAsStateWithLifecycle()
    val clock by rememberStoryClock()
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var color by rememberSaveable { mutableIntStateOf(0) }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var tools by remember { mutableStateOf(StoryPhotoTools()) }
    var loadingSource by remember { mutableStateOf(false) }
    var rendered by remember { mutableStateOf<StoryRenderedPhoto?>(null) }
    var renderedSource by remember { mutableStateOf<Bitmap?>(null) }
    var renderedTools by remember { mutableStateOf<StoryPhotoTools?>(null) }
    var showPreview by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    var audienceDialog by remember { mutableStateOf<String?>(null) }
    var confirmDismiss by remember { mutableStateOf(false) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val photoReady = source != null && source === renderedSource && tools == renderedTools && rendered != null
    val editing = source != null && (source !== renderedSource || tools != renderedTools)
    val busy = loadingSource || editing
    val photo = rendered.takeIf { photoReady }
    val requestedPrivate = state.settings.storyAudience == "contacts"
    val privacyPending = state.pendingAudienceUpdate || (requestedPrivate && state.pendingContactsUpdate)
    val privateVerified = requestedPrivate && policy == "contacts" && conn == ConnState.ONLINE && !privacyPending
    val count = activeStories(state.stories, clock).count { it.authorId == state.profile?.id }
    val allowed = !privacyPending && (!requestedPrivate || privateVerified)
    val canPublish = state.profile != null && !busy && !publishing && allowed && count < MAX_ACTIVE_STORIES &&
        ((source == null && text.isNotBlank()) || photoReady)
    val close: () -> Unit = {
        if (!publishing) {
            if (text.isNotBlank() || source != null || loadingSource) confirmDismiss = true else onDismiss()
        }
    }

    LaunchedEffect(source, tools) {
        val snap = source
        val edits = tools
        rendered = null
        renderedSource = null
        renderedTools = null
        if (snap != null) {
            val result = withContext(Dispatchers.Default) { renderStoryPhoto(snap, edits) }
            renderedSource = snap
            renderedTools = edits
            rendered = result
            if (result == null) actions.toast(tr("Не удалось обработать фото. Выберите другое или сбросьте обработку."))
        }
    }

    // Decode off the UI thread. Keep the last draft when the picker is cancelled or fails.
    fun import(uri: Uri, temporary: File? = null) {
        if (loadingSource) { temporary?.delete(); return }
        loadingSource = true
        scope.launch {
            val next = try { withContext(Dispatchers.IO) { loadStoryPhoto(ctx, uri) } }
                finally { temporary?.delete(); loadingSource = false }
            if (next == null) actions.toast(tr("Не удалось открыть фото"))
            else { source = next; tools = StoryPhotoTools() }
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) import(uri)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val temp = cameraPath?.let { File(it) }
        cameraPath = null
        if (success && temp != null && temp.isFile) import(Uri.fromFile(temp), temp)
        else temp?.delete()
    }
    fun openCamera() {
        runCatching {
            val dir = File(ctx.filesDir, "att").apply { mkdirs() }
            val temp = File.createTempFile("story-camera-", ".jpg", dir)
            cameraPath = temp.absolutePath
            camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", temp))
        }.onFailure {
            cameraPath?.let { File(it).delete() }
            cameraPath = null
            actions.toast(tr("Не удалось открыть камеру"))
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera() else actions.toast(tr("Разрешите доступ к камере или выберите фото из галереи"))
    }
    DisposableEffect(Unit) {
        onDispose { cameraPath?.let { File(it).delete() } }
    }

    // Full-height, opaque editor: the chat is visible only while the editor
    // rises into view, never through the content in Liquid Glass. Insets are
    // applied inside the surface so it also covers the system-bar areas.
    val editorSurface = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    val editorForeground = MaterialTheme.colorScheme.onSurface
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val reveal = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            reveal.animateTo(1f, animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing))
        }
        Box(Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    translationY = size.height * (1f - reveal.value)
                },
                color = editorSurface,
                contentColor = editorForeground,
            ) {
                Scaffold(
                    modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding(),
                    containerColor = editorSurface,
                    contentColor = editorForeground,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    topBar = {
                        Column(Modifier.fillMaxWidth().background(editorSurface)) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(close) { Icon(Icons.Default.Close, tr("Закрыть редактор")) }
                                Column(Modifier.weight(1f)) {
                                    Text(tr("Новая история"), style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(tr("24 часа · ⟦1⟧/⟦2⟧", count, MAX_ACTIVE_STORIES),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton({ showPreview = true }, enabled = !busy && ((source == null && text.isNotBlank()) || photoReady)) {
                                    Icon(Icons.Default.Visibility, tr("Предпросмотр"))
                                }
                            }
                        }
                    },
                    bottomBar = {
                        Surface(color = editorSurface, contentColor = editorForeground, tonalElevation = 3.dp) {
                            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                when {
                                    count >= MAX_ACTIVE_STORIES -> Text(tr("Достигнут лимит 8 активных историй. Удалите ненужную историю."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    privacyPending -> Text(tr("Ожидаем подтверждения настроек аудитории сервером."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    requestedPrivate && !privateVerified -> Text(tr("Сервер не подтвердил режим «Контакты». Публикация заблокирована, чтобы не раскрыть фото или текст."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    conn != ConnState.ONLINE -> Text(tr("Нет сети. История будет отправлена при подключении в течение суток."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    source != null && !busy && !photoReady -> Text(tr("Обработка фото не удалась. Сбросьте правки или выберите другое фото."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                                Button(
                                    enabled = canPublish,
                                    onClick = {
                                        publishing = true
                                        scope.launch {
                                            try {
                                                if (repo.postStory(text, color, photo?.jpeg)) {
                                                    actions.toast(tr("История добавлена. Она появится у читателей после отправки."))
                                                    onDismiss()
                                                } else actions.toast(tr("Не удалось добавить историю. Проверьте аудиторию и лимит."))
                                            } finally { publishing = false }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 1f),
                                        disabledContentColor = editorForeground.copy(alpha = 0.68f),
                                    ),
                                ) { Text(if (publishing) tr("Сохранение…") else tr("Опубликовать"), fontWeight = FontWeight.SemiBold) }
                            }
                        }
                    }
                ) { pad ->
                    Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ source = null; tools = StoryPhotoTools() }, enabled = !loadingSource, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Icon(Icons.Default.TextFields, null, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text(tr("Текст"), maxLines = 1)
                            }
                            OutlinedButton({
                                runCatching { gallery.launch("image/*") }.onFailure { actions.toast(tr("Галерея недоступна")) }
                            }, enabled = !loadingSource, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Icon(Icons.Default.PhotoLibrary, null, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text(tr("Галерея"), maxLines = 1)
                            }
                            OutlinedButton({
                                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
                                else cameraPermission.launch(Manifest.permission.CAMERA)
                            }, enabled = !loadingSource, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text(tr("Камера"), maxLines = 1)
                            }
                        }
                        OutlinedTextField(
                            value = text, onValueChange = { text = it.take(MAX_STORY_TEXT) },
                            label = { Text(if (source != null) tr("Подпись к фото (необязательно)") else tr("Текст истории")) },
                            placeholder = { Text(tr("Поделитесь моментом…")) }, minLines = 1, maxLines = 5,
                            supportingText = { Text("${text.length}/$MAX_STORY_TEXT") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        StoryPreviewCard(text, color, photo, busy, Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(24.dp)))
                        if (source == null) {
                            Text(tr("Фон истории"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                StoryColors.forEachIndexed { i, c ->
                                    Box(
                                        Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(c.toList()))
                                            .border(if (i == color) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            .clickable { color = i }.semantics { contentDescription = tr("Фон: ⟦1⟧", tr(paletteNames[i])) }
                                    )
                                }
                            }
                        } else {
                            Text(tr("Редактирование фото"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton({ tools = tools.copy(quarterTurns = (tools.quarterTurns + 1) % 4) }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.RotateRight, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Поворот"))
                                }
                                TextButton({ tools = StoryPhotoTools() }, modifier = Modifier.weight(1f)) { Text(tr("Сбросить правки")) }
                            }
                            Text(tr("Кадрирование по центру"), style = MaterialTheme.typography.labelLarge)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StoryCrop.entries.forEach { c -> FilterChip(selected = tools.crop == c, onClick = { tools = tools.copy(crop = c) }, label = { Text(tr(c.label)) }) }
                            }
                            Text(tr("Фильтр"), style = MaterialTheme.typography.labelLarge)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StoryFilter.entries.forEach { f -> FilterChip(selected = tools.filter == f, onClick = { tools = tools.copy(filter = f) }, label = { Text(tr(f.label)) }) }
                            }
                            Text(tr("Фото будет сохранено в JPEG. Поворот, кадрирование и фильтр увидят и другие пользователи."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                        Text(tr("Аудитория всех историй"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !requestedPrivate, onClick = { if (requestedPrivate) audienceDialog = "public" }, label = { Text(tr("Все пользователи")) })
                            FilterChip(selected = requestedPrivate, onClick = { if (!requestedPrivate || !privateVerified) audienceDialog = "contacts" }, label = { Text(tr("Мои контакты")) })
                        }
                        Text(
                            if (requestedPrivate) tr("Только ваши контакты — при поддержке и подтверждении сервером. Смена аудитории действует и на уже опубликованные истории.")
                            else tr("Истории публичные: их могут получить пользователи, подписанные на ваш статус. Смена аудитории действует на все ваши истории."),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(tr("История удаляется с сервера через 24 часа после публикации. Поддерживаются текст и фото."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (showPreview) {
        Dialog(onDismissRequest = { showPreview = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Column(Modifier.fillMaxSize().background(Color(0xFF15151B)).statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Предпросмотр истории"), color = Color.White, modifier = Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                    IconButton({ showPreview = false }) { Icon(Icons.Default.Close, tr("Закрыть предпросмотр"), tint = Color.White) }
                }
                StoryPreviewCard(text, color, photo, false, Modifier.weight(1f).fillMaxWidth())
                TextButton({ showPreview = false }, Modifier.align(Alignment.CenterHorizontally)) { Text(tr("Вернуться к редактированию"), color = Color.White) }
            }
        }
    }
    audienceDialog?.let { to ->
        AlertDialog(
            onDismissRequest = { audienceDialog = null },
            title = { Text(if (to == "contacts") tr("Скрыть истории от остальных?") else tr("Сделать истории публичными?")) },
            text = { Text(if (to == "contacts") tr("Все ваши текущие и будущие истории будут доступны только контактам после подтверждения сервером.") else tr("Все ваши действующие истории, включая опубликованные раньше, станут публичными. Переключение касается всего аккаунта, не только этой истории.")) },
            confirmButton = { TextButton({ repo.setStoryAudience(to); audienceDialog = null }) { Text(tr("Изменить аудиторию")) } },
            dismissButton = { TextButton({ audienceDialog = null }) { Text(tr("Отмена")) } },
        )
    }
    if (confirmDismiss) AlertDialog(
        onDismissRequest = { confirmDismiss = false }, title = { Text(tr("Закрыть редактор?")) }, text = { Text(tr("Несохранённые изменения будут потеряны.")) },
        confirmButton = { TextButton(onDismiss) { Text(tr("Удалить черновик")) } },
        dismissButton = { TextButton({ confirmDismiss = false }) { Text(tr("Продолжить редактирование")) } }
    )
}

@Composable
private fun StoryPreviewCard(text: String, color: Int, photo: StoryRenderedPhoto?, busy: Boolean, modifier: Modifier) {
    Column(
        modifier.background(if (photo != null || busy) Brush.linearGradient(listOf(Color.Black, Color(0xFF18171D))) else Brush.linearGradient(StoryColors[color.coerceIn(0, StoryColors.lastIndex)].toList())),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(color = Color.White)
            else if (photo != null) Image(photo.preview, tr("Предпросмотр фотографии"), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text(
                text.ifBlank { tr("Напишите историю…") }, color = Color.White, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, fontSize = storyTextSize(text.length, maxHeight.value, maxWidth.value).sp,
                modifier = Modifier.padding(16.dp), overflow = TextOverflow.Ellipsis,
            )
        }
        if (photo != null && text.isNotBlank()) Text(text, color = Color.White, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp)).padding(10.dp))
    }
}
