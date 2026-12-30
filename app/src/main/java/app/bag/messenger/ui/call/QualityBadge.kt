package app.bag.messenger.ui.call

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.bag.messenger.call.LinkQuality
import app.bag.messenger.call.qualityHint

private val QGood = Color(0xFF2EBD6B)
private val QMid = Color(0xFFF5B83D)
private val QBad = Color(0xFFE5484D)

/** Значок «палочки сигнала» в шапке звонка; нажатие открывает подробности (как «Качество связи» в Windows-версии). */
@Composable
fun QualityBadge(rows: List<Pair<String, LinkQuality>>, relay: Boolean, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val known = rows.map { it.second.level }.filter { it > 0 }
    val level = known.minOrNull() ?: 0
    val color = when (level) { 3 -> QGood; 2 -> QMid; 1 -> QBad; else -> Color.White.copy(alpha = 0.4f) }
    Row(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(8.dp))
            .semantics { contentDescription = tr("Качество связи") }.clickable { open = true }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
    ) {
        for (i in 1..3) Box(
            Modifier.width(4.dp).height((6 + i * 4).dp)
                .background(if (level >= i) color else Color.White.copy(alpha = 0.25f), RoundedCornerShape(1.dp)),
        )
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(tr("Качество связи")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (known.isEmpty()) Text(tr("Данные появятся через несколько секунд после соединения."))
                rows.forEach { (name, q) ->
                    if (q.level == 0) return@forEach
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (rows.size > 1) Text(name, fontWeight = FontWeight.SemiBold)
                        Text(
                            (when (q.level) { 3 -> tr("Хорошая связь"); 2 -> tr("Средняя связь"); else -> tr("Плохая связь") }),
                            color = when (q.level) { 3 -> QGood; 2 -> QMid; else -> QBad }, fontWeight = FontWeight.Medium,
                        )
                        Text(
                            buildString {
                                append(tr("Задержка: ")).append(q.rttMs?.let { tr("⟦1⟧ мс", it) } ?: "—")
                                append(tr("\nПотери пакетов: ")).append("%.1f".format(java.util.Locale.US, q.lossPct)).append("%")
                                q.jitterMs?.let { append(tr("\nДрожание звука: ⟦1⟧ мс", it)) }
                                append(tr("\nПриём: ⟦1⟧ кбит/с · отправка: ⟦2⟧ кбит/с", q.inKbps, q.outKbps))
                                if (q.res.isNotEmpty()) append(tr("\nВидео: ⟦1⟧, ⟦2⟧ к/с", q.res, q.fps))
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        qualityHint(q, relay)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (relay) Text(tr("Звонок идёт через TURN-сервер, а не напрямую."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(tr("Закрыть")) } },
    )
}
