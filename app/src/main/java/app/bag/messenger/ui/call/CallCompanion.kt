package app.bag.messenger.ui.call

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.background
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

/** Reserved strip, rather than a floating hit target covering the chat composer,
 * navigation, photo/video gestures or viewer's close and playback buttons. */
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
            if (companion.video) {
                Box(Modifier.size(width = 68.dp, height = 78.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color.Black), contentAlignment = Alignment.Center) {
                    if (companion.track != null) VideoView(companion.track, companion.egl, companion.mirror, Modifier.fillMaxSize())
                    else Icon(Icons.Filled.Call, null, tint = Color.White)
                }
            } else Icon(Icons.Filled.Call, null, Modifier.size(32.dp), tint = Color.White)
            Spacer(Modifier.width(10.dp))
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
