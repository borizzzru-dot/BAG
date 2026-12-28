@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.bag.messenger.ui.chats

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MarkChatRead
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import app.bag.messenger.ui.theme.GlassTopAppBar
import app.bag.messenger.ui.theme.glassCard
import app.bag.messenger.ui.theme.glassSource
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import app.bag.messenger.data.Chat
import app.bag.messenger.data.Message
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.EmptyState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.listTime
import app.bag.messenger.ui.contacts.AddContactDialog

@Composable
fun ChatListScreen(
    onOpenChat: (String) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenStatuses: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenCalls: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenQr: () -> Unit,
) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val online by repo.online.collectAsStateWithLifecycle()
    val me = state.profile!!

    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var showNew by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf<String?>(null) }
    var loginTarget by remember { mutableStateOf<app.bag.messenger.data.QrLoginTarget?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    scanned?.let { app.bag.messenger.ui.more.ScannedContactDialog(it, { scanned = null }, onOpenChat) }
    loginTarget?.let { app.bag.messenger.ui.more.QrLoginDialog(it) { loginTarget = null } }

    // истории: свёрнуты в маленькие кружки у заголовка, потянули список вниз — стали большими
    var storiesOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val pullPx = with(LocalDensity.current) { 56.dp.toPx() }
    val pushPx = with(LocalDensity.current) { 36.dp.toPx() }

    var folder by remember { mutableStateOf("all") }   // all, unread, pinned или id своей папки
    var folderEdit by remember { mutableStateOf<String?>(null) }   // "" — создать, иначе id папки для переименования/удаления
    var pickFolder by remember { mutableStateOf(false) }
    if (folder !in listOf("all", "unread", "pinned") && state.folders.none { it.id == folder }) folder = "all"
    val chats = remember(state.chats, state.messages, folder) {
        state.chats.filter { !it.archived && (folder == "all" || (folder == "unread" && it.unread > 0) || (folder == "pinned" && it.pinned) || it.folder == folder) }
            .sortedWith(compareByDescending<Chat> { it.pinned }.thenByDescending { it.lastTime })
    }
    val archivedUnread = state.chats.any { it.archived && it.unread > 0 }
    val hasArchive = state.chats.any { it.archived }

    Scaffold(
        topBar = {
            when {
                selected.isNotEmpty() -> GlassTopAppBar(
                    navigationIcon = { IconButton({ selected = emptySet() }) { Icon(Icons.Default.Close, "Отмена") } },
                    title = { Text("Выбрано: ${selected.size}") },
                    actions = {
                        IconButton({
                            selected.forEach { if (!repo.togglePin(it)) { actions.toast("Можно закрепить не более 5 чатов"); return@forEach } }
                            selected = emptySet()
                        }) { Icon(Icons.Default.PushPin, "Закрепить") }
                        IconButton({ pickFolder = true }) { Icon(Icons.Default.Folder, "В папку") }
                        IconButton({ selected.forEach { repo.setArchived(it, true) }; selected = emptySet() }) { Icon(Icons.Default.Archive, "В архив") }
                        IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, "Удалить") }
                    },
                )
                searching -> GlassTopAppBar(
                    navigationIcon = { IconButton({ searching = false; query = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                    title = {
                        TextField(
                            query, { query = it }, placeholder = { Text("Поиск по чатам и сообщениям") }, singleLine = true,
                            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    actions = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Close, "Очистить") } },
                )
                else -> androidx.compose.material3.TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!storiesOpen) app.bag.messenger.ui.status.StoriesMini { storiesOpen = true }
                            Text("Чаты", fontWeight = FontWeight.SemiBold)
                        }
                    },
                    actions = {
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Меню") }
                            val dark = state.settings.theme == app.bag.messenger.data.ThemeMode.DARK ||
                                (state.settings.theme == app.bag.messenger.data.ThemeMode.SYSTEM && androidx.compose.foundation.isSystemInDarkTheme())
                            androidx.compose.material3.DropdownMenu(menu, { menu = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                @Composable fun entry(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, click: () -> Unit) =
                                    androidx.compose.material3.DropdownMenuItem({ Text(label) }, { menu = false; click() }, leadingIcon = { Icon(icon, null) })
                                entry(if (dark) "Дневной режим" else "Ночной режим", if (dark) Icons.Default.LightMode else Icons.Default.DarkMode) {
                                    repo.updateSettings { it.copy(theme = if (dark) app.bag.messenger.data.ThemeMode.LIGHT else app.bag.messenger.data.ThemeMode.DARK) }
                                }
                                entry("Поиск", Icons.Default.Search) { searching = true }
                                entry("Статусы", Icons.Outlined.CameraAlt, onOpenStatuses)
                                entry("Контакты", Icons.Default.Person, onOpenContacts)
                                entry("Звонки", Icons.Default.Call, onOpenCalls)
                                entry("Избранное", Icons.Default.Bookmark, onOpenFavorites)
                                entry("Мой QR-код", Icons.Default.QrCode2, onOpenQr)
                                entry("Сканировать QR-код", Icons.Default.QrCodeScanner) {
                                    app.bag.messenger.ui.more.startQrScan(ctx, { scanned = it }, { loginTarget = it }) { actions.toast(it) }
                                }
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!searching && selected.isEmpty()) FloatingActionButton({ showNew = true }, Modifier.padding(bottom = app.bag.messenger.ui.theme.LocalBottomInset.current)) { Icon(Icons.Default.Edit, "Новый чат") }
        },
    ) { pad ->
        if (searching && query.isNotBlank()) {
            SearchResults(query, Modifier.padding(pad), onOpenChat)
        } else if (chats.isEmpty() && folder == "all" && !hasArchive) {
            EmptyState(
                "Пока нет чатов", "Начните общение или пригласите друзей", Modifier.padding(pad),
                action = "Написать сообщение", onAction = { showNew = true },
            )
        } else {
            val glassUnder = app.bag.messenger.ui.theme.LocalGlass.current != null
            LazyColumn(
                (if (glassUnder) Modifier else Modifier.padding(pad)).fillMaxSize().glassSource()
                    .pointerInput(Unit) {
                        // следим за пальцем, ничего не перехватывая: тянут вниз у самого верха — истории раскрываются, ведут вверх — сворачиваются
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            var pull = 0f
                            var push = 0f
                            do {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val dy = ev.changes.firstOrNull()?.positionChange()?.y ?: 0f
                                if (dy > 0f) { push = 0f; if (!listState.canScrollBackward) pull += dy else pull = 0f }
                                else if (dy < 0f) { pull = 0f; push -= dy }
                                if (pull > pullPx) { storiesOpen = true; pull = 0f }
                                if (push > pushPx && storiesOpen) { storiesOpen = false; push = 0f }
                            } while (ev.changes.any { it.pressed })
                        }
                    },
                state = listState,
                contentPadding = if (glassUnder) androidx.compose.foundation.layout.PaddingValues(top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + app.bag.messenger.ui.theme.LocalBottomInset.current + 4.dp) else androidx.compose.foundation.layout.PaddingValues(0.dp),
            ) {
                item(key = "stories") {
                    androidx.compose.animation.AnimatedVisibility(
                        storiesOpen,
                        enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
                    ) { app.bag.messenger.ui.status.StoriesBar(onOpenChat) }
                }
                item(key = "folders") {
                    androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                        androidx.compose.foundation.lazy.LazyRow {
                            val all = listOf("all" to "Все", "unread" to "Непрочитанные", "pinned" to "Закреплённые") + state.folders.map { it.id to it.name }
                            items(all.size) { i ->
                                val (key, t) = all[i]
                                Box(Modifier.padding(end = 8.dp)) {
                                    androidx.compose.material3.FilterChip(
                                        selected = folder == key, onClick = { folder = key }, label = { Text(t) },
                                    )
                                    // долгое нажатие на чип папки перехватывает слой поверх чипа
                                    if (i >= 3) Box(Modifier.matchParentSize().combinedClickable(onClick = { folder = key }, onLongClick = { folderEdit = key }))
                                }
                            }
                            item {
                                androidx.compose.material3.AssistChip(onClick = { folderEdit = "" }, label = { Text("＋ Папка") })
                            }
                        }
                    }
                }
                items(chats, key = { it.id }) { chat ->
                    ChatRow(
                        chat, selected = chat.id in selected, selectionMode = selected.isNotEmpty(),
                        online = chat.id in online,
                        onClick = { if (selected.isNotEmpty()) selected = selected.toggle(chat.id) else onOpenChat(chat.id) },
                        onLongClick = { selected = selected.toggle(chat.id) },
                        onArchive = { repo.setArchived(chat.id, true) },
                        onToggleRead = { if (chat.unread > 0) repo.markRead(chat.id) else repo.markUnread(chat.id) },
                    )
                }
                if (hasArchive) item(key = "archive") {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onOpenArchive).padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Archive, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(16.dp))
                        Text("Архив", Modifier.weight(1f))
                        if (archivedUnread) Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                    }
                }
            }
        }
    }

    if (folderEdit != null) FolderDialog(
        editing = state.folders.find { it.id == folderEdit },
        onSave = { name -> val e = folderEdit.orEmpty(); if (e.isEmpty()) repo.createFolder(name)?.let { folder = it } else repo.renameFolder(e, name); folderEdit = null },
        onDelete = { folderEdit?.let { repo.deleteFolder(it) }; folder = "all"; folderEdit = null },
        onDismiss = { folderEdit = null },
    )
    if (pickFolder) androidx.compose.material3.AlertDialog(
        onDismissRequest = { pickFolder = false },
        title = { Text("В папку") },
        text = {
            Column {
                (listOf("" to "Без папки") + state.folders.map { it.id to it.name }).forEach { (id, n) ->
                    Text(n, Modifier.fillMaxWidth().clickable { selected.forEach { repo.setChatFolder(it, id) }; selected = emptySet(); pickFolder = false }.padding(vertical = 12.dp))
                }
                Text("＋ Новая папка…", color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().clickable { pickFolder = false; folderEdit = "" }.padding(vertical = 12.dp))
            }
        },
        confirmButton = {}, dismissButton = { androidx.compose.material3.TextButton({ pickFolder = false }) { Text("Отмена") } },
    )
    if (showNew) NewChatSheet(onDismiss = { showNew = false }, onOpenChat = { showNew = false; onOpenChat(it) }, onOpenContacts = { showNew = false; onOpenContacts() })
    if (confirmDelete) ConfirmDialog("Удалить чаты?", "Переписка будет удалена с этого устройства.", "Удалить",
        onConfirm = { selected.forEach { repo.deleteChat(it) }; selected = emptySet() }, onDismiss = { confirmDelete = false })
}

private fun Set<String>.toggle(id: String) = if (id in this) this - id else this + id

@Composable
fun ChatRow(
    chat: Chat, selected: Boolean = false, selectionMode: Boolean = false, online: Boolean = false,
    onClick: () -> Unit, onLongClick: () -> Unit = {}, onArchive: () -> Unit, onToggleRead: () -> Unit,
    archived: Boolean = false,
) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val typing by repo.typing.collectAsStateWithLifecycle()
    val name = repo.nameOf(chat.id)
    val last = state.messages[chat.id]?.lastOrNull()

    val swipe = if (archived) "archive" else state.settings.swipe
    val three = state.settings.listStyle == "three"
    val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.EndToStart -> when (swipe) {
                "pin" -> { repo.togglePin(chat.id); false }
                "read" -> { onToggleRead(); false }
                else -> { onArchive(); true }
            }
            SwipeToDismissBoxValue.StartToEnd -> { onToggleRead(); false }
            else -> false
        }
    })
    SwipeToDismissBox(
        dismiss,
        enableDismissFromStartToEnd = !selectionMode, enableDismissFromEndToStart = !selectionMode,
        backgroundContent = {
            val end = dismiss.dismissDirection == SwipeToDismissBoxValue.EndToStart
            if (dismiss.dismissDirection != SwipeToDismissBoxValue.Settled) Box(
                Modifier.fillMaxSize().background(if (end) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary).padding(horizontal = 24.dp),
                contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(
                    if (end) when (swipe) {
                        "pin" -> Icons.Default.PushPin
                        "read" -> Icons.Default.MarkChatRead
                        else -> if (archived) Icons.Default.Unarchive else Icons.Default.Archive
                    } else Icons.Default.MarkChatRead,
                    null, tint = Color.White,
                )
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().glassCard(androidx.compose.foundation.shape.RoundedCornerShape(26.dp), selected, if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(name, chat.id, 52.dp, online = online)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, fontWeight = if (chat.unread > 0) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(listTime(chat.lastTime), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val typingNow = chat.id in typing
                    if (!typingNow && chat.draft.isNotBlank()) Text("Черновик: ", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (typingNow) "печатает…" else if (chat.draft.isNotBlank()) chat.draft else last?.let { (if (it.fromMe) "Вы: " else "") + it.preview() } ?: "Нет сообщений",
                        color = if (typingNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (three) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (repo.isMuted(chat)) Icon(Icons.Default.NotificationsOff, null, Modifier.size(16.dp).padding(start = 4.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (chat.pinned) Icon(Icons.Default.PushPin, null, Modifier.size(16.dp).padding(start = 4.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (chat.unread > 0) Badge(Modifier.padding(start = 6.dp)) { Text(chat.unread.toString()) }
                }
            }
        }
    }
}

@Composable
private fun SearchResults(query: String, modifier: Modifier, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val q = query.trim().lowercase()
    val people = state.contacts.filter { it.name.lowercase().contains(q) || it.id.contains(q.removePrefix("@")) }
    val msgs: List<Message> = state.messages.values.flatten().filter { it.preview().lowercase().contains(q) }.sortedByDescending { it.time }.take(50)
    LazyColumn(modifier.fillMaxSize()) {
        if (people.isNotEmpty()) {
            item { Text("Чаты и контакты", Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
            items(people, key = { "p" + it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { onOpenChat(c.id) }.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.name, c.id, 40.dp); Spacer(Modifier.width(12.dp)); Text(c.name)
                }
            }
        }
        if (msgs.isNotEmpty()) {
            item { Text("Сообщения", Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
            items(msgs, key = { "m" + it.id }) { m ->
                Column(Modifier.fillMaxWidth().clickable { onOpenChat(m.chatId) }.padding(16.dp, 8.dp)) {
                    Text(repo.nameOf(m.chatId), fontWeight = FontWeight.SemiBold)
                    Text(m.preview(), maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
        if (people.isEmpty() && msgs.isEmpty()) item {
            Text("Ничего не найдено. Попробуйте изменить запрос.", Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NewChatSheet(onDismiss: () -> Unit, onOpenChat: (String) -> Unit, onOpenContacts: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    var add by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text("Новый чат", Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleLarge)
            Row(Modifier.fillMaxWidth().clickable { add = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PersonAdd, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp)); Text("Добавить по BAG ID")
            }
            Row(Modifier.fillMaxWidth().clickable { group = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Groups, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp)); Text("Создать группу")
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                items(state.contacts.sortedBy { it.name.lowercase() }, key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { repo.addContact(c.id, c.name); onOpenChat(c.id) }.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(c.name, c.id, 40.dp); Spacer(Modifier.width(12.dp)); Text(c.name)
                    }
                }
            }
        }
    }
    if (group) CreateGroupDialog(onDismiss = { group = false }, onCreated = { group = false; onOpenChat(it) })
    if (add) AddContactDialog(onDismiss = { add = false }, onAdded = { add = false; onOpenChat(it) })
}

@Composable
fun ArchiveScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val chats = state.chats.filter { it.archived }.sortedByDescending { it.lastTime }
    Scaffold(topBar = {
        GlassTopAppBar(
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
            title = { Text("Архив") },
            actions = { if (chats.isNotEmpty()) androidx.compose.material3.TextButton({ chats.forEach { repo.setArchived(it.id, false) } }) { Text("Вернуть все") } },
        )
    }) { pad ->
        if (chats.isEmpty()) EmptyState("Архив пуст", "Сюда попадают чаты, которые вы архивируете", Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            items(chats, key = { it.id }) { c ->
                ChatRow(c, onClick = { onOpenChat(c.id) }, onArchive = { repo.setArchived(c.id, false) }, onToggleRead = {}, archived = true)
            }
        }
    }
}

/** Создание группы: название и выбор участников из контактов. */
@Composable
private fun CreateGroupDialog(onDismiss: () -> Unit, onCreated: (String) -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    var title by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая группа") },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(title, { title = it.take(40) }, label = { Text("Название группы") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Участники: ${picked.size}", Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                if (state.contacts.isEmpty()) Text("Сначала добавьте контакты", color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(state.contacts.sortedBy { it.name.lowercase() }, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { picked = if (c.id in picked) picked - c.id else picked + c.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(c.id in picked, { picked = if (c.id in picked) picked - c.id else picked + c.id })
                            Avatar(c.name, c.id, 36.dp); Spacer(Modifier.width(10.dp)); Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = title.isNotBlank() && picked.isNotEmpty(), onClick = {
                val gid = repo.createGroup(title, picked.toList())
                if (gid != null) onCreated(gid) else actions.toast("Не удалось создать группу")
            }) { Text("Создать") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onDismiss) { Text("Отмена") } },
    )
}


@Composable
private fun FolderDialog(editing: app.bag.messenger.data.Folder?, onSave: (String) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(editing?.name.orEmpty()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing == null) "Новая папка" else "Папка") },
        text = { TextField(name, { name = it.take(24) }, singleLine = true, placeholder = { Text("Название") }) },
        confirmButton = { androidx.compose.material3.TextButton({ onSave(name) }, enabled = name.isNotBlank()) { Text("Сохранить") } },
        dismissButton = {
            Row {
                if (editing != null) androidx.compose.material3.TextButton(onDelete) { Text("Удалить папку", color = MaterialTheme.colorScheme.error) }
                androidx.compose.material3.TextButton(onDismiss) { Text("Отмена") }
            }
        },
    )
}
