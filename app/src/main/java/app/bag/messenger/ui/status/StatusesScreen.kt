@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.status

import app.bag.messenger.i18n.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.AppState
import app.bag.messenger.data.Story
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.EmptyState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.listTime
import app.bag.messenger.ui.theme.BagCyan
import app.bag.messenger.ui.theme.BagLime
import app.bag.messenger.ui.theme.BagMagenta
import app.bag.messenger.ui.theme.BagOrange
import app.bag.messenger.ui.theme.BagViolet

val StoryColors: List<Pair<Color, Color>> = listOf(
    BagViolet to BagMagenta, BagCyan to BagViolet, BagOrange to BagMagenta, BagLime to BagCyan, Color(0xFF1B1035) to BagViolet,
    Color(0xFF173D46) to Color(0xFF0F766E), Color(0xFF62422A) to Color(0xFFC76E47),
    Color(0xFF203050) to Color(0xFF4169A8), Color(0xFF351F3D) to Color(0xFF87517A),
    Color(0xFF24272B) to Color(0xFF4A555E),
)

/** Кольцо вокруг аватара: цветное, пока есть непросмотренные статусы, серое — когда всё просмотрено. */
internal fun storyRing(allSeen: Boolean): Brush =
    if (allSeen) SolidColor(Color.Gray.copy(alpha = 0.55f)) else Brush.sweepGradient(listOf(BagCyan, BagViolet, BagMagenta, BagOrange, BagCyan))

@Composable
fun StatusesScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    val now by rememberStoryClock()
    val active = activeStories(state.stories, now)
    val mine = active.filter { it.authorId == me.id }.sortedBy { it.time }
    val byAuthor = otherStoryGroups(state, now = now)
    val hiddenGroups = otherStoryGroups(state, hidden = true, now = now)
    val myViews = mine.sumOf { state.storyStats[it.sid]?.views?.size ?: 0 }
    val myComments = state.storyComments.count { c -> mine.any { it.sid == c.sid } }

    var composing by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Pair<List<List<Story>>, Int>?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text(tr("Статусы"), fontWeight = FontWeight.SemiBold) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().clickable { if (mine.isEmpty()) composing = true else viewing = listOf(mine) to 0 }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        Avatar(me.name, me.id, 56.dp)
                        Box(Modifier.align(Alignment.BottomEnd).size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape).clickable { composing = true }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, tr("Добавить статус"), Modifier.size(16.dp), tint = Color.White)
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(tr("Мой статус"), fontWeight = FontWeight.SemiBold)
                        Text(if (mine.isEmpty()) tr("Добавить историю") else "${mine.size} · ${listTime(mine.last().time)}" + (if (state.pendingOps.any { it.type == "status" && mine.any { story -> story.sid == it.targetId } }) tr(" · Отправка…") else "") + (if (myViews > 0) " · 👁 $myViews" else "") + (if (myComments > 0) " · 💬 $myComments" else ""), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
            if (byAuthor.isEmpty()) item { EmptyState(tr("Статусов пока нет"), tr("Здесь появятся статусы ваших контактов"), Modifier.padding(top = 24.dp), action = tr("Добавить статус"), onAction = { composing = true }) }
            items(byAuthor, key = { it.first }) { (author, list) ->
                val seen = list.all { it.sid in state.storySeen }
                val comments = state.storyComments.count { c -> list.any { it.sid == c.sid } }
                Row(Modifier.fillMaxWidth().clickable { viewing = byAuthor.map { it.second } to byAuthor.indexOfFirst { it.first == author } }.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.border(3.dp, storyRing(seen), CircleShape).padding(4.dp)) { Avatar(repo.nameOf(author), author, 52.dp) }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(repo.nameOf(author), fontWeight = if (seen) FontWeight.Normal else FontWeight.SemiBold)
                        Text("${list.size} · " + listTime(list.last().time) + (if (list.any { it.repostFrom != null }) tr(" · репост") else "") + (if (comments > 0) " · 💬 $comments" else ""), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (hiddenGroups.isNotEmpty()) {
                item { Text(tr("Скрытые статусы"), Modifier.padding(16.dp, 20.dp, 16.dp, 4.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
                items(hiddenGroups, key = { "h" + it.first }) { (author, list) ->
                    Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(repo.nameOf(author), author, 44.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(repo.nameOf(author), fontWeight = FontWeight.SemiBold)
                            Text(tr("Новых: ⟦1⟧", list.size), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({ repo.hideStoryAuthor(author, false) }) { Text(tr("Показать")) }
                    }
                }
            }
        }
    }
    if (composing) ComposeStory(onDismiss = { composing = false })
    viewing?.let { v -> StoryViewer(v.first, v.second, onClose = { viewing = null }, onOpenChat = { viewing = null; onOpenChat(it) }) }
}

/** Свёрнутые истории: до трёх наложенных кружков рядом с заголовком списка чатов. Нажатие разворачивает ленту. */
@Composable
fun StoriesMini(onClick: () -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    val now by rememberStoryClock()
    val active = activeStories(state.stories, now)
    val ids = buildList {
        if (active.any { it.authorId == me.id }) add(me.id)
        otherStoryGroups(state, now = now).forEach { add(it.first) }
    }.take(3)
    if (ids.isEmpty()) return
    Box(Modifier.padding(end = 10.dp).width((32 + 20 * (ids.size - 1)).dp).height(32.dp).clickable(onClick = onClick)) {
        ids.forEachIndexed { i, id ->
            Box(
                Modifier.offset(x = (20 * i).dp).size(32.dp).background(MaterialTheme.colorScheme.background, CircleShape)
                    .border(2.dp, storyRing(id != me.id && active.filter { it.authorId == id }.all { it.sid in state.storySeen }), CircleShape).padding(3.dp),
            ) { Avatar(if (id == me.id) me.name else repo.nameOf(id), id, 26.dp) }
        }
    }
}

/** Лента историй над списком чатов: своя с «+», затем контакты с цветным кольцом. */
@Composable
fun StoriesBar(onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    val now by rememberStoryClock()
    val active = activeStories(state.stories, now)
    val mine = active.filter { it.authorId == me.id }.sortedBy { it.time }
    val others = otherStoryGroups(state, now = now)
    var composing by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Pair<List<List<Story>>, Int>?>(null) }
    androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "me") {
            Column(Modifier.width(66.dp).clickable { if (mine.isEmpty()) composing = true else viewing = listOf(mine) to 0 }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Box(Modifier.then(if (mine.isNotEmpty()) Modifier.border(2.5.dp, Brush.sweepGradient(listOf(BagCyan, BagViolet, BagMagenta, BagOrange, BagCyan)), CircleShape).padding(3.dp) else Modifier.padding(3.dp))) { Avatar(me.name, me.id, 54.dp) }
                    Box(Modifier.align(Alignment.BottomEnd).size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape).clickable { composing = true }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Add, tr("Добавить статус"), Modifier.size(15.dp), tint = Color.White)
                    }
                }
                Text(me.name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
        }
        items(others, key = { it.first }) { (author, list) ->
            Column(Modifier.width(66.dp).clickable { viewing = others.map { it.second } to others.indexOfFirst { it.first == author } }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.border(2.5.dp, storyRing(list.all { it.sid in state.storySeen }), CircleShape).padding(3.dp)) { Avatar(repo.nameOf(author), author, 54.dp) }
                Text(repo.nameOf(author), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (composing) ComposeStory(onDismiss = { composing = false })
    viewing?.let { v -> StoryViewer(v.first, v.second, onClose = { viewing = null }, onOpenChat = { viewing = null; onOpenChat(it) }) }
}
