@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.bag.messenger.ui.chats

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected as selectedSemantics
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
import app.bag.messenger.ui.theme.LocalGlass
import androidx.compose.ui.semantics.Role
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import app.bag.messenger.ui.common.TileAvatar
import app.bag.messenger.ui.common.ActionTile
import app.bag.messenger.ui.common.CompactEmptyTile
import app.bag.messenger.ui.common.TileSectionTitle
import app.bag.messenger.ui.common.bagTile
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

    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var showNew by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var selectionMenu by remember { mutableStateOf(false) }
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
        containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            when {
                selected.isNotEmpty() -> GlassTopAppBar(
                    compact = true,
                    navigationIcon = { IconButton({ selected = emptySet() }) { Icon(Icons.Default.Close, tr("Отмена")) } },
                    title = { Text(tr("Выбрано: ⟦1⟧", selected.size), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    actions = {
                        IconButton({
                            selected.forEach { if (!repo.togglePin(it)) { actions.toast(tr("Можно закрепить не более 5 чатов")); return@forEach } }
                            selected = emptySet()
                        }) { Icon(Icons.Default.PushPin, tr("Закрепить")) }
                        Box {
                            IconButton({ selectionMenu = true }) { Icon(Icons.Default.MoreVert, tr("Действия с выбранными чатами")) }
                            androidx.compose.material3.DropdownMenu(selectionMenu, { selectionMenu = false }) {
                                androidx.compose.material3.DropdownMenuItem({ Text(tr("В папку")) }, { selectionMenu = false; pickFolder = true },
                                    leadingIcon = { Icon(Icons.Default.Folder, null) })
                                androidx.compose.material3.DropdownMenuItem({ Text(tr("В архив")) }, {
                                    selected.forEach { repo.setArchived(it, true) }; selected = emptySet(); selectionMenu = false
                                }, leadingIcon = { Icon(Icons.Default.Archive, null) })
                                androidx.compose.material3.DropdownMenuItem({ Text(tr("Удалить"), color = MaterialTheme.colorScheme.error) }, {
                                    selectionMenu = false; confirmDelete = true
                                }, leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) })
                            }
                        }
                    },
                )
                searching -> GlassTopAppBar(
                    compact = true,
                    navigationIcon = { IconButton({ searching = false; query = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } },
                    title = {
                        TextField(
                            query, { query = it }, placeholder = { Text(tr("Поиск")) }, singleLine = true,
                            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    actions = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Close, tr("Очистить")) } },
                )
                else -> GlassTopAppBar(
                    compact = true,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!storiesOpen) app.bag.messenger.ui.status.StoriesMini { storiesOpen = true }
                            Text(tr("Чаты"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    actions = {
                        IconButton({ searching = true }) { Icon(Icons.Default.Search, tr("Поиск")) }
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Меню")) }
                            val dark = state.settings.theme == app.bag.messenger.data.ThemeMode.DARK ||
                                (state.settings.theme == app.bag.messenger.data.ThemeMode.SYSTEM && androidx.compose.foundation.isSystemInDarkTheme())
                            androidx.compose.material3.DropdownMenu(menu, { menu = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                @Composable fun entry(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, click: () -> Unit) =
                                    androidx.compose.material3.DropdownMenuItem({ Text(label) }, { menu = false; click() }, leadingIcon = { Icon(icon, null) })
                                entry(if (dark) tr("Дневной режим") else tr("Ночной режим"), if (dark) Icons.Default.LightMode else Icons.Default.DarkMode) {
                                    repo.updateSettings { it.copy(theme = if (dark) app.bag.messenger.data.ThemeMode.LIGHT else app.bag.messenger.data.ThemeMode.DARK) }
                                }
                                entry(tr("Поиск"), Icons.Default.Search) { searching = true }
                                entry(tr("Статусы"), Icons.Outlined.CameraAlt, onOpenStatuses)
                                entry(tr("Контакты"), Icons.Default.Person, onOpenContacts)
                                entry(tr("Звонки"), Icons.Default.Call, onOpenCalls)
                                entry(tr("Избранное"), Icons.Default.Bookmark, onOpenFavorites)
                                entry(tr("Мой QR-код"), Icons.Default.QrCode2, onOpenQr)
                                entry(tr("Сканировать QR-код"), Icons.Default.QrCodeScanner) {
                                    app.bag.messenger.ui.more.startQrScan(ctx, { scanned = it }, { loginTarget = it }) { actions.toast(it) }
                                }
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!searching && selected.isEmpty()) Box(
                Modifier.padding(bottom = app.bag.messenger.ui.theme.LocalBottomInset.current).size(60.dp)
                    .bagTile(selected = true, hero = true, shape = RoundedCornerShape(22.dp))
                    .clickable(role = Role.Button) { showNew = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Edit, tr("Новый чат"), Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary) }
        },
    ) { pad ->
        if (searching && query.isNotBlank()) {
            SearchResults(query, Modifier.padding(pad).padding(bottom = app.bag.messenger.ui.theme.LocalBottomInset.current), onOpenChat)
        } else {
            LazyColumn(
                Modifier.padding(pad).padding(bottom = app.bag.messenger.ui.theme.LocalBottomInset.current)
                    .fillMaxSize().clipToBounds().glassSource()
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
                contentPadding = PaddingValues(top = 8.dp, bottom = if (selected.isEmpty() && !searching) 92.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item(key = "stories") {
                    androidx.compose.animation.AnimatedVisibility(
                        storiesOpen,
                        enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
                    ) { app.bag.messenger.ui.status.StoriesBar(onOpenChat) }
                }
                item(key = "folders") {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val all = listOf("all" to tr("Все"), "unread" to tr("Непрочитанные"), "pinned" to tr("Закреплённые")) + state.folders.map { it.id to it.name }
                            items(all.size, key = { all[it].first }) { i ->
                                val (key, label) = all[i]
                                val active = folder == key
                                Box(
                                    Modifier.bagTile(selected = active, shape = RoundedCornerShape(24.dp))
                                        .semantics { selectedSemantics = active }
                                        .combinedClickable(onClick = { folder = key }, onLongClick = if (i >= 3) ({ folderEdit = key }) else null)
                                        .defaultMinSize(minHeight = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(label, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                }
                            }
                            item(key = "new-folder") {
                                Box(Modifier.bagTile(shape = RoundedCornerShape(24.dp)).clickable { folderEdit = "" }
                                    .defaultMinSize(minHeight = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center) {
                                    Text(tr("＋ Папка"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        if (chats.isNotEmpty()) TileSectionTitle(if (folder == "all") tr("Переписка") else tr("Чаты · ⟦1⟧", chats.size), Modifier.padding(top = 8.dp))
                    }
                }
                if (chats.isEmpty()) item(key = "empty-chats") {
                    CompactEmptyTile(
                        if (folder == "all") tr("Пока нет чатов") else tr("В этой папке пока пусто"),
                        if (folder == "all") tr("Начните общение или пригласите друзей") else tr("Добавьте сюда чаты или выберите другую папку."),
                        Modifier.padding(horizontal = 12.dp),
                        action = {
                            if (folder == "all") androidx.compose.material3.Button({ showNew = true }) { Text(tr("Написать сообщение")) }
                            else androidx.compose.material3.OutlinedButton({ folder = "all" }) { Text(tr("Открыть все чаты")) }
                        },
                    )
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
                    ActionTile(
                        Icons.Default.Archive, tr("Архив"),
                        if (archivedUnread) tr("Есть непрочитанные сообщения") else tr("Архивированные чаты"),
                        Modifier.padding(horizontal = 12.dp), onClick = onOpenArchive,
                    )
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
        title = { Text(tr("В папку")) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                (listOf("" to tr("Без папки")) + state.folders.map { it.id to it.name }).forEach { (id, n) ->
                    Text(n, Modifier.fillMaxWidth().clickable { selected.forEach { repo.setChatFolder(it, id) }; selected = emptySet(); pickFolder = false }.defaultMinSize(minHeight = 48.dp).padding(vertical = 12.dp))
                }
                Text(tr("＋ Новая папка…"), color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().clickable { pickFolder = false; folderEdit = "" }.padding(vertical = 12.dp))
            }
        },
        confirmButton = {}, dismissButton = { androidx.compose.material3.TextButton({ pickFolder = false }) { Text(tr("Отмена")) } },
    )
    if (showNew) NewChatSheet(onDismiss = { showNew = false }, onOpenChat = { showNew = false; onOpenChat(it) }, onOpenContacts = { showNew = false; onOpenContacts() })
    if (confirmDelete) ConfirmDialog(tr("Удалить чаты?"), tr("Переписка будет удалена с этого устройства."), tr("Удалить"),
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
    val rowShape = androidx.compose.ui.graphics.RectangleShape
    Column {
    SwipeToDismissBox(
        dismiss,
        modifier = Modifier.fillMaxWidth().clip(rowShape),
        enableDismissFromStartToEnd = !selectionMode, enableDismissFromEndToStart = !selectionMode,
        backgroundContent = {
            val end = dismiss.dismissDirection == SwipeToDismissBoxValue.EndToStart
            if (dismiss.dismissDirection != SwipeToDismissBoxValue.Settled) Box(
                Modifier.fillMaxSize().background(if (end) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(
                    if (end) when (swipe) {
                        "pin" -> Icons.Default.PushPin
                        "read" -> Icons.Default.MarkChatRead
                        else -> if (archived) Icons.Default.Unarchive else Icons.Default.Archive
                    } else Icons.Default.MarkChatRead,
                    if (end) when (swipe) { "pin" -> tr("Закрепить"); "read" -> tr("Прочитать"); else -> if (archived) tr("Вернуть из архива") else tr("В архив") } else tr("Отметить прочитанным"),
                    tint = if (end) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        },
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().background(
                when {
                    selected -> MaterialTheme.colorScheme.primary.copy(alpha = .14f)
                    dismiss.dismissDirection != SwipeToDismissBoxValue.Settled -> MaterialTheme.colorScheme.surface
                    else -> Color.Transparent
                }
            )
                .semantics { selectedSemantics = selected }
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .defaultMinSize(minHeight = 72.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            val compact = maxWidth < 290.dp || LocalDensity.current.fontScale > 1.25f
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TileAvatar(name, chat.id, if (compact) 46.dp else 54.dp, online = online)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = if (chat.unread > 0) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (!compact) Text(listTime(chat.lastTime), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val typingNow = chat.id in typing
                    val preview = when {
                        typingNow -> tr("печатает…")
                        chat.draft.isNotBlank() -> tr("Черновик: ⟦1⟧", chat.draft)
                        else -> last?.let { (if (it.fromMe) tr("Вы: ") else "") + it.preview() } ?: tr("Нет сообщений")
                    }
                    val previewColor = when {
                        typingNow -> MaterialTheme.colorScheme.primary
                        chat.draft.isNotBlank() -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(preview, color = previewColor, maxLines = if (three || compact) 2 else 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        if (!compact) ChatFlags(chat, repo.isMuted(chat))
                    }
                    if (compact) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(listTime(chat.lastTime), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ChatFlags(chat, repo.isMuted(chat))
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun ChatFlags(chat: Chat, muted: Boolean) {
    if (muted) Icon(Icons.Default.NotificationsOff, tr("Без звука"), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    if (chat.pinned) Icon(Icons.Default.PushPin, tr("Закреплён"), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    if (chat.unread > 0) Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Text(if (chat.unread > 99) "99+" else chat.unread.toString(), maxLines = 1)
    }
}

@Composable
private fun SearchResults(query: String, modifier: Modifier, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val q = query.trim().lowercase()
    val people = state.contacts.filter { it.name.lowercase().contains(q) || it.id.contains(q.removePrefix("@")) }
    val msgs: List<Message> = state.messages.values.flatten().filter { it.preview().lowercase().contains(q) }.sortedByDescending { it.time }.take(50)
    LazyColumn(modifier.fillMaxSize().clipToBounds(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (people.isNotEmpty()) {
            item { TileSectionTitle(tr("Чаты и контакты")) }
            items(people, key = { "p" + it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { onOpenChat(c.id) }.defaultMinSize(minHeight = 68.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TileAvatar(c.name, c.id, 44.dp); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text(c.name, style = MaterialTheme.typography.titleMedium); Text("@${c.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        if (msgs.isNotEmpty()) {
            item { TileSectionTitle(tr("Сообщения")) }
            items(msgs, key = { "m" + it.id }) { m ->
                Column(Modifier.fillMaxWidth().bagTile().clickable { onOpenChat(m.chatId) }.defaultMinSize(minHeight = 64.dp).padding(14.dp)) {
                    Text(repo.nameOf(m.chatId), fontWeight = FontWeight.SemiBold)
                    Text(m.preview(), maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (people.isEmpty() && msgs.isEmpty()) item {
            CompactEmptyTile(tr("Ничего не найдено"), tr("Попробуйте изменить запрос."))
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
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 620.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { TileSectionTitle(tr("Новый чат")) }
            item { ActionTile(Icons.Default.PersonAdd, tr("Добавить по BAG ID"), tr("Найти человека"), onClick = { add = true }) }
            item { ActionTile(Icons.Default.Groups, tr("Создать группу"), tr("Выбрать участников"), onClick = { group = true }) }
            if (state.contacts.isNotEmpty()) item { TileSectionTitle(tr("Контакты")) }
            items(state.contacts.sortedBy { it.name.lowercase() }, key = { it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { repo.addContact(c.id, c.name); onOpenChat(c.id) }
                    .defaultMinSize(minHeight = 66.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TileAvatar(c.name, c.id, 44.dp); Spacer(Modifier.width(12.dp)); Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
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
    Scaffold(containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background, topBar = {
        GlassTopAppBar(
            compact = true,
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } },
            title = { Text(tr("Архив")) },
            actions = { if (chats.isNotEmpty()) IconButton({ chats.forEach { repo.setArchived(it.id, false) } }) { Icon(Icons.Default.Unarchive, tr("Вернуть все")) } },
        )
    }) { pad ->
        if (chats.isEmpty()) EmptyState(tr("Архив пуст"), tr("Сюда попадают чаты, которые вы архивируете"), Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad).fillMaxSize().clipToBounds(), contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        title = { Text(tr("Новая группа")) },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(title, { title = it.take(40) }, label = { Text(tr("Название группы")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(tr("Участники: ⟦1⟧", picked.size), Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                if (state.contacts.isEmpty()) Text(tr("Сначала добавьте контакты"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(state.contacts.sortedBy { it.name.lowercase() }, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { picked = if (c.id in picked) picked - c.id else picked + c.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(c.id in picked, { picked = if (c.id in picked) picked - c.id else picked + c.id })
                            TileAvatar(c.name, c.id, 36.dp); Spacer(Modifier.width(10.dp)); Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = title.isNotBlank() && picked.isNotEmpty(), onClick = {
                val gid = repo.createGroup(title, picked.toList())
                if (gid != null) onCreated(gid) else actions.toast(tr("Не удалось создать группу"))
            }) { Text(tr("Создать")) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onDismiss) { Text(tr("Отмена")) } },
    )
}


@Composable
private fun FolderDialog(editing: app.bag.messenger.data.Folder?, onSave: (String) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(editing?.name.orEmpty()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing == null) tr("Новая папка") else tr("Папка")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(name, { name = it.take(24) }, singleLine = true, placeholder = { Text(tr("Название")) }, modifier = Modifier.fillMaxWidth())
                if (editing != null) androidx.compose.material3.OutlinedButton(onDelete, Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)) {
                    Text(tr("Удалить папку"), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ onSave(name) }, enabled = name.isNotBlank()) { Text(tr("Сохранить")) } },
        dismissButton = { androidx.compose.material3.TextButton(onDismiss) { Text(tr("Отмена")) } },
    )
}
