package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.bag.messenger.data.Message
import app.bag.messenger.data.forwarded
import app.bag.messenger.data.fwdFrom
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.listTime

/**
 * Разделы «Избранного»: «Все сообщения», «Мои заметки» (написанное самим пользователем)
 * и по одному разделу на каждый чат, откуда переслано (по имени автора из пометки «↪ Переслано от …»).
 * Ключи: "all", "notes", "other" (переслано без известного автора), "src:Имя".
 */
fun savedFilter(key: String): (Message) -> Boolean = when {
    key == "notes" -> { m -> !m.forwarded }
    key == "other" -> { m -> m.forwarded && m.fwdFrom == null }
    key.startsWith("src:") -> { val n = key.removePrefix("src:"); { m: Message -> m.fwdFrom == n } }
    else -> { _ -> true }
}

fun savedTitle(key: String): String = when {
    key == "notes" -> tr("Мои заметки")
    key == "other" -> tr("Пересланные")
    key.startsWith("src:") -> key.removePrefix("src:")
    else -> tr("Все сообщения")
}

class SavedEntry(val key: String, val title: String, val last: Message?)

/** Разделы «Избранного» по списку сообщений: «Все сообщения», «Мои заметки», затем источники по времени последнего сообщения. */
fun savedEntries(msgs: List<Message>): List<SavedEntry> {
    val out = ArrayList<SavedEntry>()
    out += SavedEntry("all", tr("Все сообщения"), msgs.lastOrNull())
    val notes = msgs.filter { !it.forwarded }
    if (notes.isNotEmpty()) out += SavedEntry("notes", tr("Мои заметки"), notes.last())
    val fwd = msgs.filter { it.forwarded }
    val rest = ArrayList<SavedEntry>()
    fwd.filter { it.fwdFrom != null }.groupBy { it.fwdFrom!! }.forEach { (n, l) -> rest += SavedEntry("src:$n", n, l.last()) }
    val unknown = fwd.filter { it.fwdFrom == null }
    if (unknown.isNotEmpty()) rest += SavedEntry("other", tr("Пересланные"), unknown.last())
    out += rest.sortedByDescending { it.last?.time ?: 0L }
    return out
}

/** Строка раздела: значок или аватар, название, последнее сообщение и время. */
@Composable
fun SavedRow(e: SavedEntry, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else Color.Transparent, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            e.key == "all" || e.key == "other" -> Box(Modifier.size(46.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Bookmark, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            e.key == "notes" -> Box(Modifier.size(46.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Edit, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onTertiary)
            }
            else -> Avatar(e.title, e.title, 46.dp)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(e.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            e.last?.let { l ->
                Text(
                    app.bag.messenger.data.locationDisplayText(l.text).ifBlank { l.preview() }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        e.last?.let { l ->
            Spacer(Modifier.width(6.dp))
            Text(listTime(l.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Режим «В виде чатов»: вместо ленты показан список разделов, как список чатов. */
@Composable
fun SavedList(msgs: List<Message>, contentPadding: PaddingValues, onSelect: (String) -> Unit) {
    val entries = remember(msgs) { savedEntries(msgs) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        items(entries, key = { it.key }) { e -> SavedRow(e, false) { onSelect(e.key) } }
    }
}

/** «1 чат», «2 чата», «5 чатов». */
private fun chatsWord(n: Int): String {
    val m100 = n % 100; val m10 = n % 10
    val w = when { m100 in 11..14 -> tr("чатов"); m10 == 1 -> tr("чат"); m10 in 2..4 -> tr("чата"); else -> tr("чатов") }
    return "$n $w"
}

/** Боковая панель «Избранного» справа: список разделов, касание фильтрует ленту. */
@Composable
fun SavedPanel(
    msgs: List<Message>, selected: String, asChats: Boolean, onSelect: (String) -> Unit,
    onAsChats: () -> Unit, onWallpaper: () -> Unit, onShortcut: () -> Unit, onClear: () -> Unit, onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    val entries = remember(msgs) { savedEntries(msgs) }
    val chatCount = entries.size - 1
    val shown = entries.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        ) {
            AnimatedVisibility(
                visible, Modifier.align(Alignment.CenterEnd),
                enter = slideInHorizontally { it } + fadeIn(), exit = slideOutHorizontally { it } + fadeOut(),
            ) {
                Surface(
                    Modifier.fillMaxHeight().fillMaxWidth(0.76f)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
                    shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(Modifier.padding(top = 14.dp)) {
                        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(52.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Bookmark, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onPrimary)
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(tr("Избранное"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(chatsWord(chatCount), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box {
                                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Меню")) }
                                DropdownMenu(menu, { menu = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    DropdownMenuItem({ Text(if (asChats) tr("В виде ленты") else tr("В виде чатов")) }, { menu = false; onAsChats(); onDismiss() })
                                    DropdownMenuItem({ Text(tr("Изменить обои")) }, { menu = false; onWallpaper() })
                                    DropdownMenuItem({ Text(tr("Создать ярлык")) }, { menu = false; onShortcut() })
                                    DropdownMenuItem({ Text(tr("Очистить историю")) }, { menu = false; onClear() })
                                }
                            }
                        }
                        TextField(
                            query, { query = it }, singleLine = true, placeholder = { Text(tr("Поиск")) },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            shape = RoundedCornerShape(24.dp),
                            colors = TextFieldDefaults.colors(
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                        LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            items(shown, key = { it.key }) { e -> SavedRow(e, e.key == selected) { onSelect(e.key); onDismiss() } }
                        }
                    }
                }
            }
        }
    }
}
