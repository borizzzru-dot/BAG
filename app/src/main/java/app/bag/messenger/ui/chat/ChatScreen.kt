@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.bag.messenger.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.Notifier
import app.bag.messenger.data.Message
import app.bag.messenger.data.MsgStatus
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.EmptyState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.dayLabel
import app.bag.messenger.ui.common.dayOf
import app.bag.messenger.ui.common.timeText
import kotlin.math.roundToInt

private val EMOJI = ("😀😃😄😁😆😅😂🤣😊😇🙂😉😍🥰😘😋😎🤩🥳😏😒😞😔😢😭😤😡🤯😱😨🤔🤗🤫😴🙄😬🤝👍👎👏🙌🙏💪👋✌️🤞👌❤️🧡💛💚💙💜🖤💔🔥✨⭐🎉🎁☕🍕🍔🍰🍻🌹🌞🌙⚡🚀💯✅❌❓❗")
    .let { s -> val out = mutableListOf<String>(); val it = s.codePoints().toArray(); var i = 0
        while (i < it.size) { val sb = StringBuilder().appendCodePoint(it[i]); i++
            while (i < it.size && (it[i] == 0xFE0F || it[i] == 0x200D)) { sb.appendCodePoint(it[i]); i++ }
            out.add(sb.toString()) }
        out }

@Composable
fun ChatScreen(peerId: String, onBack: () -> Unit, onOpenProfile: (String) -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val online by repo.online.collectAsStateWithLifecycle()
    val typing by repo.typing.collectAsStateWithLifecycle()
    val self = peerId == repo.myId
    val name = repo.nameOf(peerId)
    val msgs = state.messages[peerId].orEmpty()
    val chat = state.chats.find { it.id == peerId }

    var text by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf<Message?>(null) }
    var emoji by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }

    DisposableEffect(peerId) {
        repo.openChatId = peerId
        onDispose { if (repo.openChatId == peerId) repo.openChatId = null }
    }
    LaunchedEffect(peerId, msgs.size) { repo.markRead(peerId); Notifier.cancelChat(ctx, peerId) }

    val shown = if (searching && query.isNotBlank()) msgs.filter { it.text.contains(query.trim(), ignoreCase = true) } else msgs
    val rev = shown.asReversed()
    val listState = rememberLazyListState()
    LaunchedEffect(msgs.size) { if (!searching) listState.animateScrollToItem(0) }

    Scaffold(
        topBar = {
            if (searching) TopAppBar(
                navigationIcon = { IconButton({ searching = false; query = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                title = {
                    TextField(query, { query = it }, singleLine = true, placeholder = { Text("Поиск в чате") },
                        colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent), modifier = Modifier.fillMaxWidth())
                },
            ) else TopAppBar(
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                title = {
                    Row(Modifier.clickable { if (!self) onOpenProfile(peerId) }, verticalAlignment = Alignment.CenterVertically) {
                        Avatar(name, peerId, 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            if (!self) Text(
                                when { peerId in typing -> "печатает…"; peerId in online -> "в сети"; else -> "не в сети" },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (peerId in typing || peerId in online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (!self) {
                        IconButton({ actions.startCall(peerId, false) }) { Icon(Icons.Default.Call, "Звонок") }
                        IconButton({ actions.startCall(peerId, true) }) { Icon(Icons.Default.Videocam, "Видеозвонок") }
                    }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Меню") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Поиск по чату") }, { menu = false; searching = true })
                            DropdownMenuItem({ Text(if (chat?.muted == true) "Включить уведомления" else "Без звука") }, { menu = false; repo.toggleMute(peerId) })
                            DropdownMenuItem({ Text("Очистить переписку") }, { menu = false; confirm = "clear" })
                            DropdownMenuItem({ Text("Удалить чат", color = MaterialTheme.colorScheme.error) }, { menu = false; confirm = "delete" })
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.imePadding().navigationBarsPadding().background(MaterialTheme.colorScheme.surface)) {
                reply?.let { r ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(3.dp).height(32.dp).background(MaterialTheme.colorScheme.primary))
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(if (r.fromMe) "Вы" else name, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                            Text(r.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ reply = null }) { Icon(Icons.Default.Close, "Отменить ответ") }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                    IconButton({ emoji = !emoji }) { Icon(if (emoji) Icons.Outlined.Keyboard else Icons.Outlined.EmojiEmotions, "Эмодзи") }
                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.weight(1f)) {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            if (text.isEmpty()) Text("Сообщение", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            BasicTextField(
                                text, { text = it.take(4000); if (it.isNotEmpty()) repo.sendTyping(peerId) },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                                maxLines = 6, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    FilledIconButton(
                        onClick = { repo.sendMessage(peerId, text, reply?.text); text = ""; reply = null },
                        enabled = text.isNotBlank(), modifier = Modifier.size(48.dp),
                    ) { Icon(Icons.AutoMirrored.Filled.Send, "Отправить") }
                }
                if (emoji) LazyVerticalGrid(GridCells.Fixed(8), Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 8.dp)) {
                    items(EMOJI) { e -> Text(e, fontSize = 26.sp, modifier = Modifier.clickable { text += e }.padding(6.dp)) }
                }
            }
        },
    ) { pad ->
        if (msgs.isEmpty()) EmptyState("Напишите первое сообщение", if (self) "Сохраняйте здесь заметки и ссылки" else "Здесь появится ваша переписка с $name", Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState, reverseLayout = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            itemsIndexed(rev, key = { _, m -> m.id }) { i, m ->
                val older = rev.getOrNull(i + 1)
                val newer = rev.getOrNull(i - 1)
                Column(Modifier.fillMaxWidth()) {
                    if (older == null || dayOf(older.time) != dayOf(m.time)) {
                        Text(dayLabel(m.time), Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(if (older != null && older.fromMe != m.fromMe) 8.dp else 2.dp))
                    Bubble(m, onReply = { reply = m }, onRetry = { repo.retry(m) }, onDelete = { repo.deleteMessage(peerId, m.id) })
                }
            }
        }
    }

    confirm?.let { c ->
        if (c == "clear") ConfirmDialog("Очистить переписку?", "Все сообщения будут удалены с этого устройства.", "Очистить", { repo.clearChat(peerId) }, { confirm = null })
        else ConfirmDialog("Удалить чат?", "Чат и переписка будут удалены с этого устройства.", "Удалить", { repo.deleteChat(peerId); onBack() }, { confirm = null })
    }
}

@Composable
private fun Bubble(m: Message, onReply: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit) {
    val clip = LocalClipboardManager.current
    val density = LocalDensity.current
    var menu by remember { mutableStateOf(false) }
    var dx by remember { mutableFloatStateOf(0f) }
    val threshold = with(density) { 72.dp.toPx() }
    val mine = m.fromMe
    val bg = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val shape = RoundedCornerShape(18.dp, 18.dp, if (mine) 4.dp else 18.dp, if (mine) 18.dp else 4.dp)

    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) androidx.compose.foundation.layout.Arrangement.End else androidx.compose.foundation.layout.Arrangement.Start) {
        Box(
            Modifier.offset { IntOffset(dx.roundToInt(), 0) }
                .pointerInput(m.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = { if (dx > threshold) onReply(); dx = 0f },
                        onDragCancel = { dx = 0f },
                    ) { _, d -> dx = (dx + d).coerceIn(0f, threshold * 1.4f) }
                }
        ) {
            Column(
                Modifier.widthIn(max = 300.dp).background(if (m.status == MsgStatus.FAILED) MaterialTheme.colorScheme.errorContainer else bg, shape)
                    .combinedClickable(onClick = { if (m.status == MsgStatus.FAILED) menu = true }, onLongClick = { menu = true })
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                m.replyText?.let {
                    Row(Modifier.padding(bottom = 4.dp)) {
                        Box(Modifier.width(3.dp).height(28.dp).background(MaterialTheme.colorScheme.primary))
                        Text(it, Modifier.padding(start = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(m.text, style = MaterialTheme.typography.bodyLarge)
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    Text(timeText(m.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (mine) {
                        Spacer(Modifier.width(4.dp))
                        val (icon, tint) = when (m.status) {
                            MsgStatus.SENDING -> Icons.Default.Schedule to MaterialTheme.colorScheme.onSurfaceVariant
                            MsgStatus.SENT -> Icons.Default.Done to MaterialTheme.colorScheme.onSurfaceVariant
                            MsgStatus.DELIVERED -> Icons.Default.DoneAll to MaterialTheme.colorScheme.primary
                            MsgStatus.FAILED -> Icons.Default.ErrorOutline to MaterialTheme.colorScheme.error
                        }
                        Icon(icon, null, Modifier.size(14.dp), tint = tint)
                    }
                }
            }
            DropdownMenu(menu, { menu = false }) {
                if (m.status == MsgStatus.FAILED) DropdownMenuItem({ Text("Повторить отправку") }, { menu = false; onRetry() })
                else DropdownMenuItem({ Text("Ответить") }, { menu = false; onReply() })
                DropdownMenuItem({ Text("Копировать") }, { menu = false; clip.setText(AnnotatedString(m.text)) })
                DropdownMenuItem({ Text("Удалить", color = MaterialTheme.colorScheme.error) }, { menu = false; onDelete() })
            }
        }
    }
}
