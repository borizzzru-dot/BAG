package app.bag.messenger.ui.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.KlipyDeveloperSession
import app.bag.messenger.net.ConnState
import app.bag.messenger.ui.common.LocalRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
internal fun KlipyDeveloperSection() {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val conn by repo.connection.collectAsStateWithLifecycle()
    val profile = state.profile
    // A different account or server must not reuse a previous password/session.
    key(repo, profile?.id, profile?.token, profile?.pub, state.accountServer, state.settings.serverUrl) {
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val context = LocalContext.current
        val window = context.activity()?.window
        var session by remember { mutableStateOf<KlipyDeveloperSession?>(null) }
        var password by remember { mutableStateOf("") }
        var reveal by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var account by remember { mutableStateOf("") }
        var generation by remember { mutableStateOf(0) }
        var request by remember { mutableStateOf<Job?>(null) }

        fun lock() {
            generation++
            request?.cancel()
            request = null
            password = ""
            session = null
            reveal = false
            pending = false
            account = ""
            message = null
        }

        // Neither the password nor the owner session survives navigation, even
        // in a retained navigation back stack or an Android configuration change.
        DisposableEffect(lifecycle, window) {
            val flag = WindowManager.LayoutParams.FLAG_SECURE
            val alreadySecure = window?.attributes?.flags?.and(flag) != 0
            window?.addFlags(flag)
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) lock()
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                lock()
                if (!alreadySecure) window?.clearFlags(flag)
            }
        }
        LaunchedEffect(conn) {
            if (conn != ConnState.ONLINE) lock()
        }
        LaunchedEffect(session?.session) {
            if (session != null) {
                delay(120_000)
                lock()
            }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Доступ владельца", style = MaterialTheme.typography.titleLarge)
            val granted = session
            if (granted == null) {
                Text("Настройки KLIPY доступны только владельцу после проверки пароля и аккаунта сервером.")
                OutlinedTextField(password, { if (it.length <= 128) password = it },
                    label = { Text("Пароль разработчика") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(), enabled = !pending)
                if (conn != ConnState.ONLINE) Text("Для проверки требуется подключение к серверу.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(enabled = !pending && password.isNotBlank() && conn == ConnState.ONLINE && profile != null,
                    onClick = {
                        val entered = password
                        password = ""
                        pending = true
                        message = null
                        val version = ++generation
                        request = scope.launch {
                            val result = try { repo.openKlipyDeveloper(entered) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { null }
                            if (generation == version && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                pending = false
                                session = result
                                reveal = false
                                message = if (result == null) "Не удалось подтвердить доступ." else null
                            }
                        }
                    }) { Text(if (pending) "Проверка…" else "Открыть раздел") }
            } else {
                Text("KLIPY API: ключ", style = MaterialTheme.typography.titleMedium)
                Text(if (reveal) granted.key else "••••••••••••••••",
                    style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ reveal = !reveal }) { Text(if (reveal) "Скрыть ключ" else "Показать ключ") }
                    OutlinedButton({
                        // Android 13+ suppresses clipboard previews for sensitive clips.
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("KLIPY", granted.key)
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                        clipboard.setPrimaryClip(clip)
                        message = "Ключ скопирован. После использования очистите буфер обмена."
                    }) { Text("Копировать") }
                }
                HorizontalDivider()
                Text("Аккаунты с доступом: ${granted.accounts.size}/10",
                    style = MaterialTheme.typography.titleMedium)
                Text("Подключайте только доверенные BAG ID. Владелец не может удалить свой аккаунт.")
                fun update(next: List<String>) {
                    if (pending || conn != ConnState.ONLINE || profile == null || profile.id !in next || next.size > 10) return
                    pending = true
                    message = null
                    reveal = false
                    val version = ++generation
                    request = scope.launch {
                        val result = try { repo.updateKlipyDeveloperAccounts(granted.session, next) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                        if (generation == version && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            pending = false
                            if (result == null) {
                                lock()
                                message = "Изменение не подтверждено. Войдите ещё раз."
                            } else {
                                session = result
                                account = ""
                                message = "Список обновлён."
                            }
                        }
                    }
                }
                granted.accounts.forEach { id ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("@$id", Modifier.weight(1f))
                        if (id == profile?.id) Text("Владелец")
                        else TextButton({ update(granted.accounts.filterNot { it == id }) },
                            enabled = !pending) { Text("Удалить") }
                    }
                }
                OutlinedTextField(account, { if (it.length <= 64) account = it },
                    label = { Text("BAG ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), enabled = !pending && granted.accounts.size < 10)
                val candidate = account.trim().removePrefix("@").lowercase(java.util.Locale.ROOT)
                Button({ update(granted.accounts + candidate) }, enabled = !pending &&
                    candidate.matches(Regex("[a-z0-9_]{4,20}")) && candidate !in granted.accounts &&
                    granted.accounts.size < 10) { Text("Добавить аккаунт") }
                OutlinedButton({ lock() }) { Text("Заблокировать раздел") }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
