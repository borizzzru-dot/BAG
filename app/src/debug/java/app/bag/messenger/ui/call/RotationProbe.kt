package app.bag.messenger.ui.call

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.webrtc.*

// Isolated debug APK only; no camera, no microphone, no remote connection.
class RotationProbe : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(this).createInitializationOptions())
        val base = EglBase.create()
        val factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
        val source = factory.createVideoSource(false)
        val track = factory.createVideoTrack("frame_test", source)
        source.capturerObserver.onCapturerStarted(true)
        val buffer = JavaI420Buffer.allocate(640,360)
        for (y in 0 until 360) for (x in 0 until 640) {
            val edge = x < 40 || x >= 600 || y < 23 || y >= 337
            buffer.dataY.put(y*buffer.strideY+x, (if (edge) 235 else 104).toByte())
        }
        for (y in 0 until 180) for (x in 0 until 320) {
            buffer.dataU.put(y*buffer.strideU+x,128.toByte())
            buffer.dataV.put(y*buffer.strideV+x,128.toByte())
        }
        setContent {
            var step by remember { mutableIntStateOf(0) }
            val rotation = listOf(90,0,180,270,0,90,0,90,0,0,0)[step.coerceAtMost(10)]
            val slot = when (step) {
                0,1 -> Modifier.fillMaxWidth().fillMaxHeight(.80f)
                2,3 -> Modifier.fillMaxSize()
                4,5 -> Modifier.size(100.dp,160.dp)
                6,7 -> Modifier.size(224.dp,126.dp)
                else -> Modifier.size(68.dp,78.dp)
            }
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { step++ }, contentAlignment=Alignment.Center) {
                if (step < 9) Box(slot) { RemoteVideo(track, base, false) }
                else if (step == 9) FloatingCallVideo(CallCompanion(
                    "Test", 1234L, "active", true, track, base, false, { step = 10 }))
                else Box(Modifier.fillMaxSize().background(Color.White))
            }
            LaunchedEffect(rotation) {
                while (true) {
                    buffer.retain()
                    val frame = VideoFrame(buffer,rotation,System.nanoTime())
                    try { source.capturerObserver.onFrameCaptured(frame) } finally { frame.release() }
                    delay(100)
                }
            }
        }
    }
}
