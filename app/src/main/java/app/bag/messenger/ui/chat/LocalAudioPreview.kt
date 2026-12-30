package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.bag.messenger.data.Attachment
import java.io.File

/** Plays only a previously selected local audio file, never a network URL. */
internal class LocalAudioPreview {
    var active by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var preparing by mutableStateOf(false)
        private set
    var durationMs by mutableIntStateOf(0)
        private set
    var failed by mutableStateOf<String?>(null)
        private set
    private var player: MediaPlayer? = null

    fun toggle(path: String) {
        if (path == active) {
            if (preparing) { stop(); return }
            val p = player ?: return
            runCatching { if (playing) p.pause() else p.start(); playing = !playing }
                .onFailure { stop(); failed = path }
            return
        }
        stop()
        if (!File(path).isFile) { failed = path; return }
        val p = runCatching { MediaPlayer() }.getOrElse { failed = path; return }
        player = p; active = path; preparing = true; failed = null
        runCatching {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            p.setDataSource(path)
            p.setOnPreparedListener { ready ->
                if (player === ready) {
                    preparing = false
                    runCatching { durationMs = ready.duration; ready.start(); playing = true }
                        .onFailure { stop(); failed = path }
                }
            }
            p.setOnCompletionListener { ready -> if (player === ready) stop() }
            p.setOnErrorListener { ready, _, _ ->
                if (player === ready) { stop(); failed = path }
                true
            }
            p.prepareAsync()
        }.onFailure { stop(); failed = path }
    }

    fun stop() {
        val old = player
        player = null; active = null; preparing = false; playing = false; durationMs = 0
        runCatching { old?.release() }
    }
}

@Composable
internal fun rememberLocalAudioPreview(): LocalAudioPreview {
    val preview = remember { LocalAudioPreview() }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, preview) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) preview.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); preview.stop() }
    }
    return preview
}

@Composable
internal fun MusicPickerRow(a: Attachment, selected: Boolean, preview: LocalAudioPreview, onSelect: () -> Unit) {
    val path = a.path
    val active = path != null && preview.active == path
    val playing = active && preview.playing
    val waiting = active && preview.preparing
    val name = a.name.ifBlank { tr("Аудиофайл") }
    val subtitle = when {
        preview.failed == path && path != null -> tr("Не удалось воспроизвести")
        waiting -> tr("Подготовка…")
        active && preview.durationMs > 0 -> tr("⟦1⟧ · ⟦2⟧ КБ", durationText(preview.durationMs / 1000), a.size / 1024)
        else -> tr("⟦1⟧ КБ", a.size / 1024)
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton(onClick = { if (path != null) preview.toggle(path) }, enabled = path != null, modifier = Modifier.size(50.dp)) {
                if (waiting) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                else Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) tr("Пауза: ⟦1⟧", name) else tr("Прослушать: ⟦1⟧", name))
            }
            Column(Modifier.weight(1f).clickable(onClick = onSelect).padding(horizontal = 12.dp, vertical = 5.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onSelect) {
                Icon(if (selected) Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    if (selected) tr("Снять выбор: ⟦1⟧", name) else tr("Выбрать: ⟦1⟧", name), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
