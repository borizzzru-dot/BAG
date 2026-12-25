@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.status

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Story
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.EmptyState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.listTime
import app.bag.messenger.ui.theme.BagCyan
import app.bag.messenger.ui.theme.BagLime
import app.bag.messenger.ui.theme.BagMagenta
import app.bag.messenger.ui.theme.BagOrange
import app.bag.messenger.ui.theme.BagViolet

val StoryColors: List<Pair<Color, Color>> = listOf(
    BagViolet to BagMagenta, BagCyan to BagViolet, BagOrange to BagMagenta, BagLime to BagCyan, Color(0xFF1B1035) to BagViolet,
)

@Composable
fun StatusesScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile!!
    val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
    val active = state.stories.filter { it.time >= dayAgo }
    val mine = active.filter { it.authorId == me.id }.sortedBy { it.time }
    val byAuthor = active.filter { it.authorId != me.id }.groupBy { it.authorId }
        .map { (a, l) -> a to l.sortedBy { it.time } }.sortedByDescending { it.second.last().time }

    var composing by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<List<Story>?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text("Статусы", fontWeight = FontWeight.SemiBold) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().clickable { if (mine.isEmpty()) composing = true else viewing = mine }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        Avatar(me.name, me.id, 56.dp)
                        Box(Modifier.align(Alignment.BottomEnd).size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape).clickable { composing = true }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, "Добавить статус", Modifier.size(16.dp), tint = Color.White)
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text("Мой статус", fontWeight = FontWeight.SemiBold)
                        Text(if (mine.isEmpty()) "Добавить статус" else "${mine.size} · ${listTime(mine.last().time)}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
            if (byAuthor.isEmpty()) item { EmptyState("Статусов пока нет", "Здесь появятся статусы ваших контактов", Modifier.padding(top = 24.dp), action = "Добавить статус", onAction = { composing = true }) }
            items(byAuthor, key = { it.first }) { (author, list) ->
                Row(Modifier.fillMaxWidth().clickable { viewing = list }.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.border(3.dp, Brush.sweepGradient(listOf(BagCyan, BagViolet, BagMagenta, BagOrange, BagCyan)), CircleShape).padding(4.dp)) { Avatar(repo.nameOf(author), author, 52.dp) }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(repo.nameOf(author), fontWeight = FontWeight.SemiBold)
                        Text(listTime(list.last().time), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    if (composing) ComposeStory(onDismiss = { composing = false })
    viewing?.let { StoryViewer(it, onClose = { viewing = null }, onReply = { author, text -> repo.sendMessage(author, text); viewing = null; onOpenChat(author) }) }
}

@Composable
internal fun ComposeStory(onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var text by remember { mutableStateOf("") }
    var color by remember { mutableIntStateOf(0) }
    var img by remember { mutableStateOf<String?>(null) }
    val preview = remember(img) { decodeStoryImage(img) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) img = compressStoryImage(ctx, uri)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Новый статус", style = MaterialTheme.typography.titleLarge)
            Box(
                Modifier.fillMaxWidth().height(220.dp).background(if (preview != null) Brush.linearGradient(listOf(Color.Black, Color.Black)) else Brush.linearGradient(StoryColors[color].toList()), androidx.compose.foundation.shape.RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (preview != null) androidx.compose.foundation.Image(preview, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                else Text(text.ifEmpty { "Напишите что-нибудь…" }, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
            }
            OutlinedTextField(text, { text = it.take(200) }, label = { Text(if (preview != null) "Подпись (необязательно)" else "Текст статуса") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (preview == null) StoryColors.forEachIndexed { i, c ->
                    Box(Modifier.size(36.dp).background(Brush.linearGradient(c.toList()), CircleShape).border(if (i == color) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape).clickable { color = i })
                }
                Spacer(Modifier.weight(1f))
                if (preview != null) androidx.compose.material3.TextButton({ img = null }) { Text("Убрать фото") }
                androidx.compose.material3.OutlinedButton({ picker.launch("image/*") }) { Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Фото") }
            }
            Text("Статус увидят ваши контакты. Он исчезнет через 24 часа. Фото сжимается для быстрой отправки.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(enabled = text.isNotBlank() || img != null, onClick = { repo.postStory(text, color, img); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("Опубликовать") }
        }
    }
}

/** Фото-статус: уменьшаем до 1080 по большей стороне и сжимаем JPEG, пока не уложимся в ~110 КБ. */
internal fun compressStoryImage(ctx: android.content.Context, uri: android.net.Uri): String? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    var bm = ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) } ?: return null
    val exifRot = ctx.contentResolver.openInputStream(uri)?.use { runCatching { androidx.exifinterface.media.ExifInterface(it).rotationDegrees }.getOrDefault(0) } ?: 0
    var maxSide = 1080
    var out: ByteArray? = null
    while (out == null) {
        val k = minOf(1f, maxSide.toFloat() / maxOf(bm.width, bm.height))
        val m = android.graphics.Matrix().apply { postScale(k, k); if (exifRot != 0) postRotate(exifRot.toFloat()) }
        val scaled = android.graphics.Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, m, true)
        var q = 80
        while (q >= 45) {
            val bos = java.io.ByteArrayOutputStream(); scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, bos)
            if (bos.size() <= 110_000) { out = bos.toByteArray(); break }
            q -= 10
        }
        if (out == null) { maxSide = (maxSide * 0.8f).toInt(); if (maxSide < 320) return null }
    }
    android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP)
}.getOrNull()

internal fun decodeStoryImage(b64: String?): androidx.compose.ui.graphics.ImageBitmap? {
    if (b64.isNullOrBlank()) return null
    return runCatching {
        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}

/** Свёрнутые истории: до трёх наложенных кружков рядом с заголовком списка чатов. Нажатие разворачивает ленту. */
@Composable
fun StoriesMini(onClick: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
    val active = state.stories.filter { it.time >= dayAgo }
    val ids = buildList {
        if (active.any { it.authorId == me.id }) add(me.id)
        active.filter { it.authorId != me.id }.groupBy { it.authorId }.entries
            .sortedByDescending { e -> e.value.maxOf { it.time } }.forEach { add(it.key) }
    }.take(3)
    if (ids.isEmpty()) return
    val ring = Brush.sweepGradient(listOf(BagCyan, BagViolet, BagMagenta, BagOrange, BagCyan))
    Box(Modifier.padding(end = 10.dp).width((32 + 20 * (ids.size - 1)).dp).height(32.dp).clickable(onClick = onClick)) {
        ids.forEachIndexed { i, id ->
            Box(
                Modifier.offset(x = (20 * i).dp).size(32.dp).background(MaterialTheme.colorScheme.background, CircleShape)
                    .border(2.dp, ring, CircleShape).padding(3.dp),
            ) { Avatar(if (id == me.id) me.name else repo.nameOf(id), id, 26.dp) }
        }
    }
}

/** Лента историй над списком чатов: своя с «+», затем контакты с цветным кольцом. */
@Composable
fun StoriesBar(onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
    val active = state.stories.filter { it.time >= dayAgo }
    val mine = active.filter { it.authorId == me.id }.sortedBy { it.time }
    val others = active.filter { it.authorId != me.id }.groupBy { it.authorId }.map { (a, l) -> a to l.sortedBy { it.time } }.sortedByDescending { it.second.last().time }
    var composing by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<List<Story>?>(null) }
    androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "me") {
            Column(Modifier.width(66.dp).clickable { if (mine.isEmpty()) composing = true else viewing = mine }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Box(Modifier.then(if (mine.isNotEmpty()) Modifier.border(2.5.dp, Brush.sweepGradient(listOf(BagCyan, BagViolet, BagMagenta, BagOrange, BagCyan)), CircleShape).padding(3.dp) else Modifier.padding(3.dp))) { Avatar(me.name, me.id, 54.dp) }
                    Box(Modifier.align(Alignment.BottomEnd).size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape).clickable { composing = true }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Add, "Добавить статус", Modifier.size(15.dp), tint = Color.White)
                    }
                }
                Text(me.name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
        }
        items(others, key = { it.first }) { (author, list) ->
            Column(Modifier.width(66.dp).clickable { viewing = list }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.border(2.5.dp, Brush.sweepGradient(listOf(BagCyan, BagViolet, BagMagenta, BagOrange, BagCyan)), CircleShape).padding(3.dp)) { Avatar(repo.nameOf(author), author, 54.dp) }
                Text(repo.nameOf(author), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (composing) ComposeStory(onDismiss = { composing = false })
    viewing?.let { StoryViewer(it, onClose = { viewing = null }, onReply = { author, text -> repo.sendMessage(author, text); viewing = null; onOpenChat(author) }) }
}

/** Тап справа — дальше, слева — назад, удержание — пауза, ✕ — закрыть. Ответ уходит в личный чат. */
@Composable
internal fun StoryViewer(stories: List<Story>, onClose: () -> Unit, onReply: (String, String) -> Unit) {
    val repo = LocalRepo.current
    var index by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf("") }
    val progress = remember(index) { Animatable(0f) }
    val st = stories[index]
    val mine = st.authorId == repo.myId
    val bmp = remember(st.sid) { decodeStoryImage(st.img) }

    LaunchedEffect(index, paused) {
        if (!paused) {
            progress.animateTo(1f, tween(((1f - progress.value) * 5000).toInt().coerceAtLeast(1), easing = LinearEasing))
            if (index < stories.lastIndex) index++ else onClose()
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize().background(if (bmp != null) Brush.linearGradient(listOf(Color.Black, Color.Black)) else Brush.linearGradient(StoryColors[st.color.coerceIn(0, StoryColors.lastIndex)].toList()))
                .pointerInput(index) {
                    detectTapGestures(
                        onPress = { paused = true; tryAwaitRelease(); paused = false },
                        onTap = { o -> if (o.x < size.width / 3) { if (index > 0) index-- } else if (index < stories.lastIndex) index++ else onClose() },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                androidx.compose.foundation.Image(bmp, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                if (st.text.isNotBlank()) Text(st.text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (mine) 24.dp else 90.dp).background(Color.Black.copy(alpha = 0.45f), androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(12.dp, 8.dp))
            } else Text(st.text, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp))
            Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    stories.forEachIndexed { i, _ ->
                        LinearProgressIndicator(
                            progress = { if (i < index) 1f else if (i == index) progress.value else 0f },
                            modifier = Modifier.weight(1f).height(3.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.3f),
                        )
                    }
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(repo.nameOf(st.authorId), st.authorId, 36.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(if (mine) "Мой статус" else repo.nameOf(st.authorId), color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(listTime(st.time), color = Color.White.copy(alpha = 0.8f))
                    if (mine) IconButton({ repo.deleteStory(st.sid); onClose() }) { Icon(Icons.Default.Delete, "Удалить статус", tint = Color.White) }
                    IconButton(onClose) { Icon(Icons.Default.Close, "Закрыть", tint = Color.White) }
                }
            }
            if (!mine) Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    reply, { reply = it; paused = true }, placeholder = { Text("Ответить…") }, modifier = Modifier.weight(1f),
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Black.copy(alpha = 0.35f), unfocusedContainerColor = Color.Black.copy(alpha = 0.35f),
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedPlaceholderColor = Color.White.copy(alpha = 0.7f), unfocusedPlaceholderColor = Color.White.copy(alpha = 0.7f),
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp), singleLine = true,
                )
                IconButton({ if (reply.isNotBlank()) onReply(st.authorId, "↩ Статус «${st.text.take(40)}»: ${reply.trim()}") }) { Icon(Icons.AutoMirrored.Filled.Send, "Отправить", tint = Color.White) }
            }
        }
    }
}
