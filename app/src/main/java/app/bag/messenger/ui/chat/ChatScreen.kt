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
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Poll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import app.bag.messenger.data.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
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
    var attach by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val webrtc = state.settings.webrtcCalls
    val scale = state.settings.textScale
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }

    DisposableEffect(peerId) {
        repo.openChatId = peerId
        onDispose { if (repo.openChatId == peerId) repo.openChatId = null }
    }
    LaunchedEffect(peerId, msgs.size) { repo.markRead(peerId); Notifier.cancelChat(ctx, peerId) }

    fun sendAsync(job: () -> Boolean) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { job() }
            if (!ok) actions.toast("Не удалось отправить: файл больше 2 МБ или недоступен")
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { attach = false; sendAsync { repo.sendPhoto(peerId, uri) } }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { attach = false; sendAsync { repo.sendFile(peerId, uri, "file") } }
    }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { attach = false; sendAsync { repo.sendFile(peerId, uri, "music") } }
    }
    val shown = if (searching && query.isNotBlank()) msgs.filter { (it.preview() + " " + it.text).contains(query.trim(), ignoreCase = true) } else msgs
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
                    if (!self && webrtc) {
                        IconButton({ actions.startCall(peerId, false) }) { Icon(Icons.Default.Call, "Звонок") }
                        IconButton({ actions.startCall(peerId, true) }) { Icon(Icons.Default.Videocam, "Видеозвонок") }
                    }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Меню") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(
                                { Text("Уведомления") },
                                { menu = false; dialog = "notify" },
                                leadingIcon = { Icon(if (repo.isMuted(chat)) Icons.Default.NotificationsOff else Icons.Default.Notifications, null) },
                            )
                            DropdownMenuItem({ Text("Поиск") }, { menu = false; searching = true }, leadingIcon = { Icon(Icons.Default.Search, null) })
                            DropdownMenuItem({ Text("Очистить историю") }, { menu = false; confirm = "clear" })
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
                if (attach) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ attach = false }, Modifier.size(40.dp)) { Icon(Icons.Default.Close, "Закрыть", Modifier.size(20.dp)) }
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                            AttachItem(Icons.Outlined.Image, "Фото") { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            AttachItem(Icons.Outlined.Description, "Файл") { filePicker.launch(arrayOf("*/*")) }
                            AttachItem(Icons.Outlined.Poll, "Опрос") { attach = false; dialog = "poll" }
                            AttachItem(Icons.Outlined.Person, "Контакт") { attach = false; dialog = "contact" }
                            AttachItem(Icons.Outlined.MusicNote, "Музыка") { musicPicker.launch(arrayOf("audio/*")) }
                        }
                    }
                } else Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                    IconButton({ attach = true }) { Icon(Icons.Outlined.AttachFile, "Прикрепить") }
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
                    Bubble(m, scale, state.contacts.any { it.id == peerId || it.id == contactIdOf(m) }, onReply = { reply = m }, onRetry = { repo.retry(m) }, onDelete = { repo.deleteMessage(peerId, m.id) },
                        onVote = { opt -> repo.vote(peerId, m.id, opt) }, onAddContact = { id, n -> repo.addContact(id, n); actions.toast("Контакт добавлен") })
                }
            }
        }
    }

    when (dialog) {
        "notify" -> NotifyDialog(
            current = when {
                chat?.muted == true -> "off"
                (chat?.muteUntil ?: 0L) > System.currentTimeMillis() -> "3h"
                chat?.silent == true -> "silent"
                else -> "on"
            },
            onPick = { repo.setChatNotify(peerId, it); dialog = null }, onDismiss = { dialog = null },
        )
        "poll" -> PollDialog(onDismiss = { dialog = null }, onCreate = { q, o -> repo.sendPoll(peerId, q, o); dialog = null })
        "contact" -> ContactPickDialog(
            contacts = state.contacts.filter { it.id != peerId }.map { it.id to it.name },
            onDismiss = { dialog = null }, onPick = { repo.sendContact(peerId, it); dialog = null },
        )
    }

    confirm?.let { c ->
        if (c == "clear") ConfirmDialog("Очистить переписку?", "Все сообщения будут удалены с этого устройства.", "Очистить", { repo.clearChat(peerId) }, { confirm = null })
        else ConfirmDialog("Удалить чат?", "Чат и переписка будут удалены с этого устройства.", "Удалить", { repo.deleteChat(peerId); onBack() }, { confirm = null })
    }
}

private fun contactIdOf(m: Message): String? {
    val a = m.att ?: return null
    if (a.kind != "contact") return null
    return runCatching { JSONObject(a.extra.orEmpty()).optString("id") }.getOrNull()
}

@Composable
private fun AttachItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(38.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text(label, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NotifyDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val items = listOf("on" to "Включить звук", "silent" to "Выключить звук", "3h" to "Отключить на 3 часа", "off" to "Отключить уведомления")
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Уведомления") },
        text = {
            Column {
                items.forEach { (k, label) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(k) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(current == k, { onPick(k) })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun PollDialog(onDismiss: () -> Unit, onCreate: (String, List<String>) -> Unit) {
    var q by remember { mutableStateOf("") }
    val opts = remember { mutableStateListOf("", "") }
    val ok = q.isNotBlank() && opts.count { it.isNotBlank() } >= 2
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Новый опрос") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(q, { q = it.take(120) }, label = { Text("Вопрос") }, modifier = Modifier.fillMaxWidth())
                opts.forEachIndexed { i, v ->
                    OutlinedTextField(v, { opts[i] = it.take(60) }, label = { Text("Вариант ${i + 1}") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (opts.size < 6) TextButton({ opts.add("") }) { Text("Добавить вариант") }
            }
        },
        confirmButton = { TextButton({ onCreate(q.trim(), opts.filter { it.isNotBlank() }) }, enabled = ok) { Text("Отправить") } },
        dismissButton = { TextButton(onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun ContactPickDialog(contacts: List<Pair<String, String>>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Отправить контакт") },
        text = {
            if (contacts.isEmpty()) Text("В списке контактов пока никого нет")
            else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(contacts) { (id, name) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(id) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(name, id, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column { Text(name, fontWeight = FontWeight.Medium); Text("@$id", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Закрыть") } },
    )
}

private fun sizeText(b: Long): String = when {
    b >= 1_000_000 -> "%.1f МБ".format(b / 1_000_000.0)
    b >= 1000 -> "${b / 1000} КБ"
    else -> "$b Б"
}

private fun openAttachment(ctx: android.content.Context, a: Attachment, toast: (String) -> Unit) {
    val f = a.path?.let { java.io.File(it) }?.takeIf { it.exists() }
    if (f == null) { toast("Файл недоступен"); return }
    runCatching {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, a.mime.ifBlank { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { toast("Нет приложения для открытия файла") }
}

@Composable
private fun AttachmentContent(m: Message, a: Attachment, inContacts: Boolean, onVote: (Int) -> Unit, onAddContact: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val actions = LocalActions.current
    val repo = LocalRepo.current
    when (a.kind) {
        "photo" -> {
            val bmp = remember(a.path) {
                a.path?.let { p -> runCatching { BitmapFactory.decodeFile(p, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() }.getOrNull() }
            }
            if (bmp != null) Image(
                bmp, "Фото", Modifier.width(240.dp).heightIn(max = 320.dp).clip(RoundedCornerShape(12.dp)).clickable { openAttachment(ctx, a, actions.toast) },
                contentScale = ContentScale.Crop,
            ) else Text("Фото недоступно", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        "file", "music" -> Row(Modifier.clickable { openAttachment(ctx, a, actions.toast) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (a.kind == "music") Icons.Outlined.MusicNote else Icons.Outlined.Description, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            Column(Modifier.padding(start = 10.dp).widthIn(max = 200.dp)) {
                Text(a.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(if (a.path == null || java.io.File(a.path).exists()) sizeText(a.size) else "файл удалён", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        "contact" -> {
            val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull()
            val id = o?.optString("id").orEmpty()
            val name = o?.optString("name").orEmpty().ifBlank { id }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, id, 44.dp)
                Column(Modifier.padding(start = 10.dp)) {
                    Text(name, fontWeight = FontWeight.Medium)
                    Text("@$id", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (id.isNotEmpty() && id != repo.myId) {
                if (inContacts) Text("Уже в контактах", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                else TextButton({ onAddContact(id, name) }, contentPadding = PaddingValues(0.dp)) { Text("Добавить в контакты") }
            }
        }
        "poll" -> {
            val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull()
            val opts = o?.optJSONArray("opts")?.let { arr -> List(arr.length()) { arr.getString(it) } }.orEmpty()
            val votes = o?.optJSONObject("votes")
            val mine = votes?.optInt(repo.myId.orEmpty(), -1) ?: -1
            val total = votes?.length() ?: 0
            Column(Modifier.widthIn(min = 220.dp)) {
                Text(o?.optString("q").orEmpty(), fontWeight = FontWeight.SemiBold)
                opts.forEachIndexed { i, label ->
                    val count = votes?.keys()?.asSequence()?.count { votes.optInt(it, -1) == i } ?: 0
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onVote(i) }.padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(mine == i, { onVote(i) }, Modifier.size(32.dp))
                            Text(label, Modifier.weight(1f))
                            Text("$count", style = MaterialTheme.typography.labelMedium)
                        }
                        LinearProgressIndicator(progress = { if (total == 0) 0f else count / total.toFloat() }, Modifier.fillMaxWidth().padding(start = 32.dp))
                    }
                }
                Text("Голосов: $total", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun Bubble(
    m: Message, scale: Float, inContacts: Boolean,
    onReply: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit,
    onVote: (Int) -> Unit, onAddContact: (String, String) -> Unit,
) {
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
                m.att?.let { a -> AttachmentContent(m, a, inContacts, onVote, onAddContact) }
                if (m.text.isNotBlank()) {
                    val st = MaterialTheme.typography.bodyLarge
                    Text(m.text, style = st.copy(fontSize = st.fontSize * scale, lineHeight = st.lineHeight * scale), modifier = Modifier.padding(top = if (m.att != null) 4.dp else 0.dp))
                }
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
                DropdownMenuItem({ Text("Копировать") }, { menu = false; clip.setText(AnnotatedString(m.text.ifBlank { m.preview() })) })
                DropdownMenuItem({ Text("Удалить", color = MaterialTheme.colorScheme.error) }, { menu = false; onDelete() })
            }
        }
    }
}
