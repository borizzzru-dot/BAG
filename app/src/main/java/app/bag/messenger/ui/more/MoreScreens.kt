@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.BuildConfig
import app.bag.messenger.data.CallResult
import app.bag.messenger.data.ThemeMode
import app.bag.messenger.net.ConnState
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.EmptyState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.durationText
import app.bag.messenger.ui.common.listTime
import app.bag.messenger.ui.logo.BagLogo

@Composable
fun MoreScreen(onEditProfile: () -> Unit, onCalls: () -> Unit, onArchive: () -> Unit, onFavorites: () -> Unit, onSettings: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile!!
    Scaffold(topBar = { TopAppBar(title = { Text("Ещё", fontWeight = FontWeight.SemiBold) }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().clickable(onClick = onEditProfile).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(me.name, me.id, 64.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(me.name, style = MaterialTheme.typography.titleMedium)
                    Text("@${me.id}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
            }
            HorizontalDivider()
            Row2(Icons.Default.Star, "Избранное", "Заметки для себя", onFavorites)
            Row2(Icons.Default.Call, "Звонки", "История звонков", onCalls)
            Row2(Icons.Default.Archive, "Архив", "Скрытые чаты", onArchive)
            Row2(Icons.Default.Settings, "Настройки", "Уведомления, вид, сервер, о приложении", onSettings)
        }
    }
}

@Composable
private fun Row2(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(20.dp))
        Column { Text(title); Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun EditProfileScreen(onBack: () -> Unit) {
    val repo = LocalRepo.current
    val me = repo.state.value.profile!!
    var name by remember { mutableStateOf(me.name) }
    var bio by remember { mutableStateOf(me.bio) }
    val changed = (name.trim() != me.name || bio.trim() != me.bio) && name.isNotBlank()
    Scaffold(topBar = { TopAppBar(title = { Text("Профиль") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(name.ifBlank { me.name }, me.id, 112.dp)
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Имя") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField("@${me.id}", {}, label = { Text("BAG ID (изменить нельзя)") }, readOnly = true, enabled = false, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(bio, { bio = it.take(120) }, label = { Text("О себе") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = changed, onClick = { repo.updateProfile(name, bio); onBack() }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
        }
    }
}

@Composable
fun CallHistoryScreen(onBack: () -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val calls = state.calls.sortedByDescending { it.time }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Звонки") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
            actions = { if (calls.isNotEmpty()) TextButton({ repo.clearCallLog() }) { Text("Очистить") } })
    }) { pad ->
        if (calls.isEmpty()) EmptyState("Звонков пока не было", "Здесь появится история звонков", Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            items(calls) { c ->
                val missed = c.result == CallResult.MISSED && c.incoming
                Row(Modifier.fillMaxWidth().clickable { actions.startCall(c.peerId, c.video) }.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(repo.nameOf(c.peerId), c.peerId, 48.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(repo.nameOf(c.peerId), color = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when { missed -> Icons.AutoMirrored.Filled.CallMissed; c.incoming -> Icons.AutoMirrored.Filled.CallReceived; else -> Icons.AutoMirrored.Filled.CallMade },
                                null, Modifier.padding(end = 4.dp), tint = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                listTime(c.time) + if (c.durationSec > 0) " · ${durationText(c.durationSec)}" else when (c.result) {
                                    CallResult.DECLINED -> " · отклонён"; CallResult.FAILED -> " · не удался"; CallResult.MISSED -> if (c.incoming) " · пропущен" else " · нет ответа"; else -> ""
                                },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Icon(if (c.video) Icons.Default.Videocam else Icons.Default.Call, "Позвонить", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val conn by repo.connection.collectAsStateWithLifecycle()
    val s = state.settings
    var server by remember { mutableStateOf(s.serverUrl) }

    Scaffold(topBar = { TopAppBar(title = { Text("Настройки") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Header("Уведомления и звуки")
            SwitchRow("Сообщения", s.notifyMessages) { v -> repo.updateSettings { it.copy(notifyMessages = v) }; if (v) actions.requestNotifications() }
            SwitchRow("Звонки (рингтон и уведомление)", s.notifyCalls) { v -> repo.updateSettings { it.copy(notifyCalls = v) } }

            Header("Внешний вид")
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.SYSTEM to "Системная", ThemeMode.LIGHT to "Светлая", ThemeMode.DARK to "Тёмная").forEach { (m, l) ->
                    FilterChip(selected = s.theme == m, onClick = { repo.updateSettings { it.copy(theme = m) } }, label = { Text(l) })
                }
            }

            Header("Сервер")
            Text(
                when (conn) { ConnState.ONLINE -> "Подключено"; ConnState.CONNECTING -> "Подключение…"; ConnState.OFFLINE -> "Нет соединения" },
                Modifier.padding(horizontal = 16.dp), color = if (conn == ConnState.ONLINE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            OutlinedTextField(server, { server = it }, label = { Text("Адрес сервера сигналинга") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = server.isNotBlank() && app.bag.messenger.data.normalizeServerUrl(server) != s.serverUrl, onClick = { val u = app.bag.messenger.data.normalizeServerUrl(server); server = u; repo.updateSettings { it.copy(serverUrl = u) }; repo.reconnect() }) { Text("Сохранить и переподключить") }
                TextButton({ repo.reconnect() }) { Text("Повторить") }
            }

            Header("Конфиденциальность")
            Text(
                "Аудио и видео звонков идут напрямую между устройствами и шифруются (DTLS-SRTP). Сообщения чата пересылаются через ваш сервер без хранения; сквозное шифрование текста пока не реализовано — используйте только wss://.",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Header("О приложении")
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                BagLogo(size = 56.dp)
                Spacer(Modifier.width(16.dp))
                Column { Text("BAG", style = MaterialTheme.typography.titleMedium); Text("Версия ${BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun Header(t: String) = Text(t, Modifier.padding(16.dp, 20.dp, 16.dp, 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

@Composable
private fun SwitchRow(t: String, v: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!v) }.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, Modifier.weight(1f)); Switch(v, onChange)
    }
}
