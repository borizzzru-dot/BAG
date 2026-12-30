package app.bag.messenger.ui.call

import app.bag.messenger.i18n.tr

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.call.GPhase
import app.bag.messenger.call.GROUP_MAX
import app.bag.messenger.call.GroupSession
import app.bag.messenger.call.localCameraContent
import app.bag.messenger.call.remoteVideoContent
import app.bag.messenger.call.shouldMirrorPreview
import app.bag.messenger.call.LegState
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalGroupCalls
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.durationText
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.VideoTrack

private val GGreen = Color(0xFF2EBD6B)
private val GRed = Color(0xFFE5484D)

private data class Tile(
    val key: String, val name: String, val id: String, val video: VideoTrack?,
    val mirror: Boolean, val status: String, val sharing: Boolean,
)

@Composable
fun GroupCallScreen(s: GroupSession, onMinimize: () -> Unit) {
    val gcalls = LocalGroupCalls.current
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val local by gcalls.localVideo.collectAsStateWithLifecycle()
    val appState by repo.state.collectAsStateWithLifecycle()
    val cfg = appState.settings
    val front by gcalls.frontCam.collectAsStateWithLifecycle()
    var controls by remember { mutableStateOf(true) }
    var addDialog by remember { mutableStateOf(false) }
    val title = remember(s.members, appState.chats) { gcalls.titleFor(s.members) }
    val me = repo.myId.orEmpty()
    val elapsed by produceState(0, s.startedAt) {
        while (true) { value = s.startedAt?.let { ((System.currentTimeMillis() - it) / 1000).toInt() } ?: 0; delay(500) }
    }
    val ringingIn = s.incoming && s.phase == GPhase.RINGING
    val total = s.members.size + 1
    val connected = s.peers.count { it.state != LegState.CONNECTING } + 1
    val status = when {
        ringingIn -> if (s.video) tr("Входящий групповой видеозвонок") else tr("Входящий групповой звонок")
        s.startedAt != null -> durationText(elapsed) + tr(" · ⟦1⟧ из ⟦2⟧", connected, total) + if (s.sharing) tr(" · вы показываете экран") else ""
        s.pending.isNotEmpty() -> tr("Вызов…")
        else -> tr("Соединение…")
    }

    val pip by app.bag.messenger.PipState.active.collectAsStateWithLifecycle()
    if (pip) {
        val peer = s.peers.firstOrNull { it.video != null }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (s.video && peer?.video != null) VideoView(peer.video, gcalls.eglBase,
                shouldMirrorPreview(remoteVideoContent(peer.sharing), cfg.vidMirrorSelf, cfg.vidMirrorRemote), Modifier.fillMaxSize())
            else Avatar(title, s.gid, 72.dp)
        }
        return
    }
    BackHandler { onMinimize() }

    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF3A1A86), Color(0xFF1B0B3A), Color(0xFF12032E))))
            .pointerInput(Unit) { detectTapGestures { controls = !controls } },
    ) {
        if (ringingIn) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(title, s.gid, 144.dp)
                Text(title, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp, start = 24.dp, end = 24.dp))
                Text(status, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                Text(
                    tr("Приглашает: ⟦1⟧ · участников: ⟦2⟧", repo.nameOf(s.from), total),
                    color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
                )
            }
        } else {
            val tiles = buildList {
                add(Tile("me", tr("Вы"), me, if (s.camOn) local else null, shouldMirrorPreview(localCameraContent(front), cfg.vidMirrorSelf, cfg.vidMirrorRemote), "", false))
                s.peers.forEach { p ->
                    val st = when (p.state) { LegState.CONNECTING -> tr("соединение…"); LegState.WEAK -> tr("слабая связь"); LegState.CONNECTED -> "" }
                    add(Tile(p.id, repo.nameOf(p.id), p.id, p.video, shouldMirrorPreview(remoteVideoContent(p.sharing), cfg.vidMirrorSelf, cfg.vidMirrorRemote), st, p.sharing))
                }
                s.pending.filter { id -> s.peers.none { it.id == id } }.forEach { id ->
                    add(Tile("w$id", repo.nameOf(id), id, null, false, tr("вызов…"), false))
                }
            }
            val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            val cols = when {
                tiles.size <= 1 -> 1
                landscape -> if (tiles.size <= 4) 2 else 3
                tiles.size <= 2 -> 1
                else -> 2
            }
            val bottomPad by animateDpAsState(if (controls) 124.dp else 8.dp, label = "gridBottom")
            val topPad by animateDpAsState(if (controls) 72.dp else 8.dp, label = "gridTop")
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(top = topPad, bottom = bottomPad, start = 5.dp, end = 5.dp)) {
                tiles.chunked(cols).forEach { row ->
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        row.forEach { t -> GroupTile(t, gcalls.eglBase, Modifier.weight(1f).fillMaxSize()) }
                    }
                }
            }
        }

        AnimatedVisibility(
            controls || ringingIn, Modifier.align(Alignment.TopCenter),
            enter = fadeIn(), exit = fadeOut(),
        ) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().displayCutoutPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onMinimize) { Icon(Icons.Default.KeyboardArrowDown, tr("Свернуть"), tint = Color.White) }
                if (!ringingIn) Column(Modifier.weight(1f)) {
                    Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(status, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                } else Spacer(Modifier.weight(1f))
                if (s.phase == GPhase.ACTIVE) {
                    val qs by gcalls.quality.collectAsStateWithLifecycle()
                    QualityBadge(s.peers.mapNotNull { p -> qs[p.id]?.let { repo.nameOf(p.id) to it } }, relay = false)
                }
                if (s.phase == GPhase.ACTIVE && total < GROUP_MAX) {
                    IconButton({ addDialog = true }) { Icon(Icons.Default.PersonAdd, tr("Добавить участника"), tint = Color.White) }
                }
            }
        }

        AnimatedVisibility(
            controls || ringingIn, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (ringingIn) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 56.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        RoundButton(Icons.Default.CallEnd, tr("Отклонить"), GRed) { gcalls.decline() }
                        RoundButton(if (s.video) Icons.Default.Videocam else Icons.Default.Call, tr("Принять"), GGreen) { actions.acceptGroupCall() }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        Toggle(if (s.micOn) Icons.Default.Mic else Icons.Default.MicOff, tr("Микрофон"), s.micOn) { gcalls.toggleMic() }
                        val camLit = s.camOn && local != null
                        Toggle(if (camLit) Icons.Default.Videocam else Icons.Default.VideocamOff, tr("Камера"), camLit) {
                            if (camLit) gcalls.toggleCamera() else actions.enableGroupCamera()
                        }
                        if (camLit) Toggle(Icons.Default.Cameraswitch, tr("Переключить камеру"), false) { gcalls.switchCamera() }
                        Toggle(if (s.speakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeOff, tr("Громкая связь"), s.speakerOn) { gcalls.toggleSpeaker() }
                        if (s.phase == GPhase.ACTIVE) Toggle(
                            if (s.sharing) Icons.Default.StopScreenShare else Icons.Default.ScreenShare,
                            if (s.sharing) tr("Остановить показ экрана") else tr("Показать экран"), s.sharing,
                        ) { if (s.sharing) gcalls.stopScreenShare() else actions.shareScreen() }
                        RoundButton(Icons.Default.CallEnd, tr("Завершить"), GRed) { gcalls.leave() }
                    }
                }
            }
        }
    }

    if (addDialog) {
        val candidates = appState.contacts.filter { it.id != me && it.id !in s.members }
        AlertDialog(
            onDismissRequest = { addDialog = false },
            title = { Text(tr("Добавить в звонок")) },
            text = {
                if (candidates.isEmpty()) Text(tr("Все ваши контакты уже в звонке."))
                else Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    candidates.forEach { c ->
                        Row(Modifier.fillMaxWidth().clickable { gcalls.invite(c.id); addDialog = false }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(c.name, c.id, 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(c.name)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ addDialog = false }) { Text(tr("Закрыть")) } },
        )
    }
}

@Composable
private fun GroupTile(t: Tile, egl: EglBase, modifier: Modifier) {
    var ar by remember(t.key, t.sharing) { mutableFloatStateOf(0f) }
    Box(
        modifier.padding(3.dp).clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center,
    ) {
        Avatar(t.name, t.id, 72.dp)
        if (t.video != null) {
            // показ экрана вписываем целиком, камеру — заполняем плитку
            val fit = t.sharing && ar > 0f
            Box(Modifier.fillMaxSize().then(if (fit) Modifier.background(Color.Black) else Modifier), contentAlignment = Alignment.Center) {
                VideoView(t.video, egl, t.mirror, if (fit) Modifier.aspectRatio(ar) else Modifier.fillMaxSize()) { w, h ->
                    if (t.sharing && h > 0) ar = w / h.toFloat()
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (t.sharing) { Icon(Icons.Default.ScreenShare, null, tint = Color.White, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
            Text(
                if (t.status.isEmpty()) t.name else t.name + " · " + t.status,
                color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Выбор участников группового звонка, когда в группе больше пяти человек (в звонке — не больше шести). */
@Composable
fun GroupCallPicker(members: List<String>, video: Boolean, onStart: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val chosen = remember { mutableStateListOf<String>() }
    val max = GROUP_MAX - 1
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (video) tr("Групповой видеозвонок") else tr("Групповой звонок")) },
        text = {
            Column {
                Text(tr("В звонке может быть до ⟦1⟧ человек, включая вас. Выберите до ⟦2⟧ участников.", GROUP_MAX, max), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.padding(top = 8.dp).heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    members.forEach { id ->
                        val on = id in chosen
                        Row(
                            Modifier.fillMaxWidth().clickable { if (on) chosen.remove(id) else if (chosen.size < max) chosen.add(id) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(on, { if (it) { if (chosen.size < max) chosen.add(id) } else chosen.remove(id) })
                            Text(repo.nameOf(id))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onStart(chosen.toList()) }, enabled = chosen.isNotEmpty()) { Text(tr("Позвонить")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Отмена")) } },
    )
}
