@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.BuildConfig
import app.bag.messenger.data.ThemeMode
import app.bag.messenger.data.normalizeServerUrl
import app.bag.messenger.net.ConnState
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.ConfirmDialog
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import app.bag.messenger.data.DeviceInfo
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import app.bag.messenger.ui.theme.Palettes
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.GlassTopAppBar
import app.bag.messenger.ui.theme.glassPanel
import app.bag.messenger.ui.theme.glassShape
import app.bag.messenger.ui.theme.glassWindowHeight
import app.bag.messenger.ui.theme.glassSpacing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo

/** Разделы настроек: ключ маршрута, название, значок. */
private data class Section(val key: String, val title: String, val icon: ImageVector)

private val sections = listOf(
    Section("account", "Аккаунт", Icons.Default.Person),
    Section("chats", "Оформление и чаты", Icons.AutoMirrored.Filled.Chat),
    Section("texture", "Визуальная текстура", Icons.Default.Palette),
    Section("privacy", "Конфиденциальность", Icons.Default.Lock),
    Section("permissions", "Разрешения", Icons.Default.Lock),
    Section("notify", "Уведомления", Icons.Default.Notifications),
    Section("video", "Видео и звук в звонке", Icons.Default.Videocam),
    Section("data", "Данные и память", Icons.Default.Storage),
    Section("devices", "Устройства", Icons.Default.Devices),
    Section("power", "Энергосбережение", Icons.Default.BatterySaver),
    Section("language", "Язык", Icons.Default.Language),
    Section("developer", "Разработчик", Icons.Default.Lock),
    Section("about", "О приложении", Icons.Default.Info),
)

fun sectionTitle(key: String): String = sections.firstOrNull { it.key == key }?.title ?: "Настройки"

@Composable
fun SettingsHomeScreen(onOpen: (String) -> Unit) {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val s = state.settings
    Scaffold(containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = { GlassTopAppBar(compact = true, title = { Text("Настройки", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SettingsTile(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().toggleable(s.webrtcCalls, role = Role.Switch,
                    onValueChange = { v -> repo.updateSettings { it.copy(webrtcCalls = v) } })
                    .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Call, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Звонки по WebRTC", fontWeight = FontWeight.SemiBold)
                        Text(if (s.webrtcCalls) "Включено: аудио и видео напрямую между устройствами" else "Выключено: звонки недоступны",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(s.webrtcCalls, onCheckedChange = null)
                }
            }
            sections.filter { it.key != "account" && it.key != "developer" }.forEach { sec ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(sec.key) }
                    .padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(sec.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(sec.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "BAG — Blocked Access Guard", Modifier.fillMaxWidth().padding(top = 28.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SettingsSectionScreen(section: String, onBack: () -> Unit, onEditProfile: () -> Unit) {
    Scaffold(containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background, topBar = {
        GlassTopAppBar(title = { Text(sectionTitle(section)) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            when (section) {
                "account" -> AccountSection(onEditProfile)
                "chats" -> ChatsSection()
                "texture" -> GlassVisualTextureSection()
                "privacy" -> PrivacySection()
                "permissions" -> PermissionsSection(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                "notify" -> NotifySection()
                "video" -> VideoSection()
                "data" -> DataSection()
                "devices" -> DevicesSection()
                "power" -> PowerSection()
                "language" -> LanguageSection()
                "developer" -> KlipyDeveloperSection()
            }
        }
    }
}

@Composable
private fun AccountSection(onEditProfile: () -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val clip = LocalClipboardManager.current
    val state by repo.state.collectAsStateWithLifecycle()
    val conn by repo.connection.collectAsStateWithLifecycle()
    val devices by repo.devices.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(conn) { if (conn == ConnState.ONLINE) repo.refreshDevices() }
    val me = state.profile
    val s = state.settings
    var server by remember { mutableStateOf(s.serverUrl) }
    var confirmLogout by remember { mutableStateOf(false) }

    if (me != null) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(me.name, me.id, 64.dp)
            Column(Modifier.padding(start = 16.dp)) {
                Text(me.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("@${me.id}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (me.bio.isNotBlank()) Text(me.bio, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onEditProfile) { Text("Изменить профиль") }
            OutlinedButton({ clip.setText(AnnotatedString("@${me.id}")); actions.toast("BAG ID скопирован") }) { Text("Копировать ID") }
        }
    }
    Header("Сервер (для опытных)")
    Text(
        when (conn) { ConnState.ONLINE -> "Подключено"; ConnState.CONNECTING -> "Подключение…"; ConnState.OFFLINE -> "Нет соединения" },
        Modifier.padding(horizontal = 16.dp), color = if (conn == ConnState.ONLINE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
    )
    OutlinedTextField(server, { server = it }, label = { Text("Адрес сервера сигналинга") }, singleLine = true,
        enabled = me == null, isError = server.isNotBlank() && normalizeServerUrl(server).isBlank(),
        modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp))
    if (me != null) Text("Адрес закреплён за этим аккаунтом. На другом сервере нужен отдельный аккаунт; действующие ключи и токен не будут отправлены на новый сервер.", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            enabled = me == null && normalizeServerUrl(server).isNotBlank() && normalizeServerUrl(server) != s.serverUrl,
            onClick = { val u = normalizeServerUrl(server); server = u; repo.updateSettings { it.copy(serverUrl = u) }; repo.reconnect() },
        ) { Text("Сохранить и переподключить") }
        TextButton({ repo.reconnect() }) { Text("Повторить") }
    }
    Header("Выход")
    val canLogout = devices.any { !it.current && it.online } && repo.canLogout()
    if (!canLogout) Text("Чтобы не потерять аккаунт, сначала подключите другое устройство в разделе «Устройства» и убедитесь, что оно в сети. Выйти с последнего доступного устройства нельзя.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton({ confirmLogout = true }, Modifier.padding(horizontal = 8.dp), enabled = canLogout) { Text("Выйти из аккаунта") }
    if (confirmLogout) ConfirmDialog(
        "Выйти из аккаунта?",
        "Переписка, контакты и вложения будут удалены с этого устройства. Полная история не хранится на сервере и не переносится автоматически. Убедитесь, что нужные данные сохранены, а другое авторизованное устройство доступно.",
        "Выйти", { repo.logout() }, { confirmLogout = false },
    )
}

@Composable
private fun ChatsSection() = AppearanceSection()

@Composable
private fun PrivacySection() {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val s = state.settings
    SwitchRow("Скрывать, что я в сети", "Скрывает обычный индикатор присутствия; активность может быть заметна при общении", s.hideOnline) { repo.setHideOnline(it) }
    SwitchRow("Показывать «печатает…»", "Собеседник видит, что вы набираете текст", s.sendTyping) { v -> repo.updateSettings { it.copy(sendTyping = v) } }
    SwitchRow("Отчёты о доставке", "Отправитель увидит две галочки, когда сообщение дошло", s.sendReceipts) { v -> repo.updateSettings { it.copy(sendReceipts = v) } }
    SwitchRow("Отметки о просмотре статусов", "Управляет отметками о просмотрах. Реакции и комментарии всё равно могут показать автору, кто видел статус", s.storyViews) { v -> repo.setStoryViews(v) }
    SwitchRow("Статусы только для контактов", "На обновлённом сервере ограничивает аудиторию статусов моим списком контактов. При выключении статусы публичные.", s.storyAudience == "contacts") { repo.setStoryAudience(if (it) "contacts" else "public") }
    HorizontalDivider(Modifier.padding(vertical = 12.dp))
    Text(
        "В звонках WebRTC шифрует медиапоток (DTLS-SRTP); при наличии TURN поток может идти через ретранслятор. На обновлённом сервере недоставленные сообщения остаются в ограниченной очереди до подтверждения сохранения получателем, но не более 14 суток. Серверная копия файла доступна для скачивания до 14 суток. При заполнении очереди отправка может быть отклонена. На старом сервере сроки могут быть короче. Сервер не хранит полный архив переписки. Сквозное шифрование сообщений и сигналов звонков использует ключи аккаунтов. Сервер видит сетевые метаданные, статусы, комментарии и аватары; они не имеют такой же защиты, как переписка. Проверяйте ключи собеседников и используйте только wss://.",
        Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NotifySection() {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val s = state.settings
    SwitchRow("Сообщения", "Уведомления о новых сообщениях", s.notifyMessages) { v -> repo.updateSettings { it.copy(notifyMessages = v) }; if (v) actions.requestNotifications() }
    SwitchRow("Звонки", "Рингтон и уведомление о входящем звонке", s.notifyCalls) { v -> repo.updateSettings { it.copy(notifyCalls = v) }; if (v) actions.requestNotifications() }
    SwitchRow("Показывать текст в уведомлениях", "Если выключить, будет «Новое сообщение»", s.notifyPreview) { v -> repo.updateSettings { it.copy(notifyPreview = v) } }
    Text("Звук и отключение для отдельного чата — в меню «⋮» внутри чата.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton({
        runCatching {
            ctx.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }, Modifier.padding(horizontal = 8.dp)) { Text("Системные настройки уведомлений") }
}

private fun sizeText(b: Long): String = when {
    b >= 1_000_000 -> "%.1f МБ".format(b / 1_000_000.0)
    b >= 1000 -> "${b / 1000} КБ"
    else -> "$b Б"
}

@Composable
private fun DataSection() {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    val usage by androidx.compose.runtime.produceState<Pair<Long, Long>?>(null, refresh) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val model = java.io.File(ctx.filesDir, "vosk-ru-0.22")
            val modelBytes = model.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val files = ctx.filesDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val cache = ctx.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val prefsDir = java.io.File(ctx.applicationInfo.dataDir, "shared_prefs")
            val prefs = prefsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            (files + cache + prefs) to modelBytes
        }
    }
    var confirm by remember { mutableStateOf<String?>(null) }
    Header("Воспроизведение")
    SwitchRow("Автовоспроизведение видео без звука",
        "Только уже загруженные видео в видимой части чата. Отключается при экономии трафика или батареи.",
        state.settings.inlineVideoAutoplay) { enabled -> repo.updateSettings { it.copy(inlineVideoAutoplay = enabled) } }
    Header("Память")
    Text("Данные и кэш: ${usage?.first?.let(::sizeText) ?: "Считаем…"}", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyLarge)
    usage?.let { Text("Модель распознавания: ${sizeText(it.second)} (входит в общий размер)", Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall) }
    TextButton({ refresh++ }, Modifier.padding(horizontal = 8.dp)) { Text("Обновить размер") }
    Text(
        "Сообщения: ${state.messages.values.sumOf { it.size }}, чатов: ${state.chats.size}, звонков в истории: ${state.calls.size}. Размер одного вложения — до 2 МБ.",
        Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ confirm = "att" }) { Text("Удалить вложения") }
        OutlinedButton({ confirm = "calls" }) { Text("Очистить звонки") }
    }
    when (confirm) {
        "att" -> ConfirmDialog("Удалить вложения?", "Фото, файлы и музыка будут удалены с этого устройства. Сообщения останутся, но файлы могут быть недоступны навсегда: полной резервной копии на сервере нет. Сохраните нужные файлы отдельно.", "Удалить",
            { repo.clearAttachments(); refresh++; actions.toast("Вложения удалены") }, { confirm = null })
        "calls" -> ConfirmDialog("Очистить историю звонков?", "Записи о звонках будут удалены.", "Очистить",
            { repo.clearCallLog(); refresh++ }, { confirm = null })
    }
}

@Composable
private fun DevicesSection() {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val conn by repo.connection.collectAsStateWithLifecycle()
    val devices by repo.devices.collectAsStateWithLifecycle()
    var code by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var revoke by remember { mutableStateOf<DeviceInfo?>(null) }
    var loginTarget by remember { mutableStateOf<app.bag.messenger.data.QrLoginTarget?>(null) }
    androidx.compose.runtime.LaunchedEffect(conn) { if (conn == ConnState.ONLINE) repo.refreshDevices() }
    loginTarget?.let { app.bag.messenger.ui.more.QrLoginDialog(it) { loginTarget = null } }

    Header("Мои устройства")
    if (devices.isEmpty()) {
        Text(
            when (conn) { ConnState.ONLINE -> "Загрузка…"; ConnState.CONNECTING -> "Подключение…"; ConnState.OFFLINE -> "Нет соединения" },
            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    devices.forEach { d ->
        Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name + if (d.current) " (это устройство)" else "", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (d.online) "В сети" else if (d.seen > 0) "Был(а) " + android.text.format.DateUtils.getRelativeTimeSpanString(d.seen).toString() else "Не в сети",
                    color = if (d.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!d.current) TextButton({ revoke = d }) { Text("Отключить", color = MaterialTheme.colorScheme.error) }
        }
    }
    Header("Войти по QR-коду")
    Text(
        "На новом устройстве (BAG для Windows) выберите вкладку «Вход по QR» и отсканируйте показанный код здесь. Аккаунт, ключ шифрования и контакты перейдут на него. Старая переписка и вложения автоматически целиком не переносятся.",
        Modifier.padding(16.dp, 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(
        enabled = conn == ConnState.ONLINE,
        onClick = {
            app.bag.messenger.ui.more.startQrScan(ctx, { actions.toast("Это QR-код профиля. Для входа нужен QR со страницы входа BAG") }, { loginTarget = it }) { actions.toast(it) }
        },
        modifier = Modifier.padding(16.dp),
    ) { Text("Войти по QR-коду") }
    Header("Подключить новое устройство")
    Text(
        "Установите BAG на другом устройстве, выберите вход по коду («По коду» на компьютере) и введите его. Код одноразовый и действует 10 минут. Максимум 5 устройств.",
        Modifier.padding(16.dp, 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val c = code
    if (c == null) {
        Button(
            enabled = !busy && conn == ConnState.ONLINE,
            onClick = {
                busy = true
                scope.launch {
                    code = repo.createLinkCode()
                    if (code == null) actions.toast("Не удалось создать код. Проверьте соединение.")
                    busy = false
                }
            },
            modifier = Modifier.padding(16.dp),
        ) { Text("Подключить устройство") }
    } else {
        Text(c, Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(c)); actions.toast("Код скопирован") }) { Text("Копировать") }
            TextButton({
                ctx.startActivity(android.content.Intent.createChooser(
                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "Код для входа в BAG: $c"), null))
            }) { Text("Поделиться") }
            TextButton({ repo.cancelLinkCode(c); code = null }) { Text("Отменить код") }
        }
    }
    Text(
        "Сообщения шифруются сквозным шифрованием: ключ аккаунта хранится только на ваших устройствах и передаётся новому устройству зашифрованным кодом, который сервер не знает. " +
            "Ограничения: история переписки на новое устройство не переносится; ключ долговременный (нет «прямой секретности»); сервер видит, кто с кем общается, и размеры сообщений.",
        Modifier.padding(16.dp, 20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    revoke?.let { d ->
        ConfirmDialog("Отключить устройство?", "${d.name} потеряет доступ к аккаунту, локальные данные на нём будут удалены.", "Отключить",
            { repo.revokeDevice(d.id); revoke = null }, { revoke = null })
    }
}

@Composable
private fun PowerSection() {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val s = state.settings
    SwitchRow(
        "Держать соединение в фоне",
        "Сообщения и звонки приходят, даже когда приложение свёрнуто. Показывается постоянное уведомление «BAG на связи».",
        s.keepAlive,
    ) { v -> repo.updateSettings { it.copy(keepAlive = v) } }
    Text(
        "Если выключить, соединение закрывается при сворачивании приложения: батарея и трафик экономятся, но сообщения придут только после открытия BAG.",
        Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton({
        runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }, Modifier.padding(horizontal = 8.dp)) { Text("Не ограничивать батарею для BAG") }
}

@Composable
private fun LanguageSection() {
    Header("Язык приложения")
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Русский", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("English", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("скоро", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Bounded, reusable card for settings controls. Contents are never sampled as their own backdrop. */
@Composable
internal fun SettingsTile(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val glass = LocalGlass.current != null
    val shape = glassShape(RoundedCornerShape(22.dp))
    Surface(modifier = modifier.fillMaxWidth().glassPanel(shape, liveBackdrop = false, shapeAdjusted = true), shape = shape,
        color = if (glass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp, shadowElevation = 0.dp, content = content)
}

@Composable
internal fun Header(t: String) = Text(t, Modifier.padding(16.dp, 20.dp, 16.dp, 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

@Composable
internal fun SwitchRow(title: String, subtitle: String, v: Boolean, onChange: (Boolean) -> Unit) {
    SettingsTile(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = glassWindowHeight(62.dp))
            .toggleable(value = v, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 15.dp, vertical = glassSpacing(10.dp)), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(v, onCheckedChange = null)
        }
    }
}


/** Выбор одного значения из списка плашками. */
@Composable
private fun <T> ChoiceRow(title: String, subtitle: String, value: T, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    Column(Modifier.padding(16.dp, 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, label) -> FilterChip(selected = v == value, onClick = { onPick(v) }, label = { Text(label) }) }
        }
    }
}

/** Все параметры видеозвонка. Применяются к следующему звонку; зеркало и своё окно — сразу. */
@Composable
private fun VideoSection() {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val s = state.settings
    Header("Изображение")
    SwitchRow("Зеркало фронтальной камеры", "Только моё окно: собеседник всегда получает видео без этого отражения", s.vidMirrorSelf) { v -> repo.updateSettingsNow { it.copy(vidMirrorSelf = v) } }
    SwitchRow("Зеркало видео собеседника", "Только на моём экране; демонстрация экрана не отражается", s.vidMirrorRemote) { v -> repo.updateSettingsNow { it.copy(vidMirrorRemote = v) } }
    SwitchRow("Показывать своё окно", "Маленькое окно с моим видео поверх звонка", s.vidShowSelf) { v -> repo.updateSettings { it.copy(vidShowSelf = v) } }
    Header("Камера")
    ChoiceRow("Какая камера по умолчанию", "С неё начинается видеозвонок", s.vidFacing, listOf("front" to "Фронтальная", "back" to "Основная")) { v -> repo.updateSettings { it.copy(vidFacing = v) } }
    SwitchRow("Начинать с включённой камерой", "Если выключить, звонок начнётся без изображения", s.vidStartCam) { v -> repo.updateSettings { it.copy(vidStartCam = v) } }
    Header("Качество")
    ChoiceRow("Разрешение", "Чем выше, тем чётче и тем больше трафика", s.vidRes, listOf("480" to "480p", "720" to "720p", "1080" to "1080p")) { v -> repo.updateSettings { it.copy(vidRes = v) } }
    ChoiceRow("Кадров в секунду", "Больше — плавнее движение", s.vidFps, listOf(15 to "15", 24 to "24", 30 to "30", 60 to "60")) { v -> repo.updateSettings { it.copy(vidFps = v) } }
    Column(Modifier.padding(16.dp, 8.dp)) {
        Text("Максимальный битрейт: ${s.vidMaxKbps} кбит/с", style = MaterialTheme.typography.bodyLarge)
        Slider(s.vidMaxKbps.toFloat(), { v -> repo.updateSettings { it.copy(vidMaxKbps = (v / 100).toInt() * 100) } }, valueRange = 500f..8000f)
    }
    SwitchRow("Подстраивать под сеть", "Автоматически снижать битрейт при слабой связи (как в VAV)", s.vidAdaptive) { v -> repo.updateSettings { it.copy(vidAdaptive = v) } }
    ChoiceRow("При плохой связи", "Что жертвовать в первую очередь", s.vidDegrade,
        listOf("fps" to "Чёткость важнее плавности", "res" to "Плавность важнее чёткости", "balanced" to "Баланс")) { v -> repo.updateSettings { it.copy(vidDegrade = v) } }
    Header("Показ экрана")
    ChoiceRow("Качество показа экрана", "Для показа экрана собеседнику", s.shareRes, listOf("720" to "720p", "1080" to "1080p", "native" to "Исходное")) { v -> repo.updateSettings { it.copy(shareRes = v) } }
    ChoiceRow("Кадров в секунду при показе", "", s.shareFps, listOf(15 to "15", 30 to "30", 60 to "60")) { v -> repo.updateSettings { it.copy(shareFps = v) } }
    SwitchRow("Звук устройства", "Передавать звук с экрана вместе с изображением", s.shareAudio) { v -> repo.updateSettings { it.copy(shareAudio = v) } }
    Header("Защита")
    SwitchRow("Шифрование кадров звонка", "Дополнительное шифрование AES-GCM поверх SRTP. Работает, когда оба собеседника с Android-приложением BAG. В звонке с Windows кадры не шифруются: там другой формат", s.callEnc) { v -> repo.updateSettings { it.copy(callEnc = v) } }
    Header("Звук")
    SwitchRow("Подавление эха", "Собеседник не слышит самого себя из вашего динамика", s.callAec) { v -> repo.updateSettings { it.copy(callAec = v) } }
    SwitchRow("Шумоподавление", "WebRTC Noise Suppression, как в Windows-версии: клавиатура, вентилятор, фон", s.callNs) { v -> repo.updateSettings { it.copy(callNs = v) } }
    SwitchRow("Автоусиление микрофона", "Выравнивает громкость голоса", s.callAgc) { v -> repo.updateSettings { it.copy(callAgc = v) } }
    SwitchRow("Шумоподавление самого телефона", "Вместо программного. Качество зависит от модели; если голос звучит хуже, оставьте выключенным (после перезапуска приложения)", s.callHwNs) { v -> repo.updateSettings { it.copy(callHwNs = v) } }
    SwitchRow("Эхоподавление самого телефона", "Если есть эхо, попробуйте выключить: тогда работает программное (после перезапуска приложения)", s.callHwAec) { v -> repo.updateSettings { it.copy(callHwAec = v) } }
    Text("Разрешение, кадры, битрейт и камера применяются к следующему звонку.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
