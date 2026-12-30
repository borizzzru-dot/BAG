package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Какие голосовые и кружки уже прослушаны или просмотрены (точка рядом с длительностью гаснет). */
object Played {
    private var loaded = false
    private val keys = mutableStateOf<Set<String>>(emptySet())

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        keys.value = ctx.getSharedPreferences("played", Context.MODE_PRIVATE).getStringSet("k", emptySet()).orEmpty().toSet()
    }

    fun has(path: String?): Boolean = path != null && path in keys.value

    fun mark(ctx: Context, path: String?) {
        if (path == null || path in keys.value) return
        keys.value = keys.value + path
        ctx.getSharedPreferences("played", Context.MODE_PRIVATE).edit().putStringSet("k", keys.value).apply()
    }
}

/** 00:04 — длительность голосового и кружка. */
fun clock(sec: Int): String = "%02d:%02d".format(sec / 60, sec % 60)

suspend fun mediaDurationMs(path: String): Int = withContext(Dispatchers.IO) {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(path)
        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
    } catch (_: Exception) { 0 } finally { runCatching { r.release() } }
}

/** Круглая метка «→А» у пересланного голосового или кружка: стрелка и первая буква имени автора. */
@Composable
fun ForwardChip(from: String, modifier: Modifier = Modifier) {
    Row(
        modifier.height(32.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), RoundedCornerShape(16.dp)).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowForward, tr("Переслано"), Modifier.size(15.dp), tint = Color.White)
        val ch = from.trim().firstOrNull()?.uppercaseChar()
        if (ch != null) Text(ch.toString(), Modifier.padding(start = 2.dp), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

/** Полупрозрачная плашка поверх кружка: длительность, время. */
@Composable
fun NoteChip(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier.background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** Точка «ещё не прослушано». */
@Composable
fun UnplayedDot(color: Color, modifier: Modifier = Modifier) {
    Spacer(Modifier.width(4.dp))
    androidx.compose.foundation.layout.Box(modifier.size(6.dp).background(color, CircleShape))
}

/**
 * Волна голосового. Это рисунок: настоящие амплитуды в сообщении не хранятся,
 * поэтому высота столбиков получается из имени файла и у одного сообщения всегда одинаковая.
 */
@Composable
fun Waveform(seed: String, progress: Float, modifier: Modifier = Modifier) {
    val bars = remember(seed) {
        val r = java.util.Random(seed.hashCode().toLong())
        var prev = 0.5f
        List(34) { prev = (prev * 0.4f + r.nextFloat() * 0.6f).coerceIn(0.18f, 1f); prev }
    }
    val on = MaterialTheme.colorScheme.primary
    val off = on.copy(alpha = 0.3f)
    Canvas(modifier) {
        val w = 2.dp.toPx()
        val gap = (size.width - w * bars.size) / (bars.size - 1)
        bars.forEachIndexed { i, h ->
            val bh = size.height * h
            drawRoundRect(
                if (i / bars.size.toFloat() < progress) on else off,
                Offset(i * (w + gap), (size.height - bh) / 2), Size(w, bh), CornerRadius(w / 2),
            )
        }
    }
}
