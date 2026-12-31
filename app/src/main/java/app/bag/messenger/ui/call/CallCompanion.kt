package app.bag.messenger.ui.call

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bag.messenger.ui.common.durationText
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.VideoTrack

/** The call session and WebRTC tracks remain owned by the call manager.
 * A compact view only attaches a renderer; it never changes camera/microphone,
 * signaling, foreground service, or media audio routing. */
internal data class CallCompanion(
    val title: String,
    val startedAt: Long?,
    val status: String,
    val video: Boolean,
    val track: VideoTrack?,
    val egl: EglBase,
    val mirror: Boolean,
    val returnToCall: () -> Unit,
)

internal val LocalCallCompanion = staticCompositionLocalOf<CallCompanion?> { null }
internal val LocalCallCompanionViewer = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/** Audio calls retain a compact return strip. */
@Composable
internal fun CallCompanionStrip(companion: CallCompanion, onReturn: (() -> Unit)? = null) {
    val elapsed by produceState(0, companion.startedAt) {
        while (true) {
            value = companion.startedAt?.let { ((System.currentTimeMillis()-it)/1000).toInt() } ?: 0
            delay(1000)
        }
    }
    Surface(Modifier.fillMaxWidth(), color = Color(0xff164d39), contentColor = Color.White) {
        Row(
            Modifier.fillMaxWidth().clickable { (onReturn ?: companion.returnToCall)() }
                .semantics { contentDescription = tr("Вернуться к звонку") }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(companion.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(companion.startedAt?.let { durationText(elapsed) } ?: companion.status,
                    maxLines = 1, color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.bodySmall)
            }
            Text(tr("Вернуться"), style = MaterialTheme.typography.labelLarge, color = Color.White,
                modifier = Modifier.padding(horizontal = 6.dp))
        }
    }
}

/** Only the small video tile handles input. The chat, keyboard and viewer underneath
 * stay interactive. Relative coordinates survive a changing work area and rotation. */
@Composable
internal fun FloatingCallVideo(companion: CallCompanion, onReturn: (() -> Unit)? = null) {
    var fx by rememberSaveable(companion.startedAt) { mutableFloatStateOf(1f) }
    var fy by rememberSaveable(companion.startedAt) { mutableFloatStateOf(.14f) }
    var wide by remember(companion.track) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(8.dp)) {
        val tileWidth = minOf(maxWidth, if (wide) 180.dp else 112.dp)
        val tileHeight = minOf(maxHeight, if (wide) 102.dp else 176.dp)
        val dx = (constraints.maxWidth - with(LocalDensity.current) { tileWidth.roundToPx() }).coerceAtLeast(0)
        val dy = (constraints.maxHeight - with(LocalDensity.current) { tileHeight.roundToPx() }).coerceAtLeast(0)
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier.absoluteOffset { IntOffset((fx * dx).roundToInt(), (fy * dy).roundToInt()) }
                .size(tileWidth, tileHeight)
                .clip(shape).background(Color.Black)
                .pointerInput(dx, dy) {
                    detectDragGestures { event, delta ->
                        event.consume()
                        if (dx > 0) fx = (fx + delta.x / dx).coerceIn(0f, 1f)
                        if (dy > 0) fy = (fy + delta.y / dy).coerceIn(0f, 1f)
                    }
                }
                .clickable { (onReturn ?: companion.returnToCall)() }
                .semantics { contentDescription = tr("Вернуться к звонку") },
            contentAlignment = Alignment.Center,
        ) {
            if (companion.track != null) {
                RemoteVideo(companion.track, companion.egl, companion.mirror, onOrientation = { wide = it })
            } else {
                Icon(Icons.Filled.Call, null, tint = Color.White)
            }
        }
    }
}
