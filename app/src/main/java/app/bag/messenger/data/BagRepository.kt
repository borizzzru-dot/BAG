package app.bag.messenger.data

import android.content.Context
import app.bag.messenger.BuildConfig
import app.bag.messenger.net.ConnState
import app.bag.messenger.net.Signaling
import app.bag.messenger.Notifier
import app.bag.messenger.crypto.Crypto
import app.bag.messenger.crypto.KeyVault
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class LookupResult(val id: String, val found: Boolean, val name: String?, val online: Boolean, val pub: String? = null)

/** Устройство аккаунта (список в «Настройки → Устройства»). */
data class DeviceInfo(val id: String, val name: String, val added: Long, val seen: Long, val online: Boolean, val current: Boolean)

/** Единый источник данных: состояние, хранение в файле, обмен через сервер сигналинга. */
class BagRepository(private val ctx: Context, val scope: CoroutineScope) {
    val signaling = Signaling(scope)
    val avatars = Avatars(ctx)
    val attachments = AttachmentStore(ctx)
    private val vault = KeyVault(ctx)
    @Volatile private var privB64: String? = vault.load()
    private val keyCache = ConcurrentHashMap<String, ByteArray>()
    private val strangerPubs = ConcurrentHashMap<String, String>()
    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devices: StateFlow<List<DeviceInfo>> = _devices.asStateFlow()
    private var linkWaiter: CompletableDeferred<Boolean>? = null
    private var joinWaiter: CompletableDeferred<JSONObject?>? = null
    /** Разовые вопросы серверу с ожиданием ответа (вход по QR). */
    private val asks = java.util.concurrent.CopyOnWriteArrayList<Pair<(JSONObject) -> Boolean, CompletableDeferred<JSONObject>>>()

    private val file = File(ctx.filesDir, "bag_state.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _online = MutableStateFlow<Set<String>>(emptySet())
    val online: StateFlow<Set<String>> = _online.asStateFlow()

    private val _typing = MutableStateFlow<Set<String>>(emptySet())
    val typing: StateFlow<Set<String>> = _typing.asStateFlow()

    /** Сообщения звонков (call-*, ice, undelivered) уходят в CallManager. */
    private val _callSignals = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val callSignals: SharedFlow<JSONObject> = _callSignals

    val connection: StateFlow<ConnState> get() = signaling.state

    /** id чата, открытого прямо сейчас (для подавления уведомлений и счётчика). */
    @Volatile var openChatId: String? = null
    @Volatile var appInForeground: Boolean = false

    private var saveJob: Job? = null
    private val lookups = HashMap<String, CompletableDeferred<LookupResult>>()
    private var helloWaiter: CompletableDeferred<String?>? = null
    private val typingJobs = HashMap<String, Job>()
    private var lastTypingSent = 0L

    val myId: String? get() = _state.value.profile?.id

    init {
        scope.launch { signaling.events.collect { handle(it) } }
        // отложенные сообщения и напоминания: проверка раз в 15 секунд, пока жив процесс; в остальное время будит AlarmManager
        scope.launch { while (true) { delay(15_000); processDue() } }
        scope.launch { delay(2_000); processDue(); rearmAlarm() }
    }

    // ---------------- папки чатов ----------------
    fun createFolder(name: String): String? {
        val n = name.trim().take(24); if (n.isEmpty()) return null
        val id = "f" + UUID.randomUUID().toString().take(8)
        mutate { it.copy(folders = it.folders + Folder(id, n)) }
        return id
    }
    fun renameFolder(id: String, name: String) { val n = name.trim().take(24); if (n.isNotEmpty()) mutate { it.copy(folders = it.folders.map { f -> if (f.id == id) f.copy(name = n) else f }) } }
    fun deleteFolder(id: String) = mutate { it.copy(folders = it.folders.filterNot { f -> f.id == id }, chats = it.chats.map { c -> if (c.folder == id) c.copy(folder = "") else c }) }
    fun setChatFolder(chat: String, folder: String) = updateChat(chat) { it.copy(folder = folder) }

    // ---------------- отложенные сообщения и напоминания ----------------
    fun scheduleSend(chat: String, text: String, at: Long) {
        val t = text.trim()
        if (t.isEmpty()) return
        mutate { it.copy(scheduled = it.scheduled + Scheduled(UUID.randomUUID().toString(), chat, t, at), chats = upsertChat(it.chats, (it.chats.find { c -> c.id == chat } ?: Chat(chat)).copy(draft = ""))) }
        rearmAlarm()
    }
    fun cancelScheduled(id: String) { mutate { it.copy(scheduled = it.scheduled.filterNot { s -> s.id == id }) }; rearmAlarm() }
    fun addReminder(chat: String, msgId: String, text: String, at: Long) {
        mutate { it.copy(reminders = it.reminders + Reminder(UUID.randomUUID().toString(), chat, msgId, text.take(200), at)) }
        rearmAlarm()
    }
    fun cancelReminder(id: String) { mutate { it.copy(reminders = it.reminders.filterNot { r -> r.id == id }) }; rearmAlarm() }

    /** Отправляет наступившие отложенные сообщения и показывает наступившие напоминания. */
    fun processDue() {
        val st = _state.value
        if (st.profile == null) return
        val now = System.currentTimeMillis()
        val dueS = st.scheduled.filter { it.at <= now }
        val dueR = st.reminders.filter { it.at <= now }
        if (dueS.isEmpty() && dueR.isEmpty()) return
        mutate { it.copy(scheduled = it.scheduled.filterNot { s -> dueS.any { d -> d.id == s.id } }, reminders = it.reminders.filterNot { r -> dueR.any { d -> d.id == r.id } }) }
        dueS.forEach { sendMessage(it.chatId, it.text) }
        dueR.forEach { r -> app.bag.messenger.Notifier.reminder(ctx, r.chatId, nameOf(r.chatId), r.text, r.id) }
        rearmAlarm()
    }

    private fun rearmAlarm() {
        runCatching {
            val st = _state.value
            val next = (st.scheduled.map { it.at } + st.reminders.map { it.at }).minOrNull()
            val am = ctx.getSystemService(android.app.AlarmManager::class.java)
            val pi = android.app.PendingIntent.getBroadcast(ctx, 7100, android.content.Intent(ctx, app.bag.messenger.net.DueReceiver::class.java), android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            if (next == null) am.cancel(pi) else am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, next, pi)
        }
    }

    // ---------------- хранение ----------------
    private fun load(): AppState {
        val def = BuildConfig.DEFAULT_SERVER
        return runCatching { appStateFromJson(JSONObject(file.readText()), def) }
            .getOrElse { AppState(settings = Settings(serverUrl = def)) }
    }

    private val saveLock = Any()

    private fun writeState() {
        // запись через временный файл: если процесс убьют посреди записи, останется целая прежняя копия
        synchronized(saveLock) {
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(_state.value.toJson().toString())
                if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
            }
        }
    }

    private fun mutate(f: (AppState) -> AppState) = mutateNow(false, f)

    private fun mutateNow(now: Boolean, f: (AppState) -> AppState) {
        _state.update(f)
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            if (!now) delay(250)
            writeState()
        }
    }

    /** Записать состояние на диск прямо сейчас: при уходе приложения в фон, чтобы система не убила процесс раньше записи. */
    fun flush() {
        saveJob?.cancel()
        writeState()
    }

    // ---------------- соединение ----------------
    fun connectIfReady() {
        val s = _state.value
        val p = s.profile ?: return
        if (signaling.state.value != ConnState.OFFLINE || s.settings.serverUrl.isBlank()) return
        startSignaling(s.settings.serverUrl, ensureAccountKeys(p) ?: p)
    }

    private fun deviceName(): String = listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
        .filter { !it.isNullOrBlank() }.joinToString(" ").take(40).ifBlank { "Android" }

    private fun startSignaling(url: String, p: Profile) = signaling.start(url, p.id, p.name, p.token, deviceName(), p.pub, app.bag.messenger.push.Push.token(ctx))

    /** Аккаунты, созданные до появления шифрования, получают ключ при первом подключении. */
    private fun ensureAccountKeys(p: Profile): Profile? {
        if (p.pub.isNotBlank()) return p
        if (privB64 != null) return null
        val kp = Crypto.generateKeyPair()
        vault.save(kp.priv); privB64 = kp.priv
        val np = p.copy(pub = kp.pub)
        mutate { it.copy(profile = np) }
        return np
    }

    fun sendPushToken(t: String) { signaling.send(JSONObject().put("type", "push-token").put("token", t)) }

    fun disconnect() { signaling.stop(); _online.value = emptySet() }

    fun reconnect() {
        val s = _state.value
        val p = s.profile ?: return
        if (s.settings.serverUrl.isBlank()) return
        startSignaling(s.settings.serverUrl, ensureAccountKeys(p) ?: p)
    }

    /** Регистрация: создаёт профиль и ждёт подтверждения от сервера. */
    suspend fun register(name: String, id: String, bio: String, serverUrl: String): Result<Unit> {
        val url = normalizeServerUrl(serverUrl)
        if (url.isEmpty()) return Result.failure(IllegalStateException("no-url"))
        val kp = Crypto.generateKeyPair()
        val profile = Profile(name.trim(), id.trim().lowercase(), bio.trim(), UUID.randomUUID().toString(), kp.pub)
        helloWaiter = CompletableDeferred()
        startSignaling(url, profile)
        val code = withTimeoutOrNull(12_000) { helloWaiter?.await() } ?: "timeout"
        helloWaiter = null
        if (code != "ok") {
            val reason = signaling.lastError
            signaling.stop()
            return Result.failure(IllegalStateException(if (code == "network" && reason != null) "network:$reason" else code))
        }
        vault.save(kp.priv); privB64 = kp.priv; keyCache.clear()
        mutate { it.copy(profile = profile, settings = it.settings.copy(serverUrl = url)) }
        return Result.success(Unit)
    }

    // ---------------- ключи и шифрование ----------------
    private fun learnPub(id: String, pub: String?) {
        if (pub.isNullOrBlank() || id == myId) return
        val c = _state.value.contacts.find { it.id == id }
        if (c == null) { strangerPubs.putIfAbsent(id, pub); return }
        if (c.pub.isBlank()) {
            keyCache.remove(id)
            mutate { s -> s.copy(contacts = s.contacts.map { if (it.id == id) it.copy(pub = pub) else it }) }
        } else if (c.pub != pub && c.pendingPub != pub) {
            mutate { s -> s.copy(contacts = s.contacts.map { if (it.id == id) it.copy(keyChanged = true, pendingPub = pub) else it }) }
        }
    }

    private fun pubOf(id: String): String? {
        val s = _state.value
        if (id == s.profile?.id) return s.profile?.pub?.ifBlank { null }
        return s.contacts.find { it.id == id }?.pub?.ifBlank { null } ?: strangerPubs[id]
    }

    /** Общий ключ с собеседником (или с самим собой для синхронизации устройств); null — открытый ключ ещё неизвестен. */
    private fun keyFor(id: String): ByteArray? {
        keyCache[id]?.let { return it }
        val priv = privB64 ?: return null
        val pub = pubOf(id) ?: return null
        val k = runCatching { Crypto.sharedKey(priv, pub) }.getOrNull() ?: return null
        keyCache[id] = k
        return k
    }

    private suspend fun ensurePeerKey(id: String): ByteArray? {
        keyFor(id)?.let { return it }
        lookup(id)
        return keyFor(id)
    }

    /** Принять новый ключ собеседника (после предупреждения о смене). */
    fun acceptNewKey(id: String) {
        keyCache.remove(id)
        mutate { s -> s.copy(contacts = s.contacts.map { if (it.id == id && it.pendingPub.isNotBlank()) it.copy(pub = it.pendingPub, pendingPub = "", keyChanged = false) else it }) }
    }

    /** Номер безопасности: сверьте его с собеседником лично или по другому каналу. */
    fun safetyNumber(id: String): String? {
        val mine = _state.value.profile?.pub?.ifBlank { null } ?: return null
        val theirs = pubOf(id) ?: return null
        return Crypto.safetyNumber(mine, theirs)
    }

    private fun aad(kind: String, from: String, to: String, id: String) = "$kind|$from|$to|$id"

    /** Сигналы звонка: тип остаётся открытым (для маршрутизации), содержимое шифруется. */
    fun sendCall(o: JSONObject): Boolean {
        val me = myId ?: return false
        if (signaling.state.value != ConnState.ONLINE) return false
        val to = o.getString("to"); val type = o.getString("type")
        fun go(k: ByteArray): Boolean {
            val body = JSONObject(o.toString()).apply { remove("type"); remove("to"); put("t", System.currentTimeMillis()) }
            val enc = Crypto.sealText(k, aad("call-$type", me, to, ""), body.toString())
            return signaling.send(JSONObject().put("type", type).put("to", to).put("enc", enc))
        }
        val k = keyFor(to)
        if (k != null) return go(k)
        scope.launch { ensurePeerKey(to)?.let { go(it) } }
        return true
    }

    private fun decryptCall(m: JSONObject): JSONObject? {
        val me = myId ?: return null
        val from = m.optString("from"); val type = m.optString("type")
        val k = keyFor(from) ?: return null
        val plain = Crypto.openText(k, aad("call-$type", from, me, ""), m.optString("enc")) ?: return null
        val body = runCatching { JSONObject(plain) }.getOrNull() ?: return null
        if (Math.abs(System.currentTimeMillis() - body.optLong("t")) > 3 * 60_000L && type == "call-offer") return null
        return body.put("type", type).put("from", from).put("to", me)
    }

    private fun onCallSignal(m: JSONObject) {
        val d = decryptCall(m)
        if (d != null) { _callSignals.tryEmit(d); return }
        if (keyFor(m.optString("from")) == null) scope.launch {
            ensurePeerKey(m.optString("from"))
            decryptCall(m)?.let { _callSignals.tryEmit(it) }
        }
    }

    // ---------------- несколько устройств ----------------
    /** Старое устройство: создаёт одноразовый код (действует 10 минут) для подключения нового. null — не удалось. */
    suspend fun createLinkCode(): String? {
        val code = Crypto.newLinkCode()
        val lk = Crypto.linkKeys(code)
        val sealed = sealedLinkBlob(lk) ?: return null
        val w = CompletableDeferred<Boolean>()
        linkWaiter = w
        if (!signaling.send(JSONObject().put("type", "link-open").put("lid", lk.lid).put("blob", sealed))) { linkWaiter = null; return null }
        val ok = withTimeoutOrNull(6000) { w.await() } ?: false
        linkWaiter = null
        return if (ok) code else null
    }

    /** Пакет для нового устройства (ключ аккаунта, имя, контакты), запечатанный кодом: сервер прочитать его не может. */
    private fun sealedLinkBlob(lk: Crypto.LinkKeys): String? {
        val p = _state.value.profile ?: return null
        val priv = privB64 ?: return null
        if (p.pub.isBlank()) return null
        val blob = JSONObject().put("priv", priv).put("pub", p.pub).put("name", p.name).put("bio", p.bio)
            .put("contacts", JSONArray(_state.value.contacts.map { JSONObject().put("id", it.id).put("name", it.name).put("fav", it.favorite).put("pub", it.pub) }))
        return Crypto.sealText(lk.key, "bag-link", blob.toString())
    }

    private suspend fun ask(msg: JSONObject, ms: Long = 6000, match: (JSONObject) -> Boolean): JSONObject? {
        val d = CompletableDeferred<JSONObject>()
        val entry = match to d
        asks.add(entry)
        try {
            if (!signaling.send(msg)) return null
            return withTimeoutOrNull(ms) { d.await() }
        } finally { asks.remove(entry) }
    }

    /** Какое устройство показывает этот QR-код входа (null — сервер не ответил). */
    suspend fun qrPeek(code: String): QrPeek? {
        val lk = Crypto.linkKeys(code)
        val r = ask(JSONObject().put("type", "link-peek").put("lid", lk.lid)) { it.optString("type") == "link-peek-result" && it.optString("lid") == lk.lid } ?: return null
        return QrPeek(r.optBoolean("found"), r.optString("device"), r.optString("ip"))
    }

    /** Подтвердить вход нового устройства по его QR-коду. null — готово, иначе код ошибки сервера или «timeout». */
    suspend fun qrApprove(code: String): String? {
        val lk = Crypto.linkKeys(code)
        val sealed = sealedLinkBlob(lk) ?: return "no-profile"
        val r = ask(JSONObject().put("type", "link-approve").put("lid", lk.lid).put("blob", sealed)) {
            (it.optString("type") == "link-approved" && it.optString("lid") == lk.lid) || it.optString("type") == "link-fail"
        } ?: return "timeout"
        return if (r.optString("type") == "link-approved") null else r.optString("code", "bad-code")
    }

    fun qrDeny(code: String) {
        signaling.send(JSONObject().put("type", "link-deny").put("lid", Crypto.linkKeys(code).lid))
    }

    fun cancelLinkCode(code: String) {
        signaling.send(JSONObject().put("type", "link-cancel").put("lid", Crypto.linkKeys(code).lid))
    }

    /** Новое устройство: подключается к существующему аккаунту по коду. */
    suspend fun linkDevice(serverUrl: String, code: String): Result<Unit> {
        val url = normalizeServerUrl(serverUrl)
        if (url.isEmpty()) return Result.failure(IllegalStateException("no-url"))
        if (!Crypto.isValidCode(code)) return Result.failure(IllegalStateException("bad-code"))
        val lk = Crypto.linkKeys(code)
        val token = UUID.randomUUID().toString()
        val w = CompletableDeferred<JSONObject?>()
        joinWaiter = w
        signaling.startRaw(url, JSONObject().put("type", "link-join").put("lid", lk.lid).put("token", token).put("device", deviceName()))
        val r = withTimeoutOrNull(12_000) { w.await() }
        val reason = signaling.lastError
        joinWaiter = null
        signaling.stop()
        if (r == null) return Result.failure(IllegalStateException(if (reason != null) "network:$reason" else "timeout"))
        if (r.optString("type") != "link-ok") return Result.failure(IllegalStateException(r.optString("code", "bad-code")))
        val plain = Crypto.openText(lk.key, "bag-link", r.optString("blob"))
            ?: return Result.failure(IllegalStateException("bad-code"))
        val b = runCatching { JSONObject(plain) }.getOrNull() ?: return Result.failure(IllegalStateException("bad-code"))
        val pub = b.optString("pub"); val priv = b.optString("priv")
        if (pub.isBlank() || priv.isBlank() || (r.optString("pub").isNotBlank() && r.optString("pub") != pub)) {
            return Result.failure(IllegalStateException("bad-code"))
        }
        val contacts = b.optJSONArray("contacts")?.mapObjectsSafe { Contact(it.getString("id"), it.getString("name"), it.optBoolean("fav"), it.optString("pub")) }.orEmpty()
        vault.save(priv); privB64 = priv; keyCache.clear()
        val profile = Profile(b.optString("name"), r.getString("id"), b.optString("bio"), token, pub)
        mutate { s -> s.copy(profile = profile, contacts = contacts, chats = contacts.map { Chat(it.id) }, settings = s.settings.copy(serverUrl = url)) }
        return Result.success(Unit)
    }

    private fun <T> JSONArray.mapObjectsSafe(f: (JSONObject) -> T): List<T> =
        (0 until length()).mapNotNull { runCatching { f(getJSONObject(it)) }.getOrNull() }

    fun refreshDevices() { signaling.send(JSONObject().put("type", "devices")) }

    fun revokeDevice(id: String) { signaling.send(JSONObject().put("type", "device-revoke").put("d", id)) }

    fun updateProfile(name: String, bio: String) {
        mutate { s -> s.copy(profile = s.profile?.copy(name = name.trim(), bio = bio.trim())) }
        reconnect()
    }

    fun sendMyAvatar() {
        val id = myId ?: return
        val data = avatars.base64(id) ?: return
        signaling.send(JSONObject().put("type", "avatar").put("data", data))
    }

    fun setMyAvatar(uri: android.net.Uri): Boolean {
        val id = myId ?: return false
        val ok = avatars.saveFromUri(id, uri)
        if (ok) sendMyAvatar()
        return ok
    }

    fun updateSettings(f: (Settings) -> Settings) = mutate { it.copy(settings = f(it.settings)) }

    /** То же, но без задержки записи: для переключателей, которые нельзя потерять (отзеркаливание в звонке). */
    fun updateSettingsNow(f: (Settings) -> Settings) = mutateNow(true) { it.copy(settings = f(it.settings)) }

    private fun subscribeAll() {
        val ids = _state.value.contacts.map { it.id }
        if (ids.isNotEmpty()) signaling.send(JSONObject().put("type", "subscribe").put("ids", JSONArray(ids)))
    }

    // ---------------- события сервера ----------------
    /** Временные данные TURN-сервера, выданные сигнальным сервером (null — TURN не настроен). */
    @Volatile var turn: JSONObject? = null

    private fun handle(m: JSONObject) {
        for (a in asks) if (a.first(m)) { a.second.complete(m); return }
        when (m.optString("type")) {
            "hello-ok" -> {
                turn = m.optJSONObject("turn")
                refreshDevices()
                helloWaiter?.complete("ok")
                subscribeAll()
                sendMyAvatar()
                if (_state.value.settings.hideOnline) signaling.send(JSONObject().put("type", "privacy").put("hideOnline", true))
                // повторная отправка неотправленных
                _state.value.messages.values.flatten().filter { it.fromMe && it.status == MsgStatus.SENDING }
                    .forEach { resend(it) }
            }
            "error" -> helloWaiter?.complete(m.optString("code", "error"))
            "disconnected" -> {
                _online.value = emptySet()
                helloWaiter?.complete("network")
                joinWaiter?.complete(null)
            }
            "presence" -> {
                val id = m.getString("id")
                _online.update { if (m.optBoolean("online")) it + id else it - id }
            }
            "lookup-result" -> {
                val pub = m.optString("pub").ifBlank { null }
                learnPub(m.getString("id"), pub)
                lookups.remove(m.getString("id"))?.complete(
                    LookupResult(m.getString("id"), m.optBoolean("found"), m.optString("name").ifBlank { null }, m.optBoolean("online"), pub)
                )
            }
            "pubkey" -> learnPub(m.optString("id"), m.optString("pub"))
            "link-opened" -> linkWaiter?.complete(true)
            "link-ok" -> joinWaiter?.complete(m)
            "link-fail" -> { linkWaiter?.complete(false); joinWaiter?.complete(m) }
            "devices" -> _devices.value = (m.optJSONArray("list") ?: JSONArray()).mapObjectsSafe {
                DeviceInfo(it.getString("d"), it.optString("name"), it.optLong("added"), it.optLong("seen"), it.optBoolean("online"), it.optBoolean("current"))
            }
            "devices-changed" -> refreshDevices()
            "revoked" -> logout()
            "avatar" -> avatars.saveBase64(m.getString("id"), m.getString("data"))
            "msg" -> scope.launch { onIncomingMessage(m) }
            "vote" -> scope.launch { onVote(m) }
            "sync" -> scope.launch { onSync(m) }
            "queued" -> {}
            "ack" -> {
                val aid = m.getString("id"); val af = m.getString("from")
                val chatKey = if (_state.value.messages[af].orEmpty().any { it.id == aid }) af
                    else _state.value.chats.firstOrNull { it.isGroup && _state.value.messages[it.id].orEmpty().any { x -> x.id == aid } }?.id ?: af
                setStatus(chatKey, aid, MsgStatus.DELIVERED)
            }
            "typing" -> onTyping(m.getString("from"))
            "status" -> onStatus(m)
            "status-del" -> onStatusDel(m)
            "status-comment" -> onStatusComment(m)
            "status-comment-del" -> onStatusCommentDel(m)
            "status-comments" -> onStatusComments(m)
            "status-react" -> onStatusReact(m)
            "status-view" -> onStatusView(m)
            "status-stats" -> onStatusStats(m)
            "undelivered" -> {
                val kind = m.optString("kind")
                if (kind == "msg") setStatus(m.getString("to"), m.optString("id"), MsgStatus.FAILED)
                else if (kind == "ack" || kind == "vote") {}
                else if (kind.startsWith("call") || kind == "ice") _callSignals.tryEmit(m)
            }
            "call-offer", "call-sdp", "call-answer", "ice", "call-end", "call-reject", "call-taken" -> onCallSignal(m)
        }
    }

    private fun parseAtt(id: String, a: JSONObject?): Attachment? = a?.let {
        when (val k = it.optString("kind")) {
            "photo", "file", "music", "voice", "vnote" ->
                attachments.saveIncoming(id, k, it.optString("name", "file"), it.optString("mime"), it.optString("data"))
                    ?: Attachment(k, it.optString("name", "file"), it.optString("mime"), 0, null)
            "contact", "poll", "event" -> Attachment(k, extra = it.optString("extra"))
            else -> null
        }
    }

    private suspend fun onIncomingMessage(m: JSONObject) {
        val me0 = myId ?: return
        val from = m.getString("from").lowercase()
        val id = m.getString("id")
        val key = ensurePeerKey(from) ?: return
        val plain = Crypto.openText(key, aad("msg", from, me0, id), m.optString("enc")) ?: return
        val p = runCatching { JSONObject(plain) }.getOrNull() ?: return
        val me = from
        val att = parseAtt(id, p.optJSONObject("att"))
        val gid = p.optString("gid")
        val group = gid.startsWith("g-")
        val chatId = if (group) gid else from
        val msg = Message(
            id = id, chatId = chatId, fromMe = false, text = p.optString("text"),
            time = m.optLong("ts", 0L).takeIf { it > 0 } ?: System.currentTimeMillis(), status = MsgStatus.DELIVERED,
            replyText = p.optString("reply").ifBlank { null }, att = att, from = if (group) from else "",
        )
        ensureContact(from, p.optString("name").ifBlank { from })
        val gMembers = if (group) p.optJSONArray("gm")?.let { a -> (0 until a.length()).map { i -> a.getString(i).lowercase() } }.orEmpty() else emptyList()
        if (group && me0 !in gMembers) {   // меня исключили (или группа не моя): убираем чат
            if (_state.value.chats.any { it.id == gid }) mutate { s -> s.copy(messages = s.messages - gid, chats = s.chats.filterNot { it.id == gid }) }
            return
        }
        val reading = openChatId == chatId && appInForeground
        var added = false
        mutate { s ->
            if (s.messages[chatId].orEmpty().any { it.id == msg.id }) return@mutate s
            added = true
            val chat = (s.chats.find { it.id == chatId } ?: Chat(chatId)).let {
                if (group) it.copy(title = p.optString("gt").ifBlank { it.title.ifBlank { "Группа" } }, members = gMembers) else it
            }
            s.copy(
                messages = s.messages + (chatId to (s.messages[chatId].orEmpty() + msg).sortedBy { it.time }),
                chats = upsertChat(s.chats, chat.copy(unread = if (reading) 0 else chat.unread + 1, lastTime = maxOf(chat.lastTime, msg.time))),
            )
        }
        if (_state.value.settings.sendReceipts) signaling.send(JSONObject().put("type", "ack").put("to", from).put("id", msg.id))
        _typing.update { it - from }
        val st = _state.value
        val chat = st.chats.find { it.id == chatId }
        if (added && !reading && !appInForeground && st.settings.notifyMessages && !isMuted(chat)) {
            val text = if (st.settings.notifyPreview) (if (group) nameOf(from) + ": " else "") + msg.preview() else "Новое сообщение"
            Notifier.message(ctx, chatId, nameOf(chatId), text, silent = chat?.silent == true)
        }
    }

    private suspend fun onVote(m: JSONObject) {
        val me = myId ?: return
        val from = m.getString("from").lowercase()
        val id = m.getString("id")
        val key = ensurePeerKey(from) ?: return
        val plain = Crypto.openText(key, aad("vote", from, me, id), m.optString("enc")) ?: return
        val body = runCatching { JSONObject(plain) }.getOrNull() ?: return
        // «x» — расширенные действия поверх канала голосов (старые версии их просто игнорируют)
        val gidB = body.optString("gid").takeIf { it.startsWith("g-") }
        // действия принимаем только от участников группы
        if (gidB != null && _state.value.chats.find { it.id == gidB }?.members?.contains(from) != true) return
        if (body.optString("x") == "typing") { if (gidB != null) onGroupTyping(gidB, from); return }
        if (body.has("x")) { applyAction(gidB ?: from, from, id, body); return }
        updateMessage(gidB ?: from, id) { msg -> applyVote(msg, from, body.optInt("opt", -1)) }
    }

    /** Реакция, правка или удаление. [who] — кто совершил действие, [chat] — в каком чате лежит сообщение. */
    private fun applyAction(chat: String, who: String, mid: String, b: JSONObject) {
        when (b.optString("x")) {
            "react" -> updateMessage(chat, mid) { m ->
                val e = b.optString("e")
                m.copy(reacts = if (e.isBlank()) m.reacts - who else m.reacts + (who to e))
            }
            "edit" -> updateMessage(chat, mid) { m ->
                // править можно только своё: у получателя сообщение чужое, у отправителя — своё
                if (m.fromMe != (who == myId)) m else m.copy(text = b.optString("text"), edited = true)
            }
            "pin" -> mutate { s ->
                val on = b.optBoolean("on", true)
                s.copy(chats = s.chats.map { c ->
                    if (c.id != chat) c else if (on) c.copy(pinMsg = mid) else if (c.pinMsg == mid) c.copy(pinMsg = "") else c
                })
            }
            "rsvp" -> updateMessage(chat, mid) { m -> applyRsvp(m, who, b.optString("a")) }
            "tag" -> mutate { s ->
                val t = b.optString("t").trim().take(20)
                s.copy(chats = s.chats.map { c ->
                    if (c.id != chat || who !in c.members) c else c.copy(tags = if (t.isEmpty()) c.tags - who else c.tags + (who to t))
                })
            }
            "del" -> mutate { s ->
                val m = s.messages[chat].orEmpty().find { it.id == mid }
                if (m == null || m.fromMe != (who == myId)) s
                else s.copy(messages = s.messages + (chat to s.messages[chat].orEmpty().filterNot { it.id == mid }))
            }
        }
    }

    /** Отправляет действие собеседнику и копию на мои другие устройства. */
    private fun sendAction(chat: String, mid: String, body: JSONObject) {
        val me = myId ?: return
        keyFor(me)?.let { own ->
            val sid = UUID.randomUUID().toString()
            val sb = JSONObject(body.toString()).put("k", "act").put("peer", chat).put("mid", mid)
            signaling.send(JSONObject().put("type", "sync").put("to", me).put("id", sid).put("enc", Crypto.sealText(own, aad("sync", me, me, sid), sb.toString())))
        }
        if (chat.startsWith("g-")) {
            val members = _state.value.chats.find { it.id == chat }?.members.orEmpty().filter { it != me }
            val gb = JSONObject(body.toString()).put("gid", chat)
            members.forEach { to -> scope.launch {
                val key = ensurePeerKey(to) ?: return@launch
                signaling.send(JSONObject().put("type", "vote").put("to", to).put("id", mid)
                    .put("enc", Crypto.sealText(key, aad("vote", me, to, mid), gb.toString())))
            } }
            return
        }
        if (chat != me && !chat.startsWith("g-")) scope.launch {
            val key = ensurePeerKey(chat) ?: return@launch
            signaling.send(JSONObject().put("type", "vote").put("to", chat).put("id", mid)
                .put("enc", Crypto.sealText(key, aad("vote", me, chat, mid), body.toString())))
        }
    }

    fun react(chat: String, mid: String, emoji: String) {
        val me = myId ?: return
        val cur = _state.value.messages[chat].orEmpty().find { it.id == mid }?.reacts?.get(me)
        val e = if (cur == emoji) "" else emoji   // повторное нажатие снимает реакцию
        val body = JSONObject().put("x", "react").put("e", e)
        applyAction(chat, me, mid, body)
        sendAction(chat, mid, body)
    }

    fun editMessage(chat: String, mid: String, text: String) {
        val me = myId ?: return
        val t = text.trim()
        if (t.isEmpty()) return
        val body = JSONObject().put("x", "edit").put("text", t)
        applyAction(chat, me, mid, body)
        sendAction(chat, mid, body)
    }

    /** Закрепить или открепить сообщение у обоих участников. */
    fun pinMessage(chat: String, mid: String, on: Boolean) {
        val me = myId ?: return
        val body = JSONObject().put("x", "pin").put("on", on)
        applyAction(chat, me, mid, body)
        sendAction(chat, mid, body)
    }

    /** Переслать сообщение в другой чат (вложение берётся из локального файла). */
    fun forwardMessage(target: String, m: Message) {
        val att = m.att?.let { a ->
            if (a.kind == "poll" || a.kind == "event") {
                val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull()
                o?.put(if (a.kind == "poll") "votes" else "rsvp", JSONObject())
                a.copy(extra = o?.toString() ?: a.extra)
            } else a
        }
        // источник сохраняется в пометке: «↪ Переслано от Имя»; при повторной пересылке остаётся первый автор
        val origin = m.fwdFrom ?: when {
            m.forwarded -> null
            m.fromMe -> _state.value.profile?.name
            m.from.isNotBlank() -> nameOf(m.from)
            else -> nameOf(m.chatId)
        }
        sendMessage(target, m.text, if (origin.isNullOrBlank()) FWD_MARK else "$FWD_MARK от $origin", att)
    }

    /** Удалить сообщение и у собеседника тоже (только своё). */
    fun deleteForEveryone(chat: String, mid: String) {
        val me = myId ?: return
        val body = JSONObject().put("x", "del")
        applyAction(chat, me, mid, body)
        sendAction(chat, mid, body)
    }

    /** Копия, пришедшая с другого моего устройства: отправленное сообщение или голос. */
    private fun onSync(m: JSONObject) {
        val me = myId ?: return
        if (m.optString("from").lowercase() != me) return
        val key = keyFor(me) ?: return
        val sid = m.optString("id")
        val p = runCatching { JSONObject(Crypto.openText(key, aad("sync", me, me, sid), m.optString("enc")) ?: return) }.getOrNull() ?: return
        val peer = p.optString("peer").lowercase().ifBlank { return }
        val mid = p.optString("mid")
        when (p.optString("k")) {
            "act" -> applyAction(peer, me, mid, p)
            "vote" -> updateMessage(peer, mid) { applyVote(it, me, p.optInt("opt", -1)) }
            "msg" -> {
                val att = parseAtt(mid, p.optJSONObject("att"))
                val msg = Message(
                    mid, peer, true, p.optString("text"), p.optLong("ts", System.currentTimeMillis()),
                    if (peer == me) MsgStatus.DELIVERED else MsgStatus.SENT, p.optString("reply").ifBlank { null }, att,
                )
                if (peer != me && !peer.startsWith("g-")) ensureContact(peer, nameOf(peer))
                val gMembers = p.optJSONArray("gm")?.let { a -> (0 until a.length()).map { i -> a.getString(i).lowercase() } }.orEmpty()
                if (peer.startsWith("g-") && gMembers.isNotEmpty() && me !in gMembers) {   // я вышел из группы на другом устройстве
                    mutate { s -> s.copy(messages = s.messages - peer, chats = s.chats.filterNot { it.id == peer }) }
                    return
                }
                mutate { s ->
                    if (s.messages[peer].orEmpty().any { it.id == mid }) return@mutate s
                    val chat = (s.chats.find { it.id == peer } ?: Chat(peer)).let {
                        if (peer.startsWith("g-") && gMembers.isNotEmpty()) it.copy(title = p.optString("gt").ifBlank { it.title }, members = gMembers) else it
                    }
                    s.copy(
                        messages = s.messages + (peer to (s.messages[peer].orEmpty() + msg).sortedBy { it.time }),
                        chats = upsertChat(s.chats, chat.copy(lastTime = maxOf(chat.lastTime, msg.time))),
                    )
                }
            }
        }
    }

    private fun applyRsvp(msg: Message, who: String, answer: String): Message {
        val a = msg.att ?: return msg
        if (a.kind != "event") return msg
        val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull() ?: return msg
        val r = o.optJSONObject("rsvp") ?: JSONObject().also { o.put("rsvp", it) }
        if (answer in listOf("yes", "maybe", "no")) r.put(who, answer) else r.remove(who)
        return msg.copy(att = a.copy(extra = o.toString()))
    }

    private fun applyVote(msg: Message, voter: String, opt: Int): Message {
        val a = msg.att ?: return msg
        if (a.kind != "poll") return msg
        val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull() ?: return msg
        val n = o.optJSONArray("opts")?.length() ?: 0
        if (opt !in 0 until n) return msg
        val votes = o.optJSONObject("votes") ?: JSONObject().also { o.put("votes", it) }
        votes.put(voter, opt)
        return msg.copy(att = a.copy(extra = o.toString()))
    }

    private fun updateMessage(chat: String, id: String, f: (Message) -> Message) = mutate { s ->
        val list = s.messages[chat] ?: return@mutate s
        if (list.none { it.id == id }) return@mutate s
        s.copy(messages = s.messages + (chat to list.map { if (it.id == id) f(it) else it }))
    }

    fun isMuted(chat: Chat?): Boolean = chat != null && (chat.muted || chat.muteUntil > System.currentTimeMillis())

    private fun groupMembersExceptMe(gid: String): List<String> =
        _state.value.chats.find { it.id == gid }?.members.orEmpty().filter { it != myId }

    /** В группе «печатает» показываем по id группы; кто именно — в [typingWho]. */
    val typingWho = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun onGroupTyping(gid: String, from: String) {
        typingWho[gid] = nameOf(from)
        onTyping(gid)
    }

    private fun onTyping(from: String) {
        _typing.update { it + from }
        typingJobs[from]?.cancel()
        typingJobs[from] = scope.launch { delay(3500); _typing.update { it - from } }
    }

    private fun onStatus(m: JSONObject) {
        val from = m.getString("from")
        if (_state.value.contacts.none { it.id == from }) return
        val time = m.optLong("time", 0L).takeIf { it > 0 } ?: System.currentTimeMillis()
        val story = Story(m.optString("sid", UUID.randomUUID().toString()), from, m.optString("text"), m.optInt("color"), time, m.optString("img").ifBlank { null },
            m.optString("rf").ifBlank { null }, m.optLong("rt"))
        mutate { s -> if (s.stories.any { it.sid == story.sid }) s else s.copy(stories = pruneStories(s.stories + story)).tidyStories() }
    }

    private fun onStatusComment(m: JSONObject) {
        val sid = m.optString("sid"); val cid = m.optString("cid"); val text = m.optString("text")
        if (sid.isBlank() || cid.isBlank() || text.isBlank()) return
        val c = StoryComment(cid, sid, m.optString("author"), m.optString("from"), text, m.optLong("time", System.currentTimeMillis()))
        mutate { s -> if (s.stories.none { it.sid == sid } || s.storyComments.any { it.cid == cid }) s else s.copy(storyComments = s.storyComments + c) }
    }

    /** Полный снимок комментариев статуса с сервера (при входе/подписке): заменяет локальный список этого статуса. */
    private fun onStatusComments(m: JSONObject) {
        val sid = m.optString("sid"); val author = m.optString("author")
        val arr = m.optJSONArray("list") ?: return
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val cid = o.optString("cid"); val text = o.optString("text")
            if (cid.isBlank() || text.isBlank()) null else StoryComment(cid, sid, author, o.optString("from"), text, o.optLong("time"))
        }
        mutate { s -> if (s.stories.none { it.sid == sid }) s else s.copy(storyComments = s.storyComments.filterNot { it.sid == sid } + list) }
    }

    private fun onStatusCommentDel(m: JSONObject) {
        val cid = m.optString("cid")
        mutate { s -> s.copy(storyComments = s.storyComments.filterNot { it.cid == cid }) }
    }

    /** Чужая реакция или просмотр моего статуса (приходит только автору). */
    private fun onStatusReact(m: JSONObject) = updateStat(m.optString("sid"), m.optString("from")) { st, who ->
        val emoji = m.optString("emoji")
        st.copy(views = if (who in st.views) st.views else st.views + (who to m.optLong("time", System.currentTimeMillis())),
            reacts = if (emoji.isBlank()) st.reacts - who else st.reacts + (who to emoji))
    }

    private fun onStatusView(m: JSONObject) = updateStat(m.optString("sid"), m.optString("from")) { st, who ->
        if (who in st.views) st else st.copy(views = st.views + (who to m.optLong("time", System.currentTimeMillis())))
    }

    private fun onStatusStats(m: JSONObject) {
        val sid = m.optString("sid")
        val v = m.optJSONObject("views"); val r = m.optJSONObject("reacts")
        val stat = StoryStat(
            v?.let { o -> o.keys().asSequence().associateWith { k -> o.optLong(k) } }.orEmpty(),
            r?.let { o -> o.keys().asSequence().associateWith { k -> o.optString(k) } }.orEmpty(),
        )
        mutate { s -> if (s.stories.none { it.sid == sid && it.authorId == myId }) s else s.copy(storyStats = s.storyStats + (sid to stat)) }
    }

    private fun updateStat(sid: String, who: String, f: (StoryStat, String) -> StoryStat) {
        if (sid.isBlank() || who.isBlank()) return
        mutate { s -> if (s.stories.none { it.sid == sid && it.authorId == myId }) s else s.copy(storyStats = s.storyStats + (sid to f(s.storyStats[sid] ?: StoryStat(), who))) }
    }

    /** Убирает комментарии, статистику, реакции и отметки «просмотрено» у статусов, которых уже нет. */
    private fun AppState.tidyStories(): AppState {
        val live = stories.map { it.sid }.toSet()
        return copy(
            storyComments = storyComments.filter { it.sid in live },
            storyStats = storyStats.filterKeys { it in live },
            storyMyReact = storyMyReact.filterKeys { it in live },
            storySeen = storySeen.filter { it in live }.toSet(),
        )
    }

    private fun onStatusDel(m: JSONObject) {
        val sid = m.optString("sid"); val from = m.optString("from")
        mutate { s -> s.copy(stories = s.stories.filterNot { it.sid == sid && it.authorId == from }).tidyStories() }
    }

    private fun pruneStories(l: List<Story>): List<Story> {
        val min = System.currentTimeMillis() - 24 * 3600_000L
        return l.filter { it.time >= min }
    }

    // ---------------- контакты ----------------
    suspend fun lookup(id: String): LookupResult? {
        val key = id.trim().lowercase()
        val d = CompletableDeferred<LookupResult>()
        lookups[key] = d
        if (!signaling.send(JSONObject().put("type", "lookup").put("id", key))) { lookups.remove(key); return null }
        return withTimeoutOrNull(6000) { d.await() }.also { lookups.remove(key) }
    }

    /** Что известно о звонящем: подсказка на экране входящего звонка от не-контакта. */
    data class CallerContext(val inContacts: Boolean, val messages: Int, val firstContact: Long, val callsBefore: Int)
    fun callerContext(id: String): CallerContext {
        val st = _state.value
        val msgs = st.messages[id].orEmpty()
        val calls = st.calls.filter { it.peerId == id }
        val first = (msgs.map { it.time } + calls.map { it.time }).minOrNull() ?: 0L
        return CallerContext(st.contacts.any { it.id == id }, msgs.size, first, calls.size)
    }

    fun addContact(id: String, name: String) {
        ensureContact(id.lowercase(), name)
        mutate { s -> if (s.chats.any { it.id == id }) s else s.copy(chats = s.chats + Chat(id.lowercase())) }
    }

    private fun ensureContact(id: String, name: String) {
        if (id == myId || _state.value.contacts.any { it.id == id }) return
        mutate { it.copy(contacts = it.contacts + Contact(id, name, pub = strangerPubs[id].orEmpty())) }
        signaling.send(JSONObject().put("type", "subscribe").put("ids", JSONArray(listOf(id))))
    }

    fun removeContact(id: String) = mutate { it.copy(contacts = it.contacts.filterNot { c -> c.id == id }) }
    fun toggleFavorite(id: String) = mutate { s ->
        s.copy(contacts = s.contacts.map { if (it.id == id) it.copy(favorite = !it.favorite) else it })
    }

    fun nameOf(id: String): String {
        val s = _state.value
        if (id == s.profile?.id) return "Избранное"
        if (id.startsWith("g-")) return s.chats.find { it.id == id }?.title?.ifBlank { null } ?: "Группа"
        return s.contacts.find { it.id == id }?.name ?: id
    }

    // ---------------- сообщения ----------------
    private fun upsertChat(list: List<Chat>, chat: Chat): List<Chat> =
        if (list.any { it.id == chat.id }) list.map { if (it.id == chat.id) chat else it } else list + chat

    fun sendMessage(peer: String, text: String, replyText: String? = null, att: Attachment? = null, id: String = UUID.randomUUID().toString()) {
        val t = text.trim()
        if (t.isEmpty() && att == null) return
        val msg = Message(
            id, peer, true, t, System.currentTimeMillis(),
            MsgStatus.SENDING, replyText, att,
        )
        mutate { s ->
            val chat = s.chats.find { it.id == peer } ?: Chat(peer)
            s.copy(
                messages = s.messages + (peer to (s.messages[peer].orEmpty() + msg)),
                chats = upsertChat(s.chats, chat.copy(lastTime = msg.time, archived = false, draft = "")),
            )
        }
        resend(msg)
    }

    /** Фото из галереи. Возвращает false, если не удалось подготовить файл. */
    fun sendPhoto(peer: String, uri: android.net.Uri, caption: String = ""): Boolean {
        val id = UUID.randomUUID().toString()
        val a = attachments.importPhoto(id, uri) ?: return false
        sendMessage(peer, caption, null, a, id)
        return true
    }

    /** Файл или музыка (до 2 МБ). Возвращает false, если файл слишком большой или не читается. */
    fun sendFile(peer: String, uri: android.net.Uri, kind: String): Boolean {
        val id = UUID.randomUUID().toString()
        val a = attachments.importFile(id, uri, kind) ?: return false
        sendMessage(peer, "", null, a, id)
        return true
    }

    fun sendContact(peer: String, contactId: String) {
        val c = JSONObject().put("id", contactId).put("name", nameOf(contactId))
        sendMessage(peer, "", null, Attachment("contact", extra = c.toString()))
    }

    /** Контакт из телефонной книги: имя и номер (в BAG-аккаунт не превращается). */
    fun sendPhoneContact(peer: String, name: String, phone: String) {
        if (phone.isBlank()) return
        val c = JSONObject().put("name", name.ifBlank { phone }).put("phone", phone)
        sendMessage(peer, "", null, Attachment("contact", extra = c.toString()))
    }

    /** Записанное голосовое («voice») или видеокружок («vnote»). */
    fun sendRecorded(peer: String, file: File, kind: String): Boolean {
        val id = UUID.randomUUID().toString()
        val (name, mime) = if (kind == "voice") "voice.m4a" to "audio/mp4" else "vnote.mp4" to "video/mp4"
        val a = attachments.adopt(id, kind, file, name, mime) ?: return false
        sendMessage(peer, "", null, a, id)
        return true
    }

    fun sendPoll(peer: String, question: String, options: List<String>) {
        val o = JSONObject().put("q", question.trim()).put("opts", JSONArray(options.map { it.trim() })).put("votes", JSONObject())
        sendMessage(peer, "", null, Attachment("poll", extra = o.toString()))
    }

    /** Событие: название, время и место; участники отвечают «Приду / Возможно / Не смогу». */
    fun sendEvent(peer: String, title: String, at: Long, place: String) {
        val o = JSONObject().put("t", title.trim()).put("at", at).put("p", place.trim()).put("rsvp", JSONObject())
        sendMessage(peer, "", null, Attachment("event", extra = o.toString()))
    }

    fun rsvp(chat: String, mid: String, answer: String) {
        val me = myId ?: return
        val cur = _state.value.messages[chat].orEmpty().find { it.id == mid }?.att?.extra
            ?.let { runCatching { JSONObject(it).optJSONObject("rsvp")?.optString(me).orEmpty() }.getOrDefault("") }.orEmpty()
        val a = if (cur == answer) "" else answer   // повторное нажатие снимает ответ
        val body = JSONObject().put("x", "rsvp").put("a", a)
        applyAction(chat, me, mid, body)
        sendAction(chat, mid, body)
    }

    /** Моя метка в группе (видна всем участникам рядом с именем). */
    fun setMyTag(gid: String, tag: String) {
        val me = myId ?: return
        val body = JSONObject().put("x", "tag").put("t", tag.trim().take(20))
        applyAction(gid, me, UUID.randomUUID().toString(), body)
        sendAction(gid, UUID.randomUUID().toString(), body)
    }

    fun vote(chat: String, msgId: String, opt: Int) {
        val me = myId ?: return
        updateMessage(chat, msgId) { applyVote(it, me, opt) }
        val own = keyFor(me)
        if (own != null) {
            val sid = UUID.randomUUID().toString()
            val body = JSONObject().put("k", "vote").put("peer", chat).put("mid", msgId).put("opt", opt)
            signaling.send(JSONObject().put("type", "sync").put("to", me).put("id", sid).put("enc", Crypto.sealText(own, aad("sync", me, me, sid), body.toString())))
        }
        if (chat.startsWith("g-")) {
            val body = JSONObject().put("opt", opt).put("gid", chat).toString()
            groupMembersExceptMe(chat).forEach { to -> scope.launch {
                val key = ensurePeerKey(to) ?: return@launch
                signaling.send(JSONObject().put("type", "vote").put("to", to).put("id", msgId)
                    .put("enc", Crypto.sealText(key, aad("vote", me, to, msgId), body)))
            } }
        } else if (chat != me) scope.launch {
            val key = ensurePeerKey(chat) ?: return@launch
            val enc = Crypto.sealText(key, aad("vote", me, chat, msgId), JSONObject().put("opt", opt).toString())
            signaling.send(JSONObject().put("type", "vote").put("to", chat).put("id", msgId).put("enc", enc))
        }
    }

    /** Создаёт группу: у каждого участника сообщения приходят отдельным зашифрованным сообщением. */
    fun createGroup(title: String, members: List<String>): String? {
        val me = myId ?: return null
        val all = (members.map { it.lowercase() } + me).distinct()
        if (all.size < 2 || title.isBlank()) return null
        val gid = "g-" + UUID.randomUUID().toString().replace("-", "").take(10)
        mutate { s -> s.copy(chats = upsertChat(s.chats, Chat(gid, lastTime = System.currentTimeMillis(), title = title.trim().take(40), members = all))) }
        sendMessage(gid, "Группа «${title.trim().take(40)}» создана")
        return gid
    }

    /** Служебное сообщение группы (состав/название изменились): уходит [recipients] с новым составом [members]. */
    private fun sendGroupNotice(gid: String, title: String, members: List<String>, recipients: List<String>, text: String, localToo: Boolean = true) {
        val me = myId ?: return
        val id = UUID.randomUUID().toString()
        val time = System.currentTimeMillis()
        val payload = JSONObject().put("text", text).put("reply", "").put("name", _state.value.profile?.name.orEmpty())
            .put("gid", gid).put("gt", title).put("gm", JSONArray(members))
        if (localToo) {
            val msg = Message(id, gid, true, text, time, MsgStatus.SENT)
            mutate { s ->
                val chat = s.chats.find { it.id == gid } ?: return@mutate s
                s.copy(messages = s.messages + (gid to (s.messages[gid].orEmpty() + msg)), chats = upsertChat(s.chats, chat.copy(title = title, members = members, lastTime = time)))
            }
        }
        recipients.filter { it != me }.distinct().forEach { to -> scope.launch {
            val key = ensurePeerKey(to) ?: return@launch
            signaling.send(JSONObject().put("type", "msg").put("to", to).put("id", id)
                .put("enc", Crypto.sealText(key, aad("msg", me, to, id), payload.toString())))
        } }
        keyFor(me)?.let { own ->
            val sid = "s-$id"
            val body = JSONObject(payload.toString()).put("k", "msg").put("peer", gid).put("mid", id).put("ts", time)
            signaling.send(JSONObject().put("type", "sync").put("to", me).put("id", sid)
                .put("enc", Crypto.sealText(own, aad("sync", me, me, sid), body.toString())))
        }
    }

    private fun myName() = _state.value.profile?.name.orEmpty()

    fun addGroupMembers(gid: String, ids: List<String>) {
        val chat = _state.value.chats.find { it.id == gid } ?: return
        val add = ids.map { it.lowercase() }.filter { it !in chat.members }
        if (add.isEmpty()) return
        val members = chat.members + add
        sendGroupNotice(gid, chat.title, members, members, "${myName()} добавил(а): " + add.joinToString { nameOf(it) })
    }

    fun removeGroupMember(gid: String, id: String) {
        val chat = _state.value.chats.find { it.id == gid } ?: return
        if (id !in chat.members || id == myId) return
        // исключённый тоже получает уведомление: увидев, что его нет в составе, он удалит чат
        sendGroupNotice(gid, chat.title, chat.members - id, chat.members, "${myName()} исключил(а): ${nameOf(id)}")
    }

    fun renameGroup(gid: String, title: String) {
        val chat = _state.value.chats.find { it.id == gid } ?: return
        val t = title.trim().take(40)
        if (t.isEmpty() || t == chat.title) return
        sendGroupNotice(gid, t, chat.members, chat.members, "${myName()} переименовал(а) группу в «$t»")
    }

    fun leaveGroup(gid: String) {
        val me = myId ?: return
        val chat = _state.value.chats.find { it.id == gid } ?: return
        sendGroupNotice(gid, chat.title, chat.members - me, chat.members - me, "${myName()} вышел(а) из группы", localToo = false)
        mutate { s -> s.copy(messages = s.messages - gid, chats = s.chats.filterNot { it.id == gid }) }
    }

    /** Отправка в группу: каждому участнику отдельно (ключи попарные), плюс копия на мои устройства. */
    private fun resendGroup(m: Message) {
        val me = myId ?: return
        val chat = _state.value.chats.find { it.id == m.chatId } ?: return
        val others = chat.members.filter { it != me }
        if (others.any { keyFor(it) == null }) {
            if (signaling.state.value != ConnState.ONLINE) return
            scope.launch {
                if (others.all { ensurePeerKey(it) != null }) resend(m) else setStatus(m.chatId, m.id, MsgStatus.FAILED)
            }
            return
        }
        val payload = JSONObject().put("text", m.text).put("reply", m.replyText.orEmpty())
            .put("name", _state.value.profile?.name.orEmpty())
            .put("gid", chat.id).put("gt", chat.title).put("gm", JSONArray(chat.members))
        m.att?.let { a ->
            val ao = JSONObject().put("kind", a.kind)
            when (a.kind) {
                "photo", "file", "music", "voice", "vnote" -> {
                    val data = attachments.base64(a)
                    if (data == null) { setStatus(m.chatId, m.id, MsgStatus.FAILED); return }
                    ao.put("name", a.name).put("mime", a.mime).put("data", data)
                }
                else -> ao.put("extra", a.extra.orEmpty())
            }
            payload.put("att", ao)
        }
        var ok = true
        for (to in others) {
            val key = keyFor(to) ?: continue
            val enc = Crypto.sealText(key, aad("msg", me, to, m.id), payload.toString())
            if (!signaling.send(JSONObject().put("type", "msg").put("to", to).put("id", m.id).put("enc", enc))) ok = false
        }
        if (ok) keyFor(me)?.let { own ->
            val sid = "s-" + m.id
            val body = JSONObject(payload.toString()).put("k", "msg").put("peer", m.chatId).put("mid", m.id).put("ts", m.time)
            ok = signaling.send(JSONObject().put("type", "sync").put("to", me).put("id", sid)
                .put("enc", Crypto.sealText(own, aad("sync", me, me, sid), body.toString())))
        }
        if (ok) setStatus(m.chatId, m.id, MsgStatus.SENT, onlyFrom = MsgStatus.SENDING)
        else if (m.status != MsgStatus.SENDING) setStatus(m.chatId, m.id, MsgStatus.SENDING)
    }

    private fun resend(m: Message) {
        val me = myId ?: return
        if (m.chatId.startsWith("g-")) { resendGroup(m); return }
        val self = m.chatId == me
        val key = keyFor(m.chatId)
        if (key == null) {
            // открытый ключ собеседника ещё не известен: запросим его у сервера
            if (signaling.state.value != ConnState.ONLINE) return   // повторим после подключения
            scope.launch { if (ensurePeerKey(m.chatId) != null) resend(m) else setStatus(m.chatId, m.id, MsgStatus.FAILED) }
            return
        }
        val payload = JSONObject().put("text", m.text).put("reply", m.replyText.orEmpty())
            .put("name", _state.value.profile?.name.orEmpty())
        m.att?.let { a ->
            val ao = JSONObject().put("kind", a.kind)
            when (a.kind) {
                "photo", "file", "music", "voice", "vnote" -> {
                    val data = attachments.base64(a)
                    if (data == null) { setStatus(m.chatId, m.id, MsgStatus.FAILED); return }
                    ao.put("name", a.name).put("mime", a.mime).put("data", data)
                }
                else -> ao.put("extra", a.extra.orEmpty())
            }
            payload.put("att", ao)
        }
        var ok = true
        if (!self) {
            val enc = Crypto.sealText(key, aad("msg", me, m.chatId, m.id), payload.toString())
            ok = signaling.send(JSONObject().put("type", "msg").put("to", m.chatId).put("id", m.id).put("enc", enc))
        }
        if (ok) {
            // копия для моих остальных устройств
            keyFor(me)?.let { own ->
                val sid = "s-" + m.id
                val body = JSONObject(payload.toString()).put("k", "msg").put("peer", m.chatId).put("mid", m.id).put("ts", m.time)
                ok = signaling.send(JSONObject().put("type", "sync").put("to", me).put("id", sid)
                    .put("enc", Crypto.sealText(own, aad("sync", me, me, sid), body.toString())))
            }
        }
        if (ok) setStatus(m.chatId, m.id, if (self) MsgStatus.DELIVERED else MsgStatus.SENT, onlyFrom = MsgStatus.SENDING)
        else if (m.status != MsgStatus.SENDING) setStatus(m.chatId, m.id, MsgStatus.SENDING)
    }

    fun retry(m: Message) {
        setStatus(m.chatId, m.id, MsgStatus.SENDING)
        resend(m.copy(status = MsgStatus.SENDING))
    }

    private fun setStatus(chat: String, id: String, st: MsgStatus, onlyFrom: MsgStatus? = null) = mutate { s ->
        val list = s.messages[chat] ?: return@mutate s
        s.copy(messages = s.messages + (chat to list.map {
            if (it.id == id && (onlyFrom == null || it.status == onlyFrom) && !(it.status == MsgStatus.DELIVERED && st != MsgStatus.DELIVERED)) it.copy(status = st) else it
        }))
    }

    fun deleteMessage(chat: String, id: String) = mutate { s ->
        s.copy(messages = s.messages + (chat to s.messages[chat].orEmpty().filterNot { it.id == id }))
    }

    fun clearChat(chat: String) = mutate { s -> s.copy(messages = s.messages - chat) }
    fun deleteChat(chat: String) = mutate { s -> s.copy(messages = s.messages - chat, chats = s.chats.filterNot { it.id == chat }) }

    fun markRead(chat: String) = mutate { s ->
        if (s.chats.find { it.id == chat }?.unread in listOf(null, 0)) s
        else s.copy(chats = s.chats.map { if (it.id == chat) it.copy(unread = 0) else it })
    }

    fun setDraft(chat: String, text: String) = mutate { s ->
        val c = s.chats.find { it.id == chat }
        if (c == null || c.draft == text) s else s.copy(chats = s.chats.map { if (it.id == chat) it.copy(draft = text) else it })
    }

    fun markUnread(chat: String) = mutate { s -> s.copy(chats = s.chats.map { if (it.id == chat) it.copy(unread = maxOf(1, it.unread)) else it }) }

    fun sendTyping(peer: String) {
        val now = System.currentTimeMillis()
        if (peer == myId || !_state.value.settings.sendTyping || now - lastTypingSent < 2500) return
        lastTypingSent = now
        if (peer.startsWith("g-")) {
            val me = myId ?: return
            val body = JSONObject().put("x", "typing").put("gid", peer).toString()
            groupMembersExceptMe(peer).forEach { to -> scope.launch {
                val key = ensurePeerKey(to) ?: return@launch
                val sid = UUID.randomUUID().toString()
                signaling.send(JSONObject().put("type", "vote").put("to", to).put("id", sid)
                    .put("enc", Crypto.sealText(key, aad("vote", me, to, sid), body)))
            } }
            return
        }
        signaling.send(JSONObject().put("type", "typing").put("to", peer))
    }

    // ---------------- чаты: закрепить / без звука / архив ----------------
    private fun updateChat(id: String, f: (Chat) -> Chat) = mutate { s ->
        val c = s.chats.find { it.id == id } ?: Chat(id)
        s.copy(chats = upsertChat(s.chats, f(c)))
    }

    /** @return false, если лимит закреплённых (5) исчерпан */
    fun togglePin(id: String): Boolean {
        val s = _state.value
        val c = s.chats.find { it.id == id }
        if (c?.pinned != true && s.chats.count { it.pinned } >= 5) return false
        updateChat(id) { it.copy(pinned = !it.pinned) }
        return true
    }

    fun toggleMute(id: String) = updateChat(id) { it.copy(muted = !(isMuted(it)), muteUntil = 0L, silent = false) }

    /** Режимы уведомлений чата: звук включён / без звука / на 3 часа / отключены. */
    fun setChatNotify(id: String, mode: String) = updateChat(id) {
        when (mode) {
            "on" -> it.copy(muted = false, muteUntil = 0L, silent = false)
            "silent" -> it.copy(muted = false, muteUntil = 0L, silent = true)
            "3h" -> it.copy(muted = false, muteUntil = System.currentTimeMillis() + 3 * 3600_000L, silent = false)
            else -> it.copy(muted = true, muteUntil = 0L, silent = false)
        }
    }

    fun setHideOnline(v: Boolean) {
        updateSettings { it.copy(hideOnline = v) }
        signaling.send(JSONObject().put("type", "privacy").put("hideOnline", v))
    }

    fun storageBytes(): Long = (if (file.exists()) file.length() else 0L) + attachments.sizeBytes() + avatars.sizeBytes()

    fun clearAttachments() = attachments.clear()

    /** Выход из аккаунта на этом устройстве: все локальные данные удаляются. */
    fun logout() {
        signaling.stop()
        attachments.clear(); avatars.clear()
        vault.clear(); privB64 = null; keyCache.clear(); strangerPubs.clear(); _devices.value = emptyList()
        runCatching { file.delete() }
        _online.value = emptySet(); _typing.value = emptySet()
        _state.value = AppState(settings = Settings(serverUrl = BuildConfig.DEFAULT_SERVER))
    }
    fun setArchived(id: String, v: Boolean) = updateChat(id) { it.copy(archived = v, pinned = if (v) false else it.pinned) }

    // ---------------- статусы ----------------
    /** img — JPEG в base64 (уже сжатый, до ~110 КБ) или null для текстового статуса. */
    fun postStory(text: String, color: Int, img: String? = null, repostFrom: String? = null, repostTime: Long = 0L) {
        val me = myId ?: return
        val st = Story(UUID.randomUUID().toString(), me, text.trim(), color, System.currentTimeMillis(), img, repostFrom, repostTime)
        mutate { it.copy(stories = pruneStories(it.stories + st)).tidyStories() }
        signaling.send(JSONObject().put("type", "status").put("sid", st.sid).put("text", st.text).put("color", color)
            .apply { img?.let { put("img", it) }; if (repostFrom != null) put("rf", repostFrom).put("rt", repostTime) })
    }

    /** Репост чужого статуса к себе; у репоста репоста источником остаётся первый автор. */
    fun repostStory(src: Story) = postStory(src.text, src.color, src.img, src.repostFrom ?: src.authorId, if (src.repostFrom != null) src.repostTime else src.time)

    fun deleteStory(sid: String) {
        mutate { s -> s.copy(stories = s.stories.filterNot { it.sid == sid }).tidyStories() }
        signaling.send(JSONObject().put("type", "status-del").put("sid", sid))
    }

    /** Комментарий под статусом: виден автору и всем, кто видит статус. Показывается сразу, сервер разошлёт остальным. */
    fun commentStory(st: Story, text: String) {
        val me = myId ?: return
        val t = text.trim().take(300)
        if (t.isEmpty()) return
        val cid = UUID.randomUUID().toString().replace("-", "").take(24)
        val c = StoryComment(cid, st.sid, st.authorId, me, t, System.currentTimeMillis())
        mutate { it.copy(storyComments = it.storyComments + c) }
        signaling.send(JSONObject().put("type", "status-comment").put("author", st.authorId).put("sid", st.sid).put("cid", cid).put("text", t))
    }

    /** Удалить комментарий: свой или (автору статуса) любой. */
    fun deleteStoryComment(c: StoryComment) {
        mutate { s -> s.copy(storyComments = s.storyComments.filterNot { it.cid == c.cid }) }
        signaling.send(JSONObject().put("type", "status-comment-del").put("author", c.authorId).put("sid", c.sid).put("cid", c.cid))
    }

    /** Реакция на чужой статус; пустая строка снимает её. Автор видит её в списке просмотров. */
    fun reactStory(st: Story, emoji: String) {
        if (st.authorId == myId) return
        mutate { s -> s.copy(storyMyReact = if (emoji.isBlank()) s.storyMyReact - st.sid else s.storyMyReact + (st.sid to emoji), storySeen = s.storySeen + st.sid) }
        signaling.send(JSONObject().put("type", "status-react").put("author", st.authorId).put("sid", st.sid).put("emoji", emoji))
    }

    /** Отметка «просмотрено»: кольцо в ленте становится серым, автор видит меня в списке просмотров (если это не отключено). */
    fun markStorySeen(st: Story) {
        if (st.authorId == myId || st.sid in _state.value.storySeen) return
        mutate { it.copy(storySeen = it.storySeen + st.sid) }
        if (_state.value.settings.storyViews) signaling.send(JSONObject().put("type", "status-view").put("author", st.authorId).put("sid", st.sid))
    }

    fun hideStoryAuthor(id: String, hide: Boolean) = mutate { it.copy(storyHidden = if (hide) it.storyHidden + id else it.storyHidden - id) }

    /** Ответ на статус уходит в личный чат автора с цитатой статуса. */
    fun replyToStory(st: Story, text: String) {
        val quote = "Статус" + (if (st.text.isNotBlank()) ": " + st.text.replace('\n', ' ').take(60) else if (st.img != null) " (фото)" else "")
        sendMessage(st.authorId, text, quote)
    }

    /** Переслать статус в чат как сообщение с пометкой «Переслано от …» (фото и подпись). */
    fun shareStory(target: String, st: Story) {
        val id = UUID.randomUUID().toString()
        val att = st.img?.let { attachments.saveIncoming(id, "photo", "status.jpg", "image/jpeg", it) }
        val origin = if (st.authorId == myId) _state.value.profile?.name.orEmpty() else nameOf(st.authorId)
        sendMessage(target, st.text.ifBlank { if (att == null) "Статус" else "" }, if (origin.isBlank()) FWD_MARK else "$FWD_MARK от $origin", att, id)
    }

    /** Фото статуса для сохранения в галерею (JPEG). */
    fun storyPhotoBytes(st: Story): ByteArray? = st.img?.let { runCatching { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }.getOrNull() }

    // ---------------- звонки ----------------
    fun addCallLog(log: CallLog) = mutate { it.copy(calls = it.calls + log) }
    fun clearCallLog() = mutate { it.copy(calls = emptyList()) }
}
