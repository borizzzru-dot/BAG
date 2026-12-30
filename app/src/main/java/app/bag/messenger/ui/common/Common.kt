@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.common

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bag.messenger.call.CallManager
import app.bag.messenger.data.BagRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val LocalRepo = compositionLocalOf<BagRepository> { error("no repo") }
val LocalCalls = compositionLocalOf<CallManager> { error("no calls") }
val LocalGroupCalls = compositionLocalOf<app.bag.messenger.call.GroupCallManager> { error("no group calls") }
val LocalUpdater = compositionLocalOf<app.bag.messenger.net.Updater> { error("no updater") }

/** Действия, требующие разрешений Android (запрашиваются в момент использования). */
class Actions(
    val startCall: (peerId: String, video: Boolean) -> Unit,
    val acceptCall: () -> Unit,
    val requestNotifications: () -> Unit,
    val share: (String) -> Unit,
    val toast: (String) -> Unit,
    val enableCamera: () -> Unit,
    val shareScreen: () -> Unit,
    val startGroupCall: (ids: List<String>, video: Boolean) -> Unit,
    val acceptGroupCall: () -> Unit,
    val enableGroupCamera: () -> Unit,
)
val LocalActions = compositionLocalOf<Actions> { error("no actions") }

private val avatarColors = listOf(
    Color(0xFF9B3DFF), Color(0xFFFF3DC8), Color(0xFF19B5B0), Color(0xFFE5871A),
    Color(0xFF3D7BFF), Color(0xFF6FAF10), Color(0xFFE5484D), Color(0xFF8A5CF6),
)

@Composable
fun Avatar(name: String, id: String, size: Dp = 48.dp, online: Boolean = false, modifier: Modifier = Modifier) {
    val c = avatarColors[(id.hashCode() and 0x7fffffff) % avatarColors.size]
    val repo = LocalRepo.current
    val ver by repo.avatars.version.collectAsState()
    val photo by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, id, ver) {
        value = null
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repo.avatars.load(id) }
    }
    Box(modifier.size(size)) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape).background(Brush.linearGradient(listOf(c, c.copy(alpha = 0.65f)))),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = photo
            if (bitmap != null) androidx.compose.foundation.Image(bitmap, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.42f).sp)
        }
        if (online) {
            Box(
                Modifier.align(Alignment.BottomEnd).size(size * 0.28f).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface).padding(size * 0.05f)
                    .clip(CircleShape).background(Color(0xFF2ECC71))
            )
        }
    }
}

@Composable
fun EmptyState(title: String, subtitle: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        app.bag.messenger.ui.logo.BagLogo(size = 96.dp, animated = false)
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp), textAlign = TextAlign.Center)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        if (action != null && onAction != null) Button(onClick = onAction, modifier = Modifier.padding(top = 16.dp)) { Text(action) }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirm, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Отмена")) } },
    )
}

private val zone: ZoneId get() = ZoneId.systemDefault()
private val appLocale get() = app.bag.messenger.i18n.BagLanguage.locale
fun dayOf(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
fun timeText(t: Long): String = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(t).atZone(zone))

fun listTime(t: Long): String {
    if (t == 0L) return ""
    val d = dayOf(t); val today = LocalDate.now()
    return when {
        d == today -> timeText(t)
        d == today.minusDays(1) -> tr("Вчера")
        else -> DateTimeFormatter.ofPattern("dd.MM").format(d)
    }
}

fun dayLabel(t: Long): String {
    val d = dayOf(t); val today = LocalDate.now()
    return when {
        d == today -> tr("Сегодня")
        d == today.minusDays(1) -> tr("Вчера")
        else -> DateTimeFormatter.ofPattern("d MMMM", appLocale).format(d)
    }
}

fun durationText(sec: Int): String = "%02d:%02d".format(sec / 60, sec % 60)
