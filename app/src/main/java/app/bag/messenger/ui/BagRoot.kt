@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import android.net.Uri
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.bag.messenger.call.Phase
import app.bag.messenger.call.remoteVideoContent
import app.bag.messenger.call.shouldMirrorPreview
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.glassPanel
import app.bag.messenger.ui.call.CallScreen
import app.bag.messenger.ui.call.GroupCallScreen
import app.bag.messenger.call.GPhase
import app.bag.messenger.ui.chat.ChatScreen
import app.bag.messenger.ui.chat.ContactProfileScreen
import app.bag.messenger.ui.chats.ArchiveScreen
import app.bag.messenger.ui.chats.ChatListScreen
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalCalls
import app.bag.messenger.ui.common.LocalGroupCalls
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.durationText
import app.bag.messenger.ui.contacts.ContactsScreen
import app.bag.messenger.ui.more.CallHistoryScreen
import app.bag.messenger.ui.more.EditProfileScreen
import app.bag.messenger.ui.more.AboutScreen
import app.bag.messenger.ui.more.ProfileScreen
import app.bag.messenger.ui.more.rememberInstallAction
import app.bag.messenger.ui.settings.SettingsHomeScreen
import app.bag.messenger.ui.settings.SettingsSectionScreen
import app.bag.messenger.ui.onboarding.OnboardingScreen
import app.bag.messenger.ui.status.StatusesScreen
import kotlinx.coroutines.delay

private data class Tab(val route: String, val label: String, val icon: ImageVector, val selected: ImageVector)

private val tabs = listOf(
    Tab("chats", "Чаты", Icons.Outlined.ChatBubbleOutline, Icons.Filled.ChatBubble),
    Tab("contacts", "Контакты", Icons.Outlined.People, Icons.Filled.People),
    Tab("settings", "Настройки", Icons.Outlined.Settings, Icons.Filled.Settings),
    Tab("profile", "Профиль", Icons.Outlined.Person, Icons.Filled.Person),
)

@Composable
fun BagRoot(openChat: String?, onChatOpened: () -> Unit) {
    val repo = LocalRepo.current
    val calls = LocalCalls.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()

    val persistenceError by repo.persistenceError.collectAsStateWithLifecycle()
    LaunchedEffect(persistenceError) { persistenceError?.let { actions.toast(it) } }
    var onboardingDone by remember { mutableStateOf(repo.state.value.profile != null) }
    if (!onboardingDone || state.profile == null) {
        if (persistenceError != null && state.profile == null) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text("Хранилище BAG", style = MaterialTheme.typography.headlineSmall)
                Text(persistenceError.orEmpty(), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
                Text("Не удаляйте приложение. Если ошибка повторяется, сохраните данные устройства и обратитесь за поддержкой.", Modifier.padding(top = 8.dp))
            }
        } else OnboardingScreen { onboardingDone = true }
        return
    }

    val nav = rememberNavController()
    val session by calls.session.collectAsStateWithLifecycle()
    val gcalls = LocalGroupCalls.current
    val gsession by gcalls.session.collectAsStateWithLifecycle()
    var gMin by remember { mutableStateOf(false) }
    var minimized by remember { mutableStateOf(false) }
    val ended by calls.lastEnded.collectAsStateWithLifecycle()
    val remoteVideo by calls.remoteVideo.collectAsStateWithLifecycle()
    val pip by app.bag.messenger.PipState.active.collectAsStateWithLifecycle()

    LaunchedEffect(session == null) { if (session != null) minimized = false }
    LaunchedEffect(gsession == null) { if (gsession != null) gMin = false }
    LaunchedEffect(Unit) { gcalls.notices.collect { actions.toast(it) } }
    LaunchedEffect(pip) { if (pip) { minimized = false; gMin = false } }
    LaunchedEffect(ended) { ended?.let { actions.toast(it); calls.consumeEnded() } }
    fun goChat(id: String) {
        if (id.isBlank() || id.length > 128 || id.any { it.isISOControl() }) return
        nav.navigate("chat/${Uri.encode(id)}") { launchSingleTop = true }
    }
    fun goPeer(id: String) {
        if (id.isBlank() || id.length > 128 || id.any { it.isISOControl() }) return
        nav.navigate("peer/${Uri.encode(id)}") { launchSingleTop = true }
    }
    LaunchedEffect(openChat) {
        if (openChat != null) {
            val known = state.profile?.id == openChat || state.chats.any { it.id == openChat } ||
                state.contacts.any { it.id == openChat }
            if (known) goChat(openChat)
            onChatOpened()
        }
    }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    fun goTab(r: String) = nav.navigate(r) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true; restoreState = true
    }

    // автоматическая проверка обновлений при запуске
    val updater = app.bag.messenger.ui.common.LocalUpdater.current
    val upd by updater.state.collectAsStateWithLifecycle()
    val install = rememberInstallAction()
    LaunchedEffect(state.settings.autoUpdate) { if (state.settings.autoUpdate) updater.autoCheck() }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                if (tabs.any { it.route == route }) FloatingNavBar(
                    route, unread = state.chats.filter { !it.archived && !repo.isMuted(it) }.sumOf { it.unread },
                    me = state.profile?.name.orEmpty(), meId = repo.myId.orEmpty(),
                ) { goTab(it) }
            },
        ) { pad ->
            val underBar = LocalGlass.current != null && route == "chats"
            Column(Modifier.padding(if (underBar) PaddingValues(top = pad.calculateTopPadding()) else pad).consumeWindowInsets(pad)) {
              androidx.compose.runtime.CompositionLocalProvider(app.bag.messenger.ui.theme.LocalBottomInset provides (if (underBar) pad.calculateBottomPadding() else 0.dp)) {
                // плашка «идёт звонок» поверх интерфейса, если звонок свёрнут
                val s = session
                AnimatedVisibility(s != null && minimized && !(s.video && remoteVideo != null)) {
                    if (s != null) ActiveCallBar(s.peerId, s.startedAt, s.phase) { minimized = false }
                }
                val gs = gsession
                AnimatedVisibility(gs != null && gMin) {
                    if (gs != null) ActiveGroupBar(gcalls.titleFor(gs.members), gs.startedAt, gs.phase) { gMin = false }
                }
                NavHost(nav, startDestination = "chats", modifier = Modifier.weight(1f)) {
                    composable("chats") {
                        ChatListScreen(
                            onOpenChat = { goChat(it) },
                            onOpenProfile = { goTab("profile") },
                            onOpenStatuses = { nav.navigate("status") },
                            onOpenArchive = { nav.navigate("archive") },
                            onOpenContacts = { nav.navigate("contacts") },
                            onOpenCalls = { nav.navigate("calls") },
                            onOpenFavorites = { state.profile?.id?.let { goChat(it) } },
                            onOpenQr = { nav.navigate("qr") },
                        )
                    }
                    composable("contacts") { ContactsScreen(onOpenChat = { goChat(it) }, onOpenProfile = { goPeer(it) }) }
                    composable("status") { StatusesScreen(onBack = { nav.popBackStack() }, onOpenChat = { goChat(it) }) }
                    composable("profile") {
                        ProfileScreen(
                            onEdit = { nav.navigate("editprofile") },
                            onCalls = { nav.navigate("calls") },
                            onArchive = { nav.navigate("archive") },
                            onFavorites = { state.profile?.id?.let { goChat(it) } },
                            onStatuses = { nav.navigate("status") },
                        )
                    }
                    composable("about") { AboutScreen(onBack = { nav.popBackStack() }) }
                    composable("chat/{id}") { e ->
                        ChatScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }, onOpenProfile = { goPeer(it) })
                    }
                    composable("peer/{id}") { e ->
                        ContactProfileScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }, onOpenChat = { goChat(it) })
                    }
                    composable("archive") { ArchiveScreen(onBack = { nav.popBackStack() }, onOpenChat = { goChat(it) }) }
                    composable("qr") { app.bag.messenger.ui.more.QrScreen(onBack = { nav.popBackStack() }, onOpenChat = { goChat(it) }) }
                    composable("calls") { CallHistoryScreen(onBack = { nav.popBackStack() }) }
                    composable("editprofile") { EditProfileScreen(onBack = { nav.popBackStack() }) }
                    composable("settings") {
                        SettingsHomeScreen(onOpen = { key -> nav.navigate(if (key == "about") "about" else "set/$key") })
                    }
                    composable("set/{key}") { e ->
                        SettingsSectionScreen(e.arguments?.getString("key").orEmpty(), onBack = { nav.popBackStack() }, onEditProfile = { nav.navigate("editprofile") })
                    }
                }
              }
            }
        }

        (upd as? app.bag.messenger.net.UpdateState.Available)?.let { a ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { updater.dismiss() },
                title = { Text("Доступно обновление ${a.info.version}") },
                text = { Text(a.info.notes.ifBlank { "Новая версия BAG готова к установке." }) },
                confirmButton = { androidx.compose.material3.TextButton({ install(a.info) }) { Text("Обновить") } },
                dismissButton = { androidx.compose.material3.TextButton({ updater.dismiss() }) { Text("Позже") } },
            )
        }

        // свёрнутый видеозвонок: маленькое окно собеседника поверх любого экрана, его можно двигать
        val sv = session
        if (sv != null && sv.video && remoteVideo != null && minimized) {
            val mirror = shouldMirrorPreview(remoteVideoContent(sv.peerSharing), state.settings.vidMirrorSelf, state.settings.vidMirrorRemote)
            FloatingCallWindow(remoteVideo, calls.eglBase, mirror = mirror) { minimized = false }
        }

        // экран звонка — поверх всего
        AnimatedVisibility(session != null && !minimized) {
            session?.let { CallScreen(it, onMinimize = { minimized = true }) }
        }
        AnimatedVisibility(gsession != null && !gMin) {
            gsession?.let { GroupCallScreen(it, onMinimize = { gMin = true }) }
        }
    }
}

@Composable
private fun FloatingNavBar(route: String?, unread: Int, me: String, meId: String, onSelect: (String) -> Unit) {
    // Размеры сняты со скриншота-образца: панель высотой 55 dp, вкладки по ширине подписи, плашка выбранной 47 dp
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        val glass = LocalGlass.current != null
        val barShape = RoundedCornerShape(28.dp)
        Surface(
            Modifier.fillMaxWidth().glassPanel(barShape), shape = barShape,
            color = if (glass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = if (glass) 0.dp else 6.dp, shadowElevation = if (glass) 0.dp else 14.dp,
        ) {
            // «жидкий» индикатор: плашка выбранной вкладки не мигает цветом, а плывёт между вкладками на пружине
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(4.dp)) {
                val gap = 4.dp
                val fontScale = LocalDensity.current.fontScale
                // Иконки всегда доступны; при очень узком экране/крупном шрифте подпись
                // может переноситься на две строки. Полное имя есть в семантике TalkBack.
                val compact = maxWidth < 300.dp || fontScale > 1.3f
                val avail = (maxWidth - gap * (tabs.size - 1)).coerceAtLeast(0.dp)
                val widths = List(tabs.size) { avail / tabs.size }
                val idx = tabs.indexOfFirst { it.route == route }.coerceAtLeast(0)
                val spec = androidx.compose.animation.core.spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.55f, stiffness = 380f)
                val pillX by androidx.compose.animation.core.animateDpAsState(widths.take(idx).fold(0.dp) { acc, w -> acc + w + gap }, spec, label = "pillX")
                val pillW by androidx.compose.animation.core.animateDpAsState(widths[idx], spec, label = "pillW")
                Box(Modifier.height(if (compact) (22.dp + 34.dp * fontScale.coerceAtMost(2f)) else 52.dp)) {
                    Box(
                        Modifier.offset(x = pillX).width(pillW).fillMaxHeight()
                            .clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                            .then(if (glass) Modifier.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.7f), Color.White.copy(alpha = 0.05f))), RoundedCornerShape(24.dp)) else Modifier),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        tabs.forEachIndexed { i, t ->
                            val sel = route == t.route
                            val fg by animateColorAsState(if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, label = "tabFg")
                            val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                            val pressed by src.collectIsPressedAsState()
                            val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.92f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 500f), label = "tabScale")
                            Column(
                                Modifier.width(widths[i]).fillMaxHeight().clip(RoundedCornerShape(24.dp))
                                    .semantics { selected = sel; contentDescription = if (t.route == "chats" && unread > 0) "${t.label}, непрочитанных: $unread" else t.label }
                                    .clickable(src, null, role = Role.Tab) { onSelect(t.route) }
                                    .graphicsLayer { scaleX = scale; scaleY = scale },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                            ) {
                                when (t.route) {
                                    // счётчик непрочитанных на значке «Чаты»
                                    "chats" -> if (unread > 0) androidx.compose.material3.BadgedBox(
                                        badge = { androidx.compose.material3.Badge { Text(if (unread > 99) "99+" else unread.toString()) } },
                                    ) { Icon(if (sel) t.selected else t.icon, null, Modifier.size(22.dp), tint = fg) }
                                    else Icon(if (sel) t.selected else t.icon, null, Modifier.size(22.dp), tint = fg)
                                    // на вкладке «Профиль» вместо значка — своя аватарка
                                    "profile" -> app.bag.messenger.ui.common.Avatar(
                                        me.ifBlank { "Я" }, meId, 24.dp,
                                        modifier = if (sel) Modifier.border(1.5.dp, fg, androidx.compose.foundation.shape.CircleShape) else Modifier,
                                    )
                                    else -> Icon(if (sel) t.selected else t.icon, null, Modifier.size(22.dp), tint = fg)
                                }
                                Text(t.label, fontSize = 11.sp, lineHeight = 13.sp, color = fg, maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingCallWindow(track: org.webrtc.VideoTrack?, egl: org.webrtc.EglBase, mirror: Boolean, onOpen: () -> Unit) {
    var drag by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var area by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var win by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged { area = it }) {
        Box(
            Modifier.align(Alignment.TopEnd)
                .offset { androidx.compose.ui.unit.IntOffset(drag.x.toInt(), drag.y.toInt()) }
                .statusBarsPadding().padding(12.dp)
                .size(width = 120.dp, height = 170.dp)
                .onSizeChanged { win = it }
                .clip(RoundedCornerShape(18.dp)).background(Color.Black)
                .pointerInput(Unit) {
                    detectDragGestures { change, amount ->
                        change.consume()
                        val maxX = (area.width - win.width).coerceAtLeast(0).toFloat()
                        val maxY = (area.height - win.height).coerceAtLeast(0).toFloat()
                        drag = androidx.compose.ui.geometry.Offset((drag.x + amount.x).coerceIn(-maxX, 0f), (drag.y + amount.y).coerceIn(0f, maxY))
                    }
                }
                .pointerInput(Unit) { detectTapGestures { onOpen() } },
        ) {
            app.bag.messenger.ui.call.VideoView(track, egl, mirror = mirror, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun ActiveCallBar(peerId: String, startedAt: Long?, phase: Phase, onClick: () -> Unit) {
    val repo = LocalRepo.current
    val elapsed by produceState(0, startedAt) {
        while (true) { value = startedAt?.let { ((System.currentTimeMillis() - it) / 1000).toInt() } ?: 0; delay(1000) }
    }
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF2E9E5B)).statusBarsPadding().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Call, null, tint = Color.White)
        Spacer(Modifier.width(8.dp))
        Text(
            "${repo.nameOf(peerId)} · " + if (startedAt != null) durationText(elapsed) else if (phase == Phase.RINGING) "вызов…" else "соединение…",
            color = Color.White,
        )
        Spacer(Modifier.weight(1f))
        Text("Вернуться", color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

/** Плашка «идёт групповой звонок», когда экран звонка свёрнут. */
@Composable
private fun ActiveGroupBar(title: String, startedAt: Long?, phase: GPhase, onClick: () -> Unit) {
    val elapsed by produceState(0, startedAt) {
        while (true) { value = startedAt?.let { ((System.currentTimeMillis() - it) / 1000).toInt() } ?: 0; delay(1000) }
    }
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF2E9E5B)).statusBarsPadding().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Call, null, tint = Color.White)
        Spacer(Modifier.width(8.dp))
        Text(
            "$title · " + if (startedAt != null) durationText(elapsed) else if (phase == GPhase.RINGING) "приглашение…" else "соединение…",
            color = Color.White, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.weight(1f))
        Text("Вернуться", color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}
