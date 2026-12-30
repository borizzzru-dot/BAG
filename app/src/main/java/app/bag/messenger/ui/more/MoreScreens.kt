@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.more

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.CallLog
import app.bag.messenger.data.CallResult
import app.bag.messenger.ui.common.TileAvatar
import app.bag.messenger.ui.common.CompactEmptyTile
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.TileIconAction
import app.bag.messenger.ui.common.TileSectionTitle
import app.bag.messenger.ui.common.bagTile
import app.bag.messenger.ui.common.dayLabel
import app.bag.messenger.ui.common.dayOf
import app.bag.messenger.ui.common.durationText
import app.bag.messenger.ui.common.timeText
import app.bag.messenger.ui.theme.GlassTopAppBar
import app.bag.messenger.ui.theme.LocalGlass

@Composable
fun EditProfileScreen(onBack: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    var name by rememberSaveable(me.id) { mutableStateOf(me.name) }
    var bio by rememberSaveable(me.id) { mutableStateOf(me.bio) }
    val changed = (name.trim() != me.name || bio.trim() != me.bio) && name.isNotBlank()
    Scaffold(
        containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            GlassTopAppBar(
                compact = true,
                title = { Text(tr("Редактирование"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().clipToBounds().verticalScroll(rememberScrollState()).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().bagTile(hero = true, shape = RoundedCornerShape(30.dp)).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TileAvatar(name.ifBlank { me.name }, me.id, 104.dp)
                Text(tr("Личные данные"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                OutlinedTextField(
                    name, { name = it.take(40) }, label = { Text(tr("Имя")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                    supportingText = { Text("${name.length}/40") },
                )
                Column(
                    Modifier.fillMaxWidth().bagTile(shape = RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(tr("BAG ID · постоянный"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("@${me.id}", style = MaterialTheme.typography.bodyLarge)
                }
                OutlinedTextField(
                    bio, { bio = it.take(120) }, label = { Text(tr("О себе")) }, minLines = 2,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                    supportingText = { Text("${bio.length}/120") },
                )
                Button(enabled = changed, onClick = { repo.updateProfile(name, bio); onBack() },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp), shape = RoundedCornerShape(20.dp)) {
                    Text(tr("Сохранить"), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private enum class CallFilter(val label: String) { ALL("Все"), MISSED("Пропущенные"), VIDEO("Видео") }

@Composable
fun CallHistoryScreen(onBack: () -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val calls = state.calls.sortedByDescending { it.time }
    var filter by rememberSaveable { mutableStateOf(CallFilter.ALL) }
    var confirmClear by remember { mutableStateOf(false) }
    val visible = calls.filter { c ->
        when (filter) {
            CallFilter.ALL -> true
            CallFilter.MISSED -> c.result == CallResult.MISSED && c.incoming
            CallFilter.VIDEO -> c.video
        }
    }
    Scaffold(
        containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            GlassTopAppBar(compact = true, title = { Text(tr("Звонки"), fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } },
                actions = {
                    if (calls.isNotEmpty()) IconButton({ confirmClear = true }) {
                        Icon(Icons.Default.DeleteSweep, tr("Очистить историю звонков"))
                    }
                })
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize().clipToBounds(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "filters") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(CallFilter.entries.toList(), key = { it.name }) { option ->
                        Box(
                            Modifier.bagTile(selected = filter == option, shape = RoundedCornerShape(24.dp))
                                .semantics { selected = filter == option }
                                .clickable { filter = option }.defaultMinSize(minHeight = 48.dp)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(tr(option.label), fontWeight = if (filter == option) FontWeight.Bold else FontWeight.Medium,
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            if (visible.isEmpty()) item(key = "empty") {
                CompactEmptyTile(
                    if (calls.isEmpty()) tr("Звонков пока не было") else tr("Нет подходящих звонков"),
                    if (calls.isEmpty()) tr("Здесь появится история звонков") else tr("Выберите другой фильтр."),
                    action = { if (calls.isNotEmpty()) Button({ filter = CallFilter.ALL }) { Text(tr("Все звонки")) } },
                )
            }
            visible.groupBy { dayOf(it.time) }.forEach { (day, callsForDay) ->
                item(key = "day:$day") { TileSectionTitle(dayLabel(callsForDay.first().time)) }
                items(callsForDay) { c ->
                    val name = repo.nameOf(c.peerId)
                    val redial: () -> Unit = {
                        // Group record: repeat the call to its current members, not to the group ID.
                        val group = if (c.peerId.startsWith("g-")) state.chats.firstOrNull { it.id == c.peerId } else null
                        if (group != null) actions.startGroupCall(group.members.filter { it != repo.myId }, c.video)
                        else if (c.peerId.startsWith("g-")) actions.toast(tr("Группа больше недоступна"))
                        else actions.startCall(c.peerId, c.video)
                    }
                    CallHistoryTile(c, name, redial)
                }
            }
        }
    }
    if (confirmClear) ConfirmDialog(
        tr("Очистить историю звонков?"), tr("Все записи журнала вызовов на этом устройстве будут удалены."),
        tr("Очистить"), { repo.clearCallLog(); filter = CallFilter.ALL }, { confirmClear = false },
    )
}

@Composable
private fun CallHistoryTile(c: CallLog, name: String, onCall: () -> Unit) {
    val missed = c.result == CallResult.MISSED && c.incoming
    val detail = when {
        c.durationSec > 0 -> durationText(c.durationSec)
        c.result == CallResult.DECLINED -> tr("Отклонён")
        c.result == CallResult.FAILED -> tr("Не удался")
        c.result == CallResult.MISSED -> if (c.incoming) tr("Пропущен") else tr("Нет ответа")
        c.incoming -> tr("Входящий")
        else -> tr("Исходящий")
    }
    Row(
        Modifier.fillMaxWidth().bagTile().defaultMinSize(minHeight = 76.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.weight(1f).clickable(onClick = onCall).defaultMinSize(minHeight = 58.dp)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TileAvatar(name, c.peerId, if (LocalDensity.current.fontScale > 1.25f) 42.dp else 50.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, color = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                    Icon(
                        when {
                            missed -> Icons.AutoMirrored.Filled.CallMissed
                            c.incoming -> Icons.AutoMirrored.Filled.CallReceived
                            else -> Icons.AutoMirrored.Filled.CallMade
                        },
                        if (c.incoming) tr("Входящий") else tr("Исходящий"), Modifier.size(18.dp),
                        tint = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("${timeText(c.time)} · $detail", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        TileIconAction(if (c.video) Icons.Default.Videocam else Icons.Default.Call, tr("Повторить ⟦1⟧: ⟦2⟧", if (c.video) tr("видеозвонок") else tr("звонок"), name), onCall)
    }
}
