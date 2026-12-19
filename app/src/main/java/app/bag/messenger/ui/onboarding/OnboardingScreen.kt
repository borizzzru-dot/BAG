@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.onboarding

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import app.bag.messenger.BuildConfig
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.logo.BagLogo
import kotlinx.coroutines.launch

private val ID_RE = Regex("^[a-z0-9_]{4,20}$")

/** 3 коротких шага: приветствие → профиль → уведомления. Разрешения — только когда они нужны. */
@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var server by remember { mutableStateOf(repo.state.value.settings.serverUrl) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    androidx.compose.runtime.LaunchedEffect(step) { if (step == 3) onFinished() }

    val idOk = ID_RE.matches(id)
    val nameOk = name.isNotBlank()

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        AnimatedContent(step, label = "onboarding") { s ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                when (s) {
                    0 -> {
                        Spacer(Modifier.height(48.dp))
                        BagLogo(size = 200.dp)
                        Spacer(Modifier.height(32.dp))
                        Text("Общение без лишнего", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                        Text(
                            "Чаты и звонки напрямую между устройствами.",
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp),
                        )
                        Spacer(Modifier.height(48.dp))
                        Button(onClick = { step = 1 }, Modifier.fillMaxWidth().height(52.dp)) { Text("Начать") }
                    }
                    1 -> {
                        BagLogo(size = 72.dp, animated = false)
                        Text("Создайте профиль", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
                        Spacer(Modifier.height(16.dp))
                        OutlinedTextField(name, { name = it.take(40) }, label = { Text("Имя") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            id, { id = it.lowercase().filter { c -> c.isLetterOrDigit() && c.code < 128 || c == '_' }.take(20); error = null },
                            label = { Text("BAG ID (по нему вас найдут)") }, prefix = { Text("@") }, singleLine = true,
                            isError = id.isNotEmpty() && !idOk,
                            supportingText = { Text("4–20 символов: a–z, 0–9, _") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(bio, { bio = it.take(120) }, label = { Text("О себе (необязательно)") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            server, { server = it; error = null }, label = { Text("Адрес сервера") }, singleLine = true,
                            placeholder = { Text("wss://ваш-сервер.onrender.com") },
                            supportingText = { Text("Свой сервер BAG: инструкция в README (раздел «Сервер»). Без него приложение не работает.") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                        )
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                        Spacer(Modifier.height(16.dp))
                        Button(
                            enabled = nameOk && idOk && server.isNotBlank() && !busy,
                            onClick = {
                                busy = true; error = null
                                scope.launch {
                                    repo.register(name, id, bio, server).fold(
                                        onSuccess = { step = 2 },
                                        onFailure = {
                                            val m = it.message.orEmpty()
                                            error = when {
                                                m == "id-taken" -> "Этот BAG ID уже занят. Выберите другой."
                                                m == "bad-id" -> "Некорректный BAG ID."
                                                m == "bad-url" || m == "no-url" -> "Введите корректный адрес сервера, например wss://ваш-сервер.onrender.com"
                                                m == "timeout" -> "Сервер не ответил за 12 секунд. Если он на бесплатном хостинге, он мог «спать» — подождите минуту и нажмите ещё раз."
                                                m.startsWith("network:") -> "Не удалось подключиться к серверу (${m.removePrefix("network:")}). Проверьте адрес и интернет."
                                                else -> "Не удалось связаться с сервером. Проверьте адрес и интернет."
                                            }
                                        },
                                    )
                                    busy = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { if (busy) CircularProgressIndicator(Modifier.height(24.dp)) else Text("Продолжить") }
                    }
                    else -> {
                        Spacer(Modifier.height(48.dp))
                        BagLogo(size = 120.dp)
                        Text("Не пропускайте сообщения", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 24.dp), textAlign = TextAlign.Center)
                        Text(
                            "Разрешите уведомления, чтобы видеть новые сообщения и звонки. Камера и микрофон будут запрошены только в момент звонка.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp),
                        )
                        Spacer(Modifier.height(32.dp))
                        if (Build.VERSION.SDK_INT >= 33) {
                            Button(onClick = { actions.requestNotifications(); step = 3 }, Modifier.fillMaxWidth().height(52.dp)) { Text("Разрешить") }
                            OutlinedButton(onClick = { step = 3 }, Modifier.fillMaxWidth().padding(top = 8.dp).height(52.dp)) { Text("Позже") }
                        } else {
                            Button(onClick = { step = 3 }, Modifier.fillMaxWidth().height(52.dp)) { Text("Готово") }
                        }
                    }
                }
            }
        }
        // step 3 — профиль уже сохранён репозиторием, BagRoot сам откроет главный экран
    }
}
