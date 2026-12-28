package app.bag.messenger.ui.chat

import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** This layer receives only the measured message viewport, excluding header, composer and system bars. */
@Composable
internal fun RoundVideoOverlay(
    controller: VideoNoteController, owner: LifecycleOwner?, holding: Boolean,
    onLock: () -> Unit, modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black.copy(alpha = .24f)).pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                event.changes.forEach { if (!it.isConsumed) it.consume() }
            }
        }
    }, contentAlignment = Alignment.Center) {
        val phase = controller.phase
        val viewportWidth = maxWidth
        val wide = maxWidth > maxHeight * 1.4f && maxWidth >= 260.dp
        val lockVisible = holding && phase == RoundVideoPhase.CAPTURING && (wide || maxHeight >= 200.dp)
        // The lock control and the camera are measured in disjoint slots. The
        // circle is centered in the remaining area, not the full viewport.
        if (lockVisible && wide) {
            Row(Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RoundVideoCircle(controller, owner, Modifier.weight(1f).fillMaxHeight())
                LockRecordingPill(onLock, Modifier.widthIn(max = viewportWidth * .40f))
            }
        } else if (lockVisible) {
            Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                RoundVideoCircle(controller, owner, Modifier.fillMaxWidth().weight(1f))
                LockRecordingPill(onLock, Modifier.widthIn(max = viewportWidth - 16.dp))
            }
        } else {
            RoundVideoCircle(controller, owner, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun LockRecordingPill(onLock: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onLock, shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 2.dp, modifier = modifier) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.KeyboardArrowUp, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Icon(Icons.Default.Lock, "Закрепить запись видеокружка", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
            Text("Закрепить", Modifier.weight(1f, fill = false), maxLines = 2, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RoundVideoCircle(controller: VideoNoteController, owner: LifecycleOwner?, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val phase = controller.phase
        val file = controller.draft
        val diameter = roundVideoDiameter(maxWidth.value, maxHeight.value).dp
        val circle = if (diameter > 0.dp) diameter else minOf(maxWidth, maxHeight)
        if (circle >= 44.dp) {
            Box(Modifier.size(circle), contentAlignment = Alignment.Center) {
                when {
                    phase == RoundVideoPhase.READY && file != null -> RoundVideoDraftPreview(file, Modifier.fillMaxSize())
                    phase == RoundVideoPhase.FINISHING -> Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.Black.copy(alpha = .85f)), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(34.dp))
                    }
                    owner != null && phase == RoundVideoPhase.CAPTURING -> VideoNotePreview(controller, owner, Modifier.fillMaxSize())
                    else -> Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.Black.copy(alpha = .85f)), contentAlignment = Alignment.Center) {
                        Text("Камера недоступна", color = Color.White)
                    }
                }
                if (phase == RoundVideoPhase.CAPTURING && !controller.started)
                    Text("Подключаю камеру…", color = Color.White, modifier = Modifier.background(Color.Black.copy(alpha = .65f), RoundedCornerShape(14.dp)).padding(8.dp), style = MaterialTheme.typography.labelMedium)
                Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp), shape = RoundedCornerShape(18.dp), color = Color.Black.copy(alpha = .62f)) {
                    Text(durationText(controller.seconds.intValue), Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun RoundVideoDraftPreview(file: File, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(file.path)
                val frame = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 360)
                else r.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                frame?.asImageBitmap()
            } catch (_: Exception) { null } finally { runCatching { r.release() } }
        }
    }
    var show by remember(file.path) { mutableStateOf(false) }
    Box(modifier.clip(CircleShape).background(Color.Black).clickable { show = true }, contentAlignment = Alignment.Center) {
        image?.let { Image(it, "Записанный видеокружок", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Surface(shape = CircleShape, color = Color.Black.copy(alpha = .50f), modifier = Modifier.size(54.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.PlayArrow, "Просмотреть видеокружок", tint = Color.White, modifier = Modifier.size(34.dp)) }
        }
    }
    if (show) VideoNoteViewer(file.path) { show = false }
}
