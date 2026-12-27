@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.bag.messenger.ui.status

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Story
import app.bag.messenger.data.StoryComment
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.listTime

/** Реакции, которые можно выбрать удержанием сердечка. */
internal val StoryEmoji = listOf("❤", "👍", "🔥", "😂", "😮", "😢")

private val HeartRed = Color(0xFFFF4D6D)

/** Длительность показа одного статуса: короткий текст — 5 секунд, длинный — дольше. */
internal fun storyDurationMs(text: String): Int = (4000 + text.length * 45).coerceIn(5000, 12000)

/**
 * Просмотр статусов. Тап справа/слева — дальше/назад, удержание — пауза, свайп вниз — закрыть,
 * свайп влево/вправо — другой автор. После последнего статуса автора открывается следующий.
 * Внизу: ответ сообщением, пересылка, реакция; комментарии; для своих — просмотры.
 */
@Composable
internal fun StoryViewer(groups: List<List<Story>>, startGroup: Int, onClose: () -> Unit, onOpenChat: (String) -> Unit) {
    if (groups.isEmpty() || groups.any { it.isEmpty() }) { LaunchedEffect(Unit) { onClose() }; return }
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val state by repo.state.collectAsStateWithLifecycle()
    var gi by remember { mutableIntStateOf(startGroup.coerceIn(0, groups.lastIndex)) }
    var index by remember { mutableIntStateOf(0) }
    var pressed by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }   // comments | views | share
    var menu by remember { mutableStateOf(false) }
    var emojiMenu by remember { mutableStateOf(false) }
    var replyFocus by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf("") }

    val stories = groups[gi.coerceIn(0, groups.lastIndex)]
    val st = stories[index.coerceIn(0, stories.lastIndex)]
    val mine = st.authorId == repo.myId
    val bmp = remember(st.sid) { decodeStoryImage(st.img) }
    val progress = remember(gi, index) { Animatable(0f) }
    val commentCount = state.storyComments.count { it.sid == st.sid }
    val stat = state.storyStats[st.sid]
    val myReact = state.storyMyReact[st.sid]
    val hold = pressed || sheet != null || menu || emojiMenu || replyFocus
    fun nm(id: String): String = if (id == repo.myId) state.profile?.name.orEmpty() else repo.nameOf(id)

    fun next() { if (index < stories.lastIndex) index++ else if (gi < groups.lastIndex) { gi++; index = 0 } else onClose() }
    fun prev() { if (index > 0) index-- else if (gi > 0) { gi--; index = groups[gi].lastIndex } }

    LaunchedEffect(st.sid) { repo.markStorySeen(st) }
    LaunchedEffect(gi, index, hold) {
        if (!hold) {
            val total = storyDurationMs(st.text)
            progress.animateTo(1f, tween(((1f - progress.value) * total).toInt().coerceAtLeast(1), easing = LinearEasing))
            next()
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize()
                .background(if (bmp != null) Brush.linearGradient(listOf(Color.Black, Color.Black)) else Brush.linearGradient(StoryColors[st.color.coerceIn(0, StoryColors.lastIndex)].toList()))
                .pointerInput(gi, index) {
                    detectTapGestures(
                        onPress = { pressed = true; tryAwaitRelease(); pressed = false },
                        onTap = { o -> if (o.x < size.width / 3) prev() else next() },
                    )
                }
                .pointerInput(Unit) {
                    var dy = 0f
                    detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = { if (dy > 200f) onClose() }, onDragCancel = { dy = 0f }, onVerticalDrag = { _, d -> dy += d })
                }
                .pointerInput(gi) {
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dx = 0f },
                        onDragEnd = { if (dx < -120f && gi < groups.lastIndex) { gi++; index = 0 } else if (dx > 120f && gi > 0) { gi--; index = 0 } },
                        onDragCancel = { dx = 0f },
                        onHorizontalDrag = { _, d -> dx += d },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text(st.text, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp))

            // ---- шапка: полоски прогресса, автор, источник репоста, меню ----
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
                    Box(Modifier.clip(CircleShape).clickable(enabled = !mine) { onOpenChat(st.authorId) }) { Avatar(nm(st.authorId), st.authorId, 40.dp) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (mine) "Мой статус" else nm(st.authorId), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val src = st.repostFrom
                            if (src != null) {
                                Icon(Icons.Default.Repeat, null, Modifier.size(15.dp), tint = Color.White.copy(alpha = 0.85f))
                                Spacer(Modifier.width(4.dp))
                                Text(nm(src) + " · " + listTime(st.repostTime), color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            } else Text(listTime(st.time), color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                        }
                    }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Меню", tint = Color.White) }
                        DropdownMenu(menu, { menu = false }) {
                            if (st.text.isNotBlank()) DropdownMenuItem({ Text("Копировать текст") }, { menu = false; clip.setText(AnnotatedString(st.text)); actions.toast("Текст скопирован") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) })
                            if (st.img != null) DropdownMenuItem({ Text("Сохранить фото") }, {
                                menu = false
                                val ok = repo.storyPhotoBytes(st)?.let { savePhotoToGallery(ctx, it) } ?: false
                                actions.toast(if (ok) "Фото сохранено в галерею" else "Не удалось сохранить фото")
                            }, leadingIcon = { Icon(Icons.Default.Download, null) })
                            DropdownMenuItem({ Text("Переслать…") }, { menu = false; sheet = "share" }, leadingIcon = { Icon(Icons.Default.Share, null) })
                            if (!mine) {
                                DropdownMenuItem({ Text("Опубликовать у себя") }, { menu = false; repo.repostStory(st); actions.toast("Статус опубликован у вас") }, leadingIcon = { Icon(Icons.Default.Repeat, null) })
                                DropdownMenuItem({ Text("Открыть чат") }, { menu = false; onOpenChat(st.authorId) }, leadingIcon = { Icon(Icons.Outlined.ChatBubbleOutline, null) })
                                DropdownMenuItem({ Text("Скрыть статусы контакта") }, {
                                    menu = false; repo.hideStoryAuthor(st.authorId, true)
                                    actions.toast("Статусы скрыты. Вернуть их можно в разделе «Статусы»"); onClose()
                                }, leadingIcon = { Icon(Icons.Default.VisibilityOff, null) })
                            } else DropdownMenuItem({ Text("Удалить статус", color = MaterialTheme.colorScheme.error) }, { menu = false; repo.deleteStory(st.sid); onClose() },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) })
                        }
                    }
                }
            }

            // ---- низ: подпись, источник репоста, комментарии, ответ / просмотры ----
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (bmp != null && st.text.isNotBlank()) Text(
                    st.text, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp)).padding(12.dp, 8.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    st.repostFrom?.let { src ->
                        StoryPill({ onOpenChat(src) }) {
                            Icon(Icons.Default.Repeat, null, Modifier.size(16.dp), tint = Color.White)
                            Spacer(Modifier.width(6.dp))
                            Text(nm(src), color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    StoryPill({ sheet = "comments" }) {
                        Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(16.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(if (commentCount == 0) "Комментарии" else "Комментарии · $commentCount", color = Color.White, fontSize = 14.sp)
                    }
                }
                if (mine) Row(verticalAlignment = Alignment.CenterVertically) {
                    StoryPill({ sheet = "views" }) {
                        Icon(Icons.Default.Visibility, null, Modifier.size(16.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text((stat?.views?.size ?: 0).toString(), color = Color.White, fontSize = 14.sp)
                        val likes = stat?.reacts?.size ?: 0
                        if (likes > 0) {
                            Spacer(Modifier.width(12.dp))
                            Icon(Icons.Default.Favorite, null, Modifier.size(16.dp), tint = HeartRed)
                            Spacer(Modifier.width(6.dp))
                            Text(likes.toString(), color = Color.White, fontSize = 14.sp)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton({ sheet = "share" }) { Icon(Icons.Default.Share, "Переслать", tint = Color.White) }
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    TextField(
                        reply, { reply = it.take(500) }, placeholder = { Text("Ответить сообщением…") },
                        modifier = Modifier.weight(1f).onFocusChanged { replyFocus = it.isFocused },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Black.copy(alpha = 0.4f), unfocusedContainerColor = Color.Black.copy(alpha = 0.4f),
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedPlaceholderColor = Color.White.copy(alpha = 0.7f), unfocusedPlaceholderColor = Color.White.copy(alpha = 0.7f),
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = Color.White,
                        ),
                        shape = RoundedCornerShape(26.dp), singleLine = true,
                    )
                    if (reply.isNotBlank()) IconButton({
                        repo.replyToStory(st, reply); reply = ""; focus.clearFocus(); actions.toast("Ответ отправлен в чат")
                    }) { Icon(Icons.AutoMirrored.Filled.Send, "Отправить", tint = Color.White) }
                    else {
                        IconButton({ sheet = "share" }) { Icon(Icons.Default.Share, "Переслать", tint = Color.White) }
                        Box {
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).combinedClickable(
                                    onClick = { repo.reactStory(st, if (myReact == null) "❤" else "") },
                                    onLongClick = { emojiMenu = true },
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (myReact == null) Icon(Icons.Default.FavoriteBorder, "Реакция", tint = Color.White)
                                else if (myReact == "❤") Icon(Icons.Default.Favorite, "Убрать реакцию", tint = HeartRed)
                                else Text(myReact, fontSize = 24.sp)
                            }
                            DropdownMenu(emojiMenu, { emojiMenu = false }) {
                                Row(Modifier.padding(horizontal = 6.dp)) {
                                    StoryEmoji.forEach { e ->
                                        Text(e, fontSize = 26.sp, modifier = Modifier.clip(CircleShape).clickable { emojiMenu = false; repo.reactStory(st, e) }.padding(8.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    when (sheet) {
        "comments" -> CommentsSheet(st) { sheet = null }
        "views" -> ViewsSheet(st) { sheet = null }
        "share" -> ShareSheet(st, { sheet = null }) { sheet = null; actions.toast("Статус отправлен") }
    }
}

@Composable
private fun StoryPill(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

/** Комментарии под статусом: видят автор и все, кто смотрит статус; удалить можно свой, автор статуса — любой. */
@Composable
private fun CommentsSheet(st: Story, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val list = state.storyComments.filter { it.sid == st.sid }.sortedBy { it.time }
    val me = repo.myId
    var text by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(list.size) { if (list.isNotEmpty()) listState.animateScrollToItem(list.lastIndex) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).navigationBarsPadding().imePadding()) {
            Text(if (list.isEmpty()) "Комментарии" else "Комментарии · ${list.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text("Их видят автор статуса и все, кто смотрит этот статус.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            HorizontalDivider(Modifier.padding(top = 8.dp))
            if (list.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Комментариев пока нет. Напишите первым.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(vertical = 8.dp)) {
                items(list, key = { it.cid }) { c -> CommentRow(c, canDelete = c.from == me || st.authorId == me) { repo.deleteStoryComment(c) } }
            }
            HorizontalDivider()
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it.take(300) }, placeholder = { Text("Комментарий…") }, modifier = Modifier.weight(1f), maxLines = 3)
                IconButton({ repo.commentStory(st, text); text = "" }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Отправить комментарий") }
            }
        }
    }
}

@Composable
private fun CommentRow(c: StoryComment, canDelete: Boolean, onDelete: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val mine = c.from == repo.myId
    val name = if (mine) "Вы" else repo.nameOf(c.from)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Avatar(if (mine) state.profile?.name.orEmpty() else name, c.from, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(8.dp))
                Text(listTime(c.time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(c.text)
        }
        if (canDelete) IconButton(onDelete, Modifier.size(32.dp)) { Icon(Icons.Default.Delete, "Удалить комментарий", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Кто смотрел мой статус и кто поставил реакцию. */
@Composable
private fun ViewsSheet(st: Story, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val stat = state.storyStats[st.sid]
    val views = stat?.views.orEmpty().entries.sortedByDescending { it.value }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).navigationBarsPadding()) {
            val likes = stat?.reacts?.size ?: 0
            Text("Просмотры · ${views.size}" + if (likes > 0) "   ❤ $likes" else "", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text("В списке только те, у кого включена отправка отметок о просмотре.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            HorizontalDivider(Modifier.padding(top = 8.dp))
            if (views.isEmpty()) Text("Пока никто не смотрел", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
            else LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
                items(views, key = { it.key }) { e ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(repo.nameOf(e.key), e.key, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(repo.nameOf(e.key), fontWeight = FontWeight.SemiBold)
                            Text(listTime(e.value), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        stat?.reacts?.get(e.key)?.let { Text(it, fontSize = 22.sp) }
                    }
                }
            }
        }
    }
}

/** Выбор чата, куда переслать статус (фото и подпись уйдут сообщением «Переслано от …»). */
@Composable
private fun ShareSheet(st: Story, onDismiss: () -> Unit, onSent: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val targets = (state.chats.map { it.id } + state.contacts.map { it.id }).distinct()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Переслать в…", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyColumn(Modifier.heightIn(max = 440.dp).navigationBarsPadding()) {
            items(targets, key = { it }) { id ->
                Row(Modifier.fillMaxWidth().clickable { repo.shareStory(id, st); onSent() }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(repo.nameOf(id), id, 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(repo.nameOf(id))
                }
            }
        }
    }
}

/** Сохраняет JPEG в галерею (Pictures/BAG). На Android 8–9 без разрешения на запись вернёт false. */
internal fun savePhotoToGallery(ctx: Context, bytes: ByteArray): Boolean = runCatching {
    val v = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "BAG_status_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BAG")
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return@runCatching false
    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
}.getOrDefault(false)
