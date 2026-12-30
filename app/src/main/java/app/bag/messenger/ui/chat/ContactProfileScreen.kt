@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.ProfileActionLayout
import app.bag.messenger.ui.common.PROFILE_ACTION_GAP_DP
import app.bag.messenger.ui.common.PROFILE_ACTION_HORIZONTAL_PADDING_DP
import app.bag.messenger.ui.common.PROFILE_ACTION_ICON_DP
import app.bag.messenger.ui.common.PROFILE_ACTION_ICON_GAP_DP
import app.bag.messenger.ui.common.profileActionLayout

/** Профиль собеседника: главные действия сверху, опасные — ниже и красным. */
@Composable
fun ContactProfileScreen(peerId: String, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val clipboard = LocalClipboardManager.current
    val state by repo.state.collectAsStateWithLifecycle()
    val online by repo.online.collectAsStateWithLifecycle()
    val contact = state.contacts.find { it.id == peerId }
    val chat = state.chats.find { it.id == peerId }
    val name = contact?.name ?: peerId
    var confirm by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text(tr("Профиль")) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(16.dp))
            Avatar(name, peerId, 112.dp, online = peerId in online)
            Text(name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
            // Copy exactly the ID shown to the user, including @. The
            // developer allowlist accepts either @id or id.
            val bagId = "@$peerId"
            Row(
                Modifier.clip(RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button, onClickLabel = tr("Скопировать BAG ID")) {
                        runCatching { clipboard.setText(AnnotatedString(bagId)) }
                            .onSuccess { actions.toast(tr("BAG ID скопирован")) }
                            .onFailure { actions.toast(tr("Не удалось скопировать BAG ID")) }
                    }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(bagId, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Default.ContentCopy, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Text(if (peerId in online) tr("в сети") else tr("не в сети"), color = if (peerId in online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            ContactQuickActions(
                onMessage = { onOpenChat(peerId) },
                onVoice = { actions.startCall(peerId, false) },
                onVideo = { actions.startCall(peerId, true) },
            )
            Spacer(Modifier.height(16.dp))
            repo.safetyNumber(peerId)?.let { num ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("Номер безопасности"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(num, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium)
                    Text(tr("Сравните с номером в профиле собеседника: если совпадает, переписка не перехвачена."),
                        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
            }
            HorizontalDivider()
            Item(if (contact?.favorite == true) Icons.Default.Star else Icons.Default.StarBorder, if (contact?.favorite == true) tr("Убрать из избранного") else tr("В избранное")) { repo.toggleFavorite(peerId) }
            Item(Icons.Default.NotificationsOff, if (chat?.muted == true) tr("Включить уведомления") else tr("Отключить уведомления")) { repo.toggleMute(peerId) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Item(Icons.Default.Delete, tr("Очистить переписку"), danger = true) { confirm = "clear" }
            Item(Icons.Default.Delete, tr("Удалить контакт и чат"), danger = true) { confirm = "delete" }
        }
    }
    confirm?.let { c ->
        if (c == "clear") ConfirmDialog(tr("Очистить переписку?"), tr("Все сообщения будут удалены с этого устройства."), tr("Очистить"), { repo.clearChat(peerId) }, { confirm = null })
        else ConfirmDialog(tr("Удалить контакт?"), tr("Контакт, чат и переписка будут удалены с этого устройства."), tr("Удалить"), { repo.deleteChat(peerId); repo.removeContact(peerId); onBack() }, { confirm = null })
    }
}

private data class ContactQuickAction(val icon: ImageVector, val label: String, val click: () -> Unit)

/** Keep three actions in one row whenever their complete translated captions fit. */
@Composable
private fun ContactQuickActions(onMessage: () -> Unit, onVoice: () -> Unit, onVideo: () -> Unit) {
    val items = listOf(
        ContactQuickAction(Icons.Default.Chat, tr("Написать"), onMessage),
        ContactQuickAction(Icons.Default.Call, tr("Звонок"), onVoice),
        ContactQuickAction(Icons.Default.Videocam, tr("Видео"), onVideo),
    )
    val style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 15.sp)
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Measure the font which is actually used, rather than guessing character
    // counts or defeating the user's system text size.
    val longest = items.maxOf {
        textMeasurer.measure(AnnotatedString(it.label), style = style, softWrap = false, maxLines = 1).size.width
    }
    val longestDp = with(density) { longest.toDp() }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val layout = profileActionLayout(maxWidth.value, longestDp.value)
        if (layout == ProfileActionLayout.THREE_COLUMNS) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PROFILE_ACTION_GAP_DP.dp)) {
                items.forEach { QuickActionButton(it, style, vertical = true, modifier = Modifier.weight(1f)) }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach {
                    QuickActionButton(it, style, vertical = layout == ProfileActionLayout.FULL_WIDTH_COLUMNS,
                        modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun QuickActionButton(action: ContactQuickAction, style: TextStyle, vertical: Boolean, modifier: Modifier = Modifier) {
    FilledTonalButton(
        onClick = action.click,
        modifier = modifier.heightIn(min = if (vertical) 62.dp else 48.dp),
        contentPadding = PaddingValues(horizontal = PROFILE_ACTION_HORIZONTAL_PADDING_DP.dp, vertical = 6.dp),
    ) {
        @Composable fun Caption() {
            Text(action.label, style = style, maxLines = 1, softWrap = false,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        if (vertical) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(action.icon, null, Modifier.size(PROFILE_ACTION_ICON_DP.dp))
                Spacer(Modifier.height(3.dp))
                Caption()
            }
        } else {
            Icon(action.icon, null, Modifier.size(PROFILE_ACTION_ICON_DP.dp))
            Spacer(Modifier.width(PROFILE_ACTION_ICON_GAP_DP.dp))
            Caption()
        }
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
