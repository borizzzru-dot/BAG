@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo

/** Профиль собеседника: главные действия сверху, опасные — ниже и красным. */
@Composable
fun ContactProfileScreen(peerId: String, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val online by repo.online.collectAsStateWithLifecycle()
    val contact = state.contacts.find { it.id == peerId }
    val chat = state.chats.find { it.id == peerId }
    val name = contact?.name ?: peerId
    var confirm by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text("Профиль") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(16.dp))
            Avatar(name, peerId, 112.dp, online = peerId in online)
            Text(name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
            Text("@$peerId", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (peerId in online) "в сети" else "не в сети", color = if (peerId in online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ onOpenChat(peerId) }, Modifier.weight(1f)) { Icon(Icons.Default.Chat, null); Spacer(Modifier.width(6.dp)); Text("Написать") }
                FilledTonalButton({ actions.startCall(peerId, false) }, Modifier.weight(1f)) { Icon(Icons.Default.Call, null); Spacer(Modifier.width(6.dp)); Text("Звонок") }
                FilledTonalButton({ actions.startCall(peerId, true) }, Modifier.weight(1f)) { Icon(Icons.Default.Videocam, null); Spacer(Modifier.width(6.dp)); Text("Видео") }
            }
            Spacer(Modifier.height(16.dp))
            repo.safetyNumber(peerId)?.let { num ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Номер безопасности", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(num, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium)
                    Text("Сравните с номером в профиле собеседника: если совпадает, переписка не перехвачена.",
                        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
            }
            HorizontalDivider()
            Item(if (contact?.favorite == true) Icons.Default.Star else Icons.Default.StarBorder, if (contact?.favorite == true) "Убрать из избранного" else "В избранное") { repo.toggleFavorite(peerId) }
            Item(Icons.Default.NotificationsOff, if (chat?.muted == true) "Включить уведомления" else "Отключить уведомления") { repo.toggleMute(peerId) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Item(Icons.Default.Delete, "Очистить переписку", danger = true) { confirm = "clear" }
            Item(Icons.Default.Delete, "Удалить контакт и чат", danger = true) { confirm = "delete" }
        }
    }
    confirm?.let { c ->
        if (c == "clear") ConfirmDialog("Очистить переписку?", "Все сообщения будут удалены с этого устройства.", "Очистить", { repo.clearChat(peerId) }, { confirm = null })
        else ConfirmDialog("Удалить контакт?", "Контакт, чат и переписка будут удалены с этого устройства.", "Удалить", { repo.deleteChat(peerId); repo.removeContact(peerId); onBack() }, { confirm = null })
    }
}

@Composable
private fun Item(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger) c else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(label, color = c)
    }
}
