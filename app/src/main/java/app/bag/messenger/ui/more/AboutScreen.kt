@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.bag.messenger.ui.more

import app.bag.messenger.i18n.tr

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.BuildConfig
import app.bag.messenger.net.UpdateInfo
import app.bag.messenger.net.UpdateState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.LocalUpdater
import app.bag.messenger.ui.logo.BagLogo

/** Запуск установки: сначала проверяем разрешение «установка из этого источника». */
@Composable
fun rememberInstallAction(): (UpdateInfo) -> Unit {
    val ctx = LocalContext.current
    val updater = LocalUpdater.current
    val actions = LocalActions.current
    return { info ->
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
            actions.toast(tr("Разрешите установку обновлений для BAG и нажмите «Обновить» снова"))
        } else updater.install(info)
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit, onOpenDeveloper: () -> Unit) {
    val updater = LocalUpdater.current
    val repo = LocalRepo.current
    val st by updater.state.collectAsStateWithLifecycle()
    val app by repo.state.collectAsStateWithLifecycle()
    val install = rememberInstallAction()
    // This only reveals a navigation button. It grants no developer session,
    // survives Back from the password screen, and resets on a fresh About visit.
    var logoTaps by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(topBar = { TopAppBar(title = { Text(tr("О приложении")) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } }) }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BagLogo(
                modifier = Modifier.testTag("bag-about-logo")
                    .semantics { testTagsAsResourceId = true }
                    .clickable(role = Role.Button) { logoTaps = nextDeveloperLogoTap(logoTaps) },
                size = 120.dp,
            )
            Text("BAG", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Blocked Access Guard", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("Версия ⟦1⟧", BuildConfig.VERSION_NAME), style = MaterialTheme.typography.titleMedium)
            Text(
                tr("Мессенджер с шифрованием аудио- и видеозвонков: соединение между устройствами напрямую или через ретранслятор TURN. ") +
                    tr("Чаты, контакты, статусы и профиль со своим фото."),
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            when (val s = st) {
                is UpdateState.Checking -> { CircularProgressIndicator(); Text(tr("Проверяем обновления…")); OutlinedButton({ updater.cancel() }) { Text(tr("Отмена")) } }
                is UpdateState.UpToDate -> Text(tr("У вас установлена последняя версия"), color = MaterialTheme.colorScheme.primary)
                is UpdateState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                is UpdateState.Available -> UpdateCard(s.info) { Button({ install(s.info) }, Modifier.fillMaxWidth()) { Text(tr("Обновить")) } }
                is UpdateState.Downloading -> UpdateCard(s.info) {
                    LinearProgressIndicator(progress = { s.progress }, Modifier.fillMaxWidth())
                    Text(tr("Загрузка… ⟦1⟧%", (s.progress * 100).toInt()))
                    OutlinedButton({ updater.cancel() }) { Text(tr("Отмена")) }
                }
                is UpdateState.Installing -> UpdateCard(s.info) {
                    CircularProgressIndicator()
                    Text(tr("Подпись и целостность APK проверены. Решение о безопасности принимает Android и Google Play Защита."))
                    Text(tr("Если защита предупреждает об угрозе, отмените установку и сообщите разработчику."), style = MaterialTheme.typography.bodySmall)
                    if (s.confirmAvailable) OutlinedButton({ updater.openConfirmation() }) { Text(tr("Открыть установщик")) }
                }
                UpdateState.Idle -> {}
            }

            val busy = st is UpdateState.Checking || st is UpdateState.Downloading || st is UpdateState.Installing
            OutlinedButton({ updater.check() }, Modifier.fillMaxWidth(), enabled = !busy) { Text(tr("Проверить обновления")) }

            Row(
                Modifier.fillMaxWidth().clickable { repo.updateSettings { it.copy(autoUpdate = !it.autoUpdate) } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(app.settings.autoUpdate, { v -> repo.updateSettings { it.copy(autoUpdate = v) } })
                Spacer(Modifier.width(4.dp))
                Text(tr("Автоматически проверять обновления"))
            }
            val timing by produceState(repo.lastSendTimes(), repo) {
                while (value != null) {
                    delay(500)
                    value = repo.lastSendTimes()
                }
            }
            timing?.let { sample ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("Последнее текстовое сообщение"), fontWeight = FontWeight.SemiBold)
                        Text(tr("Миллисекунды с нажатия «Отправить»"), style = MaterialTheme.typography.bodySmall)
                        if (!sample.startedOnline) Text(tr("При отправке не было подключения"))
                        Text(tr("Очередь: ⟦1⟧ · Сохранено: ⟦2⟧", sample.admitted ?: "…", sample.saved ?: "…"))
                        Text(tr("В сетевой очереди: ⟦1⟧", sample.queued ?: "…"))
                        Text(tr("Ответ сервера: ⟦1⟧", sample.accepted ?: "—"))
                        Text(tr("Подтверждение получателя: ⟦1⟧", sample.delivered ?: "—"))
                        if (sample.attempts > 1) Text(tr("Попыток: ⟦1⟧", sample.attempts))
                    }
                }
            }
            if (isDeveloperButtonVisible(logoTaps)) {
                OutlinedButton(onOpenDeveloper, Modifier.fillMaxWidth().testTag("bag-about-developer")
                    .semantics { testTagsAsResourceId = true }) { Text(tr("Разработчик")) }
            }
        }
    }
}

@Composable
private fun UpdateCard(info: UpdateInfo, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr("Доступно обновление"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (info.notes.isNotBlank()) Text(info.notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
            Text(tr("Версия обновления: ⟦1⟧", info.version), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
