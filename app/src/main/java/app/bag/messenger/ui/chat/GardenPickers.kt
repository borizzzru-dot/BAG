@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.ExperimentalComposeUiApi
import app.bag.messenger.ui.common.MAIN_CHROME_PADDING_DP
import app.bag.messenger.ui.common.mainNavigationBarHeight
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.glassSpacing
import app.bag.messenger.ui.theme.mainNavigationChromeHeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.bag.messenger.data.Attachment
import app.bag.messenger.data.BagLocation
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.data.BoundedImages
import app.bag.messenger.data.Contact
import app.bag.messenger.ui.common.Avatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

private data class PickerTab(val key: String, val label: String, val icon: ImageVector)
private val attachTabs get() = listOf(
    PickerTab("gallery", tr("Галерея"), Icons.Outlined.Image),
    PickerTab("file", tr("Файл"), Icons.Outlined.Description),
    PickerTab("location", tr("Геопозиция"), Icons.Outlined.LocationOn),
    PickerTab("article", tr("Статья"), Icons.Outlined.Article),
    PickerTab("poll", tr("Опрос"), Icons.Outlined.Poll),
    PickerTab("event", tr("Событие"), Icons.Outlined.Event),
    PickerTab("contact", tr("Контакт"), Icons.Outlined.Person),
    PickerTab("music", tr("Музыка"), Icons.Outlined.MusicNote),
    PickerTab("task", tr("Задачи"), Icons.Outlined.Checklist),
)
private val mediaTabs get() = listOf(
    PickerTab("emoji", tr("Эмодзи"), Icons.Outlined.SentimentSatisfied),
    PickerTab("gif", "GIF", Icons.Outlined.Gif),
    PickerTab("sticker", tr("Стикеры"), Icons.Outlined.EmojiEmotions),
)

/** Bottom dock: independent floating capsule; its height is reserved, never overlaid on the list. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PickerTabs(tabs: List<PickerTab>, selected: String, compactMedia: Boolean = false, select: (String) -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = if (compactMedia) 0.dp else 10.dp,
            vertical = if (compactMedia) 5.dp else 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val compact = tabs.size > 3
        val edge = glassSpacing(MAIN_CHROME_PADDING_DP.dp)
        val navHeight = mainNavigationBarHeight(mainNavigationChromeHeight().value).dp
        val media = if (compactMedia) mediaDockMetrics(maxWidth.value, density.fontScale, LocalGlass.current != null,
            navHeight.value, edge.value) else null
        val itemWidth = media?.itemWidthDp?.dp
            ?: if (compact) maxOf(76.dp, (maxWidth - 14.dp) / tabs.size) else (maxWidth - 18.dp) / tabs.size
        val rowPadding = if (compactMedia) edge else 5.dp
        val gap = if (compactMedia) MEDIA_DOCK_GAP_DP.dp else 3.dp
        val dockWidth = media?.widthDp?.dp ?: maxWidth
        val scrollable = compact || media?.requiresScroll == true
        val dockScroll = rememberScrollState()
        LaunchedEffect(selected, itemWidth, dockWidth, scrollable) {
            if (scrollable) {
                val index = tabs.indexOfFirst { it.key == selected }.coerceAtLeast(0)
                val step = with(density) { (itemWidth + gap).roundToPx() }
                val viewport = with(density) { (dockWidth - rowPadding * 2).roundToPx() }.coerceAtLeast(1)
                val left = index * step
                val trailing = minOf(tabs.size * step, (index + if (compactMedia) 1 else 2) * step)
                val desired = when {
                    left < dockScroll.value -> left
                    trailing > dockScroll.value + viewport -> trailing - viewport
                    else -> dockScroll.value
                }
                dockScroll.animateScrollTo(desired.coerceIn(0, dockScroll.maxValue))
            }
        }
        Surface(
            if (compactMedia) Modifier.width(dockWidth).testTag("bag-media-dock")
                .semantics { testTagsAsResourceId = true; contentDescription = tr("Панель медиа") } else Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(if (compactMedia) 30.dp else 32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = if (compactMedia) 3.dp else 5.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f)),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .then(if (media != null) Modifier.heightIn(min = media.heightDp.dp) else Modifier)
                    .then(if (scrollable) Modifier.horizontalScroll(dockScroll) else Modifier).padding(rowPadding),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val active = selected == tab.key
                    Column(
                        Modifier.width(itemWidth).heightIn(min = media?.itemHeightDp?.dp ?: 60.dp)
                            .clip(RoundedCornerShape(if (compactMedia) 24.dp else 26.dp))
                            .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .semantics { this.selected = active; contentDescription = tr(tab.label) }
                            .clickable(role = Role.Tab) { select(tab.key) }
                            .padding(horizontal = 3.dp, vertical = if (compactMedia) 4.dp else 8.dp),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(tab.icon, null, Modifier.size(if (compactMedia) 20.dp else 23.dp),
                            tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(if (compactMedia) 2.dp else 3.dp))
                        val labelStyle = if (compactMedia) MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp)
                            else MaterialTheme.typography.labelSmall
                        Text(tr(tab.label), color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            maxLines = if (compactMedia) 1 else 2, softWrap = !compactMedia,
                            overflow = if (compactMedia) TextOverflow.Ellipsis else TextOverflow.Clip,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            style = labelStyle, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetHeading(title: String, dismiss: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(48.dp), onClick = dismiss) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Close, tr("Закрыть панель"), modifier = Modifier.size(25.dp)) }
        }
        Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.widthIn(min = 48.dp), contentAlignment = Alignment.CenterEnd) { trailing() }
    }
}

@Composable
private fun PickerSearch(value: String, onChange: (String) -> Unit, placeholder: String) {
    TextField(
        value, onChange, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        singleLine = true, placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, tr("Поиск"), Modifier.size(23.dp)) },
        trailingIcon = { if (value.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Default.Close, tr("Очистить поиск")) } },
        shape = RoundedCornerShape(30.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        )
    )
}

@Composable
private fun PickerRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 13.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(50.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(27.dp))
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(23.dp))
        }
    }
}

@Composable
private fun PickerSection(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 9.dp, bottom = 3.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun LocalThumb(att: Attachment, modifier: Modifier, order: Int, onClick: () -> Unit) {
    val thumb by produceState<ImageBitmap?>(null, att.path) {
        value = withContext(Dispatchers.IO) { att.path?.let { path ->
            if (isVideoMime(att.mime)) {
                if (android.os.Build.VERSION.SDK_INT >= 27) {
                    val retriever = android.media.MediaMetadataRetriever()
                    try { retriever.setDataSource(path); retriever.getScaledFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320)?.asImageBitmap() }
                    catch (_: Exception) { null } finally { runCatching { retriever.release() } }
                } else null
            } else BoundedImages.decodeFile(path, 320)?.asImageBitmap()
        } }
    }
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .then(if (order > 0) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
        .semantics { selected = order > 0; contentDescription = att.name.ifBlank { tr("Фото") } }
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        val bitmap = thumb
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(if (isVideoMime(att.mime)) Icons.Outlined.Videocam else Icons.Outlined.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
        if (bitmap != null && isVideoMime(att.mime)) Icon(Icons.Outlined.Videocam, tr("Видео"), Modifier.align(Alignment.BottomStart).padding(8.dp).size(26.dp).background(Color.Black.copy(alpha = .45f), CircleShape), tint = Color.White)
        Surface(Modifier.align(Alignment.TopEnd).padding(7.dp).size(28.dp), shape = CircleShape,
            color = if (order > 0) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = .40f),
            border = androidx.compose.foundation.BorderStroke(1.5.dp, Color.White)) {
            Box(contentAlignment = Alignment.Center) {
                if (order > 0) Text(order.toString(), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * These pickers already open at their final height (there is no partial
 * expansion). Restrict the sheet drag gesture to the handle: otherwise the
 * sheet's anchored nested-scroll consumer and its scrolling contents both
 * settle after a fling, which can move the sheet indefinitely on some devices.
 * Keep swipe-down, back, tap-outside and the close button available.
 */
@Composable
private fun StablePickerSheet(
    onDismiss: () -> Unit,
    heightFraction: Float,
    interceptBack: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val dismissLatest by rememberUpdatedState(onDismiss)
    val hide: () -> Unit = {
        scope.launch {
            sheetState.hide()
            if (!sheetState.isVisible) dismissLatest()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !interceptBack),
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        dragHandle = { PickerDismissHandle(hide) },
    ) {
        // ModalBottomSheet applies its own window/IME insets. Do not apply
        // imePadding again to a fractional-height child and move the anchor.
        Column(Modifier.fillMaxWidth().fillMaxHeight(heightFraction), content = content)
    }
}

@Composable
private fun PickerDismissHandle(onDismiss: () -> Unit) {
    val dismissLatest by rememberUpdatedState(onDismiss)
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    Box(
        Modifier.fillMaxWidth().height(34.dp)
            .pointerInput(threshold) {
                var totalY = 0f
                detectVerticalDragGestures(
                    onDragStart = { totalY = 0f },
                    onDragCancel = { totalY = 0f },
                    onDragEnd = {
                        if (totalY >= threshold) dismissLatest()
                        totalY = 0f
                    },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        totalY += dy
                    },
                )
            }
            .semantics {
                contentDescription = tr("Смахните вниз, чтобы закрыть панель")
                onClick(label = tr("Закрыть панель")) { onDismiss(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(36.dp).height(4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .48f), CircleShape))
    }
}

/** Expandable attachment dock. Only the active tab is measured and scrolls inside fixed chrome. */
@Composable
internal fun GardenAttachmentSheet(
    peerId: String,
    recent: List<Attachment>, contacts: List<Contact>, onDismiss: () -> Unit,
    onGallery: () -> Unit, onGalleryUris: (List<android.net.Uri>) -> Unit, onCamera: () -> Unit,
    onOriginalImage: () -> Unit, onFile: () -> Unit, onMusic: () -> Unit, onPhone: () -> Unit,
    onRecent: (List<Attachment>) -> Unit, onContact: (String) -> Unit, onText: (String) -> Unit,
    onEvent: (String, Long, String) -> Unit,
) {
    var tab by remember { mutableStateOf("gallery") }
    val audioPreview = rememberLocalAudioPreview()
    LaunchedEffect(tab) { if (tab != "music") audioPreview.stop() }
    var query by remember(tab) { mutableStateOf("") }
    var chosen by remember(tab) { mutableStateOf<List<String>>(emptyList()) }
    val visible = recent.filter { a ->
        val matches = when (tab) {
            "music" -> a.kind == "music" || a.mime.startsWith("audio/")
            "file" -> a.kind in setOf("file", "photo", "music")
            else -> false
        }
        matches && (query.isBlank() || a.name.contains(query, ignoreCase = true))
    }.take(60)
    fun toggle(a: Attachment) {
        val path = a.path ?: return
        if (path in chosen) chosen = chosen - path
        else if (chosen.size < 10) chosen = chosen + path
    }
    val selected = chosen.mapNotNull { path -> recent.firstOrNull { it.path == path } }
    ExpandableAttachmentSheet(onDismiss) {
        if (tab !in setOf("gallery", "poll")) {
            SheetHeading(tr(attachTabs.first { it.key == tab }.label), onDismiss) {
                if (selected.isNotEmpty()) TextButton({ chosen = emptyList() }) { Text(tr("Сбросить")) }
            }
        }
        if (tab in setOf("contact", "music")) PickerSearch(query, { query = it },
            if (tab == "contact") tr("Поиск контактов") else tr("Поиск музыки"))
        key(tab) {
            when (tab) {
                "gallery" -> DeviceGallery(onGalleryUris, onGallery, onCamera, Modifier.fillMaxWidth().weight(1f))
                "poll" -> Box(Modifier.fillMaxWidth().weight(1f)) {
                    PollComposer(peerId, onCreated = onDismiss, modifier = Modifier.fillMaxSize())
                }
                else -> Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    when (tab) {
                        "file", "music" -> {
                            val music = tab == "music"
                            PickerRow(if (music) Icons.Outlined.MusicNote else Icons.Outlined.Folder,
                                if (music) tr("Выбрать музыку") else tr("Внутреннее хранилище"),
                                tr("Файлы на устройстве и в подключённых хранилищах"), if (music) onMusic else onFile)
                            if (!music) PickerRow(Icons.Outlined.Image, tr("Галерея"), tr("Оригинальные фото и видео без сжатия · до 100 МБ при совместимых версиях"), onOriginalImage)
                            PickerSection(if (music) tr("Недавние аудиофайлы BAG") else tr("Недавние файлы"))
                            if (visible.isEmpty()) Text(tr("Нет подходящих недавних файлов."), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
                            visible.forEach { a ->
                                val isSelected = a.path.orEmpty() in chosen
                                if (music) MusicPickerRow(a, isSelected, audioPreview) { toggle(a) }
                                else PickerRow(if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.Description,
                                    a.name.ifBlank { tr("Файл") }, tr("⟦1⟧ КБ⟦2⟧", a.size / 1024, if (isSelected) tr(" · выбрано") else "")) { toggle(a) }
                            }
                        }
                        "contact" -> {
                            PickerRow(Icons.Outlined.Contacts, tr("Телефонная книга"), tr("Выбрать контакт Android"), onPhone)
                            PickerSection(tr("Контакты BAG"))
                            contacts.filter { it.name.contains(query, true) || it.id.contains(query, true) }.sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { c ->
                                Surface(onClick = { onContact(c.id) }, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Avatar(c.name, c.id, 50.dp)
                                        Column(Modifier.padding(start = 14.dp).weight(1f)) {
                                            Text(c.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                            Text("@${c.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Icon(Icons.Default.ChevronRight, null)
                                    }
                                }
                            }
                        }
                        "location" -> LocationPicker(peerId, onText, onDismiss)
                        "article" -> ArticlePicker(onText)
                        "event" -> EventPicker(onEvent)
                        "task" -> TaskPicker(onText)
                    }
                }
            }
        }
        if (selected.isNotEmpty()) Button(
            onClick = { onRecent(selected) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).heightIn(min = 48.dp),
            shape = RoundedCornerShape(26.dp),
        ) { Icon(Icons.Default.Check, null); Spacer(Modifier.width(8.dp)); Text(tr("Отправить · ⟦1⟧", selected.size)) }
        PickerTabs(attachTabs, tab) { tab = it }
    }
}

@Composable
private fun EventPicker(onEvent: (String, Long, String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var at by remember { mutableLongStateOf(0L) }
    var picking by remember { mutableStateOf(false) }
    Text(tr("Новое событие"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    OutlinedTextField(title, { title = it.take(60) }, label = { Text(tr("Название")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(place, { place = it.take(80) }, label = { Text(tr("Место (необязательно)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedButton({ picking = true }, modifier = Modifier.fillMaxWidth()) { Text(if (at == 0L) tr("Выбрать дату и время") else tr("Когда: ") + whenText(at)) }
    Button({ onEvent(title.trim(), at, place.trim()) }, enabled = title.isNotBlank() && at > System.currentTimeMillis(),
        modifier = Modifier.fillMaxWidth()) { Text(tr("Создать событие")) }
    if (picking) WhenDialog(tr("Когда"), eventOptions(), onPick = { at = it; picking = false }, onDismiss = { picking = false })
}

/** Shares a human-readable checklist using the ordinary message protocol on all BAG clients. */
internal fun taskChecklistMessage(title: String, body: String): String? {
    val items = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(35).toList()
    if (items.isEmpty()) return null
    return (title.trim().ifBlank { tr("Задачи") } + "\n" + items.joinToString("\n") { "☐ $it" }).take(4000)
}

@Composable
private fun TaskPicker(onText: (String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var tasks by remember { mutableStateOf("") }
    Text(tr("Список задач"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    OutlinedTextField(title, { title = it.take(120) }, label = { Text(tr("Название списка (необязательно)")) },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(tasks, { tasks = it.take(3300) }, label = { Text(tr("Задачи")) },
        placeholder = { Text(tr("Одна задача в строке")) }, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth())
    val message = taskChecklistMessage(title, tasks)
    Text(tr("Список будет отправлен текстовым сообщением."), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button({ message?.let(onText) }, enabled = message != null, modifier = Modifier.fillMaxWidth()) { Text(tr("Отправить задачи")) }
}

@Composable
private fun ArticlePicker(onText: (String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    Text(tr("Статья"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    Text(tr("Отправьте заголовок, текст и, при необходимости, ссылку."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(title, { title = it.take(160) }, label = { Text(tr("Заголовок")) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    OutlinedTextField(text, { text = it.take(3400) }, label = { Text(tr("Текст статьи")) }, minLines = 3, maxLines = 7, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    OutlinedTextField(link, { link = it.take(400) }, label = { Text(tr("Ссылка (необязательно)")) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    val article = gardenArticleMessage(title, text, link)
    Button({ article?.let(onText) }, enabled = article != null, modifier = Modifier.fillMaxWidth()) { Text(tr("Отправить статью")) }
}

@Suppress("MissingPermission")
private suspend fun readLocation(ctx: Context): Location? {
    val manager = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = runCatching { manager.getProviders(true) }.getOrDefault(emptyList()).filter { it != LocationManager.PASSIVE_PROVIDER }
    // Only request when user taps the button; never share automatically.
    val now = System.currentTimeMillis()
    val last = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .filter { now - it.time in 0..300_000L }.maxByOrNull { it.time }
    if (Build.VERSION.SDK_INT < 30) return last
    val provider = if (LocationManager.NETWORK_PROVIDER in providers) LocationManager.NETWORK_PROVIDER else providers.firstOrNull() ?: return last
    return withTimeoutOrNull(8000) {
        suspendCancellableCoroutine<Location?> { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            runCatching { manager.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(ctx)) { loc -> if (cont.isActive) cont.resume(loc) } }
                .onFailure { if (cont.isActive) cont.resume(null) }
        }
    } ?: last
}

@Composable
private fun LocationPicker(peerId: String, onText: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var lat by remember { mutableStateOf("") }
    var lon by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf(tr("Координаты отправятся только после подтверждения.")) }
    fun locate() {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { readLocation(ctx) }.getOrNull() }
            if (result != null) {
                lat = String.format(Locale.US, "%.6f", result.latitude); lon = String.format(Locale.US, "%.6f", result.longitude)
                val age = (System.currentTimeMillis() - result.time).coerceAtLeast(0L) / 1000
                note = tr("Проверьте точку перед отправкой. Возраст координат: ⟦1⟧ сек.; положение может быть приблизительным.", age)
            } else note = tr("Не удалось определить положение. Введите координаты вручную.")
            busy = false
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        if (permissions.values.any { it }) locate() else note = tr("Доступ к геопозиции не предоставлен. Можно ввести координаты вручную.")
    }
    val point = gardenCoordinates(lat, lon)?.let { BagLocation(it.first, it.second) }
    var preview by remember(point) { mutableStateOf<android.graphics.Bitmap?>(null) }
    if (point != null) LocationMapPreview(point, Modifier.fillMaxWidth(), enabled = !busy) { preview = it }
    else Box(Modifier.fillMaxWidth().height(86.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.LocationOn, tr("Геопозиция"), Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
    }
    Text(tr("Поделиться местоположением"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton({
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) locate()
        else launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) tr("Определяю положение…") else tr("Моя геопозиция")) }
    OutlinedTextField(lat, { lat = it.take(24) }, label = { Text(tr("Широта")) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    OutlinedTextField(lon, { lon = it.take(24) }, label = { Text(tr("Долгота")) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    Button({
        val map = preview
        if (point != null && map != null) {
            if (repo.sendLocationMap(ctx, peerId, point, map)) onDismiss()
            else note = tr("Не удалось подготовить карту. Повторите или отправьте точку без карты.")
        }
    }, enabled = point != null && preview != null && !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("Отправить геопозицию с картой")) }
    TextButton({ point?.let { onText(it.message()) } }, enabled = point != null && !busy, modifier = Modifier.fillMaxWidth()) { Text("Отправить без карты") }
}

private val emojiGroups = linkedMapOf(
    "Лица" to listOf("😀","😃","😄","😁","😆","😅","😂","🤣","🙂","🙃","😉","😊","🥰","😍","🤩","😘","😗","☺️","😚","😋","😛","😜","🤪","😝","🤑","🤗","🤭","🤫","🤔","🤐","🤨","😐","😑","😶","😏","😒","🙄","😬","😮","😴","😵","🤯","😎","🥳","😢","😭","😤","😡","🤬","🤢","🤒","🤕","😱"),
    "Жесты" to listOf("👍","👎","👏","🙌","🤝","🙏","🤞","✌️","👌","🤟","👋","💪","✋","🤲","🫶","☝️","👇","👉","👈"),
    "Сердца" to listOf("❤️","🧡","💛","💚","💙","💜","🤍","🖤","🤎","💔","💕","💞","💓","💗","💖","💝","💘","💟"),
    "Природа" to listOf("🐱","🐶","🦊","🐻","🐼","🐰","🐸","🦋","🐝","🐟","🌿","🌱","🍀","🍃","🌷","🌻","🌼","🌸","🌳","🍄","☀️","🌙","⭐","🌈","☁️","❄️","🌊"),
    "Еда" to listOf("🍏","🍎","🍐","🍊","🍋","🍓","🍒","🍇","🍉","🍍","🥑","🍕","🍔","🍟","🍰","🧁","🍫","🍦","☕","🍵","🧃","🥤"),
    "Разное" to listOf("🎉","🎊","🎁","🎂","🎈","🎵","🎧","🎮","⚽","🏆","🚗","🚲","✈️","🏠","📚","📌","💡","✅","❗","❓","💯","✨","🔥","🚀")
)
private fun readList(ctx: Context, key: String) = ctx.getSharedPreferences("garden_picker", Context.MODE_PRIVATE).getString(key, "").orEmpty().split('|').filter { it.isNotBlank() }
private fun writeList(ctx: Context, key: String, list: List<String>) {
    ctx.getSharedPreferences("garden_picker", Context.MODE_PRIVATE).edit().putString(key, list.take(60).joinToString("|")).apply()
}

@Composable
private fun ArtworkTile(art: BagArt, favorite: Boolean, onChoose: () -> Unit, onFavorite: () -> Unit, modifier: Modifier = Modifier,
    localFile: File? = null, animate: Boolean = true,
) {
    val ctx = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, art.key, localFile?.path) {
        value = withContext(Dispatchers.IO) { runCatching {
            if (localFile != null) BoundedImages.decodeFile(localFile.path, 192)?.asImageBitmap()
            else ctx.assets.open("bag_media/${art.key}").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
        }.getOrNull() }
    }
    val animated by produceState<Drawable?>(null, art.key, localFile?.path, animate) {
        value = if (art.gif && animate && Build.VERSION.SDK_INT >= 28) withContext(Dispatchers.IO) {
            runCatching {
                val source = if (localFile != null) ImageDecoder.createSource(localFile) else ImageDecoder.createSource(ctx.assets, "bag_media/${art.key}")
                ImageDecoder.decodeDrawable(source)
            }.getOrNull()
        } else null
    }
    val motion = animated
    Column(modifier.clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .semantics { contentDescription = if (CustomArtKind.fromKey(art.key) == null) tr(art.label) else art.label }
        .combinedClickable(onClick = onChoose, onLongClick = onFavorite).padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            if (motion != null && Build.VERSION.SDK_INT >= 28) {
                AndroidView(factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                    modifier = Modifier.fillMaxSize(), update = { view ->
                        if (view.drawable !== motion) { view.setImageDrawable(motion); (motion as? AnimatedImageDrawable)?.apply { repeatCount = 1; start() } }
                    })
                DisposableEffect(motion) { onDispose { (motion as? AnimatedImageDrawable)?.stop() } }
            } else bitmap?.let { Image(it, if (CustomArtKind.fromKey(art.key) == null) tr(art.label) else art.label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (favorite) Surface(Modifier.align(Alignment.TopEnd).size(14.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Box(contentAlignment = Alignment.Center) { Text("★", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp) }
            }
        }
        Text(if (CustomArtKind.fromKey(art.key) == null) tr(art.label) else art.label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun GardenMediaSheet(
    recentGifs: List<Attachment>, draft: String, onDraftChange: (String) -> Unit, onSendDraft: () -> Unit,
    draftContext: String?, onDismiss: () -> Unit, onEmoji: (String) -> Unit,
    onArt: (String, Boolean) -> Unit, onGifFile: () -> Unit, onRecent: (Attachment) -> Unit,
    onKlipy: ((KlipyReference) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val actions = LocalActions.current
    val owner = LocalRepo.current.myId.orEmpty()
    val customStore = remember(ctx, owner) { CustomMediaStore(ctx, owner) }
    val mediaScope = rememberCoroutineScope()
    var ownArt by remember(customStore) { mutableStateOf<List<CustomBagArt>>(emptyList()) }
    LaunchedEffect(customStore) { ownArt = withContext(Dispatchers.IO) { customStore.list() } }
    var editor by remember { mutableStateOf<CustomArtKind?>(null) }
    var managed by remember { mutableStateOf<CustomBagArt?>(null) }
    var tab by remember { mutableStateOf("emoji") }
    var gifOnline by remember { mutableStateOf(true) }
    var klipyResults by remember { mutableStateOf(false) }
    var filter by remember(tab) { mutableStateOf(if (tab == "emoji") "Лица" else "Коллекция") }
    var query by remember(tab) { mutableStateOf("") }
    var emojiPulse by remember(tab, filter) { mutableStateOf<Pair<String, Int>?>(null) }
    var recent by remember { mutableStateOf(readList(ctx, "recent")) }
    var favorites by remember { mutableStateOf(readList(ctx, "fav")) }
    fun used(key: String) { recent = (listOf(key) + recent.filterNot { it == key }).take(60); writeList(ctx, "recent", recent) }
    fun favorite(key: String) { favorites = if (key in favorites) favorites.filterNot { it == key } else listOf(key) + favorites; writeList(ctx, "fav", favorites) }
    var showLicenses by remember { mutableStateOf(false) }
    if (showLicenses) AlertDialog(
        onDismissRequest = { showLicenses = false }, title = { Text(tr("Лицензии коллекции")) },
        text = { Text(tr("Стикеры: Microsoft Fluent Emoji, © Microsoft Corporation, MIT.\nhttps://github.com/microsoft/fluentui-emoji\n\nGIF: Animated Noto Emoji, © Google LLC, CC BY 4.0. Изображения уменьшены и преобразованы для BAG.\nhttps://googlefonts.github.io/noto-emoji-animation/\nhttps://creativecommons.org/licenses/by/4.0/")) },
        confirmButton = { TextButton({ showLicenses = false }) { Text(tr("Закрыть")) } },
    )
    StablePickerSheet(onDismiss, .78f, interceptBack = tab == "gif" && gifOnline && klipyResults) {
        MediaDraftBar(draft, onDraftChange, onSendDraft, draftContext)
        val heading = tr(mediaTabs.first { it.key == tab }.label)
        SheetHeading(heading, onDismiss) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val kind = CustomArtKind.fromTab(tab)
                TextButton({ if (kind == CustomArtKind.GIF) gifOnline = false; editor = kind }, Modifier.semantics { contentDescription = tr("Создать ⟦1⟧", tr(kind.title)) }) { Text(tr("Создать")) }
                if (tab == "emoji") TextButton(onDismiss) { Text(tr("Готово")) }
            }
        }
        if (tab == "gif" && onKlipy != null) {
            // The online catalog is the GIF tab's initial view. Local GIFs,
            // creator and device picker stay a distinct source, never mixed.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = gifOnline, onClick = { gifOnline = true }, label = { Text("KLIPY") })
                FilterChip(selected = !gifOnline, onClick = { gifOnline = false }, label = { Text(tr("На устройстве")) })
            }
        }
        if (tab == "gif" && gifOnline && onKlipy != null) {
            KlipyGifPanel(Modifier.weight(1f), onSend = onKlipy, onResultsChanged = { klipyResults = it })
        } else {
        PickerSearch(query, { query = it }, if (tab == "emoji") tr("Поиск категории или эмодзи") else tr("Поиск по названию"))
        val categories = listOf("Мои", "Недавние", "Избранное") + if (tab == "emoji") listOf("Живые эмодзи") + emojiGroups.keys.toList() else listOf("Коллекция") + bagArt.filter { it.gif == (tab == "gif") }.map { it.category }.filterNot { it == "Коллекция" }.distinct()
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            categories.forEach { c -> Surface(onClick = { filter = c }, shape = RoundedCornerShape(20.dp),
                color = if (c == filter) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(tr(c), Modifier.padding(horizontal = 14.dp, vertical = 10.dp), fontWeight = if (c == filter) FontWeight.Bold else FontWeight.Medium, style = MaterialTheme.typography.labelMedium)
            } }
        }
        key(tab, filter) {
            if (tab == "emoji" && filter != "Мои") {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Удерживайте элемент, чтобы добавить в избранное."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val all = (emojiGroups.values.flatten() + LiveEmojis).distinct()
                val shown = when {
                    query.isNotBlank() -> (
                        emojiGroups.filter { (k, v) -> (k.contains(query, true) || tr(k).contains(query, true)) || v.any { it.contains(query) } }.values.flatten() +
                            if (tr("Живые эмодзи").contains(query, true) || "Живые эмодзи".contains(query, true)) LiveEmojis else LiveEmojis.filter { it.contains(query) }
                        ).distinct()
                    filter == "Недавние" -> recent.filter { it in all }
                    filter == "Избранное" -> favorites.filter { it in all }
                    filter == "Живые эмодзи" -> LiveEmojis
                    else -> emojiGroups[filter].orEmpty()
                }
                val customEmoji = ownArt.filter { item -> item.kind == CustomArtKind.EMOJI && when {
                    query.isNotBlank() -> item.label.contains(query, true)
                    filter == "Недавние" -> item.key in recent
                    filter == "Избранное" -> item.key in favorites
                    else -> false
                } }
                if (shown.isEmpty() && customEmoji.isEmpty()) Text(tr("Пока пусто."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                val columns = ((LocalConfiguration.current.screenWidthDp - 28) / 47).coerceIn(5, 11)
                shown.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        row.forEach { e ->
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp))
                                .background(if (e in favorites) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                                .combinedClickable(onClick = {
                                    used(e); onEmoji(e)
                                    if (e in LiveEmojis) emojiPulse = e to ((emojiPulse?.second ?: 0) + 1)
                                }, onLongClick = { favorite(e) }), contentAlignment = Alignment.Center) {
                                val pulse = emojiPulse
                                val playToken = pulse?.takeIf { it.first == e }?.second
                                    ?: if (pulse == null && filter == "Живые эмодзи" && e == LiveEmojis.first()) 0 else null
                                if (e in LiveEmojis && playToken != null)
                                    AnimatedEmojiGlyph(e, playToken = playToken)
                                else Text(e, fontSize = 29.sp)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                customEmoji.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        row.forEach { item ->
                            ArtworkTile(item.asArt, item.key in favorites, { used(item.key); onArt(item.key, false) },
                                { managed = item }, Modifier.weight(1f), localFile = customStore.file(item.key), animate = false)
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                }
            } else {
                val own = ownArt.filter { it.kind.key == tab }
                val builtIn = if (tab == "emoji") emptyList() else bagArt.filter { it.gif == (tab == "gif") }
                val art = builtIn + own.map { it.asArt }
                val shown = when {
                    filter == "Мои" -> own.map { it.asArt }.filter { query.isBlank() || it.label.contains(query, true) }
                    query.isNotBlank() -> art.filter { it.label.contains(query, true) || it.category.contains(query, true) || (it in builtIn && tr(it.label).contains(query, true)) || tr(it.category).contains(query, true) }
                    filter == "Недавние" -> recent.mapNotNull { k -> art.find { it.key == k } }
                    filter == "Избранное" -> favorites.mapNotNull { k -> art.find { it.key == k } }
                    filter == "Коллекция" -> builtIn.filterNot { it.category == "BAG классика" }
                    else -> art.filter { it.category == filter }
                }
                // About half the old 108dp linear cell size. Sent media dimensions remain unchanged.
                val cols = (LocalConfiguration.current.screenWidthDp / 56).coerceIn(4, 12)
                val gridState = rememberLazyGridState()
                val animateKeys by remember(gridState, shown) {
                    derivedStateOf {
                        val gifKeys = shown.filter { it.gif }.map { it.key }.toSet()
                        gridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }
                            .filter { it in gifKeys }.take(6).toSet()
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(cols), state = gridState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(if (filter == "Мои") tr("Ваши изображения хранятся на устройстве. Удерживайте элемент для управления.")
                            else tr("Удерживайте элемент, чтобы добавить в избранное."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (tab == "gif") item(span = { GridItemSpan(maxLineSpan) }) {
                        PickerRow(Icons.Outlined.Gif, tr("Выбрать GIF на устройстве"), tr("Анимированное изображение до 100 МБ при совместимых версиях"), onGifFile)
                    }
                    if (filter == "Мои") item(span = { GridItemSpan(maxLineSpan) }) {
                        val kind = CustomArtKind.fromTab(tab)
                        TextButton({ editor = kind }) { Text(tr("＋ Создать ⟦1⟧", tr(kind.title))) }
                    }
                    if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(if (filter == "Мои") tr("Пока нет своих изображений.") else tr("Пока пусто."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(shown, key = { it.key }) { a ->
                        val item = own.firstOrNull { it.key == a.key }
                        ArtworkTile(a, a.key in favorites, { used(a.key); onArt(a.key, a.gif) },
                            { if (item == null) favorite(a.key) else managed = item },
                            localFile = item?.let { customStore.file(it.key) }, animate = a.key in animateKeys)
                    }
                    if (tab == "gif" && filter == "Недавние") {
                        items(recentGifs.filter { it.name.contains(query, true) }.take(12), span = { GridItemSpan(maxLineSpan) }) { att ->
                            PickerRow(Icons.Outlined.Gif, att.name, tr("Недавнее вложение")) { onRecent(att) }
                        }
                    }
                    if (tab != "emoji") item(span = { GridItemSpan(maxLineSpan) }) {
                        TextButton({ showLicenses = true }) { Text(tr("Авторы и лицензии коллекции")) }
                    }
                }
            }
        }
        }
        PickerTabs(mediaTabs, tab, compactMedia = true) {
            if (it == "gif" && tab != "gif") gifOnline = true
            tab = it
        }
    }
    editor?.let { kind ->
        CustomMediaEditor(kind, customStore, onClose = { editor = null }) { item, send ->
            editor = null
            ownArt = listOf(item) + ownArt.filterNot { it.key == item.key }
            filter = "Мои"; query = ""
            if (item.kind == CustomArtKind.GIF) gifOnline = false
            if (send) { used(item.key); onArt(item.key, item.kind == CustomArtKind.GIF) }
        }
    }
    managed?.let { item ->
        AlertDialog(
            onDismissRequest = { managed = null },
            title = { Text(item.label) },
            text = { Column {
                Text(tr("Уже отправленные сообщения не изменятся при удалении из коллекции."))
                TextButton({ favorite(item.key); managed = null }) { Text(if (item.key in favorites) tr("Убрать из избранного") else tr("В избранное")) }
            } },
            confirmButton = {
                TextButton({
                    managed = null
                    mediaScope.launch {
                        val deleted = withContext(Dispatchers.IO) { customStore.delete(item.key) }
                        if (deleted) {
                            ownArt = ownArt.filterNot { it.key == item.key }
                            recent = recent.filterNot { it == item.key }; writeList(ctx, "recent", recent)
                            favorites = favorites.filterNot { it == item.key }; writeList(ctx, "fav", favorites)
                        } else actions.toast(tr("Не удалось удалить изображение"))
                    }
                }) { Text(tr("Удалить"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ managed = null }) { Text(tr("Отмена")) } },
        )
    }
}

/** Same draft as the chat composer; no private draft or separate send path in the tray. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MediaDraftBar(
    draft: String, onDraftChange: (String) -> Unit, onSendDraft: () -> Unit, draftContext: String?,
) {
    val navHeight = mainNavigationBarHeight(mainNavigationChromeHeight().value).dp
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        draftContext?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft, onValueChange = onDraftChange, modifier = Modifier.weight(1f).heightIn(min = navHeight)
                    .testTag("bag-media-draft-input").semantics { testTagsAsResourceId = true },
                placeholder = { Text(tr("Сообщение")) }, maxLines = 3, shape = RoundedCornerShape(28.dp),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
                ),
            )
            FilledIconButton(
                onClick = onSendDraft, enabled = draft.isNotBlank(), modifier = Modifier.size(navHeight)
                    .testTag("bag-media-draft-send").semantics { testTagsAsResourceId = true },
            ) { Icon(Icons.AutoMirrored.Filled.Send, tr("Отправить")) }
        }
    }
}

/** Bundled BAG media: copies an allowlisted small asset to a temporary file. */
internal fun stageBagArt(ctx: Context, key: String, owner: String = ""): File? = runCatching {
    if (CustomArtKind.fromKey(key) != null) return@runCatching CustomMediaStore(ctx, owner).stage(key)
    require(bagArt.any { it.key == key })
    val target = File.createTempFile("bag_art_", if (key.endsWith(".gif")) ".gif" else ".png", ctx.cacheDir)
    try {
        ctx.assets.open("bag_media/$key").use { input -> target.outputStream().use { input.copyTo(it) } }
        target
    } catch (e: Exception) { target.delete(); throw e }
}.getOrNull()
