package app.bag.messenger.ui.more

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.QrLoginTarget
import app.bag.messenger.data.QrPeek
import app.bag.messenger.data.qrLoginError
import app.bag.messenger.data.sameServer
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import kotlinx.coroutines.launch

/**
 * Вход нового устройства по QR: человек отсканировал код, который показывает BAG на компьютере.
 * Сначала спрашиваем сервер, что это за устройство, и только после явного «Войти» передаём ему ключ аккаунта.
 */
@Composable
fun QrLoginDialog(target: QrLoginTarget, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val st by repo.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var phase by remember(target) { mutableStateOf("load") }   // load → ask → work → (готово: закрыть) | error
    var peek by remember(target) { mutableStateOf<QrPeek?>(null) }
    var error by remember(target) { mutableStateOf("") }
    LaunchedEffect(target) {
        if (!sameServer(target.serverUrl, st.settings.serverUrl)) {
            error = tr("Этот QR-код создан для другого сервера (⟦1⟧), а ваш аккаунт работает на ⟦2⟧. Войдите на новом устройстве на тот же сервер.", target.serverUrl, st.settings.serverUrl)
            phase = "error"; return@LaunchedEffect
        }
        val p = repo.qrPeek(target.code)
        when {
            p == null -> { error = qrLoginError("timeout"); phase = "error" }
            !p.found -> { error = qrLoginError("expired"); phase = "error" }
            else -> { peek = p; phase = "ask" }
        }
    }
    val deny = { if (phase == "ask") repo.qrDeny(target.code); onDismiss() }
    AlertDialog(
        onDismissRequest = { if (phase != "work") deny() },
        title = { Text(if (phase == "error") tr("Вход не выполнен") else tr("Вход по QR-коду")) },
        text = {
            when (phase) {
                "load", "work" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(if (phase == "load") tr("Проверяю код…") else tr("Передаю аккаунт на новое устройство…"))
                }
                "error" -> Text(error)
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val p = peek
                    Text(tr("Войти в ваш аккаунт на устройстве «⟦1⟧»?", p?.device.orEmpty().ifBlank { tr("Неизвестное устройство") }), fontWeight = FontWeight.SemiBold)
                    if (!p?.ip.isNullOrBlank()) Text(tr("Запрос пришёл с адреса ⟦1⟧", p?.ip), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        tr("Устройство получит доступ к вашему аккаунту, ключу шифрования и списку контактов (историю переписки оно не получит). ") +
                            tr("Подтверждайте, только если вы сами сейчас открыли BAG на этом устройстве. Если вас просит об этом кто-то другой — нажмите «Отклонить»."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            when (phase) {
                "ask" -> TextButton({
                    phase = "work"
                    scope.launch {
                        val e = repo.qrApprove(target.code)
                        if (e == null) { actions.toast(tr("Устройство подключено")); onDismiss() } else { error = qrLoginError(e); phase = "error" }
                    }
                }) { Text(tr("Войти")) }
                "error" -> TextButton(onDismiss) { Text(tr("Закрыть")) }
            }
        },
        dismissButton = { if (phase == "ask") TextButton({ deny() }) { Text(tr("Отклонить")) } },
    )
}
