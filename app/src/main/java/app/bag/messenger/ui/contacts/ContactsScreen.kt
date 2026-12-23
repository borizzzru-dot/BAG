@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.bag.messenger.ui.contacts

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Contact
import app.bag.messenger.data.LookupResult
import app.bag.messenger.ui.common.Avatar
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

    Scaffold(topBar = {
        if (searching) TopAppBar(
            title = {
                TextField(query, { query = it }, singleLine = true, placeholder = { Text("Поиск по имени или BAG ID") },
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent), modifier = Modifier.fillMaxWidth())
            },
            actions = { IconButton({ searching = false; query = "" }) { Icon(Icons.Default.Close, "Закрыть") } },
        ) else TopAppBar(
            title = { Text("Контакты", fontWeight = FontWeight.SemiBold) },
            actions = {
                IconButton({ searching = true }) { Icon(Icons.Default.Search, "Поиск") }
                IconButton({ add = true }) { Icon(Icons.Default.PersonAdd, "Добавить контакт") }
            },
        )
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            if (!searching) {
                item {
                    val me = state.profile!!
                    Row(Modifier.fillMaxWidth().clickable {
                        actions.share("Я в BAG — напишите мне! Мой BAG ID: @${me.id}")
                    }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Share, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Column { Text("Пригласить друзей"); Text("Поделиться своим BAG ID: @${me.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (favs.isNotEmpty()) item {
                    Text("Избранные", Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(favs, key = { it.id }) { c ->
                            Column(Modifier.width(72.dp).clickable { onOpenChat(c.id) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Avatar(c.name, c.id, 56.dp, online = c.id in online)
                                Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            if (all.isEmpty()) item {
                if (state.contacts.isEmpty()) EmptyState("У вас пока нет контактов", "Добавьте друга по его BAG ID или пригласите в BAG",
                    Modifier.padding(top = 32.dp), action = "Добавить контакт", onAction = { add = true })
                else Text("Ничего не найдено", Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            var letter = ""
            all.forEach { c ->
                val l = c.name.trim().take(1).uppercase()
                if (l != letter) { letter = l; item(key = "h$l") { Text(l, Modifier.padding(16.dp, 12.dp, 16.dp, 2.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) } }
                item(key = c.id) {
                    Box {
                        Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpenProfile(c.id) }, onLongClick = { menuFor = c }).padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(c.name, c.id, 48.dp, online = c.id in online)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, fontWeight = FontWeight.Medium)
                                Text(if (c.id in online) "в сети" else "@${c.id}", style = MaterialTheme.typography.bodySmall,
                                    color = if (c.id in online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ onOpenChat(c.id) }) { Text("Написать") }
                        }
                        DropdownMenu(menuFor?.id == c.id, { menuFor = null }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            DropdownMenuItem({ Text("Написать") }, { menuFor = null; onOpenChat(c.id) })
                            DropdownMenuItem({ Text("Позвонить") }, { menuFor = null; actions.startCall(c.id, false) })
                            DropdownMenuItem({ Text("Видеозвонок") }, { menuFor = null; actions.startCall(c.id, true) })
                            DropdownMenuItem({ Text(if (c.favorite) "Убрать из избранного" else "В избранное") }, { menuFor = null; repo.toggleFavorite(c.id) })
                            DropdownMenuItem({ Text("Удалить контакт", color = MaterialTheme.colorScheme.error) }, { menuFor = null; deleteFor = c })
                        }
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
                OutlinedTextField(id, { id = it.lowercase().trim().removePrefix("@"); result = null; error = null }, label = { Text("BAG ID") }, prefix = { Text("@") }, singleLine = true)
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
