@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.LocalRepo

/** Состав группы: переименовать, добавить, убрать участника, выйти. Новые группы управляются владельцем; история при выходе сохраняется. */
@Composable
fun GroupInfoSheet(gid: String, onDismiss: () -> Unit, onLeft: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val chat = state.chats.find { it.id == gid }
    if (chat == null) { onDismiss(); return }
    val departed = gid in state.departedGroups
    val canManage = !departed && (chat.groupOwner.isBlank() || chat.groupOwner == repo.myId)
    var title by remember(chat.title) { mutableStateOf(chat.title) }
    var adding by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(tr("О группе"), Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleLarge)
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(title, { title = it.take(40) }, label = { Text(tr("Название")) }, singleLine = true, enabled = canManage, modifier = Modifier.weight(1f))
                TextButton({ repo.renameGroup(gid, title) }, enabled = canManage && title.isNotBlank() && title.trim() != chat.title) { Text(tr("Сохранить")) }
            }
            if (departed) Text(tr("Вы больше не участник этой группы. История доступна для чтения."), Modifier.padding(16.dp))
            else if (!canManage) Text(tr("Название и состав может изменить владелец группы."), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
            Text(tr("Участники: ⟦1⟧", chat.members.size), Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp), style = MaterialTheme.typography.labelLarge)
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(chat.members, key = { it }) { id ->
                    Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val name = if (id == repo.myId) tr("Вы") else repo.nameOf(id)
                        Avatar(name, id, 40.dp); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text("@$id" + (chat.tags[id]?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (canManage && id != repo.myId) IconButton({ removing = id }) { Icon(Icons.Default.Close, tr("Убрать")) }
                    }
                }
            }
            if (!departed) Row(Modifier.fillMaxWidth().clickable { tagging = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Edit, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp))
                Text(tr("Моя метка в группе") + (chat.tags[repo.myId.orEmpty()]?.let { ": $it" } ?: ""))
            }
            if (canManage) Row(Modifier.fillMaxWidth().clickable { adding = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PersonAdd, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp)); Text(tr("Добавить участников"))
            }
            if (!departed) Row(Modifier.fillMaxWidth().clickable { confirmLeave = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ExitToApp, null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(16.dp)); Text(tr("Выйти из группы"), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (tagging) {
        var tg by remember { mutableStateOf(chat.tags[repo.myId.orEmpty()].orEmpty()) }
        AlertDialog(
            onDismissRequest = { tagging = false },
            title = { Text(tr("Моя метка в группе")) },
            text = { OutlinedTextField(tg, { tg = it.take(20) }, singleLine = true, placeholder = { Text(tr("Например: бухгалтер")) }, supportingText = { Text(tr("Видна всем участникам рядом с вашим именем")) }) },
            confirmButton = { TextButton({ repo.setMyTag(gid, tg); tagging = false }) { Text(tr("Сохранить")) } },
            dismissButton = { TextButton({ tagging = false }) { Text(tr("Отмена")) } },
        )
    }
    if (adding) {
        var picked by remember { mutableStateOf(setOf<String>()) }
        val free = state.contacts.filter { it.id !in chat.members }.sortedBy { it.name.lowercase() }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(tr("Добавить в группу")) },
            text = {
                if (free.isEmpty()) Text(tr("Все ваши контакты уже в группе"))
                else LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(free, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { picked = if (c.id in picked) picked - c.id else picked + c.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(c.id in picked, { picked = if (c.id in picked) picked - c.id else picked + c.id })
                            Avatar(c.name, c.id, 36.dp); Spacer(Modifier.width(10.dp)); Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ repo.addGroupMembers(gid, picked.toList()); adding = false }, enabled = picked.isNotEmpty()) { Text(tr("Добавить")) } },
            dismissButton = { TextButton({ adding = false }) { Text(tr("Отмена")) } },
        )
    }
    removing?.let { id ->
        ConfirmDialog(tr("Убрать участника?"), tr("⟦1⟧ будет исключён(а) из группы.", repo.nameOf(id)), tr("Убрать"),
            { repo.removeGroupMember(gid, id); removing = null }, { removing = null })
    }
    if (confirmLeave) ConfirmDialog(tr("Выйти из группы?"), tr("Вы больше не сможете отправлять сообщения в группу. Существующая переписка останется в архиве устройства."), tr("Выйти"),
        { repo.leaveGroup(gid); confirmLeave = false; onDismiss(); onLeft() }, { confirmLeave = false })
}
