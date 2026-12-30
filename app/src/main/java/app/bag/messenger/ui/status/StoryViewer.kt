@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.bag.messenger.ui.status

import app.bag.messenger.i18n.tr

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.os.SystemClock
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import app.bag.messenger.data.Story
import app.bag.messenger.data.StoryComment
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.listTime

/** Реакции, которые можно выбрать удержанием сердечка. */
internal val StoryEmoji = listOf("❤", "👍", "🔥", "😂", "😮", "😢")

private val HeartRed = Color(0xFFFF4D6D)
private data class LoadedStoryImage(val bitmap: androidx.compose.ui.graphics.ImageBitmap?, val loading: Boolean)


/**
 * Просмотр статусов. Тап справа/слева — дальше/назад, удержание — пауза, свайп вниз — закрыть,
 * свайп влево/вправо — другой автор. После последнего статуса автора открывается следующий.
 * Внизу: ответ сообщением, пересылка, реакция; комментарии; для своих — просмотры.
 */
@Composable
internal fun StoryViewer(groups: List<List<Story>>, startGroup: Int, onClose: () -> Unit, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val state by repo.state.collectAsStateWithLifecycle()
    val deck = remember(groups) { StoryDeck(groups.mapNotNull { it.firstOrNull()?.authorId }) }
    val initial = remember(groups, startGroup) {
        groups.drop(startGroup.coerceAtLeast(0)).firstOrNull { it.isNotEmpty() }?.firstOrNull()?.cursor()
    }
    var cursor by remember(initial) { mutableStateOf(initial) }
    var closing by remember { mutableStateOf(false) }
    val close: () -> Unit = { if (!closing) { closing = true; onClose() } }
    val now by rememberStoryClock()
    val live = remember(state.stories, state.storyHidden, state.profile?.id, now) {
        activeStories(state.stories, now).filter { it.authorId == state.profile?.id || it.authorId !in state.storyHidden }
    }
    val selection = cursor?.let { deck.resolve(it, live) }
    LaunchedEffect(selection?.story?.sid, selection?.story?.authorId) {
        if (selection == null) close() else cursor = selection.story.cursor()
    }
    if (closing || selection == null) return
    val stories = selection.cards
    val index = selection.index
    val st = selection.story
    val mine = st.authorId == repo.myId
    val storyKey = st.authorId to st.sid
    var pressed by remember(storyKey) { mutableStateOf(false) }
    var paused by remember(storyKey) { mutableStateOf(false) }
    var sheet by remember(storyKey) { mutableStateOf<String?>(null) }
    var menu by remember(storyKey) { mutableStateOf(false) }
    var emojiMenu by remember(storyKey) { mutableStateOf(false) }
    var replyFocus by remember(storyKey) { mutableStateOf(false) }
    var reply by remember(storyKey) { mutableStateOf("") }
    var confirmDelete by remember(storyKey) { mutableStateOf(false) }
    val image by key(storyKey, st.img) {
        produceState(LoadedStoryImage(null, st.img != null)) {
            val loaded = withContext(Dispatchers.IO) { decodeStoryImage(st.img) }
            value = LoadedStoryImage(loaded, false)
        }
    }
    val bmp = image.bitmap
    val progress = remember(storyKey) { mutableFloatStateOf(0f) }
    val commentCount = state.storyComments.count { it.sid == st.sid }
    val stat = state.storyStats[st.sid]
    val myReact = state.storyMyReact[st.sid]
    val pendingStory = mine && state.pendingOps.any { it.type == "status" && it.targetId == st.sid }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val hold = pressed || paused || !foreground || image.loading || sheet != null || menu || emojiMenu || replyFocus || confirmDelete
    val latestLive by rememberUpdatedState(live)
    fun nm(id: String): String = if (id == repo.myId) state.profile?.name.orEmpty() else repo.nameOf(id)
    fun navigate(to: StoryCursor?) {
        if (to != null) {
            focus.clearFocus()
            cursor = to
        }
    }
    fun next() {
        val next = deck.next(st.cursor(), latestLive)
        if (next == null) close() else navigate(next)
    }
    fun prev() = navigate(deck.previous(st.cursor(), latestLive))
    fun swipe(direction: Int) {
        val to = deck.switchAuthor(st.cursor(), direction, latestLive)
        if (to != null) navigate(to) else if (direction > 0) close()
    }
    val latestNext by rememberUpdatedState<() -> Unit>({ next() })
    val latestPrev by rememberUpdatedState<() -> Unit>({ prev() })
    val latestSwipe by rememberUpdatedState<(Int) -> Unit>({ swipe(it) })
    val latestClose by rememberUpdatedState(close)

    LaunchedEffect(storyKey, foreground, image.loading) {
        if (foreground && !image.loading) repo.markStorySeen(st)
    }
    LaunchedEffect(storyKey, hold) {
        if (!hold) {
            // Playback is a real-time media clock, not an Android UI animation.
            // Turning system animations off (accessibility settings) must not skip stories.
            val total = storyDurationMs(st.text)
            val startProgress = progress.floatValue
            val start = SystemClock.elapsedRealtime()
            while (progress.floatValue < 1f) {
                val elapsed = SystemClock.elapsedRealtime() - start
                progress.floatValue = (startProgress + elapsed.toFloat() / total).coerceIn(0f, 1f)
                if (progress.floatValue < 1f) delay(50)
            }
            next()
        }
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier.fillMaxSize()
                .background(if (st.img != null) Brush.linearGradient(listOf(Color.Black, Color(0xFF18171D))) else Brush.linearGradient(StoryColors[st.color.coerceIn(0, StoryColors.lastIndex)].toList()))
                .statusBarsPadding().navigationBarsPadding().imePadding()
        ) {
            // ---- шапка: полоски прогресса, автор, источник репоста, меню ----
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    stories.forEachIndexed { i, _ ->
                        LinearProgressIndicator(
                            progress = { if (i < index) 1f else if (i == index) progress.floatValue else 0f },
                            modifier = Modifier.weight(1f).height(3.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.3f),
                        )
                    }
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.clip(CircleShape).clickable(enabled = !mine) { onOpenChat(st.authorId) }) { Avatar(nm(st.authorId), st.authorId, 40.dp) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (mine) tr("Мой статус") else nm(st.authorId), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val src = st.repostFrom
                            if (src != null) {
                                Icon(Icons.Default.Repeat, null, Modifier.size(15.dp), tint = Color.White.copy(alpha = 0.85f))
                                Spacer(Modifier.width(4.dp))
                                Text(nm(src) + " · " + listTime(st.repostTime), color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            } else Text((if (pendingStory) tr("Ожидает отправки") else listTime(st.time)) + " · ${index + 1}/${stories.size}", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconButton({ paused = !paused }) { Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, if (paused) tr("Продолжить просмотр") else tr("Пауза"), tint = Color.White) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Меню"), tint = Color.White) }
                        DropdownMenu(menu, { menu = false }) {
                            if (st.text.isNotBlank()) DropdownMenuItem({ Text(tr("Читать текст полностью")) }, { menu = false; sheet = "text" })
                            if (st.text.isNotBlank()) DropdownMenuItem({ Text(tr("Копировать текст")) }, { menu = false; clip.setText(AnnotatedString(st.text)); actions.toast(tr("Текст скопирован")) }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) })
                            if (st.img != null) DropdownMenuItem({ Text(tr("Сохранить фото")) }, {
                                menu = false
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { repo.storyPhotoBytes(st)?.let { savePhotoToGallery(ctx, it) } ?: false }
                                    actions.toast(if (ok) tr("Фото сохранено в галерею") else tr("Не удалось сохранить фото"))
                                }
                            }, leadingIcon = { Icon(Icons.Default.Download, null) })
                            DropdownMenuItem({ Text(tr("Переслать…")) }, { menu = false; sheet = "share" }, leadingIcon = { Icon(Icons.Default.Share, null) })
                            if (!mine) {
                                DropdownMenuItem({ Text(tr("Опубликовать у себя")) }, { menu = false; scope.launch { val ok = repo.repostStory(st); actions.toast(if (ok) tr("Статус добавлен в ваши истории") else tr("Не удалось опубликовать: проверьте лимит и аудиторию")) } }, leadingIcon = { Icon(Icons.Default.Repeat, null) })
                                DropdownMenuItem({ Text(tr("Открыть чат")) }, { menu = false; onOpenChat(st.authorId) }, leadingIcon = { Icon(Icons.Outlined.ChatBubbleOutline, null) })
                                DropdownMenuItem({ Text(tr("Скрыть статусы контакта")) }, {
                                    menu = false; repo.hideStoryAuthor(st.authorId, true)
                                    actions.toast(tr("Статусы скрыты. Вернуть их можно в разделе «Статусы»")); next()
                                }, leadingIcon = { Icon(Icons.Default.VisibilityOff, null) })
                            } else DropdownMenuItem({ Text(tr("Удалить статус"), color = MaterialTheme.colorScheme.error) }, { menu = false; confirmDelete = true },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) })
                        }
                    }
                    IconButton(close) { Icon(Icons.Default.Close, tr("Закрыть истории"), tint = Color.White) }
                }
            }

            // Gesture surface is separate from the header/reply controls. Hold never triggers
            // a tap on release; swipes switch authors instead of accidentally skipping a card.
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth().semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(tr("Предыдущая история")) { latestPrev(); true },
                        CustomAccessibilityAction(tr("Следующая история")) { latestNext(); true },
                        CustomAccessibilityAction(tr("Следующий автор")) { latestSwipe(1); true }
                    )
                }.pointerInput(storyKey) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val start = down.position
                        var last = down.position
                        var endTime = down.uptimeMillis
                        var cancelled = false
                        pressed = true
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } > 1) cancelled = true
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null) { cancelled = true; break }
                                last = change.position
                                endTime = change.uptimeMillis
                                if (change.isConsumed) cancelled = true
                                if (!change.pressed) { change.consume(); break }
                                if ((last - start).getDistance() > viewConfiguration.touchSlop) change.consume()
                            }
                        } finally { pressed = false }
                        if (!cancelled) {
                            val dx = last.x - start.x
                            val dy = last.y - start.y
                            val horizontal = maxOf(56.dp.toPx(), viewConfiguration.touchSlop * 2)
                            val vertical = maxOf(80.dp.toPx(), viewConfiguration.touchSlop * 2)
                            when {
                                abs(dx) >= horizontal && abs(dx) > abs(dy) -> latestSwipe(if (dx < 0) 1 else -1)
                                dy >= vertical && abs(dy) > abs(dx) -> latestClose()
                                (last - start).getDistance() <= viewConfiguration.touchSlop && endTime - down.uptimeMillis < 350 ->
                                    if (start.x < size.width / 3f) latestPrev() else latestNext()
                            }
                        }
                    }
                },
                contentAlignment = Alignment.Center
            ) {
                when {
                    image.loading -> CircularProgressIndicator(color = Color.White)
                    bmp != null -> Image(bmp, tr("Фото истории"), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else -> {
                        val font = storyTextSize(st.text.length, maxHeight.value, maxWidth.value)
                        Text(st.text.ifBlank { tr("Не удалось загрузить фото") }, color = Color.White, fontSize = font.sp,
                            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
                    }
                }
            }

            // ---- низ: подпись, источник репоста, комментарии, ответ / просмотры ----
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (st.img != null && st.text.isNotBlank()) Text(
                    st.text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp)).clickable { sheet = "text" }.padding(12.dp, 8.dp),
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
                        Text(if (commentCount == 0) tr("Комментарии") else tr("Комментарии · ⟦1⟧", commentCount), color = Color.White, fontSize = 14.sp)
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
                    IconButton({ sheet = "share" }) { Icon(Icons.Default.Share, tr("Переслать"), tint = Color.White) }
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    TextField(
                        reply, { reply = it.take(500) }, placeholder = { Text(tr("Ответить сообщением…")) },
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
                        repo.replyToStory(st, reply); reply = ""; focus.clearFocus(); actions.toast(tr("Ответ отправлен в чат"))
                    }) { Icon(Icons.AutoMirrored.Filled.Send, tr("Отправить"), tint = Color.White) }
                    else {
                        IconButton({ sheet = "share" }) { Icon(Icons.Default.Share, tr("Переслать"), tint = Color.White) }
                        Box {
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).combinedClickable(
                                    onClick = { repo.reactStory(st, if (myReact == null) "❤" else "") },
                                    onLongClick = { emojiMenu = true },
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (myReact == null) Icon(Icons.Default.FavoriteBorder, tr("Реакция"), tint = Color.White)
                                else if (myReact == "❤") Icon(Icons.Default.Favorite, tr("Убрать реакцию"), tint = HeartRed)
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

    if (confirmDelete) app.bag.messenger.ui.common.ConfirmDialog(
        tr("Удалить историю?"), tr("Она исчезнет из вашей ленты и лент пользователей после синхронизации."),
        tr("Удалить"), { repo.deleteStory(st.sid) }, { confirmDelete = false }
    )

    when (sheet) {
        "text" -> AlertDialog(onDismissRequest = { sheet = null }, title = { Text(tr("Текст истории")) },
            text = { Text(st.text, Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ sheet = null }) { Text(tr("Закрыть")) } })
        "comments" -> CommentsSheet(st) { sheet = null }
        "views" -> ViewsSheet(st) { sheet = null }
        "share" -> ShareSheet(st, { sheet = null }) { sheet = null; actions.toast(tr("Статус отправлен")) }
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
            Text(if (list.isEmpty()) tr("Комментарии") else tr("Комментарии · ⟦1⟧", list.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(tr("Их видят автор статуса и все, кто смотрит этот статус."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            HorizontalDivider(Modifier.padding(top = 8.dp))
            if (list.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(tr("Комментариев пока нет. Напишите первым."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(vertical = 8.dp)) {
                items(list, key = { it.cid }) { c -> CommentRow(c, canDelete = c.from == me || st.authorId == me) { repo.deleteStoryComment(c) } }
            }
            HorizontalDivider()
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it.take(300) }, placeholder = { Text(tr("Комментарий…")) }, modifier = Modifier.weight(1f), maxLines = 3)
                IconButton({ repo.commentStory(st, text); text = "" }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, tr("Отправить комментарий")) }
            }
        }
    }
}

@Composable
private fun CommentRow(c: StoryComment, canDelete: Boolean, onDelete: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val mine = c.from == repo.myId
    val name = if (mine) tr("Вы") else repo.nameOf(c.from)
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
        if (canDelete) IconButton(onDelete, Modifier.size(32.dp)) { Icon(Icons.Default.Delete, tr("Удалить комментарий"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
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
            Text(tr("Просмотры · ⟦1⟧", views.size) + if (likes > 0) "   ❤ $likes" else "", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(tr("В списке только те, у кого включена отправка отметок о просмотре."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            HorizontalDivider(Modifier.padding(top = 8.dp))
            if (views.isEmpty()) Text(tr("Пока никто не смотрел"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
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
    val targets = (state.chats.map { it.id } + state.contacts.map { it.id }).distinct().filterNot { it in state.departedGroups }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(tr("Переслать в…"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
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
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BAG")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return@runCatching false
    var success = false
    try {
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return@runCatching false
        if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        success = true
        true
    } finally {
        if (!success) runCatching { ctx.contentResolver.delete(uri, null, null) }
    }
}.getOrDefault(false)
