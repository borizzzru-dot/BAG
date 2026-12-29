@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.bag.messenger.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import app.bag.messenger.ui.theme.glassShape
import app.bag.messenger.ui.theme.mainNavigationChromeHeight
import app.bag.messenger.ui.theme.glassSpacing
import app.bag.messenger.ui.call.CallScreen
import app.bag.messenger.ui.call.GroupCallScreen
import app.bag.messenger.call.GPhase
import app.bag.messenger.ui.chat.ChatScreen
import app.bag.messenger.ui.chat.ContactProfileScreen
import app.bag.messenger.ui.chats.ArchiveScreen
import app.bag.messenger.ui.chats.ChatListScreen
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.MAIN_CHROME_PADDING_DP
import app.bag.messenger.ui.common.mainNavigationBarHeight
import app.bag.messenger.ui.common.mainNavigationItemHeight
import app.bag.messenger.ui.common.mainNavigationWidth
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
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // System Back and predictive Back do not call the chat toolbar callback.
    // Retire the old text-input session when its owning entry leaves the top.
    var previousChatEntry by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(backStack?.id) {
        val activeChat = backStack?.takeIf { isComposerDestination(it.destination.route) }?.id
        if (previousChatEntry != null && activeChat != previousChatEntry) {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
        previousChatEntry = activeChat
    }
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
            containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background,
            bottomBar = {
                if (tabs.any { it.route == route }) FloatingNavBar(
                    route, unread = state.chats.filter { !it.archived && !repo.isMuted(it) }.sumOf { it.unread },
                    me = state.profile?.name.orEmpty(), meId = repo.myId.orEmpty(),
                ) { goTab(it) }
            },
        ) { pad ->
            // Always reserve the measured navigation bar space, including enlarged fonts
            // and system insets. No list row or control may sit behind a glass panel.
            Column(Modifier.padding(pad).consumeWindowInsets(pad)) {
              androidx.compose.runtime.CompositionLocalProvider(app.bag.messenger.ui.theme.LocalBottomInset provides 0.dp) {
                // плашка «идёт звонок» поверх интерфейса, если звонок свёрнут
                val s = session
                AnimatedVisibility(s != null && minimized && !(s.video && remoteVideo != null)) {
                    if (s != null) ActiveCallBar(s.peerId, s.startedAt, s.phase) { minimized = false }
                }
                val gs = gsession
                AnimatedVisibility(gs != null && gMin) {
                    if (gs != null) ActiveGroupBar(gcalls.titleFor(gs.members), gs.startedAt, gs.phase) { gMin = false }
                }
                // The default Navigation Compose 700ms crossfade draws two full screens.
                // That is incorrect for a transparent chat: the old composer remains
                // visible while the tab bar appears. Only transitions touching a chat
                // switch atomically; other destinations retain their normal animation.
                NavHost(
                    nav, startDestination = "chats", modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                    enterTransition = {
                        if (requiresAtomicComposerTransition(initialState.destination.route, targetState.destination.route))
                            EnterTransition.None else fadeIn(tween(700))
                    },
                    exitTransition = {
                        if (requiresAtomicComposerTransition(initialState.destination.route, targetState.destination.route))
                            ExitTransition.None else fadeOut(tween(700))
                    },
                    popEnterTransition = {
                        if (requiresAtomicComposerTransition(initialState.destination.route, targetState.destination.route))
                            EnterTransition.None else fadeIn(tween(700))
                    },
                    popExitTransition = {
                        if (requiresAtomicComposerTransition(initialState.destination.route, targetState.destination.route))
                            ExitTransition.None else fadeOut(tween(700))
                    },
                ) {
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
                        // AnimatedContent may retain an old destination for one frame,
                        // including when a predictive gesture commits. Do not compose its
                        // input controls, overlays or any glass draw nodes off-route.
                        if (backStack?.id == e.id) ChatScreen(e.arguments?.getString("id").orEmpty(),
                            onBack = { nav.popBackStack() }, onOpenProfile = { goPeer(it) })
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
    // Four independent hit areas inside one capsule. No animated indicator can
    // overshoot a neighbor, and the measured height is available to Scaffold.
    val glassEnv = LocalGlass.current
    val glass = glassEnv != null
    val shape = glassShape(RoundedCornerShape(30.dp))
    val navigationHeight = mainNavigationBarHeight(mainNavigationChromeHeight().value).dp
    val edgePadding = glassSpacing(MAIN_CHROME_PADDING_DP.dp)
    val gap = 2.dp
    val tabHeight = mainNavigationItemHeight(navigationHeight.value, edgePadding.value).dp
    BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        val width = mainNavigationWidth(maxWidth.value, glass, edgePadding.value, gap.value).dp
        Surface(
            Modifier.width(width).testTag("bag-main-bottom-bar")
                .semantics {
                    testTagsAsResourceId = true
                    contentDescription = "Основная навигация"
                }.glassPanel(shape, shapeAdjusted = true), shape = shape,
            color = if (glass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 0.dp, shadowElevation = if (glass) 0.dp else 4.dp,
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = navigationHeight).padding(edgePadding),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { t ->
                    val sel = route == t.route
                    val bg by animateColorAsState(
                        if (sel && glass) MaterialTheme.colorScheme.primary.copy(alpha = if (glassEnv?.dark == true) .07f else .12f)
                        else if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        label = "tabBackground",
                    )
                    val fg by animateColorAsState(
                        if (sel && !glass) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        label = "tabForeground",
                    )
                    val tile = glassShape(RoundedCornerShape(24.dp))
                    Column(
                        Modifier.weight(1f).heightIn(min = tabHeight)
                            .clip(tile).background(bg, tile)
                            .then(if (glass && sel) Modifier.border(1.dp, Brush.linearGradient(
                                0f to Color.White.copy(alpha = .58f),
                                .44f to Color.Transparent,
                                1f to MaterialTheme.colorScheme.primary.copy(alpha = .32f),
                            ), tile) else Modifier)
                            .semantics {
                                selected = sel
                                contentDescription = if (t.route == "chats" && unread > 0)
                                    "${t.label}, непрочитанных: $unread" else t.label
                            }
                            .clickable(role = Role.Tab) { onSelect(t.route) }
                            .padding(horizontal = 1.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        when (t.route) {
                            "chats" -> if (unread > 0) androidx.compose.material3.BadgedBox(
                                badge = { androidx.compose.material3.Badge { Text(if (unread > 99) "99+" else unread.toString(), fontSize = 9.sp, maxLines = 1) } },
                            ) { Icon(if (sel) t.selected else t.icon, null, Modifier.size(20.dp), tint = fg) }
                            else Icon(if (sel) t.selected else t.icon, null, Modifier.size(20.dp), tint = fg)
                            "profile" -> app.bag.messenger.ui.common.Avatar(
                                me.ifBlank { "Я" }, meId, 20.dp,
                                modifier = if (sel) Modifier.border(1.dp, fg, androidx.compose.foundation.shape.CircleShape) else Modifier,
                            )
                            else -> Icon(if (sel) t.selected else t.icon, null, Modifier.size(20.dp), tint = fg)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(t.label, fontSize = 10.sp, lineHeight = 12.sp, color = fg,
                            softWrap = false, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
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
    LaunchedEffect(area, win) {
        val maxX = (area.width - win.width).coerceAtLeast(0).toFloat()
        val maxY = (area.height - win.height).coerceAtLeast(0).toFloat()
        drag = androidx.compose.ui.geometry.Offset(drag.x.coerceIn(-maxX, 0f), drag.y.coerceIn(0f, maxY))
    }
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp).onSizeChanged { area = it }) {
        Box(
            Modifier.align(Alignment.TopEnd)
                .offset { androidx.compose.ui.unit.IntOffset(drag.x.toInt(), drag.y.toInt()) }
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
