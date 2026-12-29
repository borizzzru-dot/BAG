@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.bag.messenger.ui.contacts

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import app.bag.messenger.ui.theme.GlassTopAppBar
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.common.ActionTile
import app.bag.messenger.ui.common.CompactEmptyTile
import app.bag.messenger.ui.common.TileIconAction
import app.bag.messenger.ui.common.TileSectionTitle
import app.bag.messenger.ui.common.bagTile
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Contact
import app.bag.messenger.data.LookupResult
import app.bag.messenger.ui.common.TileAvatar
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.EmptyState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import kotlinx.coroutines.launch

@Composable
fun ContactsScreen(onOpenChat: (String) -> Unit, onOpenProfile: (String) -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val online by repo.online.collectAsStateWithLifecycle()
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var add by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Contact?>(null) }
    var deleteFor by remember { mutableStateOf<Contact?>(null) }

    val q = query.trim().lowercase().removePrefix("@")
    val all = state.contacts.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.id.contains(q) }.sortedBy { it.name.lowercase() }
    val favs = state.contacts.filter { it.favorite }.take(10)

    Scaffold(containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background, topBar = {
        if (searching) GlassTopAppBar(
            compact = true,
            title = {
                TextField(query, { query = it }, singleLine = true, placeholder = { Text("Имя или BAG ID") },
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent), modifier = Modifier.fillMaxWidth())
            },
            actions = { IconButton({ searching = false; query = "" }) { Icon(Icons.Default.Close, "Закрыть") } },
        ) else GlassTopAppBar(
            compact = true,
            title = { Text("Контакты", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            actions = {
                IconButton({ searching = true }) { Icon(Icons.Default.Search, "Поиск") }
                IconButton({ add = true }) { Icon(Icons.Default.PersonAdd, "Добавить контакт") }
            },
        )
    }) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize().clipToBounds(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (!searching) {
                state.profile?.let { me ->
                    item(key = "invite") {
                        ActionTile(Icons.Default.Share, "Пригласить друзей", "Ваш BAG ID: @${me.id}", Modifier.padding(bottom = 8.dp)) {
                            actions.share("Я в BAG — напишите мне! Мой BAG ID: @${me.id}")
                        }
                    }
                }
                if (favs.isNotEmpty()) item(key = "favorites") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TileSectionTitle("Избранные")
                        val tileWidth = if (LocalDensity.current.fontScale > 1.25f) 122.dp else 96.dp
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(favs, key = { it.id }) { c ->
                                Column(
                                    Modifier.width(tileWidth).clickable { onOpenChat(c.id) }
                                        .defaultMinSize(minHeight = 108.dp).padding(horizontal = 8.dp, vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TileAvatar(c.name, c.id, 52.dp, online = c.id in online)
                                    Text(c.name, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
            if (all.isEmpty()) item(key = "empty") {
                if (state.contacts.isEmpty()) CompactEmptyTile(
                    "У вас пока нет контактов", "Добавьте друга по его BAG ID или пригласите в BAG",
                    action = { Button({ add = true }) { Text("Добавить контакт") } },
                ) else CompactEmptyTile("Ничего не найдено", "Попробуйте ввести другое имя или BAG ID.")
            }
            var letter: String? = null
            all.forEach { c ->
                val l = c.name.trim().take(1).uppercase().ifBlank { "#" }
                if (l != letter) {
                    letter = l
                    item(key = "header:$l") { TileSectionTitle(l) }
                }
                item(key = "contact:${c.id}") {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().defaultMinSize(minHeight = 72.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            // Profile and independent message/menu targets each have their own click area.
                            Row(
                                Modifier.weight(1f).combinedClickable(onClick = { onOpenProfile(c.id) }, onLongClick = { menuFor = c })
                                    .defaultMinSize(minHeight = 58.dp).padding(horizontal = 2.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TileAvatar(c.name, c.id, if (LocalDensity.current.fontScale > 1.25f) 42.dp else 50.dp, online = c.id in online)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(if (c.id in online) "В сети" else "@${c.id}", style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        color = if (c.id in online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            IconButton({ onOpenChat(c.id) }) { Icon(Icons.AutoMirrored.Filled.Chat, "Написать ${c.name}", tint = MaterialTheme.colorScheme.primary) }
                            Box {
                                IconButton({ menuFor = c }) { Icon(Icons.Default.MoreVert, "Действия с контактом ${c.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                                DropdownMenu(menuFor?.id == c.id, { menuFor = null }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    DropdownMenuItem({ Text("Написать") }, { menuFor = null; onOpenChat(c.id) })
                                    DropdownMenuItem({ Text("Позвонить") }, { menuFor = null; actions.startCall(c.id, false) })
                                    DropdownMenuItem({ Text("Видеозвонок") }, { menuFor = null; actions.startCall(c.id, true) })
                                    DropdownMenuItem({ Text(if (c.favorite) "Убрать из избранного" else "В избранное") }, { menuFor = null; repo.toggleFavorite(c.id) })
                                    DropdownMenuItem({ Text("Удалить контакт", color = MaterialTheme.colorScheme.error) }, { menuFor = null; deleteFor = c })
                                }
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 68.dp, end = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                    }
                }
            }
        }
    }
    if (add) AddContactDialog(onDismiss = { add = false }, onAdded = { add = false; onOpenChat(it) })
    deleteFor?.let { c -> ConfirmDialog("Удалить контакт?", "${c.name} будет удалён из списка контактов.", "Удалить", { repo.removeContact(c.id) }, { deleteFor = null }) }
}

@Composable
fun AddContactDialog(onDismiss: () -> Unit, onAdded: (String) -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LookupResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить контакт") },
        text = {
            Column {
                OutlinedTextField(id, { id = it.lowercase().trim().removePrefix("@"); result = null; error = null },
                    label = { Text("BAG ID") }, prefix = { Text("@") }, singleLine = true, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp))
                if (busy) CircularProgressIndicator(Modifier.padding(top = 12.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                result?.let { r -> if (r.found) Text("Найден: ${r.name} (${if (r.online) "в сети" else "не в сети"})", Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            val r = result
            if (r != null && r.found) Button({ repo.addContact(r.id, r.name ?: r.id); onAdded(r.id) }) { Text("Добавить") }
            else Button(enabled = id.length >= 4 && !busy && id != repo.myId, onClick = {
                busy = true
                scope.launch {
                    val res = repo.lookup(id)
                    busy = false
                    when {
                        res == null -> error = "Нет связи с сервером. Попробуйте позже."
                        !res.found -> error = "Пользователь с таким BAG ID не найден."
                        else -> result = res
                    }
                }
            }) { Text("Найти") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Отмена") } },
    )
}
