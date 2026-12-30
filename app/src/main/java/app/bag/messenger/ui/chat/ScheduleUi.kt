package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.bag.messenger.data.Reminder
import app.bag.messenger.data.Scheduled
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun whenText(t: Long): String = SimpleDateFormat("d MMM, HH:mm", app.bag.messenger.i18n.BagLanguage.locale).format(Date(t))

private fun todayAt(h: Int, m: Int = 0, plusDays: Int = 0): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, plusDays); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** Выбор времени: быстрые варианты и «Выбрать дату и время». minutes — набор быстрых вариантов «через N минут». */
@Composable
fun WhenDialog(title: String, quick: List<Pair<String, Long>>, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                val now = System.currentTimeMillis()
                quick.filter { it.second > now + 30_000 }.forEach { (label, at) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(at) }.padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label)
                        Text(whenText(at), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    tr("Выбрать дату и время…"), color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clickable {
                        val c = Calendar.getInstance()
                        DatePickerDialog(ctx, { _, y, mo, d ->
                            TimePickerDialog(ctx, { _, h, mi ->
                                val at = Calendar.getInstance().apply { set(y, mo, d, h, mi, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
                                if (at > System.currentTimeMillis()) onPick(at) else android.widget.Toast.makeText(ctx, tr("Это время уже прошло"), android.widget.Toast.LENGTH_SHORT).show()
                            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show()
                        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
                    }.padding(vertical = 12.dp),
                )
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onDismiss) { Text(tr("Отмена")) } },
    )
}

fun sendLaterOptions(): List<Pair<String, Long>> {
    val now = System.currentTimeMillis()
    return listOf(
        tr("Через час") to now + 3_600_000L,
        tr("Сегодня в 20:00") to todayAt(20),
        tr("Завтра в 9:00") to todayAt(9, 0, 1),
    )
}

fun eventOptions(): List<Pair<String, Long>> {
    val now = System.currentTimeMillis()
    return listOf(
        tr("Сегодня в 19:00") to todayAt(19),
        tr("Завтра в 12:00") to todayAt(12, 0, 1),
        tr("Завтра в 19:00") to todayAt(19, 0, 1),
        tr("Через неделю") to now + 7 * 24 * 3_600_000L,
    )
}

fun remindOptions(): List<Pair<String, Long>> {
    val now = System.currentTimeMillis()
    return listOf(
        tr("Через 15 минут") to now + 15 * 60_000L,
        tr("Через час") to now + 3_600_000L,
        tr("Через 3 часа") to now + 3 * 3_600_000L,
        tr("Сегодня в 20:00") to todayAt(20),
        tr("Завтра в 9:00") to todayAt(9, 0, 1),
    )
}

/** Отложенные сообщения и напоминания этого чата, с возможностью отменить. */
@Composable
fun ScheduledListDialog(
    scheduled: List<Scheduled>, reminders: List<Reminder>,
    onCancelScheduled: (String) -> Unit, onCancelReminder: (String) -> Unit, onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Отложенные и напоминания")) },
        text = {
            Column {
                if (scheduled.isEmpty() && reminders.isEmpty()) Text(tr("Пока ничего нет"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (scheduled.isNotEmpty()) Text(tr("Отправятся позже"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 4.dp))
                scheduled.sortedBy { it.at }.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.text, maxLines = 2)
                            Text(whenText(s.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ onCancelScheduled(s.id) }) { Icon(Icons.Default.Close, tr("Отменить")) }
                    }
                }
                if (reminders.isNotEmpty()) Text(tr("Напоминания"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                reminders.sortedBy { it.at }.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.text.ifBlank { tr("Сообщение") }, maxLines = 2)
                            Text(whenText(r.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ onCancelReminder(r.id) }) { Icon(Icons.Default.Close, tr("Отменить")) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Закрыть")) } },
    )
}
