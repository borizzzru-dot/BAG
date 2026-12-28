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
import androidx.compose.material.icons.filled.Info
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
fun EditProfileScreen(onBack: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    var name by remember(me.id) { mutableStateOf(me.name) }
    var bio by remember(me.id) { mutableStateOf(me.bio) }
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
                Row(
                    Modifier.fillMaxWidth().clickable {
                        // запись группового звонка (id группы начинается с «g-») повторяет звонок всем участникам группы
                        val grp = if (c.peerId.startsWith("g-")) state.chats.firstOrNull { it.id == c.peerId } else null
                        if (grp != null) actions.startGroupCall(grp.members.filter { it != repo.myId }, c.video) else actions.startCall(c.peerId, c.video)
                    }.padding(16.dp, 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
