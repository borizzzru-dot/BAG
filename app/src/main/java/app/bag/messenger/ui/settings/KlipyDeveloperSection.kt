package app.bag.messenger.ui.settings

import app.bag.messenger.i18n.tr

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
import app.bag.messenger.crypto.DeveloperBiometricVault
import app.bag.messenger.data.KlipyDeveloperSession
import app.bag.messenger.net.ConnState
import app.bag.messenger.ui.common.LocalRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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
        val biometric = remember { DeveloperBiometricVault(context) }
        val binding = repo.developerBiometricBinding()
        var biometricAvailable by remember { mutableStateOf(biometric.available() && binding != null) }
        var enrolled by remember { mutableStateOf(biometric.ready(binding)) }
        var optIn by remember { mutableStateOf(false) }
        var promptActive by remember { mutableStateOf(false) }

        fun refreshBiometric() {
            biometricAvailable = binding != null && biometric.available()
            enrolled = biometric.ready(binding)
        }

        fun disableBiometric() {
            biometric.clear()
            enrolled = false
            optIn = false
        }

        suspend fun canApply(version: Int): Boolean {
            val resumed = withTimeoutOrNull(15_000) {
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            } != null
            return resumed && generation == version && binding == repo.developerBiometricBinding() &&
                repo.connection.value == ConnState.ONLINE
        }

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
            promptActive = false
            optIn = false
        }

        // Neither the password nor the owner session survives navigation, even
        // in a retained navigation back stack or an Android configuration change.
        DisposableEffect(lifecycle, window) {
            val flag = WindowManager.LayoutParams.FLAG_SECURE
            val alreadySecure = window?.attributes?.flags?.and(flag) != 0
            window?.addFlags(flag)
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> {
                        // A system biometric prompt may temporarily pause this Activity.
                        // Never keep an unlocked UI visible; ON_STOP cancels even that prompt.
                        if (promptActive) {
                            session = null
                            reveal = false
                            password = ""
                            account = ""
                        } else lock()
                    }
                    Lifecycle.Event.ON_STOP -> lock()
                    Lifecycle.Event.ON_RESUME -> refreshBiometric()
                    else -> Unit
                }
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
            Text(tr("Доступ владельца"), style = MaterialTheme.typography.titleLarge)
            val granted = session
            if (granted == null) {
                Text(tr("Настройки KLIPY доступны только владельцу после проверки пароля и аккаунта сервером."))
                OutlinedTextField(password, { if (it.length <= 128) password = it },
                    label = { Text(tr("Пароль разработчика")) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(), enabled = !pending)
                if (conn != ConnState.ONLINE) Text(tr("Для проверки требуется подключение к серверу."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (enrolled) {
                    OutlinedButton(
                        enabled = !pending && biometricAvailable && conn == ConnState.ONLINE,
                        onClick = {
                            val ownBinding = binding ?: return@OutlinedButton
                            password = ""
                            pending = true
                            message = null
                            val version = ++generation
                            request = scope.launch {
                                promptActive = true
                                val secret = try { biometric.unlock(context, ownBinding) }
                                finally { promptActive = false }
                                if (secret == null) {
                                    if (generation == version) {
                                        pending = false
                                        refreshBiometric()
                                        message = tr("Вход не выполнен. Можно использовать пароль.")
                                    }
                                    return@launch
                                }
                                try {
                                    if (!canApply(version)) return@launch
                                    val result = try { repo.openKlipyDeveloper(secret.toString(Charsets.UTF_8)) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { null }
                                    if (generation == version && canApply(version)) {
                                        pending = false
                                        session = result
                                        reveal = false
                                        if (result == null) {
                                            disableBiometric()
                                            message = tr("Сервер не подтвердил доступ. Войдите по паролю и подключите биометрию заново.")
                                        }
                                    }
                                } finally {
                                    secret.fill(0)
                                    if (generation == version) pending = false
                                }
                            }
                        }) { Text(tr("Войти по биометрии")) }
                }
                if (biometricAvailable) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("Подключить биометрию после проверки пароля"))
                            Text(tr("Пароль будет храниться только в зашифрованном виде на этом устройстве; сервер проверяет каждый вход."),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(optIn, { optIn = it }, enabled = !pending)
                    }
                }
                Button(enabled = !pending && password.isNotBlank() && conn == ConnState.ONLINE && profile != null,
                    onClick = {
                        val entered = password
                        val enroll = optIn && biometricAvailable && binding != null
                        password = ""
                        optIn = false
                        pending = true
                        message = null
                        val version = ++generation
                        request = scope.launch {
                            val result = try { repo.openKlipyDeveloper(entered) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { null }
                            if (generation != version || !canApply(version)) return@launch
                            // A manual password attempt supersedes the old credential, including
                            // password changes and server refusals. Re-enrollment is explicit.
                            disableBiometric()
                            var enrollmentFailed = false
                            if (result != null && enroll && binding != null) {
                                val bytes = entered.toByteArray(Charsets.UTF_8)
                                promptActive = true
                                try {
                                    enrollmentFailed = !biometric.enroll(context, binding, bytes)
                                } finally {
                                    bytes.fill(0)
                                    promptActive = false
                                }
                            }
                            if (generation == version && canApply(version)) {
                                refreshBiometric()
                                pending = false
                                session = result
                                reveal = false
                                message = when {
                                    result == null -> tr("Не удалось подтвердить доступ.")
                                    enrollmentFailed -> tr("Биометрия не подключена. Доступ по паролю сохранён.")
                                    enrolled -> tr("Биометрия подключена.")
                                    else -> null
                                }
                            }
                        }
                    }) { Text(if (pending) tr("Проверка…") else tr("Открыть раздел")) }
            } else {
                Text(tr("KLIPY API: ключ"), style = MaterialTheme.typography.titleMedium)
                Text(if (reveal) granted.key else "••••••••••••••••",
                    style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ reveal = !reveal }) { Text(if (reveal) tr("Скрыть ключ") else tr("Показать ключ")) }
                    OutlinedButton({
                        // Android 13+ suppresses clipboard previews for sensitive clips.
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("KLIPY", granted.key)
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                        clipboard.setPrimaryClip(clip)
                        message = tr("Ключ скопирован. После использования очистите буфер обмена.")
                    }) { Text(tr("Копировать")) }
                }
                HorizontalDivider()
                Text(tr("Аккаунты с доступом: ⟦1⟧/10", granted.accounts.size),
                    style = MaterialTheme.typography.titleMedium)
                Text(tr("Подключайте только доверенные BAG ID. Владелец не может удалить свой аккаунт."))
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
                                message = tr("Изменение не подтверждено. Войдите ещё раз.")
                            } else {
                                session = result
                                account = ""
                                message = tr("Список обновлён.")
                            }
                        }
                    }
                }
                granted.accounts.forEach { id ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("@$id", Modifier.weight(1f))
                        if (id == profile?.id) Text(tr("Владелец"))
                        else TextButton({ update(granted.accounts.filterNot { it == id }) },
                            enabled = !pending) { Text(tr("Удалить")) }
                    }
                }
                OutlinedTextField(account, { if (it.length <= 64) account = it },
                    label = { Text("BAG ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), enabled = !pending && granted.accounts.size < 10)
                val candidate = account.trim().removePrefix("@").lowercase(java.util.Locale.ROOT)
                Button({ update(granted.accounts + candidate) }, enabled = !pending &&
                    candidate.matches(Regex("[a-z0-9_]{4,20}")) && candidate !in granted.accounts &&
                    granted.accounts.size < 10) { Text(tr("Добавить аккаунт")) }
                if (enrolled) TextButton({ disableBiometric() }, enabled = !pending) { Text(tr("Отключить биометрию")) }
                OutlinedButton({ lock() }) { Text(tr("Заблокировать раздел")) }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
