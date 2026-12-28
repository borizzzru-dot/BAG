@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.bag.messenger.ui.chat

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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
private val attachTabs = listOf(
    PickerTab("gallery", "Галерея", Icons.Outlined.Image),
    PickerTab("file", "Файл", Icons.Outlined.Description),
    PickerTab("location", "Геопозиция", Icons.Outlined.LocationOn),
    PickerTab("article", "Статья", Icons.Outlined.Article),
    PickerTab("contact", "Контакт", Icons.Outlined.Person),
    PickerTab("music", "Музыка", Icons.Outlined.MusicNote),
)
private val mediaTabs = listOf(
    PickerTab("emoji", "Эмодзи", Icons.Outlined.SentimentSatisfied),
    PickerTab("gif", "GIF", Icons.Outlined.Gif),
    PickerTab("sticker", "Стикеры", Icons.Outlined.EmojiEmotions),
)

@Composable
private fun PickerTabs(tabs: List<PickerTab>, selected: String, select: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        tabs.forEach { tab ->
            Surface(
                onClick = { select(tab.key) },
                shape = RoundedCornerShape(30.dp),
                color = if (selected == tab.key) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(tab.icon, null, Modifier.size(18.dp), tint = if (selected == tab.key) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(tab.label, fontWeight = if (selected == tab.key) FontWeight.SemiBold else FontWeight.Normal, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun SheetHeading(title: String, dismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        IconButton(dismiss) { Icon(Icons.Default.Close, "Закрыть панель") }
    }
}

@Composable
private fun PickerSearch(value: String, onChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), singleLine = true,
        placeholder = { Text(placeholder) }, leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { if (value.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Default.Close, "Очистить поиск") } },
        shape = RoundedCornerShape(30.dp))
}

@Composable
private fun PickerRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun LocalThumb(att: Attachment, modifier: Modifier, onClick: () -> Unit) {
    val thumb by produceState<ImageBitmap?>(null, att.path) {
        value = withContext(Dispatchers.IO) { att.path?.let { BoundedImages.decodeFile(it, 320)?.asImageBitmap() } }
    }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        val bitmap = thumb
        if (bitmap != null) Image(bitmap, att.name.ifBlank { "Фото" }, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Outlined.Image, "Открыть фото", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Real local content via Android Photo Picker / SAF; no broad storage permission required. */
@Composable
internal fun GardenAttachmentSheet(
    recent: List<Attachment>, contacts: List<Contact>, onDismiss: () -> Unit,
    onGallery: () -> Unit, onOriginalImage: () -> Unit, onFile: () -> Unit, onMusic: () -> Unit, onPhone: () -> Unit,
    onRecent: (Attachment) -> Unit, onContact: (String) -> Unit, onText: (String) -> Unit,
    onPoll: () -> Unit, onEvent: () -> Unit, onVoice: () -> Unit,
) {
    var tab by remember { mutableStateOf("gallery") }
    var query by remember(tab) { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        SheetHeading("Вложения", onDismiss)
        PickerTabs(attachTabs, tab) { tab = it }
        if (tab !in setOf("location", "article")) PickerSearch(query, { query = it }, when (tab) { "contact" -> "Поиск контактов"; "gallery" -> "Поиск недавних фото"; else -> "Поиск недавних файлов" })
        Column(
            Modifier.fillMaxWidth().heightIn(max = 410.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val selected = recent.filter { a ->
                val matches = when (tab) {
                    "gallery" -> a.kind == "photo"
                    "music" -> a.kind == "music" || a.mime.startsWith("audio/")
                    "file" -> a.kind == "file" && !a.mime.startsWith("audio/")
                    else -> false
                }
                matches && (a.name.contains(query, ignoreCase = true) || query.isBlank())
            }.take(30)
            when (tab) {
                "gallery" -> {
                    PickerRow(Icons.Outlined.Image, "Открыть галерею", "Выбрать фото на устройстве", onGallery)
                    PickerRow(Icons.Outlined.Image, "Галерея без сжатия", "Отправить оригинальный файл до 2 МБ", onOriginalImage)
                    Text("Недавние фото из BAG", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 5.dp))
                    if (selected.isEmpty()) Text(if (query.isBlank()) "Здесь появятся ранее отправленные и полученные фото." else "Ничего не найдено.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    selected.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { att ->
                                LocalThumb(att, Modifier.weight(1f).aspectRatio(1f)) { onRecent(att) }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                "file", "music" -> {
                    val music = tab == "music"
                    PickerRow(if (music) Icons.Outlined.MusicNote else Icons.Outlined.Folder, if (music) "Выбрать музыку" else "Внутреннее хранилище", "Файлы на устройстве и в подключённых хранилищах", if (music) onMusic else onFile)
                    if (!music) PickerRow(Icons.Outlined.Image, "Галерея без сжатия", "Оригинальные изображения до 2 МБ", onOriginalImage)
                    Text(if (music) "Недавние аудиофайлы BAG" else "Недавние файлы BAG", style = MaterialTheme.typography.titleSmall)
                    if (selected.isEmpty()) Text("Нет подходящих недавних файлов.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    selected.forEach { a -> PickerRow(if (music) Icons.Outlined.MusicNote else Icons.Outlined.Description, a.name, "${a.size / 1024} КБ") { onRecent(a) } }
                }
                "contact" -> {
                    PickerRow(Icons.Outlined.Contacts, "Телефонная книга", "Выбрать контакт Android", onPhone)
                    contacts.filter { it.name.contains(query, true) || it.id.contains(query, true) }.sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { c ->
                        Surface(onClick = { onContact(c.id) }, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Avatar(c.name, c.id, 42.dp)
                                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                    Text(c.name, fontWeight = FontWeight.Medium)
                                    Text("@${c.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.Default.ChevronRight, null)
                            }
                        }
                    }
                }
                "location" -> LocationPicker(onText)
                "article" -> ArticlePicker(onText)
            }
            if (tab == "file") {
                PickerRow(Icons.Outlined.Poll, "Создать опрос", "Добавить вопрос и варианты", onPoll)
                PickerRow(Icons.Outlined.Event, "Создать событие", "Дата, время и место", onEvent)
                PickerRow(Icons.Outlined.Mic, "Записать голосовое", "Запись с паузой, отменой и отправкой", onVoice)
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun ArticlePicker(onText: (String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    Text("Статья", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    Text("Отправьте заголовок, текст и, при необходимости, ссылку.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(title, { title = it.take(160) }, label = { Text("Заголовок") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    OutlinedTextField(text, { text = it.take(3400) }, label = { Text("Текст статьи") }, minLines = 3, maxLines = 7, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    OutlinedTextField(link, { link = it.take(400) }, label = { Text("Ссылка (необязательно)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    val article = gardenArticleMessage(title, text, link)
    Button({ article?.let(onText) }, enabled = article != null, modifier = Modifier.fillMaxWidth()) { Text("Отправить статью") }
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
private fun LocationPicker(onText: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var lat by remember { mutableStateOf("") }
    var lon by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("Координаты отправятся только после подтверждения.") }
    fun locate() {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { readLocation(ctx) }.getOrNull() }
            if (result != null) {
                lat = String.format(Locale.US, "%.6f", result.latitude); lon = String.format(Locale.US, "%.6f", result.longitude)
                val age = (System.currentTimeMillis() - result.time).coerceAtLeast(0L) / 1000
                note = "Проверьте точку перед отправкой. Возраст координат: $age сек.; положение может быть приблизительным."
            } else note = "Не удалось определить положение. Введите координаты вручную."
            busy = false
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        if (permissions.values.any { it }) locate() else note = "Доступ к геопозиции не предоставлен. Можно ввести координаты вручную."
    }
    Box(Modifier.fillMaxWidth().height(86.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.LocationOn, "Геопозиция", Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
    }
    Text("Поделиться местоположением", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton({
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) locate()
        else launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Определяю положение…" else "Моя геопозиция") }
    OutlinedTextField(lat, { lat = it.take(24) }, label = { Text("Широта") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    OutlinedTextField(lon, { lon = it.take(24) }, label = { Text("Долгота") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
    val point = gardenCoordinates(lat, lon)
    Button({ point?.let { onText(gardenLocationMessage(it.first, it.second)) } }, enabled = point != null && !busy, modifier = Modifier.fillMaxWidth()) { Text("Отправить геопозицию") }
}

private val emojiGroups = linkedMapOf(
    "Лица" to listOf("😀","😃","😄","😁","😆","😅","😂","🤣","🙂","🙃","😉","😊","🥰","😍","🤩","😘","😗","☺️","😚","😋","😛","😜","🤪","😝","🤑","🤗","🤭","🤫","🤔","🤐","🤨","😐","😑","😶","😏","😒","🙄","😬","😮","😴","😵","🤯","😎","🥳","😢","😭","😤","😡","🤬","🤢","🤒","🤕","😱"),
    "Жесты" to listOf("👍","👎","👏","🙌","🤝","🙏","🤞","✌️","👌","🤟","👋","💪","✋","🤲","🫶","☝️","👇","👉","👈"),
    "Сердца" to listOf("❤️","🧡","💛","💚","💙","💜","🤍","🖤","🤎","💔","💕","💞","💓","💗","💖","💝","💘","💟"),
    "Природа" to listOf("🐱","🐶","🦊","🐻","🐼","🐰","🐸","🦋","🐝","🐟","🌿","🌱","🍀","🍃","🌷","🌻","🌼","🌸","🌳","🍄","☀️","🌙","⭐","🌈","☁️","❄️","🌊"),
    "Еда" to listOf("🍏","🍎","🍐","🍊","🍋","🍓","🍒","🍇","🍉","🍍","🥑","🍕","🍔","🍟","🍰","🧁","🍫","🍦","☕","🍵","🧃","🥤"),
    "Разное" to listOf("🎉","🎊","🎁","🎂","🎈","🎵","🎧","🎮","⚽","🏆","🚗","🚲","✈️","🏠","📚","📌","💡","✅","❗","❓","💯","✨","🔥","🚀")
)
private data class BagArt(val key: String, val label: String, val gif: Boolean)
private val bagArt = listOf(
    BagArt("sticker_cat.png", "Кот", false), BagArt("sticker_leaf.png", "Листик", false), BagArt("sticker_fox.png", "Лиса", false),
    BagArt("sticker_sun.png", "Солнышко", false), BagArt("sticker_flower.png", "Цветок", false), BagArt("sticker_heart.png", "Сердце", false),
    BagArt("gif_cat.gif", "Прыгающий кот", true), BagArt("gif_leaf.gif", "Танцующий лист", true), BagArt("gif_sun.gif", "Сияющее солнце", true),
    BagArt("gif_flower.gif", "Цветок", true),
)
private fun readList(ctx: Context, key: String) = ctx.getSharedPreferences("garden_picker", Context.MODE_PRIVATE).getString(key, "").orEmpty().split('|').filter { it.isNotBlank() }
private fun writeList(ctx: Context, key: String, list: List<String>) {
    ctx.getSharedPreferences("garden_picker", Context.MODE_PRIVATE).edit().putString(key, list.take(60).joinToString("|")).apply()
}

@Composable
private fun ArtworkTile(art: BagArt, favorite: Boolean, onChoose: () -> Unit, onFavorite: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, art.key) {
        value = withContext(Dispatchers.IO) { runCatching { ctx.assets.open("bag_media/${art.key}").use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull() }
    }
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .combinedClickable(onClick = onChoose, onLongClick = onFavorite).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            bitmap?.let { Image(it, art.label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (favorite) Text("★", Modifier.align(Alignment.TopEnd), color = MaterialTheme.colorScheme.primary)
        }
        Text(art.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun GardenMediaSheet(
    recentGifs: List<Attachment>, onDismiss: () -> Unit, onEmoji: (String) -> Unit,
    onArt: (String, Boolean) -> Unit, onGifFile: () -> Unit, onRecent: (Attachment) -> Unit,
) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf("emoji") }
    var filter by remember(tab) { mutableStateOf(if (tab == "emoji") "Лица" else "Коллекция") }
    var query by remember(tab) { mutableStateOf("") }
    var recent by remember { mutableStateOf(readList(ctx, "recent")) }
    var favorites by remember { mutableStateOf(readList(ctx, "fav")) }
    fun used(key: String) { recent = (listOf(key) + recent.filterNot { it == key }).take(60); writeList(ctx, "recent", recent) }
    fun favorite(key: String) { favorites = if (key in favorites) favorites.filterNot { it == key } else listOf(key) + favorites; writeList(ctx, "fav", favorites) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        SheetHeading("Выразите себя", onDismiss)
        PickerTabs(mediaTabs, tab) { tab = it }
        val categories = listOf("Недавние", "Избранное") + if (tab == "emoji") emojiGroups.keys.toList() else listOf("Коллекция")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            categories.forEach { c -> FilterChip(selected = c == filter, onClick = { filter = c }, label = { Text(c) }) }
        }
        PickerSearch(query, { query = it }, if (tab == "emoji") "Поиск категории или эмодзи" else "Поиск по названию")
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Удерживайте элемент, чтобы добавить в избранное.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (tab == "emoji") {
                val all = emojiGroups.values.flatten().distinct()
                val shown = when {
                    query.isNotBlank() -> emojiGroups.filter { (k, v) -> k.contains(query, true) || v.any { it.contains(query) } }.values.flatten().distinct()
                    filter == "Недавние" -> recent.filter { it in all }
                    filter == "Избранное" -> favorites.filter { it in all }
                    else -> emojiGroups[filter].orEmpty()
                }
                if (shown.isEmpty()) Text("Пока пусто.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                shown.chunked(7).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        row.forEach { e ->
                            Box(Modifier.weight(1f).heightIn(min = 46.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (e in favorites) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .combinedClickable(onClick = { used(e); onEmoji(e) }, onLongClick = { favorite(e) }), contentAlignment = Alignment.Center) {
                                Text(e, fontSize = 26.sp)
                            }
                        }
                        repeat(7 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            } else {
                val art = bagArt.filter { it.gif == (tab == "gif") }
                val shown = when {
                    query.isNotBlank() -> art.filter { it.label.contains(query, true) }
                    filter == "Недавние" -> recent.mapNotNull { key -> art.find { it.key == key } }
                    filter == "Избранное" -> favorites.mapNotNull { key -> art.find { it.key == key } }
                    else -> art
                }
                if (tab == "gif") PickerRow(Icons.Outlined.Gif, "Выбрать GIF на устройстве", "Анимированное изображение до 2 МБ", onGifFile)
                if (shown.isEmpty()) Text("Пока пусто.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                shown.chunked(3).forEach { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { a -> ArtworkTile(a, a.key in favorites, { used(a.key); onArt(a.key, a.gif) }, { favorite(a.key) }, Modifier.weight(1f)) }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                } }
                if (tab == "gif" && filter == "Недавние") recentGifs.filter { it.name.contains(query, true) }.take(12).forEach { att ->
                    PickerRow(Icons.Outlined.Gif, att.name, "Недавнее вложение") { onRecent(att) }
                }
            }
        }
        if (tab == "emoji") TextButton(onDismiss, Modifier.align(Alignment.End).padding(end = 16.dp)) { Text("Готово") }
        Spacer(Modifier.navigationBarsPadding())
    }
}

/** Bundled, original BAG media: copies the selected small asset to a temporary file. */
internal fun stageBagArt(ctx: Context, key: String): File? = runCatching {
    require(bagArt.any { it.key == key })
    val target = File.createTempFile("bag_art_", if (key.endsWith(".gif")) ".gif" else ".png", ctx.cacheDir)
    try {
        ctx.assets.open("bag_media/$key").use { input -> target.outputStream().use { input.copyTo(it) } }
        target
    } catch (e: Exception) { target.delete(); throw e }
}.getOrNull()
