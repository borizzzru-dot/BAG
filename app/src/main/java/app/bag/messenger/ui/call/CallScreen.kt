package app.bag.messenger.ui.call

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import android.content.res.Configuration
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.call.CallSession
import app.bag.messenger.call.localCameraContent
import app.bag.messenger.call.remoteVideoContent
import app.bag.messenger.call.shouldMirrorPreview
import app.bag.messenger.call.Phase
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalCalls
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.durationText
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.VideoTrack

private val Green = Color(0xFF2EBD6B)
private val Red = Color(0xFFE5484D)

@Composable
fun CallScreen(s: CallSession, onMinimize: () -> Unit, onOpenChat: () -> Unit = onMinimize) {
    val calls = LocalCalls.current
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val remote by calls.remoteVideo.collectAsStateWithLifecycle()
    val local by calls.localVideo.collectAsStateWithLifecycle()
    val epoch by calls.cameraEpoch.collectAsStateWithLifecycle()
    val appState by repo.state.collectAsStateWithLifecycle()
    val cfg = appState.settings
    val front by calls.frontCam.collectAsStateWithLifecycle()
    val selfMirror = shouldMirrorPreview(localCameraContent(front), cfg.vidMirrorSelf, cfg.vidMirrorRemote)
    val remoteMirror = shouldMirrorPreview(remoteVideoContent(s.peerSharing), cfg.vidMirrorSelf, cfg.vidMirrorRemote)
    var gear by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }   // нажатие на экран прячет и возвращает панели
    val name = repo.nameOf(s.peerId)
    val elapsed by produceState(0, s.startedAt) {
        while (true) { value = s.startedAt?.let { ((System.currentTimeMillis() - it) / 1000).toInt() } ?: 0; delay(500) }
    }
    val ringingIn = s.incoming && s.phase == Phase.RINGING
    val status = when {
        s.phase == Phase.ACTIVE -> durationText(elapsed)
        ringingIn -> if (s.video) tr("Входящий видеозвонок") else tr("Входящий звонок")
        s.phase == Phase.RINGING -> tr("Вызов…")
        else -> tr("Соединение…")
    }

    val pip by app.bag.messenger.PipState.active.collectAsStateWithLifecycle()
    val videoShown = s.video && remote != null
    if (pip) {
        // маленькое окно поверх других приложений: только собеседник
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (videoShown) RemoteVideo(remote, calls.eglBase, remoteMirror)
            else Avatar(name, s.peerId, 72.dp)
        }
        return
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var swapped by remember { mutableStateOf(false) }
    var shareDialog by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var previewArea by remember { mutableStateOf(IntSize.Zero) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var headerHeightPx by remember { mutableStateOf(0) }
    val headerHeight = with(LocalDensity.current) { headerHeightPx.toDp() }.coerceAtLeast(64.dp)
    val localShown = s.video && local != null && s.camOn
    val display = callDisplayPolicy(
        activeVideo = s.video && s.phase == Phase.ACTIVE, remoteAvailable = videoShown,
        controlsRequested = controls, localAvailable = localShown, showSelfPreference = cfg.vidShowSelf,
        swapRequested = swapped, modalOpen = shareDialog || gear,
    )
    val immersive = display.immersive
    val swap = display.swap
    UseImmersiveCallBars(immersive)
    LaunchedEffect(s.video, s.phase, videoShown) {
        if (!s.video || s.phase != Phase.ACTIVE || !videoShown) controls = true
    }
    val toggleChrome by rememberUpdatedState<() -> Unit>({
        if (s.video && s.phase == Phase.ACTIVE && videoShown) {
            controls = !controls
            gear = false
        }
    })
    BackHandler {
        if (immersive) controls = true else onMinimize()
    }
    LaunchedEffect(previewArea, previewSize) {
        if (previewArea.width > 0 && previewSize.width > 0) {
            drag = Offset(drag.x.coerceIn(-(previewArea.width - previewSize.width).coerceAtLeast(0).toFloat(), 0f),
                drag.y.coerceIn(0f, (previewArea.height - previewSize.height).coerceAtLeast(0).toFloat()))
        }
    }
    Box(Modifier.fillMaxSize().background(if (immersive) Brush.verticalGradient(listOf(Color.Black, Color.Black)) else Brush.verticalGradient(listOf(Color(0xFF3A1A86), Color(0xFF1B0B3A), Color(0xFF12032E)))).pointerInput(Unit) { detectTapGestures { toggleChrome() } }) {
        // слой с аватаром виден всегда: пока нет первого кадра видео, экран не «чёрный»
        if (display.showChrome) Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(name, s.peerId, 144.dp)
            Text(name, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp))
            Text(status, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            if (ringingIn) {
                val cc = remember(s.peerId, appState.contacts, appState.messages, appState.calls) { repo.callerContext(s.peerId) }
                if (!cc.inContacts) Column(
                    Modifier.padding(top = 20.dp, start = 32.dp, end = 32.dp).background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp)).padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(tr("Нет в ваших контактах"), color = Color(0xFFFFD27A), fontWeight = FontWeight.SemiBold)
                    Text("ID: @${s.peerId}", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (cc.messages == 0 && cc.callsBefore == 0) tr("Раньше не писал(а) и не звонил(а) вам")
                        else tr("Раньше: сообщений ⟦1⟧, звонков ⟦2⟧", cc.messages, cc.callsBefore) + if (cc.firstContact > 0) tr(", первый контакт ") + app.bag.messenger.ui.chat.whenText(cc.firstContact) else "",
                        color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    androidx.compose.material3.TextButton({ repo.addContact(s.peerId, name) }) { Text(tr("Добавить в контакты"), color = Color.White) }
                }
            }
            if (s.phase == Phase.ACTIVE && s.route.isNotEmpty()) {
                Text(if (s.route == "relay") tr("Через TURN-сервер") else tr("Прямое соединение (P2P)"), color = Color.White.copy(alpha = 0.45f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
            if (s.phase == Phase.ACTIVE && s.enc.isNotEmpty()) {
                Text(
                    if (s.enc == "on") tr("Дополнительное шифрование кадров подтверждено (AES-GCM)") else tr("Проверяем дополнительное шифрование кадров (AES-GCM)"),
                    color = Color.White.copy(alpha = 0.45f), style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, start = 24.dp, end = 24.dp),
                )
            }
            if (s.phase != Phase.ACTIVE && s.ice.isNotEmpty()) {
                Text(tr("Соединение: ⟦1⟧", s.ice), color = Color.White.copy(alpha = 0.45f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        }
        // Tapping the stage changes chrome only. The thumbnail controls the selected track.
        if (videoShown || (swap && localShown)) {
            val bigTrack = if (swap) local else remote
            // Отражение зависит от содержимого окна, а не от его размера или позиции.
            val bigMirror = if (swap) selfMirror else remoteMirror
            key(swap, epoch) {
                if (!swap && s.peerSharing) {
                    // экран собеседника показываем целиком; щипок — приближение, двойной тап — сброс
                    var zoom by remember { mutableFloatStateOf(1f) }
                    var pan by remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
                    var box by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }
                    Box(
                        Modifier.fillMaxSize().background(Color.Black).onSizeChanged { box = it }
                            .pointerInput(Unit) {
                                detectTransformGestures { _, p, z, _ ->
                                    zoom = (zoom * z).coerceIn(1f, 5f)
                                    val mx = box.width * (zoom - 1f) / 2f
                                    val my = box.height * (zoom - 1f) / 2f
                                    pan = Offset((pan.x + p.x).coerceIn(-mx, mx), (pan.y + p.y).coerceIn(-my, my))
                                }
                            }
                            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom = 1f; pan = Offset.Zero }, onTap = { toggleChrome() }) },
                        contentAlignment = Alignment.Center,
                    ) {
                        RemoteVideo(bigTrack, calls.eglBase, bigMirror,
                            Modifier.graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
                            onRotation = { zoom = 1f; pan = Offset.Zero })
                    }
                } else if (!swap) {
                    RemoteVideo(bigTrack, calls.eglBase, bigMirror)
                } else {
                    VideoView(bigTrack, calls.eglBase, mirror = bigMirror, Modifier.fillMaxSize())
                }
            }
        }
        if (shareDialog) ShareDialog(onStart = { shareDialog = false; actions.shareScreen() }, onDismiss = { shareDialog = false })
        if (s.sharing && display.showChrome) Text(
            if (s.shareAudio) tr("● Вы показываете экран со звуком") else tr("● Вы показываете экран"),
            Modifier.align(Alignment.TopStart).statusBarsPadding().displayCutoutPadding()
                .padding(start = 16.dp, top = headerHeight + 4.dp, end = if (display.showSelf) (if (landscape) 168.dp else 123.dp) else 16.dp).widthIn(max = 210.dp)
                .background(Color(0xFFE5484D), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
            color = Color.White, style = MaterialTheme.typography.labelMedium,
        )
        // маленькое окно: своё видео (или собеседник, если окна поменяли местами)
        if (display.showSelf) {
            // Drag only inside the area below the real measured toolbar and system insets.
            Box(Modifier.fillMaxSize().statusBarsPadding().displayCutoutPadding().navigationBarsPadding()
                .padding(top = if (display.showChrome) headerHeight else 0.dp)
                .padding(12.dp).onSizeChanged { previewArea = it }) {
              Box(
                Modifier.align(Alignment.TopEnd)
                    .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
                    .width(if (landscape) 144.dp else 99.dp).aspectRatio(if (landscape) 1.6f else 0.62f)
                    .onSizeChanged { previewSize = it }
                    .clip(RoundedCornerShape(16.dp))
                    .pointerInput(remote != null) { detectTapGestures { if (remote != null) swapped = !swapped } }
                    .pointerInput(landscape) {
                        detectDragGestures { change, amount ->
                            change.consume()
                            val maxX = (previewArea.width - previewSize.width).coerceAtLeast(0).toFloat()
                            val maxY = (previewArea.height - previewSize.height).coerceAtLeast(0).toFloat()
                            drag = Offset((drag.x + amount.x).coerceIn(-maxX, 0f), (drag.y + amount.y).coerceIn(0f, maxY))
                        }
                    },
            ) {
                key(swap, epoch) {
                    if (swap) RemoteVideo(remote, calls.eglBase, remoteMirror)
                    else VideoView(local, calls.eglBase, selfMirror, Modifier.fillMaxSize())
                }
              }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            display.showChrome, Modifier.align(Alignment.TopStart),
            enter = androidx.compose.animation.slideInVertically { -it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically { -it } + androidx.compose.animation.fadeOut(),
        ) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().displayCutoutPadding()
            .onSizeChanged { headerHeightPx = it.height }
            .then(if (videoShown || (swap && localShown)) Modifier.background(Color.Black.copy(alpha = 0.32f)) else Modifier)
            .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onMinimize) { Icon(Icons.Default.KeyboardArrowDown, tr("Свернуть"), tint = Color.White) }
            if (s.video && !ringingIn) Box {
                IconButton({ gear = true }) { Icon(Icons.Default.Settings, tr("Параметры видео"), tint = Color.White, modifier = Modifier.size(20.dp)) }
                androidx.compose.material3.DropdownMenu(gear, { gear = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    @Composable fun check(label: String, on: Boolean, click: () -> Unit) = androidx.compose.material3.DropdownMenuItem(
                        { Text(label) }, { click() },
                        trailingIcon = { androidx.compose.material3.Switch(on, { click() }) },
                    )
                    check(tr("Зеркало фронтальной камеры (только мне)"), cfg.vidMirrorSelf) { repo.updateSettingsNow { it.copy(vidMirrorSelf = !it.vidMirrorSelf) } }
                    check(tr("Зеркало собеседника (только мне)"), cfg.vidMirrorRemote) { repo.updateSettingsNow { it.copy(vidMirrorRemote = !it.vidMirrorRemote) } }
                    check(tr("Показывать своё окно"), cfg.vidShowSelf) { repo.updateSettings { it.copy(vidShowSelf = !it.vidShowSelf) } }
                    if (s.phase == Phase.ACTIVE) androidx.compose.material3.DropdownMenuItem(
                        { Text(if (s.sharing) tr("Остановить показ экрана") else tr("Показать экран")) },
                        { gear = false; if (s.sharing) calls.stopScreenShare() else shareDialog = true },
                        leadingIcon = { Icon(if (s.sharing) Icons.Default.StopScreenShare else Icons.Default.ScreenShare, null) },
                    )
                }
            }
            // Contact text and signal quality share a measured row: text is flexible,
            // controls reserve their own width, and the status/cutout insets are consumed.
            if (videoShown || (swap && localShown)) Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(name, color = Color.White, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (s.phase == Phase.ACTIVE) {
                val q by calls.quality.collectAsStateWithLifecycle()
                QualityBadge(listOf(name to q), s.route == "relay")
            }
        }
        }

        androidx.compose.animation.AnimatedVisibility(
            display.showChrome, Modifier.align(Alignment.BottomCenter),
            enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
        ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (ringingIn) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 56.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    RoundButton(Icons.Default.CallEnd, tr("Отклонить"), Red) { calls.decline() }
                    RoundButton(if (s.video) Icons.Default.Videocam else Icons.Default.Call, tr("Принять"), Green) { actions.acceptCall() }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Toggle(if (s.micOn) Icons.Default.Mic else Icons.Default.MicOff, if (s.btOn) tr("Микрофон гарнитуры") else tr("Микрофон"), s.micOn, badge = if (s.btOn && s.micOn) Icons.Default.Bluetooth else null) { calls.toggleMic() }
                    if (s.video) {
                        val camLit = s.camOn && local != null
                        Toggle(if (camLit) Icons.Default.Videocam else Icons.Default.VideocamOff, tr("Камера"), camLit) {
                            if (local == null) actions.enableCamera() else calls.toggleCamera()
                        }
                        if (local != null) Toggle(Icons.Default.Cameraswitch, tr("Переключить камеру"), false) { calls.switchCamera() }
                    } else if (s.phase == Phase.ACTIVE) {
                        // аудиозвонок: камеру можно включить в любой момент — звонок станет видеозвонком
                        Toggle(Icons.Default.VideocamOff, tr("Включить камеру"), false) { actions.enableCamera() }
                    }
                    if (s.btAvailable) {
                        Toggle(if (s.btOn) Icons.Default.BluetoothAudio else Icons.Default.BluetoothDisabled, if (s.btOn) tr("Гарнитура Bluetooth") else tr("Включить гарнитуру"), s.btOn) { calls.toggleBluetooth() }
                    }
                    // показ экрана перенесён в меню-шестерёнку вверху слева (только в видеозвонке); в аудиозвонке кнопка остаётся здесь
                    if (s.phase == Phase.ACTIVE && !s.video) Toggle(if (s.sharing) Icons.Default.StopScreenShare else Icons.Default.ScreenShare, if (s.sharing) tr("Остановить показ экрана") else tr("Показать экран"), s.sharing) {
                        if (s.sharing) calls.stopScreenShare() else shareDialog = true
                    }
                    Toggle(if (s.speakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeOff, tr("Громкая связь"), s.speakerOn) { calls.toggleSpeaker() }
                    RoundButton(Icons.Default.CallEnd, tr("Завершить"), Red) { calls.hangUp() }
                }
                if (s.phase == Phase.ACTIVE) androidx.compose.material3.TextButton(onOpenChat) {
                    Text(tr("Открыть чат"), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        }
    }
}

@Composable
internal fun RoundButton(icon: ImageVector, desc: String, color: Color, onClick: () -> Unit) {
    Box(Modifier.size(72.dp).clip(CircleShape).background(color).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(32.dp))
    }
}

/** Включено — горит зелёным; выключено — не горит, значок перечёркнут (…Off). */
@Composable
internal fun Toggle(icon: ImageVector, desc: String, on: Boolean, badge: ImageVector? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(if (on) Green else Color.White.copy(alpha = 0.18f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Color.White.copy(alpha = if (on) 1f else 0.7f))
        if (badge != null) {
            Box(Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(badge, null, tint = Green, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** One receiver layout for every slot, independent of device orientation and controls. */
@Composable
internal fun RemoteVideo(
    track: VideoTrack?, egl: EglBase, mirror: Boolean,
    modifier: Modifier = Modifier, onRotation: () -> Unit = {}, onOrientation: (Boolean) -> Unit = {},
) {
    key(track) {
        var landscape by remember { mutableStateOf<Boolean?>(null) }
        Box(Modifier.fillMaxSize().background(if (landscape == null) Color.Transparent else Color.Black)) {
            VideoView(track, egl, mirror, modifier.fillMaxSize(), fitFrame = true) { w, h ->
                if (w > 0 && h > 0) {
                    val horizontal = w > h
                    if (landscape != null && landscape != horizontal) onRotation()
                    if (landscape != horizontal) onOrientation(horizontal)
                    landscape = horizontal
                }
            }
        }
    }
}

@Composable
fun VideoView(track: VideoTrack?, egl: EglBase, mirror: Boolean, modifier: Modifier, fitFrame: Boolean = false, onSize: ((Int, Int) -> Unit)? = null) {
    val view = remember { mutableStateOf<TextureVideoView?>(null) }
    AndroidView(
        factory = { c -> TextureVideoView(c, fitFrame).apply { start(egl.eglBaseContext, mirror); onFrameSize = onSize }.also { view.value = it } },
        modifier = modifier,
        update = { it.setMirror(mirror); it.onFrameSize = onSize },
        onRelease = { it.stop() },
    )
    androidx.compose.runtime.LaunchedEffect(mirror, view.value) { view.value?.setMirror(mirror) }
    DisposableEffect(track, view.value) {
        val v = view.value
        if (track != null && v != null) runCatching { track.addSink(v) }
        onDispose { if (track != null && v != null) runCatching { track.removeSink(v) } }
    }
}


/** Параметры показа экрана, как в Discord: качество, частота кадров, звук устройства. */
@Composable
private fun ShareDialog(onStart: () -> Unit, onDismiss: () -> Unit) {
    val repo = app.bag.messenger.ui.common.LocalRepo.current
    val st by repo.state.collectAsStateWithLifecycle()
    val cfg = st.settings
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Показать экран")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Качество"), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("720" to "720p", "1080" to "1080p", "native" to tr("Исходное")).forEach { (k, l) ->
                        androidx.compose.material3.FilterChip(cfg.shareRes == k, { repo.updateSettings { it.copy(shareRes = k) } }, { Text(l) })
                    }
                }
                Text(tr("Кадров в секунду"), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60).forEach { f ->
                        androidx.compose.material3.FilterChip(cfg.shareFps == f, { repo.updateSettings { it.copy(shareFps = f) } }, { Text("$f") })
                    }
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Звук устройства"))
                        Text(tr("Музыка, видео и игры. Некоторые приложения запрещают запись звука."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(cfg.shareAudio, { v -> repo.updateSettings { it.copy(shareAudio = v) } })
                }
                Text(tr("Собеседник увидит всё, что на экране, включая уведомления. Более высокое качество требует хорошей связи."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onStart) { Text(tr("Начать")) } },
        dismissButton = { androidx.compose.material3.TextButton(onDismiss) { Text(tr("Отмена")) } },
    )
}
