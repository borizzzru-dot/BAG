package app.bag.messenger.data

import app.bag.messenger.i18n.tr

import android.content.Context
import app.bag.messenger.BuildConfig
import app.bag.messenger.net.ConnState
import app.bag.messenger.net.Signaling
import app.bag.messenger.net.FrameSendResult
import app.bag.messenger.Notifier
import app.bag.messenger.crypto.DeveloperBiometricBinding
import app.bag.messenger.crypto.DeveloperBiometricVault
import app.bag.messenger.crypto.Crypto
import app.bag.messenger.crypto.KeyVault
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import android.util.AtomicFile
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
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
    private val _attachmentDownloads = MutableStateFlow<Map<Pair<String, String>, AttachmentDownloadState>>(emptyMap())
    val attachmentDownloads: StateFlow<Map<Pair<String, String>, AttachmentDownloadState>> = _attachmentDownloads.asStateFlow()
    private val attachmentDownloadMutex = Mutex()
    private var attachmentDownloadJob: Job? = null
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
    private val atomicState = AtomicFile(file)
    private val pendingRegistration = AtomicFile(File(ctx.filesDir, "bag_pending_registration.bin"))
    private val _persistenceError = MutableStateFlow<String?>(null)
    val persistenceError: StateFlow<String?> = _persistenceError.asStateFlow()
    @Volatile private var storageBlocked = false
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _online = MutableStateFlow<Set<String>>(emptySet())
    val online: StateFlow<Set<String>> = _online.asStateFlow()
    private val presenceAwaiting = mutableSetOf<String>()
    private var presenceExpiry: Job? = null

    private val _typing = MutableStateFlow<Set<String>>(emptySet())
    val typing: StateFlow<Set<String>> = _typing.asStateFlow()

    /** Сообщения звонков (call-*, ice, undelivered) уходят в CallManager. */
    private val _callSignals = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val callSignals: SharedFlow<JSONObject> = _callSignals

    val connection: StateFlow<ConnState> get() = signaling.state
    // A contacts-only story must not be published relying only on a local setting.
    private val _storyPolicyConfirmed = MutableStateFlow<String?>(null)
    val storyPolicyConfirmed: StateFlow<String?> = _storyPolicyConfirmed.asStateFlow()

    private fun recordStoryPolicy(m: JSONObject) {
        val audience = m.optString("storyAudience")
        val contacts = m.optJSONArray("storyContacts")
        _storyPolicyConfirmed.value = when (audience) {
            "public" -> "public"
            "contacts" -> {
                val localIds = _state.value.contacts.map { it.id }.toSet()
                val actual = contacts?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
                // Do not silently publish to contacts not in this device's current address book.
                if (actual != null && actual == localIds) "contacts" else null
            }
            else -> null
        }
    }

    /** id чата, открытого прямо сейчас (для подавления уведомлений и счётчика). */
    @Volatile var openChatId: String? = null
    @Volatile var appInForeground: Boolean = false

    private var saveJob: Job? = null
    private val lookups = ConcurrentHashMap<String, CompletableDeferred<LookupResult>>()
    private val incoming = Channel<JSONObject>(512)
    private val callIncoming = Channel<JSONObject>(256)
    private val callOutgoing = Channel<JSONObject>(256)
    private val lastSend = mutableMapOf<String, Long>()
    private val acceptanceWatchdog = AcceptanceWatchdog()
    private val largeResendLane = DispatchLane(1, 2)
    private val sendTimer = SendTimer()
    internal fun lastSendTimes() = sendTimer.read(android.os.SystemClock.elapsedRealtime())
    private fun measure(m: Message, stage: SendTimer.Stage) =
        sendTimer.note(m.chatId, m.id, stage, android.os.SystemClock.elapsedRealtime())
    private val activeResends = ConcurrentHashMap.newKeySet<Pair<String, String>>()
    private val smallResendLane = DispatchLane(8, 24)
    private var scannedOutboxMap: Map<String, List<Message>>? = null
    private var scannedOutbox: List<Message> = emptyList()
    private var lastOutgoingNudge = -10_000L
    private var incomingReplayJob: Job? = null
    private var drainingOps = false
    private var helloWaiter: CompletableDeferred<String?>? = null
    private val typingJobs = HashMap<String, Job>()
    private var lastTypingSent = 0L
    // All synchronization/state fields must exist before launching IO coroutines
    // in init. A loaded state may be persisted immediately on another dispatcher.
    private val saveLock = Any()
    // Immutable snapshots already committed by outbox/ACK/autosave need no
    // repeated whole-history encryption and disk synchronization.
    private var persistedSnapshot: AppState? = null
    private var lastPrune = 0L
    @Volatile var turn: JSONObject? = null
    val typingWho = java.util.concurrent.ConcurrentHashMap<String, String>()

    val myId: String? get() = _state.value.profile?.id
    val myDeviceId: String? get() = devices.value.firstOrNull { it.current }?.id

    init {
        // Purge opt-in credentials as soon as the logged-in device/account changes.
        scope.launch {
            state.map { developerBiometricBinding() }.distinctUntilChanged().collect { binding ->
                DeveloperBiometricVault(ctx).reconcile(binding)
            }
        }
        scope.launch {
            signaling.events.collect {
                try { handle(it) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* malformed individual envelope is isolated */ }
            }
        }
        scope.launch {
            for (packet in incoming) {
                try { processDurable(packet) } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    if (packet.optString("deliveryId").isNotBlank()) scheduleIncomingReplay()
                }
            }
        }
        scope.launch {
            for (packet in callIncoming) {
                try {
                    val from = packet.optString("from")
                    if (keyFor(from) == null) ensurePeerKey(from)
                    decryptCall(packet)?.let { _callSignals.emit(it) }
                } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            }
        }
        scope.launch {
            for (packet in callOutgoing) {
                try { transmitCall(packet) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { reportCallFailure(packet) }
            }
        }
        scope.launch {
            var maintenanceTick = 0
            while (true) {
                delay(OUTBOX_TICK_MS)
                maintenanceTick = (maintenanceTick + 1) % 5
                if (signaling.state.value == ConnState.ONLINE) {
                    val unsent = pendingOutgoing()
                    if (acceptanceWatchdog.expired(unsent.map { it.chatId to it.id }.toSet(), android.os.SystemClock.elapsedRealtime(), activeResends.toSet()) && !signaling.hasQueuedFrames) {
                        acceptanceWatchdog.clear()
                        reconnect() // stable ids and local encrypted queue survive reconnect
                        continue
                    }
                    unsent.forEach { resend(it) }
                    if (maintenanceTick == 0) {
                        drainOps()
                        if (_state.value.pendingAudienceUpdate || _state.value.pendingContactsUpdate) sendPrivacy()
                    }
                }
            }
        }
        // Convert old plaintext state atomically after successful load, before sending.
        if (!storageBlocked && file.exists()) scope.launch(Dispatchers.IO) { writeState() }
        // отложенные сообщения и напоминания: проверка раз в 15 секунд, пока жив процесс; в остальное время будит AlarmManager
        scope.launch { while (true) { delay(15_000); processDue() } }
        scope.launch { delay(2_000); processDue(); rearmAlarm() }
    }

    /** Outbox scan is cached by immutable message-map identity; ordinary UI
     * settings/draft changes and idle watchdog ticks do not traverse history. */
    @Synchronized private fun pendingOutgoing(): List<Message> {
        val source = _state.value.messages
        if (source !== scannedOutboxMap) {
            scannedOutbox = source.values.asSequence().flatMap { it.asSequence() }
                .filter(::isOutgoingPending).toList()
            scannedOutboxMap = source
        }
        return scannedOutbox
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
        // Use the scheduled ID as the stable message ID, atomically move it to the outbox.
        dueS.forEach { d -> sendMessage(d.chatId, d.text, id = d.id) }
        mutate { it.copy(scheduled = it.scheduled.filterNot { s -> dueS.any { d -> d.id == s.id } }, reminders = it.reminders.filterNot { r -> dueR.any { d -> d.id == r.id } }) }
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
        val legacyTmp = File(file.path + ".tmp")
        if (!atomicState.baseFile.exists() && !File(file.path + ".bak").exists() && !legacyTmp.exists()) return AppState(settings = Settings(serverUrl = def))
        fun decode(raw: ByteArray): AppState {
            val plain = if (vault.isEncrypted(raw)) vault.decryptLocal(raw, "state") else raw
            return appStateFromJson(JSONObject(plain.toString(Charsets.UTF_8)), def)
        }
        return runCatching { decode(atomicState.readFully()) }.recoverCatching {
            // The old release used a .tmp file; only recover it if it is complete, never replace unreadable encrypted state.
            check(!atomicState.baseFile.exists()) { tr("Основное хранилище недоступно") }
            decode(legacyTmp.readBytes())
        }.getOrElse {
            storageBlocked = true
            _persistenceError.value = tr("Не удалось прочитать хранилище BAG. Исходные данные сохранены; повторите запуск, не удаляйте приложение.")
            AppState(settings = Settings(serverUrl = def))
        }
    }

    private fun writeState(): Boolean {
        synchronized(saveLock) {
            if (storageBlocked) return false
            return try {
                val snapshot = _state.value
                if (snapshot === persistedSnapshot && atomicState.baseFile.exists()) return true
                val bytes = vault.encryptLocal(snapshot.toJson().toString().toByteArray(Charsets.UTF_8), "state")
                KeyVault.atomicWrite(atomicState, bytes)
                File(file.path + ".tmp").delete()
                if (System.currentTimeMillis() - lastPrune >= 60 * 60_000L) {
                    lastPrune = System.currentTimeMillis()
                    val used = snapshot.messages.values.flatten().mapNotNull { it.att?.path }.toSet()
                    attachments.pruneUnused(used)
                }
                _persistenceError.value = null
                persistedSnapshot = snapshot
                true
            } catch (_: Exception) {
                _persistenceError.value = tr("Не удалось записать данные. Проверьте свободное место и доступность защищённого хранилища.")
                false
            }
        }
    }

    private fun mutate(f: (AppState) -> AppState) = mutateNow(false, f)

    private fun mutateNow(now: Boolean, f: (AppState) -> AppState) {
        if (storageBlocked) return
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
        // An existing Signaling session already has its own reconnect job.
        if (signaling.hasSession) return
        ensureAccountKeys(p)?.let { startSignaling(s.settings.serverUrl, it) }
    }

    private fun deviceName(): String = listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
        .filter { !it.isNullOrBlank() }.joinToString(" ").take(40).ifBlank { "Android" }

    private fun startSignaling(url: String, p: Profile) {
        val accountServer = _state.value.accountServer
        if (_state.value.profile != null && accountServer.isNotBlank() && !sameServer(accountServer, url)) {
            _persistenceError.value = tr("Адрес сервера не совпадает с сервером аккаунта.")
            return
        }
        _storyPolicyConfirmed.value = null
        if (signaling.hasSession) markPresenceStale()
        signaling.start(url, p.id, p.name, p.token, deviceName(), p.pub, app.bag.messenger.push.Push.token(ctx), _state.value.settings.hideOnline, _state.value.settings.storyViews, _state.value.settings.storyAudience, _state.value.contacts.map { it.id })
    }

    /** Аккаунты, созданные до появления шифрования, получают ключ при первом подключении. */
    private fun ensureAccountKeys(p: Profile): Profile? {
        if (p.pub.isNotBlank()) {
            if (privB64 != null && Crypto.isValidPublicKey(p.pub)) return p
            _persistenceError.value = tr("Ключ аккаунта недоступен. Не удаляйте BAG; восстановите доступ с другого устройства.")
            return null
        }
        if (privB64 != null) return null
        val kp = Crypto.generateKeyPair()
        if (runCatching { vault.save(kp.priv) }.isFailure) { _persistenceError.value = tr("Не удалось сохранить ключ аккаунта"); return null }
        privB64 = kp.priv
        val np = p.copy(pub = kp.pub)
        mutate { it.copy(profile = np) }
        return np.takeIf { writeState() }
    }

    fun sendPushToken(t: String) { signaling.updatePushToken(t) }

    // Briefly retain only the last confirmed set during handover, and
    // expire contacts not re-confirmed by the next server snapshot. Explicit
    // disconnect/logout clears immediately. A new retry cannot extend expiry.
    private fun markPresenceStale() {
        presenceAwaiting += _online.value
        if (presenceAwaiting.isEmpty() || presenceExpiry?.isActive == true) return
        presenceExpiry = scope.launch {
            delay(4500L)
            val stale = presenceAwaiting.toSet()
            presenceAwaiting.clear()
            _online.update { it - stale }
        }
    }

    private fun clearPresence() {
        presenceExpiry?.cancel()
        presenceExpiry = null
        presenceAwaiting.clear()
        _online.value = emptySet()
    }

    fun disconnect() { signaling.stop(); _storyPolicyConfirmed.value = null; clearPresence() }

    fun onNetworkAvailable(changed: Boolean) {
        if (changed) acceptanceWatchdog.networkChanged()
        when (signaling.state.value) {
            ConnState.OFFLINE -> if (signaling.hasSession) signaling.retryPendingConnection() else connectIfReady()
            ConnState.ONLINE -> if (changed) reconnect()
            ConnState.CONNECTING -> Unit
        }
    }

    /** Ordinary FCM wake hints must not reopen a second TLS transport while
     * outbound frames are still queued. Server durable retry remains available. */
    internal fun reconnectFromWake(callWake: Boolean): Boolean {
        if (signaling.state.value != ConnState.ONLINE ||
            !app.bag.messenger.push.canRestartWhileDraining(callWake, signaling.hasQueuedFrames)) return false
        reconnect()
        return true
    }

    fun reconnect() {
        val s = _state.value
        val p = s.profile ?: return
        if (s.settings.serverUrl.isBlank()) return
        ensureAccountKeys(p)?.let { startSignaling(s.settings.serverUrl, it) }
    }

    /** Регистрация: создаёт профиль и ждёт подтверждения от сервера. */
    suspend fun register(name: String, id: String, bio: String, serverUrl: String): Result<Unit> {
        val url = normalizeServerUrl(serverUrl)
        if (url.isEmpty()) return Result.failure(IllegalStateException("no-url"))
        if (storageBlocked || myId != null) return Result.failure(IllegalStateException("storage-locked"))
        val pid = id.trim().lowercase()
        if (!validAccountId(pid)) return Result.failure(IllegalStateException("bad-id"))
        val journal = runCatching { JSONObject(vault.decryptLocal(pendingRegistration.readFully(), "registration").toString(Charsets.UTF_8)) }.getOrNull()
        if (pendingRegistration.baseFile.exists() && journal == null) return Result.failure(IllegalStateException("storage-error"))
        if (journal != null && (journal.optString("id") != pid || !sameServer(journal.optString("server"), url))) {
            return Result.failure(IllegalStateException("pending-registration"))
        }
        val kp = journal?.let { Crypto.KeyPairB64(it.getString("pub"), it.getString("priv")) } ?: Crypto.generateKeyPair()
        val profile = Profile(name.trim(), pid, bio.trim(), journal?.getString("token") ?: UUID.randomUUID().toString(), kp.pub)
        try {
            val p = JSONObject().put("id", pid).put("server", url).put("token", profile.token).put("pub", kp.pub).put("priv", kp.priv)
            KeyVault.atomicWrite(pendingRegistration, vault.encryptLocal(p.toString().toByteArray(), "registration"))
            vault.save(kp.priv); privB64 = kp.priv
        } catch (e: Exception) { return Result.failure(IllegalStateException("storage-error", e)) }
        helloWaiter = CompletableDeferred()
        startSignaling(url, profile)
        val code = withTimeoutOrNull(signalLoginTimeoutMs(url)) { helloWaiter?.await() } ?: "timeout"
        helloWaiter = null
        if (code != "ok") {
            val reason = signaling.lastError
            signaling.stop()
            // Explicit definitive rejection can be retried with a new ID; timeouts keep the journal.
            if (code in setOf("id-taken", "bad-id", "bad-name", "bad-token", "bad-key")) pendingRegistration.delete()
            return Result.failure(IllegalStateException(if (code == "network" && reason != null) "network:$reason" else code))
        }
        keyCache.clear()
        mutate { it.copy(profile = profile, accountServer = url, settings = it.settings.copy(serverUrl = url)) }
        if (!writeState()) return Result.failure(IllegalStateException("storage-error"))
        pendingRegistration.delete()
        return Result.success(Unit)
    }

    // ---------------- ключи и шифрование ----------------
    private fun learnPub(id: String, pub: String?) {
        if (pub.isNullOrBlank() || id == myId || !Crypto.isValidPublicKey(pub)) return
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

    private enum class MessagePeerKey { READY, RETRY, UNAVAILABLE }

    private suspend fun messagePeerKey(id: String): MessagePeerKey {
        if (keyFor(id) != null) return MessagePeerKey.READY
        lookup(id) ?: return MessagePeerKey.RETRY
        return if (keyFor(id) != null) MessagePeerKey.READY else MessagePeerKey.UNAVAILABLE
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
        return runCatching { Crypto.safetyNumber(mine, theirs) }.getOrNull()
    }

    private fun aad(kind: String, from: String, to: String, id: String) = "$kind|$from|$to|$id"

    /** Signals remain ordered while asynchronous peer-key lookup is in progress. */
    fun sendCall(o: JSONObject): Boolean {
        if (myId == null || signaling.state.value != ConnState.ONLINE ||
            !validAccountId(o.optString("to")) || o.optString("type").isBlank()) return false
        return callOutgoing.trySend(JSONObject(o.toString()).put("_queuedAt", System.currentTimeMillis())).isSuccess
    }

    private suspend fun reportCallFailure(o: JSONObject) {
        _callSignals.emit(JSONObject().put("type", "undelivered").put("kind", o.optString("type")).put("to", o.optString("to")).apply {
            for (field in listOf("cid", "gid", "toDevice", "peer")) o.optString(field).takeIf { it.isNotBlank() }?.let { put(field, it) }
        })
    }

    private suspend fun transmitCall(o: JSONObject) {
        val me = myId ?: return
        val to = o.optString("to"); val type = o.optString("type")
        val k = ensurePeerKey(to)
        if (k == null || myId != me || signaling.state.value != ConnState.ONLINE ||
            System.currentTimeMillis() - o.optLong("_queuedAt") > 30_000) {
            reportCallFailure(o)
            return
        }
        val body = JSONObject(o.toString()).apply { remove("type"); remove("to"); remove("_queuedAt"); put("t", System.currentTimeMillis()) }
        val enc = Crypto.sealText(k, aad("call-$type", me, to, ""), body.toString())
        if (!signaling.send(JSONObject().put("type", type).put("to", to).put("enc", enc).apply {
                for (field in listOf("cid", "gid", "toDevice", "peer")) o.optString(field).takeIf { it.isNotBlank() }?.let { put(field, it) }
            })) reportCallFailure(o)
    }

    private fun decryptCall(m: JSONObject): JSONObject? {
        val me = myId ?: return null
        val from = m.optString("from"); val type = m.optString("type")
        val k = keyFor(from) ?: return null
        val plain = Crypto.openText(k, aad("call-$type", from, me, ""), m.optString("enc")) ?: return null
        val body = runCatching { JSONObject(plain) }.getOrNull() ?: return null
        val now = System.currentTimeMillis()
        if ((type == "call-offer" || body.optString("cid").isNotBlank()) && body.optLong("t") !in (now - 3 * 60_000L)..(now + 3 * 60_000L)) return null
        for (field in listOf("cid", "gid", "toDevice", "peer")) {
            val outer = m.optString(field)
            if (outer.isNotBlank() && outer != body.optString(field)) return null
        }
        val fromDevice = m.optString("fromDevice")
        if (fromDevice.isNotBlank()) body.put("fromDevice", fromDevice)
        return body.put("type", type).put("from", from).put("to", me)
    }

    private fun onCallSignal(m: JSONObject) {
        if (callIncoming.trySend(m).isFailure) reconnect()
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

    /** First-party provisioning only, over the already-authenticated BAG WSS session.
     * The provider credential is never persisted in state, sent in chat or put in the APK. */
    val supportsManagedKlipy: Boolean get() {
        val s = _state.value
        return s.profile != null && sameServer(s.settings.serverUrl, BuildConfig.DEFAULT_SERVER) &&
            sameServer(s.accountServer.ifBlank { s.settings.serverUrl }, BuildConfig.DEFAULT_SERVER)
    }

    private suspend fun klipyRequest(type: String, resultType: String, fields: JSONObject = JSONObject()): JSONObject? {
        val s = _state.value
        val p = s.profile ?: return null
        if (!supportsManagedKlipy || signaling.state.value != ConnState.ONLINE) return null
        val rid = UUID.randomUUID().toString()
        val answer = ask(fields.put("type", type).put("rid", rid)) {
            it.optString("type") == resultType && it.optString("rid") == rid
        } ?: return null
        if (_state.value.profile?.token != p.token || _state.value.profile?.id != p.id ||
            !supportsManagedKlipy || signaling.state.value != ConnState.ONLINE) return null
        return answer
    }

    suspend fun managedKlipyKey(): String? =
        klipyRequest("klipy-key-get", "klipy-key-result")?.optString("key")
            ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{8,200}")) }

    internal fun developerBiometricBinding(): String? {
        val s = _state.value
        val p = s.profile ?: return null
        if (!supportsManagedKlipy) return null
        return DeveloperBiometricBinding.from(p.id, p.token, p.pub, s.accountServer.ifBlank { s.settings.serverUrl })
    }

    suspend fun openKlipyDeveloper(password: String): KlipyDeveloperSession? {
        if (password.length !in 1..128) return null
        return KlipyDeveloperSession.parse(klipyRequest("klipy-admin-auth", "klipy-admin-result",
            JSONObject().put("password",password)))
    }

    suspend fun updateKlipyDeveloperAccounts(session: String, accounts: List<String>): KlipyDeveloperSession? {
        if (!session.matches(Regex("[a-f0-9]{64}")) || accounts.size !in 1..10 ||
            accounts.distinct().size != accounts.size || accounts.any { !validAccountId(it) }) return null
        return KlipyDeveloperSession.parse(klipyRequest("klipy-admin-update", "klipy-admin-result",
            JSONObject().put("session",session).put("accounts",JSONArray(accounts))))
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
        if (storageBlocked || myId != null || pendingRegistration.baseFile.exists()) return Result.failure(IllegalStateException("storage-locked"))
        val url = normalizeServerUrl(serverUrl)
        if (url.isEmpty()) return Result.failure(IllegalStateException("no-url"))
        if (!Crypto.isValidCode(code)) return Result.failure(IllegalStateException("bad-code"))
        val lk = Crypto.linkKeys(code)
        val token = UUID.randomUUID().toString()
        val w = CompletableDeferred<JSONObject?>()
        joinWaiter = w
        signaling.startRaw(url, JSONObject().put("type", "link-join").put("lid", lk.lid).put("token", token).put("device", deviceName()))
        val r = withTimeoutOrNull(signalLoginTimeoutMs(url)) { w.await() }
        val reason = signaling.lastError
        joinWaiter = null
        signaling.stop()
        if (r == null) return Result.failure(IllegalStateException(if (reason != null) "network:$reason" else "timeout"))
        if (r.optString("type") != "link-ok") return Result.failure(IllegalStateException(r.optString("code", "bad-code")))
        val plain = Crypto.openText(lk.key, "bag-link", r.optString("blob"))
            ?: return Result.failure(IllegalStateException("bad-code"))
        val b = runCatching { JSONObject(plain) }.getOrNull() ?: return Result.failure(IllegalStateException("bad-code"))
        val pub = b.optString("pub"); val priv = b.optString("priv")
        if (!Crypto.isValidPublicKey(pub) || !Crypto.isValidPrivateKey(priv) || (r.optString("pub").isNotBlank() && r.optString("pub") != pub)) {
            return Result.failure(IllegalStateException("bad-code"))
        }
        val contacts = b.optJSONArray("contacts")?.mapObjectsSafe { Contact(it.getString("id"), it.getString("name"), it.optBoolean("fav"), it.optString("pub")) }.orEmpty()
        if (runCatching { vault.save(priv) }.isFailure) return Result.failure(IllegalStateException("storage-error"))
        privB64 = priv; keyCache.clear()
        val profile = Profile(b.optString("name"), r.getString("id"), b.optString("bio"), token, pub)
        mutate { s -> s.copy(profile = profile, contacts = contacts, chats = contacts.map { Chat(it.id) }, settings = s.settings.copy(serverUrl = url), accountServer = url) }
        if (!writeState()) return Result.failure(IllegalStateException("storage-error"))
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

    fun updateSettings(f: (Settings) -> Settings) = mutate {
        val next = f(it.settings)
        if (it.profile != null && !sameServer(it.accountServer.ifBlank { it.settings.serverUrl }, next.serverUrl)) it
        else it.copy(settings = next)
    }

    /** То же, но без задержки записи: для переключателей, которые нельзя потерять (отзеркаливание в звонке). */
    fun updateSettingsNow(f: (Settings) -> Settings) = mutateNow(true) {
        val next = f(it.settings)
        if (it.profile != null && !sameServer(it.accountServer.ifBlank { it.settings.serverUrl }, next.serverUrl)) it else it.copy(settings = next)
    }

    private fun sendPrivacy() {
        val s = _state.value
        signaling.send(JSONObject().put("type", "privacy").put("hideOnline", s.settings.hideOnline)
            .put("storyViews", s.settings.storyViews)
            .apply {
                if (s.pendingAudienceUpdate || s.pendingContactsUpdate) {
                    put("storyAudience", s.settings.storyAudience)
                    put("storyContacts", JSONArray(s.contacts.map { it.id }))
                    put("storyAudienceUpdate", s.pendingAudienceUpdate)
                    put("storyContactsUpdate", s.pendingContactsUpdate)
                }
            })
    }
    fun setStoryAudience(value: String) {
        if (value !in setOf("public", "contacts")) return
        _storyPolicyConfirmed.value = null
        mutate { it.copy(settings = it.settings.copy(storyAudience = value), pendingAudienceUpdate = true) }
        sendPrivacy()
    }
    fun setStoryViews(value: Boolean) {
        updateSettings { it.copy(storyViews = value) }
        sendPrivacy()
    }

    private fun subscribeAll() {
        val ids = _state.value.contacts.map { it.id }
        if (ids.isNotEmpty()) signaling.send(JSONObject().put("type", "subscribe").put("ids", JSONArray(ids)))
    }

    // ---------------- события сервера ----------------
    /** Временные данные TURN-сервера, выданные сигнальным сервером (null — TURN не настроен). */

    private fun enqueueIncoming(m: JSONObject) {
        if (incoming.trySend(m).isFailure) reconnect()
    }

    /** Missing receipt is not a failed message. Reconnect to replay the durable envelope. */
    private fun scheduleIncomingReplay() {
        if (incomingReplayJob?.isActive == true) return
        incomingReplayJob = scope.launch {
            // Do not stall the four server delivery slots for another 15s.
            // Avoid interrupting active socket writes.
            while (true) {
                delay(4_000)
                if (signaling.state.value != ConnState.ONLINE) break
                if (!signaling.hasQueuedFrames) { reconnect(); break }
            }
        }
    }

    private fun sendDeliveryAck(deliveryId: String) {
        if (!signaling.send(JSONObject().put("type", "delivery-ack").put("deliveryId", deliveryId)))
            scheduleIncomingReplay()
    }

    private fun noteDelivery(d: String) {
        if (d.isNotBlank() && d !in _state.value.deliveredOps)
            mutate { it.copy(deliveredOps = it.deliveredOps + d) }
    }

    private fun sendIncomingReceipt(m: JSONObject): Boolean =
        !_state.value.settings.sendReceipts ||
            signaling.send(JSONObject().put("type", "ack").put("to", m.optString("from")).put("id", m.optString("id")))

    /** Retry the genuine user receipt on replay only for a known local message,
     * not for an invalid envelope previously retired from the transport. */
    private fun knownIncomingMessage(m: JSONObject): Boolean {
        if (m.optString("type") != "msg") return false
        val from = m.optString("from").lowercase()
        val id = m.optString("id")
        val snapshot = _state.value
        return snapshot.messages[from].orEmpty().any { !it.fromMe && it.id == id } ||
            snapshot.chats.any { c -> c.isGroup && from in c.members &&
                snapshot.messages[c.id].orEmpty().any { !it.fromMe && it.from == from && it.id == id } }
    }

    private suspend fun processDurable(m: JSONObject) {
        val deliveryId = m.optString("deliveryId")
        if (deliveryId.isNotBlank() && deliveryId in _state.value.deliveredOps) {
            if (!withContext(Dispatchers.IO) { writeState() }) { scheduleIncomingReplay(); return }
            if (knownIncomingMessage(m) && !sendIncomingReceipt(m)) { scheduleIncomingReplay(); return }
            sendDeliveryAck(deliveryId)
            return
        }
        val done = when (m.optString("type")) {
            "msg" -> onIncomingMessage(m)
            "vote" -> onVote(m)
            "sync" -> onSync(m)
            "ack" -> { onReceipt(m); true }
            else -> false
        }
        if (!done) {
            if (deliveryId.isNotBlank()) scheduleIncomingReplay()
            return
        }
        if (deliveryId.isNotBlank()) {
            // A valid message and its id were durably committed together by
            // onIncomingMessage. No second whole-history write before freeing
            // its server delivery slot.
            if (m.optString("type") == "msg" && deliveryId in _state.value.deliveredOps) {
                sendDeliveryAck(deliveryId)
                return
            }
            noteDelivery(deliveryId)
            if (withContext(Dispatchers.IO) { writeState() }) sendDeliveryAck(deliveryId)
            else scheduleIncomingReplay()
        }
    }

    private fun onReceipt(m: JSONObject) {
        val aid = m.optString("id").takeIf { it.isNotBlank() } ?: return
        val af = m.optString("from").takeIf { it.isNotBlank() } ?: return
        val s = _state.value
        val chat = s.chats.find { it.isGroup && af in it.members && s.messages[it.id].orEmpty().any { x -> x.fromMe && x.id == aid } }
        if (chat != null) {
            updateMessage(chat.id, aid) { msg ->
                applyGroupAcceptance(msg, af, chat.members, myId, delivered = true)
            }
            if (_state.value.messages[chat.id].orEmpty().any { it.id == aid && it.status != MsgStatus.SENDING })
                acceptanceWatchdog.forget(chat.id to aid)
        } else if (s.messages[af].orEmpty().any { it.id == aid && it.fromMe }) {
            sendTimer.note(af, aid, SendTimer.Stage.DELIVERED, android.os.SystemClock.elapsedRealtime())
            setStatus(af, aid, MsgStatus.DELIVERED)
            acceptanceWatchdog.forget(af to aid)
        }
    }

    private fun acceptOutgoing(m: JSONObject) {
        val id = m.optString("id")
        val to = m.optString("to")
        val opId = m.optString("opId")
        if (opId.isNotBlank()) {
            mutate { s ->
                val accepted = s.pendingOps.find { it.id == opId }
                val remaining = s.pendingOps.filterNot { it.id == opId }
                val messages = if (accepted?.type == "msg" && remaining.none { it.type == "msg" && it.targetId == accepted.targetId })
                    s.messages.mapValues { (_, list) -> list.map { msg -> if (msg.id == accepted.targetId && msg.fromMe && msg.status == MsgStatus.SENDING) msg.copy(status = MsgStatus.SENT) else msg } }
                else s.messages
                s.copy(pendingOps = remaining, messages = messages)
            }
            lastSend.remove(opId)
        }
        if (m.optString("kind") != "msg") return
        val s = _state.value
        val group = s.chats.find { it.isGroup && to in it.members && s.messages[it.id].orEmpty().any { x -> x.id == id && x.fromMe } }
        if (group != null) {
            updateMessage(group.id, id) { msg ->
                applyGroupAcceptance(msg, to, group.members, myId, delivered = false)
            }
            if (_state.value.messages[group.id].orEmpty().any { it.id == id && it.status != MsgStatus.SENDING })
                acceptanceWatchdog.forget(group.id to id)
        } else if (s.messages[to].orEmpty().any { it.id == id && it.fromMe }) {
            // Server acceptance is authoritative even if an earlier duplicate
            // attempt was reported failed. Never demote a delivered message.
            acceptanceWatchdog.forget(to to id)
            sendTimer.note(to, id, SendTimer.Stage.ACCEPTED, android.os.SystemClock.elapsedRealtime())
            setStatus(to, id, MsgStatus.SENT)
        }
    }

    private fun handle(m: JSONObject) {
        for (a in asks) if (a.first(m)) { a.second.complete(m); return }
        when (m.optString("type")) {
            "hello-ok" -> {
                acceptanceWatchdog.clear()
                incomingReplayJob?.cancel()
                sendPushToken(app.bag.messenger.push.Push.token(ctx))
                turn = m.optJSONObject("turn")
                val audience = m.optString("storyAudience")
                if (audience in setOf("public", "contacts")) mutate { state ->
                    if (state.pendingAudienceUpdate) state
                    else state.copy(settings = state.settings.copy(storyAudience = audience))
                }
                recordStoryPolicy(m)
                refreshDevices()
                helloWaiter?.complete("ok")
                subscribeAll()
                sendMyAvatar()
                sendPrivacy()
                lastSend.clear()
                drainOps()
                // повторная отправка неотправленных
                pendingOutgoing().forEach { resend(it) }
            }
            "error" -> helloWaiter?.complete(m.optString("code", "error"))
            "disconnected" -> {
                _attachmentDownloads.update { it.mapValues { (_, value) -> if (value.loading) AttachmentDownloadState(false, tr("Связь прервана. Повторите загрузку.")) else value } }
                attachmentDownloadJob?.cancel()
                acceptanceWatchdog.clear()
                incomingReplayJob?.cancel()
                _storyPolicyConfirmed.value = null
                markPresenceStale()
                helloWaiter?.complete("network")
                joinWaiter?.complete(null)
            }
            "presence" -> {
                val id = m.getString("id")
                presenceAwaiting.remove(id)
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
            "revoked" -> logout(force = true)
            "avatar" -> scope.launch(Dispatchers.IO) { runCatching { avatars.saveBase64(m.getString("id"), m.getString("data")) } }
            "msg", "vote", "sync", "ack" -> enqueueIncoming(m)
            "accepted" -> acceptOutgoing(m)
            "privacy-ok" -> {
                val audience = m.optString("storyAudience")
                mutate { state -> state.copy(
                    pendingAudienceUpdate = state.pendingAudienceUpdate && !(m.optBoolean("storyAudienceUpdate") && audience == state.settings.storyAudience),
                    pendingContactsUpdate = state.pendingContactsUpdate && !m.optBoolean("storyContactsUpdate")
                ) }
                recordStoryPolicy(m)
                drainOps()
            }
            // On a durable server queued is sent only after successful persistent enqueue.
            "queued" -> if (signaling.durableAck && m.optString("kind") == "msg") acceptOutgoing(m)
            "typing" -> onTyping(m.getString("from"))
            "status" -> onStatus(m)
            "status-del" -> onStatusDel(m)
            "status-comment" -> onStatusComment(m)
            "status-comment-del" -> onStatusCommentDel(m)
            "status-comments" -> onStatusComments(m)
            "statuses-snapshot" -> {
                val author = m.optString("from")
                val ids = m.optJSONArray("ids") ?: return
                val live = (0 until ids.length()).map { ids.optString(it) }.toSet()
                mutate { state ->
                    val pending = state.pendingOps.filter { it.type == "status" }.map { it.targetId }.toSet()
                    val deleting = state.pendingOps.filter { it.type == "status-del" }.map { it.targetId }.toSet()
                    state.copy(stories = state.stories.filter { it.authorId != author || ((it.sid in live || (author == myId && it.sid in pending)) && it.sid !in deleting) }).tidyStories()
                }
            }
            "status-react" -> onStatusReact(m)
            "status-view" -> onStatusView(m)
            "status-stats" -> onStatusStats(m)
            "undelivered" -> {
                val kind = m.optString("kind")
                m.optString("opId").takeIf { it.isNotBlank() }?.let { operation ->
                    lastSend.remove(operation)
                    if (kind.startsWith("status") && m.optString("reason") in setOf("status-unavailable", "forbidden", "bad-frame")) {
                        mutate { state ->
                            val rejected = state.pendingOps.firstOrNull { it.id == operation }
                            val rest = state.pendingOps.filterNot { it.id == operation }
                            if (rejected?.type == "status") state.copy(pendingOps = rest,
                                stories = state.stories.filterNot { it.authorId == myId && it.sid == rejected.targetId }).tidyStories()
                            else state.copy(pendingOps = rest)
                        }
                        subscribeAll() // reconcile from server
                    }
                }
                if (kind == "msg") {
                    val target = m.optString("to")
                    val mid = m.optString("id")
                    val chat = _state.value.chats.firstOrNull { it.isGroup && target in it.members && _state.value.messages[it.id].orEmpty().any { x -> x.id == mid && x.fromMe } }
                    val chatId = chat?.id ?: target
                    val identity = chatId to mid
                    val current = _state.value.messages[chatId].orEmpty().find {
                        it.id == mid && it.fromMe
                    }
                    // Temporary capacity/storage problems leave the stable message
                    // in the durable outbox. A negative reply for a retransmission
                    // cannot undo acceptance or delivery.
                    when (outgoingRejectionAction(current?.status, m.optString("reason"))) {
                        RejectionAction.IGNORE -> return
                        RejectionAction.DEFER -> {
                            acceptanceWatchdog.defer(identity, android.os.SystemClock.elapsedRealtime())
                            return
                        }
                        RejectionAction.FAIL -> {
                            acceptanceWatchdog.forget(identity)
                            setStatus(chatId, mid, MsgStatus.FAILED, MsgStatus.SENDING)
                        }
                    }
                    if (appInForeground) {
                        val hint = when (m.optString("reason")) {
                            "recipient-update-required" -> tr("Для большого файла обновите BAG на устройствах получателя и повторите отправку.")
                            "file-storage-full" -> tr("Хранилище вложений на сервере заполнено. Повторите отправку позже.")
                            else -> null
                        }
                        hint?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
                    }
                }
                else if (kind == "ack" || kind == "vote") {}
                else if (kind.startsWith("call") || kind == "ice") scope.launch { _callSignals.emit(m) }
            }
            "call-offer", "call-sdp", "call-answer", "ice", "call-end", "call-reject", "call-taken" -> onCallSignal(m)
        }
    }

    private fun parseAtt(id: String, a: JSONObject?): Attachment? = a?.let {
        when (val k = it.optString("kind")) {
            "photo", "file", "music", "voice", "vnote" -> {
                val digest = it.optString("rh")
                val size = it.optLong("size")
                if (digest.matches(Regex("[0-9a-f]{64}")) && size in (AttachmentStore.DEFERRED_THRESHOLD + 1)..AttachmentStore.MAX_BYTES &&
                    (size <= AttachmentStore.LEGACY_BYTES || k != "photo") && !it.has("data")) Attachment(k, AttachmentStore.cleanName(it.optString("name", "file")), it.optString("mime").take(128), size, remoteSha256 = digest)
                else (if (it.has("data")) attachments.saveIncoming(id, k, it.optString("name", "file"), it.optString("mime"), it.optString("data")) else null)
                    ?: Attachment(k, AttachmentStore.cleanName(it.optString("name", "file")), it.optString("mime").take(128), 0, null)
            }
            "contact", "poll", "event" -> Attachment(k, extra = it.optString("extra"))
            else -> null
        }
    }

    /** Only a direct tap starts this request; no attachment is prefetched. */
    fun downloadAttachment(chatId: String, msgId: String) {
        val msg = _state.value.messages[chatId].orEmpty().firstOrNull { it.id == msgId } ?: return
        val original = msg.att ?: return
        val sha = original.remoteSha256 ?: return
        if (attachments.fileOf(original) != null) return
        val profile = _state.value.profile ?: return
        val me = profile.id
        val chunked = original.size > AttachmentStore.LEGACY_BYTES
        val from = if (msg.fromMe && chunked) me else msg.from.ifBlank { chatId }
        val wireId = if (msg.fromMe && chunked) "s-$msgId" else msgId
        val index = chatId to msgId
        if ((msg.fromMe && !chunked) || !validAccountId(from) || !validMessageId(wireId)) return
        if (_attachmentDownloads.value[index]?.loading == true) return
        fun setDownload(status: AttachmentDownloadState?) {
            // Keep only a bounded number of transient failure indicators.
            _attachmentDownloads.update { map ->
                if (_state.value.profile?.token != profile.token) map
                else if (status == null) map - index
                else (map.filterKeys { it != index }.toList().takeLast(31).toMap() + (index to status))
            }
        }
        if (signaling.state.value != ConnState.ONLINE || (if (chunked) !signaling.chunkedFiles else !signaling.deferredFiles)) {
            val error = if (signaling.state.value == ConnState.ONLINE && chunked) tr("Обновите сервер для передачи больших файлов.") else tr("Нет связи с сервером. Повторите загрузку.")
            setDownload(AttachmentDownloadState(false, error))
            return
        }
        if (!attachmentDownloadMutex.tryLock()) {
            setDownload(AttachmentDownloadState(false, tr("Другая загрузка выполняется. Повторите позже.")))
            return
        }
        // A non-null path may refer to a removed or invalid local file.
        // Clear only that stale path, preserving the encrypted remote manifest.
        val att = original.copy(path = null)
        if (original.path != null) updateMessage(chatId, msgId) { if (it.att == original) it.copy(att = att) else it }
        fun stillExpected() = _state.value.profile?.token == profile.token &&
            _state.value.messages[chatId].orEmpty().any {
                it.id == msgId && it.fromMe == msg.fromMe &&
                    (if (it.fromMe && chunked) me else it.from.ifBlank { chatId }) == from &&
                    it.att?.let { a -> a.remoteSha256 == sha && a.size == att.size && a.path == null } == true
            }
        setDownload(AttachmentDownloadState(true, progress = if (chunked) 0f else null))
        attachmentDownloadJob = scope.launch {
            try {
                if (chunked) downloadChunkedAttachment(chatId, msgId, from, me, wireId, att, ::stillExpected, ::setDownload)
                else downloadLegacyAttachment(chatId, msgId, from, me, sha, att, ::stillExpected, ::setDownload)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { setDownload(AttachmentDownloadState(false, tr("Ошибка загрузки. Повторите попытку."))) }
            finally {
                attachmentDownloadMutex.unlock()
                if (_attachmentDownloads.value[index]?.loading == true) setDownload(null)
            }
        }
    }

    // Keep the legacy and chunked coroutine state machines separate. This also avoids
    // returning through nested suspending finally blocks in D8/ART bytecode.
    private suspend fun downloadChunkedAttachment(
        chatId: String, msgId: String, from: String, me: String, wireId: String, att: Attachment,
        stillExpected: () -> Boolean, setDownload: (AttachmentDownloadState?) -> Unit
    ) {
        val key = ensurePeerKey(from)
        if (key == null) { setDownload(AttachmentDownloadState(false, tr("Не удалось проверить ключ отправителя."))); return }
        val staged = withContext(Dispatchers.IO) {
            if (ctx.cacheDir.usableSpace < att.size * 2 + 16L * 1024 * 1024) null else attachments.downloadTemp()
        }
        if (staged == null) { setDownload(AttachmentDownloadState(false, tr("Недостаточно свободного места."))); return }
        try {
            val count = ChunkedAttachment.count(att.size)
            val out = withContext(Dispatchers.IO) { staged.outputStream() }
            try {
                if (!transferChunkParts(out, key, from, me, wireId, att, count, stillExpected, setDownload)) return
            } finally { out.close() }
            if (!stillExpected()) return
            val saved = withContext(Dispatchers.IO) { attachments.commitChunkDownload("$from:$chatId:$msgId",att,staged) }
            if (saved == null) { setDownload(AttachmentDownloadState(false, tr("Файл повреждён или не удалось сохранить."))); return }
            if (!stillExpected()) {
                if (_state.value.messages.values.flatten().none { it.att?.path == saved.path })
                    withContext(Dispatchers.IO) { attachments.fileOf(saved)?.delete() }
                return
            }
            updateMessage(chatId,msgId) { if (it.att == att) it.copy(att=saved) else it }
            if (!withContext(Dispatchers.IO) { writeState() }) {
                updateMessage(chatId,msgId) { if (it.att?.path == saved.path) it.copy(att=att) else it }
                setDownload(AttachmentDownloadState(false, tr("Не удалось сохранить файл. Повторите загрузку.")))
            } else setDownload(null)
        } finally { staged.delete() }
    }

    private suspend fun transferChunkParts(
        out: java.io.FileOutputStream, key: ByteArray, from: String, me: String,
        wireId: String, att: Attachment, count: Int, stillExpected: () -> Boolean,
        setDownload: (AttachmentDownloadState?) -> Unit
    ): Boolean {
        for (part in 0 until count) {
            if (!stillExpected()) return false
            val response = chunkRequest("large-get", from, wireId, JSONObject().put("index", part), download = true)
            val reason = response?.optString("reason").orEmpty()
            if (response == null || reason.isNotBlank()) {
                setDownload(AttachmentDownloadState(false, chunkError(reason))); return false
            }
            val bytes = if (response.optInt("index", -1) == part && response.optInt("total") == count)
                withContext(Dispatchers.Default) { ChunkedAttachment.open(key,from,me,wireId,att.size,part,response.optString("enc")) }
                else null
            if (bytes == null) {
                setDownload(AttachmentDownloadState(false, tr("Не удалось проверить подлинность файла."))); return false
            }
            withContext(Dispatchers.IO) { out.write(bytes) }
            setDownload(AttachmentDownloadState(true, progress = minOf(.99f, (part + 1f) / count)))
            delay(130L)
        }
        withContext(Dispatchers.IO) { out.fd.sync() }
        return true
    }

    private suspend fun downloadLegacyAttachment(
        chatId: String, msgId: String, from: String, me: String, sha: String, att: Attachment,
        stillExpected: () -> Boolean, setDownload: (AttachmentDownloadState?) -> Unit
    ) {
        val rid = UUID.randomUUID().toString()
        val response = ask(JSONObject().put("type", "file-get").put("from", from).put("id", msgId).put("rid", rid), 150_000L) {
            it.optString("type") == "file-result" && it.optString("rid") == rid &&
                it.optString("from") == from && it.optString("id") == msgId
        }
        if (response == null) {
            setDownload(AttachmentDownloadState(false, tr("Не удалось получить файл. Повторите загрузку.")))
            return
        }
        val reason = response.optString("reason")
        if (reason.isNotBlank()) {
            val error = when (reason) {
                "expired-or-unavailable" -> tr("Срок хранения файла истёк или файл отсутствует. Попросите отправить его ещё раз.")
                "busy" -> tr("Сервер занят. Повторите загрузку позже.")
                "update-required" -> tr("Обновите приложение и повторите загрузку.")
                else -> tr("Файл пока недоступен. Повторите загрузку.")
            }
            setDownload(AttachmentDownloadState(false, error))
            return
        }
        val key = ensurePeerKey(from)
        if (key == null) {
            setDownload(AttachmentDownloadState(false, tr("Не удалось проверить ключ отправителя.")))
            return
        }
        val body = withContext(Dispatchers.Default) {
            runCatching { JSONObject(Crypto.openText(key, aad("msg", from, me, msgId), response.optString("enc")) ?: return@runCatching null) }.getOrNull()
        }
        val a = body?.optJSONObject("att")
        val gid = if (chatId.startsWith("g-")) chatId else ""
        if (body == null || body.optString("gid") != gid || a == null || a.optString("kind") != att.kind ||
            AttachmentStore.cleanName(a.optString("name", "file")) != att.name || a.optString("mime").take(128) != att.mime) {
            setDownload(AttachmentDownloadState(false, tr("Не удалось проверить подлинность файла.")))
            return
        }
        if (!stillExpected()) return
        val saved = withContext(Dispatchers.IO) {
            if (!stillExpected()) null else runCatching {
                attachments.saveIncoming("$from:$chatId:$msgId", att.kind, att.name, att.mime,
                    a.optString("data"), expectedSize = att.size, expectedSha256 = sha)?.also { result ->
                    if (!stillExpected() && _state.value.messages.values.flatten().none { it.att?.path == result.path })
                        attachments.fileOf(result)?.delete()
                }
            }.getOrNull()
        }
        if (saved == null) {
            setDownload(AttachmentDownloadState(false, tr("Файл повреждён или не удалось сохранить. Повторите загрузку.")))
            return
        }
        if (!stillExpected()) {
            // Do not retain a completed download after account change/deletion.
            if (_state.value.messages.values.flatten().none { it.att?.path == saved.path })
                withContext(Dispatchers.IO) { attachments.fileOf(saved)?.delete() }
            return
        }
        updateMessage(chatId, msgId) { it.copy(att = saved.copy(remoteSha256 = sha)) }
        if (!withContext(Dispatchers.IO) { writeState() }) {
            updateMessage(chatId, msgId) { if (it.att?.path == saved.path) it.copy(att = att) else it }
            setDownload(AttachmentDownloadState(false, tr("Не удалось сохранить файл. Повторите загрузку.")))
        } else setDownload(null)
    }

    private fun chunkError(reason: String): String = when (reason) {
        "expired-or-unavailable" -> tr("Срок хранения файла истёк или файл отсутствует. Попросите отправить его ещё раз.")
        "busy" -> tr("Сервер занят. Повторите попытку позже.")
        "recipient-update-required", "update-required" -> tr("Обновите BAG на устройствах получателя для передачи большого файла.")
        "file-storage-full" -> tr("Хранилище вложений на сервере заполнено. Повторите отправку позже.")
        "file-conflict", "bad-file", "file-order", "file-incomplete" -> tr("Не удалось проверить большой файл.")
        else -> tr("Не удалось получить подтверждение сервера. Повторите попытку.")
    }

    private suspend fun chunkRequest(type: String, peer: String, id: String, fields: JSONObject, download: Boolean = false): JSONObject? {
        val rid = UUID.randomUUID().toString()
        fields.put("type",type).put("id",id).put("rid",rid).put(if (download) "from" else "to",peer)
        return ask(fields, 30_000L) {
            it.optString("type") == "large-result" && it.optString("request") == type &&
                it.optString("rid") == rid && it.optString("peer") == peer && it.optString("id") == id
        }
    }

    private fun validMessageId(id: String) = id.matches(Regex("[A-Za-z0-9_-]{1,128}"))
    private fun validAccountId(id: String) = id.matches(Regex("[a-z0-9_]{4,20}"))
    private fun membersOf(p: JSONObject): List<String> = p.optJSONArray("gm")?.let { a ->
        (0 until a.length()).map { i -> a.optString(i).lowercase() }.filter { validAccountId(it) }.distinct()
    }.orEmpty()

    private suspend fun onIncomingMessage(m: JSONObject): Boolean {
        val me = myId ?: return false
        val from = m.optString("from").lowercase()
        val id = m.optString("id")
        if (!validAccountId(from) || !validMessageId(id)) return true
        val key = keyFor(from) ?: run {
            lookup(from) ?: return false // transient transport failure: allow server replay
            keyFor(from) ?: return true // no usable key in a successful lookup: permanently invalid envelope
        }
        val p = withContext(Dispatchers.Default) {
            runCatching { JSONObject(Crypto.openText(key, aad("msg", from, me, id), m.optString("enc")) ?: return@runCatching null) }.getOrNull()
        } ?: return true
        val gid = p.optString("gid")
        val group = gid.startsWith("g-")
        if (gid.isNotBlank() && (!group || !validMessageId(gid))) return true
        val chatId = if (group) gid else from
        val existing = _state.value.chats.find { it.id == chatId }
        val gMembers = if (group) membersOf(p) else emptyList()
        val newOwner = p.optString("go")
        val revision = p.optLong("gr")
        val action = p.optString("ga")
        if (group) {
            if (gMembers.size > 100 || gMembers.size < 1) return true
            if (existing == null) {
                // New invitation must include both local user and the authenticated inviting party.
                if (me !in gMembers || from !in gMembers || gid in _state.value.departedGroups) return true
                if (newOwner.isNotBlank() && newOwner != from) return true
            } else {
                if (from !in existing.members || gid in _state.value.departedGroups) return true
                val old = existing.members.toSet()
                val proposed = gMembers.toSet()
                val titleChanged = p.optString("gt").isNotBlank() && p.optString("gt") != existing.title
                if (old != proposed || titleChanged) {
                    val leaving = action == "leave" && proposed == old - from && !titleChanged
                    val ownerChange = existing.groupOwner.isNotBlank() && from == existing.groupOwner &&
                        action in setOf("update", "leave") && revision > existing.groupRevision
                    // Legacy groups have no owner. Only existing members may issue legacy notices.
                    val legacyChange = existing.groupOwner.isBlank() && (action == "update" || action.isBlank())
                    if (!leaving && !ownerChange && !legacyChange) {
                        // An ordinary/delayed group message cannot rewrite membership.
                        if (from !in old) return true
                    } else if (me !in proposed) {
                        mutate { state ->
                            state.copy(departedGroups = state.departedGroups + gid,
                                chats = state.chats.map { if (it.id == gid) it.copy(archived = true, members = gMembers, groupRevision = maxOf(it.groupRevision, revision)) else it })
                        }
                        return true
                    }
                }
            }
        }
        val duplicate = _state.value.messages[chatId].orEmpty().any { it.id == id }
        if (!duplicate) {
            val att = withContext(Dispatchers.IO) { parseAtt("$from:$chatId:$id", p.optJSONObject("att")) }
            val msg = Message(id, chatId, false, p.optString("text"),
                m.optLong("ts", 0L).takeIf { it > 0 } ?: System.currentTimeMillis(), MsgStatus.DELIVERED,
                p.optString("reply").ifBlank { null }, att, from = if (group) from else "")
            ensureContact(from, p.optString("name").ifBlank { from })
            val reading = openChatId == chatId && appInForeground
            mutate { s ->
                if (s.messages[chatId].orEmpty().any { it.id == id }) return@mutate s
                val chat = s.chats.find { it.id == chatId } ?: Chat(chatId)
                val updateAllowed = group && (existing == null ||
                    (action == "leave" && gMembers.toSet() == chat.members.toSet() - from) ||
                    (chat.groupOwner == from && action == "update" && revision > chat.groupRevision) ||
                    (chat.groupOwner.isBlank() && from in chat.members && action in setOf("", "update")))
                val c = if (updateAllowed) chat.copy(
                    title = p.optString("gt").ifBlank { chat.title.ifBlank { "Группа" } },
                    members = gMembers,
                    groupOwner = if (existing == null) newOwner.takeIf { it in gMembers }.orEmpty()
                        else if (chat.groupOwner == from && action == "leave") gMembers.sorted().firstOrNull().orEmpty() else chat.groupOwner,
                    groupRevision = maxOf(chat.groupRevision, revision)
                ) else chat
                s.copy(messages = s.messages + (chatId to (s.messages[chatId].orEmpty() + msg).sortedBy { it.time }),
                    chats = upsertChat(s.chats, c.copy(unread = if (reading) 0 else c.unread + 1, lastTime = maxOf(c.lastTime, msg.time))))
            }
            applyDeferred(chatId, id)
            val state = _state.value
            val chat = state.chats.find { it.id == chatId }
            if (!reading && !appInForeground && state.settings.notifyMessages && !isMuted(chat)) {
                val text = if (state.settings.notifyPreview) (if (group) nameOf(from) + ": " else "") + msg.preview() else tr("Новое сообщение")
                Notifier.message(ctx, chatId, nameOf(chatId), text, silent = chat?.silent == true)
            }
        }
        val deliveryId = m.optString("deliveryId")
        if (!commitIncomingReceipt(
                mark = { noteDelivery(deliveryId) },
                persist = { withContext(Dispatchers.IO) { writeState() } },
                rollback = { if (deliveryId.isNotBlank()) mutate { it.copy(deliveredOps = it.deliveredOps - deliveryId) } },
                receipt = { sendIncomingReceipt(m) },
            )) return false
        _typing.update { it - from }
        return true
    }

    private suspend fun onVote(m: JSONObject): Boolean {
        val me = myId ?: return false
        val from = m.getString("from").lowercase()
        val id = m.getString("id")
        val key = keyFor(from) ?: run {
            lookup(from) ?: return false // transient transport failure: allow server replay
            keyFor(from) ?: return true // no usable key in a successful lookup: permanently invalid envelope
        }
        val plain = Crypto.openText(key, aad("vote", from, me, id), m.optString("enc")) ?: return true
        val body = runCatching { JSONObject(plain) }.getOrNull() ?: return true
        // «x» — расширенные действия поверх канала голосов (старые версии их просто игнорируют)
        val gidB = body.optString("gid").takeIf { it.startsWith("g-") }
        // действия принимаем только от участников группы
        if (gidB != null && (gidB in _state.value.departedGroups || _state.value.chats.find { it.id == gidB }?.members?.contains(from) != true)) return true
        if (body.optString("x") == "typing") { if (gidB != null) onGroupTyping(gidB, from); return true }
        if (!body.has("x")) body.put("_legacyAt", m.optLong("ts", System.currentTimeMillis()))
            .put("_legacyRev", m.optString("opId").ifBlank { "legacy-${m.optString("enc").hashCode()}" }.take(128))
        applyOrDefer(gidB ?: from, from, id, body)
        return true
    }

    private fun applyOrDefer(chat: String, who: String, mid: String, b: JSONObject) {
        val action = b.optString("x")
        if (action in setOf("tag", "typing")) {
            if (action == "tag") applyAction(chat, who, mid, b)
            return
        }
        if (!validMessageId(mid)) return
        if (_state.value.messages[chat].orEmpty().none { it.id == mid }) {
            val entry = DeferredAction(chat, who, mid, b.toString())
            mutate { s ->
                if (entry in s.deferredActions || s.deferredActions.size >= 5000 || s.deferredActions.count { it.who == who } >= 500) s
                else s.copy(deferredActions = s.deferredActions + entry)
            }
            return
        }
        if (b.has("x")) applyAction(chat, who, mid, b)
        else updateMessage(chat, mid) { msg -> applyLegacyPollVote(msg, who, b) }
    }

    private fun applyDeferred(chat: String, mid: String) {
        val entries = _state.value.deferredActions.filter { it.chat == chat && it.mid == mid }
        if (entries.isEmpty()) return
        for (entry in entries) runCatching {
            val body = JSONObject(entry.body)
            if (body.has("x")) applyAction(chat, entry.who, mid, body)
            else updateMessage(chat, mid) { msg -> applyLegacyPollVote(msg, entry.who, body) }
        }
        mutate { s -> s.copy(deferredActions = s.deferredActions.filterNot { it.chat == chat && it.mid == mid }) }
    }

    /** Реакция, правка или удаление. [who] — кто совершил действие, [chat] — в каком чате лежит сообщение. */
    private fun isAuthor(m: Message, who: String): Boolean =
        if (m.fromMe) who == myId else if (m.chatId.startsWith("g-")) m.from == who else m.chatId == who

    private fun applyAction(chat: String, who: String, mid: String, b: JSONObject) {
        if (chat in _state.value.departedGroups) return
        when (b.optString("x")) {
            "react" -> updateMessage(chat, mid) { m ->
                val e = b.optString("e")
                m.copy(reacts = if (e.isBlank()) m.reacts - who else m.reacts + (who to e))
            }
            "edit" -> updateMessage(chat, mid) { m ->
                // править можно только своё: у получателя сообщение чужое, у отправителя — своё
                if (!isAuthor(m, who)) m else m.copy(text = b.optString("text"), edited = true)
            }
            "pin" -> mutate { s ->
                val on = b.optBoolean("on", true)
                s.copy(chats = s.chats.map { c ->
                    if (c.id != chat) c else if (on) c.copy(pinMsg = mid) else if (c.pinMsg == mid) c.copy(pinMsg = "") else c
                })
            }
            "poll-ballot" -> updateMessage(chat, mid) { m -> modifyPoll(m) { Polls.applyBallotBody(it, who, b) } }
            "poll-option" -> updateMessage(chat, mid) { m -> modifyPoll(m) { Polls.applyProposal(it, who, b.optString("id"), b.optString("label"), b.optLong("at")) } }
            "rsvp" -> updateMessage(chat, mid) { m -> applyRsvp(m, who, b.optString("a")) }
            "tag" -> mutate { s ->
                val t = b.optString("t").trim().take(20)
                s.copy(chats = s.chats.map { c ->
                    if (c.id != chat || who !in c.members) c else c.copy(tags = if (t.isEmpty()) c.tags - who else c.tags + (who to t))
                })
            }
            "del" -> mutate { s ->
                val m = s.messages[chat].orEmpty().find { it.id == mid }
                if (m == null || !isAuthor(m, who)) s
                else s.copy(messages = s.messages + (chat to s.messages[chat].orEmpty().filterNot { it.id == mid }))
            }
        }
    }

    private fun persistOps(ops: List<PendingOp>) {
        if (ops.isEmpty()) return
        mutate { it.copy(pendingOps = it.pendingOps + ops) }
        drainOps()
    }

    private fun op(type: String, to: String, mid: String, body: JSONObject) =
        PendingOp(UUID.randomUUID().toString(), type, to, mid, body.toString())

    /** Durable actions are sent only after their local outbox has been written. */
    private fun drainOps() {
        if (drainingOps || signaling.state.value != ConnState.ONLINE || myId == null || _state.value.pendingOps.isEmpty()) return
        drainingOps = true
        scope.launch {
            try {
                if (!withContext(Dispatchers.IO) { writeState() }) return@launch
                val me = myId ?: return@launch
                for (operation in _state.value.pendingOps) {
                    if (myId != me || signaling.state.value != ConnState.ONLINE) break
                    if (System.currentTimeMillis() - (lastSend[operation.id] ?: 0L) < 10_000L) continue
                    val body = JSONObject(operation.body)
                    if (operation.type == "status") {
                        val current = _state.value
                        // A locally deleted or expired draft must never reappear after reconnect.
                        if (current.stories.none { it.authorId == me && it.sid == operation.targetId && it.time > System.currentTimeMillis() - 24 * 3600_000L }) {
                            mutate { it.copy(pendingOps = it.pendingOps.filterNot { pending -> pending.id == operation.id }) }
                            continue
                        }
                        val privateDraft = body.optString("_audience") == "contacts" || current.settings.storyAudience == "contacts"
                        if (current.pendingAudienceUpdate || (privateDraft &&
                            (current.settings.storyAudience != "contacts" || current.pendingContactsUpdate || _storyPolicyConfirmed.value != "contacts"))) continue
                        body.remove("_audience")
                    }
                    if (operation.type == "vote" || (operation.type == "sync" && body.optString("k") in setOf("act", "vote"))) {
                        val mid = if (operation.type == "sync") body.optString("mid") else operation.targetId
                        val chat = if (operation.type == "sync") body.optString("peer") else body.optString("gid", operation.to)
                        if (_state.value.messages[chat].orEmpty().any { it.id == mid && it.fromMe && it.status == MsgStatus.SENDING }) continue
                    }
                    val packet = if (operation.type.startsWith("status")) {
                        body.put("type", operation.type).put("opId", operation.id)
                    } else {
                        val key = ensurePeerKey(operation.to) ?: continue
                        JSONObject().put("type", operation.type).put("to", operation.to).put("id", operation.targetId)
                            .put("opId", operation.id)
                            .put("enc", Crypto.sealText(key, aad(operation.type, me, operation.to, operation.targetId), operation.body))
                    }
                    if (!signaling.send(packet)) break
                    if (signaling.durableAck) lastSend[operation.id] = System.currentTimeMillis()
                    else mutate { state ->
                        val remaining = state.pendingOps.filterNot { it.id == operation.id }
                        val messages = if (operation.type == "msg" && remaining.none { it.type == "msg" && it.targetId == operation.targetId })
                            state.messages.mapValues { (_, list) -> list.map { msg -> if (msg.id == operation.targetId && msg.fromMe && msg.status == MsgStatus.SENDING) msg.copy(status = MsgStatus.SENT) else msg } }
                        else state.messages
                        state.copy(pendingOps = remaining, messages = messages)
                    }
                }
            } finally { drainingOps = false }
        }
    }

    /** Отправляет действие собеседнику и копию на мои другие устройства. */
    private fun sendAction(chat: String, mid: String, body: JSONObject) {
        if (chat in _state.value.departedGroups) return
        val me = myId ?: return
        val ops = mutableListOf<PendingOp>()
        val sid = UUID.randomUUID().toString()
        val sb = JSONObject(body.toString()).put("k", "act").put("peer", chat).put("mid", mid)
        ops += op("sync", me, sid, sb)
        val members = if (chat.startsWith("g-")) groupMembersExceptMe(chat) else listOf(chat).filter { it != me }
        members.forEach { to ->
            val gb = JSONObject(body.toString()).apply { if (chat.startsWith("g-")) put("gid", chat) }
            ops += op("vote", to, mid, gb)
        }
        persistOps(ops)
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
        if (_state.value.messages[chat].orEmpty().none { it.id == mid && it.fromMe }) return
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
        if (m.att?.let { it.remoteSha256 != null && attachments.fileOf(it) == null } == true) return
        val att = m.att?.let { a ->
            if (a.kind == "poll" || a.kind == "event") {
                val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull()
                o?.let { if (a.kind == "poll") Polls.reset(it) else it.put("rsvp", JSONObject()) }
                a.copy(extra = o?.toString() ?: a.extra)
            } else a
        }
        // источник сохраняется в пометке: «↪ Переслано от Имя»; при повторной пересылке остаётся первый автор
        val origin = m.fwdFrom ?: when {
            m.forwarded -> null
            m.fromMe -> _state.value.profile?.name
            m.from.isNotBlank() -> stableNameOf(m.from)
            else -> stableNameOf(m.chatId)
        }
        sendMessage(target, m.text, if (origin.isNullOrBlank()) FWD_MARK else "$FWD_MARK от $origin", att)
    }

    /** Удалить сообщение и у собеседника тоже (только своё). */
    fun deleteForEveryone(chat: String, mid: String) {
        val me = myId ?: return
        if (_state.value.messages[chat].orEmpty().none { it.id == mid && it.fromMe }) return
        val body = JSONObject().put("x", "del")
        applyAction(chat, me, mid, body)
        sendAction(chat, mid, body)
    }

    /** Копия, пришедшая с другого моего устройства: отправленное сообщение или голос. */
    private suspend fun onSync(m: JSONObject): Boolean {
        val me = myId ?: return false
        if (m.optString("from").lowercase() != me) return true
        val key = keyFor(me) ?: return false
        val sid = m.optString("id")
        val p = withContext(Dispatchers.Default) {
            runCatching { JSONObject(Crypto.openText(key, aad("sync", me, me, sid), m.optString("enc")) ?: return@runCatching null) }.getOrNull()
        } ?: return true
        val peer = p.optString("peer").lowercase().ifBlank { return true }
        val mid = p.optString("mid")
        when (p.optString("k")) {
            "act", "vote" -> {
                if (!p.has("x")) p.put("_legacyAt", m.optLong("ts", System.currentTimeMillis())).put("_legacyRev", sid.take(128))
                applyOrDefer(peer, me, mid, p)
            }
            "msg" -> {
                if (!validMessageId(mid) || peer in _state.value.departedGroups || _state.value.messages[peer].orEmpty().any { it.id == mid }) return true
                val att = withContext(Dispatchers.IO) { parseAtt("$me:$peer:$mid", p.optJSONObject("att")) }
                val msg = Message(
                    mid, peer, true, p.optString("text"), p.optLong("ts", System.currentTimeMillis()),
                    if (peer == me) MsgStatus.DELIVERED else MsgStatus.SENT, p.optString("reply").ifBlank { null }, att,
                )
                if (peer != me && !peer.startsWith("g-")) ensureContact(peer, stableNameOf(peer))
                val gMembers = p.optJSONArray("gm")?.let { a -> (0 until a.length()).map { i -> a.getString(i).lowercase() } }.orEmpty()
                if (peer.startsWith("g-") && gMembers.isNotEmpty() && me !in gMembers) {   // я вышел из группы на другом устройстве
                    mutate { s -> s.copy(departedGroups = s.departedGroups + peer, chats = s.chats.map { if (it.id == peer) it.copy(archived = true, members = gMembers) else it }) }
                    return true
                }
                mutate { s ->
                    if (s.messages[peer].orEmpty().any { it.id == mid }) return@mutate s
                    val chat = (s.chats.find { it.id == peer } ?: Chat(peer)).let {
                        if (peer.startsWith("g-") && gMembers.isNotEmpty() && (it.members.isEmpty() || p.optLong("gr") >= it.groupRevision)) it.copy(title = p.optString("gt").ifBlank { it.title }, members = gMembers, groupOwner = p.optString("go", it.groupOwner), groupRevision = maxOf(it.groupRevision, p.optLong("gr"))) else it
                    }
                    s.copy(
                        messages = s.messages + (peer to (s.messages[peer].orEmpty() + msg).sortedBy { it.time }),
                        chats = upsertChat(s.chats, chat.copy(lastTime = maxOf(chat.lastTime, msg.time))),
                    )
                }
                applyDeferred(peer, mid)
            }
        }
        return true
    }

    private fun applyRsvp(msg: Message, who: String, answer: String): Message {
        val a = msg.att ?: return msg
        if (a.kind != "event") return msg
        val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull() ?: return msg
        val r = o.optJSONObject("rsvp") ?: JSONObject().also { o.put("rsvp", it) }
        if (answer in listOf("yes", "maybe", "no")) r.put(who, answer) else r.remove(who)
        return msg.copy(att = a.copy(extra = o.toString()))
    }

    private fun modifyPoll(msg: Message, change: (JSONObject) -> Boolean): Message {
        val a = msg.att ?: return msg
        if (a.kind != "poll") return msg
        val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull() ?: return msg
        return if (runCatching { change(o) }.getOrDefault(false)) msg.copy(att = a.copy(extra = o.toString())) else msg
    }

    private fun applyLegacyPollVote(msg: Message, voter: String, b: JSONObject): Message =
        modifyPoll(msg) { Polls.applyLegacy(it, voter, b.optInt("opt", -1),
            b.optLong("_legacyAt", System.currentTimeMillis()), b.optString("_legacyRev", "legacy")) }

    private fun updateMessage(chat: String, id: String, f: (Message) -> Message) = mutate { s ->
        val list = s.messages[chat] ?: return@mutate s
        if (list.none { it.id == id }) return@mutate s
        s.copy(messages = s.messages + (chat to list.map { if (it.id == id) f(it) else it }))
    }

    fun isMuted(chat: Chat?): Boolean = chat != null && (chat.muted || chat.muteUntil > System.currentTimeMillis())

    private fun groupMembersExceptMe(gid: String): List<String> =
        _state.value.chats.find { it.id == gid }?.members.orEmpty().filter { it != myId }

    /** В группе «печатает» показываем по id группы; кто именно — в [typingWho]. */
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
        if (from != myId && _state.value.contacts.none { it.id == from }) return
        val time = m.optLong("time", 0L).takeIf { it > 0 } ?: System.currentTimeMillis()
        val story = Story(m.optString("sid", UUID.randomUUID().toString()), from, m.optString("text"), m.optInt("color"), time, m.optString("img").ifBlank { null },
            m.optString("rf").ifBlank { null }, m.optLong("rt"))
        mutate { s ->
            if (from == myId && s.pendingOps.any { it.type == "status-del" && it.targetId == story.sid }) return@mutate s
            if (s.stories.any { it.sid == story.sid && it.authorId != from }) return@mutate s
            // Author receives the server timestamp too; update the same ID, never add a duplicate.
            val combined = pruneStories(s.stories.filterNot { it.sid == story.sid } + story)
            val pending = s.pendingOps.filter { it.type == "status" }.map { it.targetId }.toSet()
            val authorCards = combined.filter { it.authorId == from }.sortedBy { it.time }
            val keep = authorCards.takeLast(8).map { it.sid }.toSet() + pending
            s.copy(stories = combined.filter { it.authorId != from || it.sid in keep }).tidyStories()
        }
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
        st.copy(views = if (who in st.views || m.optLong("time", 0L) <= 0L) st.views else st.views + (who to m.optLong("time")),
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
        val existing = lookups.putIfAbsent(key, d)
        if (existing != null) return withTimeoutOrNull(6000) { existing.await() }
        try {
            if (!signaling.send(JSONObject().put("type", "lookup").put("id", key))) return null
            return withTimeoutOrNull(6000) { d.await() }
        } finally { lookups.remove(key, d) }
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
        mutate { it.copy(contacts = it.contacts + Contact(id, name, pub = strangerPubs[id].orEmpty()), pendingContactsUpdate = it.settings.storyAudience == "contacts" || it.pendingContactsUpdate) }
        signaling.send(JSONObject().put("type", "subscribe").put("ids", JSONArray(listOf(id))))
        sendPrivacy()
    }

    fun removeContact(id: String) {
        mutate { it.copy(contacts = it.contacts.filterNot { c -> c.id == id }, pendingContactsUpdate = it.settings.storyAudience == "contacts" || it.pendingContactsUpdate) }
        signaling.send(JSONObject().put("type", "unsubscribe").put("ids", JSONArray(listOf(id))))
        sendPrivacy()
    }
    fun toggleFavorite(id: String) = mutate { s ->
        s.copy(contacts = s.contacts.map { if (it.id == id) it.copy(favorite = !it.favorite) else it })
    }

    // Names supplied by people stay unchanged. Synthetic display names can be
    // localized, but historic E2E payloads and persisted contact names keep
    // their original, locale-independent fallback.
    fun nameOf(id: String): String = nameOf(id, localized = true)
    private fun stableNameOf(id: String): String = nameOf(id, localized = false)

    private fun nameOf(id: String, localized: Boolean): String {
        val s = _state.value
        if (id == s.profile?.id) return if (localized) tr("Избранное") else "Избранное"
        if (id.startsWith("g-")) return s.chats.find { it.id == id }?.title?.ifBlank { null }
            ?: if (localized) tr("Группа") else "Группа"
        return s.contacts.find { it.id == id }?.name ?: id
    }

    // ---------------- сообщения ----------------
    private fun upsertChat(list: List<Chat>, chat: Chat): List<Chat> =
        if (list.any { it.id == chat.id }) list.map { if (it.id == chat.id) chat else it } else list + chat

    fun sendMessage(peer: String, text: String, replyText: String? = null, att: Attachment? = null, id: String = UUID.randomUUID().toString()) {
        val t = text.trim()
        if (t.isEmpty() && att == null) return
        if (myId == null || !validMessageId(id) || peer in _state.value.departedGroups) return
        if (_state.value.messages[peer].orEmpty().any { it.id == id }) return
        val msg = Message(
            id, peer, true, t, System.currentTimeMillis(),
            MsgStatus.SENDING, replyText, att,
        )
        if (att == null && peer != myId && !peer.startsWith("g-"))
            sendTimer.begin(peer, id, android.os.SystemClock.elapsedRealtime(), signaling.state.value == ConnState.ONLINE)
        // Start durable outbox persistence immediately even when offline or
        // all bounded send slots are occupied. Wire sends still verify commit.
        mutateNow(true) { s ->
            val chat = s.chats.find { it.id == peer } ?: Chat(peer)
            s.copy(
                messages = s.messages + (peer to (s.messages[peer].orEmpty() + msg)),
                chats = upsertChat(s.chats, chat.copy(lastTime = msg.time, archived = false, draft = "")),
            )
        }
        if (signaling.state.value != ConnState.ONLINE) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastOutgoingNudge >= 3_000L) {
                lastOutgoingNudge = now
                if (signaling.hasSession) signaling.retryPendingConnection() else connectIfReady()
            }
        }
        resend(msg)
    }

    /** Фото из галереи. Возвращает false, если не удалось подготовить файл. */
    fun sendPhoto(peer: String, uri: android.net.Uri, caption: String = "", canSend: () -> Boolean = { true }): Boolean {
        if (!canSend()) return false
        val id = UUID.randomUUID().toString()
        val a = attachments.importPhoto(id, uri) ?: return false
        if (!canSend()) { attachments.fileOf(a)?.delete(); return false }
        sendMessage(peer, caption, null, a, id)
        return true
    }

    /** Файл или музыка (до 100 МиБ). Возвращает false, если файл слишком большой или не читается. */
    fun sendFile(peer: String, uri: android.net.Uri, kind: String, caption: String = "", mimeOverride: String? = null, canSend: () -> Boolean = { true }): Boolean {
        if (!canSend()) return false
        val id = UUID.randomUUID().toString()
        val a = attachments.importFile(id, uri, kind, mimeOverride) ?: return false
        if (!canSend()) { attachments.fileOf(a)?.delete(); return false }
        sendMessage(peer, caption, null, a, id)
        return true
    }

    fun sendContact(peer: String, contactId: String) {
        val c = JSONObject().put("id", contactId).put("name", stableNameOf(contactId))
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
        sendPoll(peer, question, "", options.map { Polls.DraftOption(it) }, Polls.Config())
    }

    internal fun sendPoll(peer: String, question: String, description: String, options: List<Polls.DraftOption>,
                          config: Polls.Config, questionPhoto: String? = null): Boolean {
        if (myId == null || peer in _state.value.departedGroups) return false
        val o = Polls.create(question, description, options, config, questionPhoto) ?: return false
        sendMessage(peer, "", null, Attachment("poll", extra = o.toString()))
        return true
    }

    internal fun votePoll(chat: String, msgId: String, ids: Set<String>): Boolean {
        if (chat in _state.value.departedGroups) return false
        val me = myId ?: return false
        val a = _state.value.messages[chat].orEmpty().find { it.id == msgId }?.att ?: return false
        if (a.kind != "poll") return false
        val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull() ?: return false
        val now = System.currentTimeMillis()
        val cfg = Polls.cfg(o)
        if (Polls.closed(o,now) || ids.any { id -> Polls.options(o).none { it.id == id } } ||
            (!cfg.changing && Polls.ballot(o,me).isNotEmpty()) || Polls.ballot(o,me)==ids) return false
        if (!Polls.isExtended(o)) {
            val opt = ids.singleOrNull()?.removePrefix("o_")?.toIntOrNull() ?: return false
            vote(chat,msgId,opt)
            return true
        }
        val body = JSONObject().put("x","poll-ballot").put("ids", JSONArray(ids.sorted()))
            .put("at",now).put("rev",UUID.randomUUID().toString())
        if (!Polls.applyBallotBody(o,me,body)) return false
        applyAction(chat,me,msgId,body)
        sendAction(chat,msgId,body)
        return true
    }

    internal fun proposePollOption(chat: String, msgId: String, label: String): Boolean {
        val me = myId ?: return false
        if (chat in _state.value.departedGroups) return false
        val a = _state.value.messages[chat].orEmpty().find { it.id == msgId }?.att ?: return false
        if (a.kind != "poll") return false
        val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull() ?: return false
        val now = System.currentTimeMillis()
        if (Polls.closed(o,now) || Polls.options(o).size >= Polls.MAX_OPTIONS ||
            Polls.options(o).any { it.label.equals(label.trim(),ignoreCase=true) }) return false
        val body = JSONObject().put("x","poll-option").put("id","n_"+UUID.randomUUID())
            .put("label",label.trim()).put("at",now)
        if (!Polls.applyProposal(o,me,body.optString("id"),label,now)) return false
        applyAction(chat,me,msgId,body)
        sendAction(chat,msgId,body)
        return true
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
        if (chat in _state.value.departedGroups) return
        val me = myId ?: return
        updateMessage(chat, msgId) { applyLegacyPollVote(it, me, JSONObject().put("opt",opt).put("_legacyAt",System.currentTimeMillis()).put("_legacyRev","local-"+UUID.randomUUID())) }
        val ops = mutableListOf(op("sync", me, UUID.randomUUID().toString(),
            JSONObject().put("k", "vote").put("peer", chat).put("mid", msgId).put("opt", opt)))
        val members = if (chat.startsWith("g-")) groupMembersExceptMe(chat) else listOf(chat).filter { it != me }
        members.forEach { to ->
            ops += op("vote", to, msgId, JSONObject().put("opt", opt).apply { if (chat.startsWith("g-")) put("gid", chat) })
        }
        persistOps(ops)
    }

    /** Создаёт группу: у каждого участника сообщения приходят отдельным зашифрованным сообщением. */
    fun createGroup(title: String, members: List<String>): String? {
        val me = myId ?: return null
        val all = (members.map { it.lowercase() } + me).distinct()
        if (all.size !in 2..100 || title.isBlank() || all.any { !validAccountId(it) }) return null
        val gid = "g-" + UUID.randomUUID().toString().replace("-", "")
        mutate { s -> s.copy(chats = upsertChat(s.chats, Chat(gid, lastTime = System.currentTimeMillis(), title = title.trim().take(40), members = all, groupOwner = me, groupRevision = 1))) }
        sendGroupNotice(gid, title.trim().take(40), all, all, "Группа «${title.trim().take(40)}» создана", action = "create")
        return gid
    }

    /** Group membership changes are authenticated by the enclosing E2E envelope. */
    private fun sendGroupNotice(gid: String, title: String, members: List<String>, recipients: List<String>, text: String, localToo: Boolean = true, action: String = "update") {
        val me = myId ?: return
        val chat = _state.value.chats.find { it.id == gid } ?: return
        val id = UUID.randomUUID().toString()
        val time = System.currentTimeMillis()
        val revision = if (action == "create") chat.groupRevision else chat.groupRevision + 1
        val owner = if (action == "leave" && chat.groupOwner == me) members.sorted().firstOrNull().orEmpty() else chat.groupOwner
        val payload = JSONObject().put("text", text).put("reply", "").put("name", _state.value.profile?.name.orEmpty())
            .put("gid", gid).put("gt", title).put("gm", JSONArray(members)).put("ga", action).put("go", owner).put("gr", revision)
        val ops = recipients.filter { it != me }.distinct().map { to -> op("msg", to, id, payload) }.toMutableList()
        val sid = "s-$id"
        val body = JSONObject(payload.toString()).put("k", "msg").put("peer", gid).put("mid", id).put("ts", time)
        ops += op("sync", me, sid, body)
        mutate { state ->
            val updated = chat.copy(title = title, members = members, lastTime = time, groupOwner = owner, groupRevision = revision, archived = !localToo)
            val messages = if (localToo) state.messages + (gid to (state.messages[gid].orEmpty() + Message(id, gid, true, text, time, MsgStatus.SENDING))) else state.messages
            state.copy(messages = messages, chats = upsertChat(state.chats, updated),
                pendingOps = state.pendingOps + ops, departedGroups = if (localToo) state.departedGroups else state.departedGroups + gid)
        }
        drainOps()
    }

    private fun myName() = _state.value.profile?.name.orEmpty()

    fun addGroupMembers(gid: String, ids: List<String>) {
        val chat = _state.value.chats.find { it.id == gid } ?: return
        if (myId !in chat.members || (chat.groupOwner.isNotBlank() && chat.groupOwner != myId)) return
        val add = ids.map { it.lowercase() }.filter { it !in chat.members }
        if (add.isEmpty() || add.any { !validAccountId(it) } || chat.members.size + add.size > 100) return
        val members = chat.members + add
        sendGroupNotice(gid, chat.title, members, members, "${myName()} добавил(а): " + add.joinToString { stableNameOf(it) })
    }

    fun removeGroupMember(gid: String, id: String) {
        val chat = _state.value.chats.find { it.id == gid } ?: return
        if (myId !in chat.members || (chat.groupOwner.isNotBlank() && chat.groupOwner != myId)) return
        if (id !in chat.members || id == myId) return
        // исключённый тоже получает уведомление: увидев, что его нет в составе, он удалит чат
        sendGroupNotice(gid, chat.title, chat.members - id, chat.members, "${myName()} исключил(а): ${stableNameOf(id)}")
    }

    fun renameGroup(gid: String, title: String) {
        val chat = _state.value.chats.find { it.id == gid } ?: return
        if (myId !in chat.members || (chat.groupOwner.isNotBlank() && chat.groupOwner != myId)) return
        val t = title.trim().take(40)
        if (t.isEmpty() || t == chat.title) return
        sendGroupNotice(gid, t, chat.members, chat.members, "${myName()} переименовал(а) группу в «$t»")
    }

    fun leaveGroup(gid: String) {
        val me = myId ?: return
        val chat = _state.value.chats.find { it.id == gid } ?: return
        sendGroupNotice(gid, chat.title, chat.members - me, chat.members - me, "${myName()} вышел(а) из группы", localToo = false, action = "leave")
    }

    /** Отправка в группу: каждому участнику отдельно (ключи попарные), плюс копия на мои устройства. */
    private suspend fun resendGroup(m: Message) {
        val me = myId ?: return
        val chat = _state.value.chats.find { it.id == m.chatId } ?: return
        if (me !in chat.members || m.chatId in _state.value.departedGroups) return
        val others = chat.members.filter { it != me && it !in m.acceptedBy }
        if (others.any { keyFor(it) == null }) {
            if (signaling.state.value != ConnState.ONLINE) return
            for (peer in others) when (messagePeerKey(peer)) {
                MessagePeerKey.READY -> Unit
                MessagePeerKey.RETRY -> return
                MessagePeerKey.UNAVAILABLE -> { setStatus(m.chatId, m.id, MsgStatus.FAILED, MsgStatus.SENDING); return }
            }
        }
        val payload = JSONObject().put("text", m.text).put("reply", m.replyText.orEmpty())
            .put("name", _state.value.profile?.name.orEmpty())
            .put("gid", chat.id).put("gt", chat.title).put("gm", JSONArray(chat.members)).put("go", chat.groupOwner).put("gr", chat.groupRevision)
        m.att?.let { a ->
            val ao = JSONObject().put("kind", a.kind)
            when (a.kind) {
                "photo", "file", "music", "voice", "vnote" -> {
                    val data = withContext(Dispatchers.IO) { attachments.base64(a) }
                    if (data == null) { setStatus(m.chatId, m.id, MsgStatus.FAILED); return }
                    ao.put("name", a.name).put("mime", a.mime).put("data", data)
                }
                else -> ao.put("extra", a.extra.orEmpty())
            }
            payload.put("att", ao)
        }
        var ok = true
        val plain = withContext(Dispatchers.Default) { payload.toString() }
        val manifest = deferredManifest(m, payload)
        for (to in others) {
            val key = keyFor(to) ?: continue
            if (!sendMessageFrame(m, messagePacket(me, to, m, key, plain, manifest))) { ok = false; break }
            else if (signaling.durableAck) noteAcceptance(m)
        }
        if (!ok) acceptanceWatchdog.forgetDeadline(m.chatId to m.id)
        if (ok) keyFor(me)?.let { own ->
            val sid = "s-" + m.id
            val enc = withContext(Dispatchers.Default) {
                val body = JSONObject(plain).put("k", "msg").put("peer", m.chatId).put("mid", m.id).put("ts", m.time)
                Crypto.sealText(own, aad("sync", me, me, sid), body.toString())
            }
            ok = sendMessageFrame(m, JSONObject().put("type", "sync").put("to", me).put("id", sid).put("enc", enc), reportOversize = false)
        }
        if (ok && !signaling.durableAck) setStatus(m.chatId, m.id, MsgStatus.SENT, onlyFrom = MsgStatus.SENDING)
    }

    private fun resend(m: Message) {
        // Group notices use the persistent encrypted operation queue, not regular message replay.
        if (signaling.state.value != ConnState.ONLINE || _state.value.pendingOps.any { it.type == "msg" && it.targetId == m.id }) return
        val identity = m.chatId to m.id
        val large = isLargeAttachment(m)
        // Backoff entries must not occupy a send slot and starve fresh messages.
        if (!acceptanceWatchdog.mayBegin(identity, android.os.SystemClock.elapsedRealtime(), small = !large)) return
        if (!activeResends.add(identity)) return
        val lane = if (large) largeResendLane else smallResendLane
        val owner = myId
        scope.launch {
            try {
                lane.tryRun {
                    // A suspended sender may have been cancelled, acknowledged,
                    // deleted or put into backoff while waiting for a permit.
                    fun current(): Message? {
                        if (owner == null || owner != myId || signaling.state.value != ConnState.ONLINE) return null
                        val state = _state.value
                        if (m.chatId in state.departedGroups || state.pendingOps.any { it.type == "msg" && it.targetId == m.id }) return null
                        return state.messages[m.chatId].orEmpty().lastOrNull {
                            it.id == m.id && isOutgoingPending(it) && isLargeAttachment(it) == large
                        }
                    }
                    if (current() == null) return@tryRun
                    if (!acceptanceWatchdog.beginIfAllowed(identity, android.os.SystemClock.elapsedRealtime(), small = !large)) return@tryRun
                    measure(m, SendTimer.Stage.ADMITTED)
                    if (withContext(Dispatchers.IO) { writeState() }) {
                        measure(m, SendTimer.Stage.SAVED)
                        current()?.let { resendNow(it) }
                    }
                }
            } finally {
                activeResends.remove(identity)
            }
        }
    }

    private fun isLargeAttachment(m: Message) = (m.att?.size ?: 0L) > AttachmentStore.DEFERRED_THRESHOLD

    /** Encrypt a small manifest independently of the original encrypted body.
     * The server selects it only for recipients with compatible devices. */
    private suspend fun deferredManifest(m: Message, payload: JSONObject): String? {
        if (!signaling.deferredFiles || !isLargeAttachment(m)) return null
        val a = m.att ?: return null
        if (a.kind !in setOf("photo", "file", "music", "voice", "vnote") || a.size > AttachmentStore.LEGACY_BYTES) return null
        val hash = withContext(Dispatchers.IO) { attachments.sha256(a) } ?: return null
        return withContext(Dispatchers.Default) {
            val meta = JSONObject().put("kind", a.kind).put("name", a.name).put("mime", a.mime)
                .put("size", a.size).put("rh", hash)
            // Copy only small fields, not the 5 MiB nested attachment payload.
            val manifest = JSONObject()
            payload.keys().forEach { k -> if (k != "att") manifest.put(k, payload.opt(k)) }
            manifest.put("att", meta).toString().takeIf { it.toByteArray(Charsets.UTF_8).size <= 23_000 }
        }
    }

    private suspend fun messagePacket(me: String, to: String, m: Message, key: ByteArray, plain: String,
                                      manifest: String?): JSONObject = withContext(Dispatchers.Default) {
        val aad = aad("msg", me, to, m.id)
        val enc = Crypto.sealText(key, aad, plain)
        JSONObject().put("type", "msg").put("to", to).put("id", m.id).put("enc", enc).apply {
            if (manifest != null && signaling.deferredFiles) {
                val deferredEnc = Crypto.sealText(key, aad, manifest)
                // Keep the total frame in budget (older server always uses eager payload).
                if (deferredEnc.length <= 32768 && enc.length + deferredEnc.length + 1024 <= signaling.serverFrameLimit)
                    put("deferredEnc", deferredEnc)
            }
        }
    }

    private fun noteAcceptance(m: Message) =
        acceptanceWatchdog.note(m.chatId to m.id, android.os.SystemClock.elapsedRealtime(), if (isLargeAttachment(m)) LARGE_ACCEPTANCE_TIMEOUT_MS else MESSAGE_ACCEPTANCE_TIMEOUT_MS)

    private suspend fun sendMessageFrame(m: Message, packet: JSONObject, reportOversize: Boolean = true): Boolean {
        return when (signaling.sendAwait(packet)) {
            FrameSendResult.SENT -> true
            FrameSendResult.RETRY -> false
            FrameSendResult.TOO_LARGE -> {
                if (reportOversize) {
                    setStatus(m.chatId, m.id, MsgStatus.FAILED, MsgStatus.SENDING)
                    if (appInForeground)
                        android.widget.Toast.makeText(ctx, tr("Сервер не поддерживает такой размер файла. Обновите сервер и повторите отправку."), android.widget.Toast.LENGTH_LONG).show()
                }
                false
            }
        }
    }

    private suspend fun resendNow(m: Message) {
        if (signaling.state.value != ConnState.ONLINE) return
        val me = myId ?: return
        if ((m.att?.size ?: 0L) > AttachmentStore.LEGACY_BYTES) {
            try { resendChunked(m,me) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                setStatus(m.chatId,m.id,MsgStatus.FAILED,MsgStatus.SENDING)
                if (appInForeground) android.widget.Toast.makeText(ctx,tr("Не удалось отправить большой файл. Повторите отправку."),android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        if (m.chatId.startsWith("g-")) { resendGroup(m); return }
        val self = m.chatId == me
        val key = keyFor(m.chatId) ?: run {
            // Continue this single-flight send as soon as lookup answers,
            // instead of scheduling a second state write/resend coroutine.
            if (signaling.state.value != ConnState.ONLINE) return
            when (messagePeerKey(m.chatId)) {
                MessagePeerKey.READY -> keyFor(m.chatId) ?: return
                MessagePeerKey.RETRY -> return
                MessagePeerKey.UNAVAILABLE -> {
                    setStatus(m.chatId, m.id, MsgStatus.FAILED, MsgStatus.SENDING)
                    return
                }
            }
        }
        val payload = JSONObject().put("text", m.text).put("reply", m.replyText.orEmpty())
            .put("name", _state.value.profile?.name.orEmpty())
        m.att?.let { a ->
            val ao = JSONObject().put("kind", a.kind)
            when (a.kind) {
                "photo", "file", "music", "voice", "vnote" -> {
                    val data = withContext(Dispatchers.IO) { attachments.base64(a) }
                    if (data == null) { setStatus(m.chatId, m.id, MsgStatus.FAILED); return }
                    ao.put("name", a.name).put("mime", a.mime).put("data", data)
                }
                else -> ao.put("extra", a.extra.orEmpty())
            }
            payload.put("att", ao)
        }
        var ok = true
        val plain = withContext(Dispatchers.Default) { payload.toString() }
        if (!self) {
            val manifest = deferredManifest(m, payload)
            ok = sendMessageFrame(m, messagePacket(me, m.chatId, m, key, plain, manifest))
            if (ok) measure(m, SendTimer.Stage.QUEUED)
            if (ok && signaling.durableAck) noteAcceptance(m)
        }
        if (ok) {
            // копия для моих остальных устройств; wait for socket capacity so
            // a 9 MB encrypted file plus its self-sync cannot overflow OkHttp.
            keyFor(me)?.let { own ->
                val sid = "s-" + m.id
                val enc = withContext(Dispatchers.Default) {
                    val body = JSONObject(plain).put("k", "msg").put("peer", m.chatId).put("mid", m.id).put("ts", m.time)
                    Crypto.sealText(own, aad("sync", me, me, sid), body.toString())
                }
                ok = sendMessageFrame(m, JSONObject().put("type", "sync").put("to", me).put("id", sid).put("enc", enc), reportOversize = self)
            }
        }
        if (ok && (self || !signaling.durableAck)) setStatus(m.chatId, m.id, if (self) MsgStatus.DELIVERED else MsgStatus.SENT, onlyFrom = MsgStatus.SENDING)
        else if (m.status != MsgStatus.SENDING) setStatus(m.chatId, m.id, MsgStatus.SENDING)
    }

    /** Each transfer is routed to one authenticated recipient (or own linked
     * devices). Only one chunk is in memory until its durable ACK. A transport
     * restart resumes from the server's acknowledged index, never reuses a
     * nonce, and leaves the normal message acceptance machinery unchanged. */
    private suspend fun resendChunked(m: Message, me: String) {
        val a = m.att ?: return
        val profile = _state.value.profile ?: return
        val local = attachments.fileOf(a)
        fun fail(reason: String) {
            if (_state.value.profile?.token != profile.token) return
            setStatus(m.chatId,m.id,MsgStatus.FAILED,MsgStatus.SENDING)
            if (appInForeground) android.widget.Toast.makeText(ctx,chunkError(reason),android.widget.Toast.LENGTH_LONG).show()
        }
        if (!signaling.chunkedFiles) {
            setStatus(m.chatId,m.id,MsgStatus.FAILED,MsgStatus.SENDING)
            if (appInForeground) android.widget.Toast.makeText(ctx,tr("Сервер не поддерживает передачу больших файлов. Обновите сервер и повторите отправку."),android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (local == null || a.size !in (AttachmentStore.LEGACY_BYTES + 1)..AttachmentStore.MAX_BYTES || a.kind == "photo") { fail("bad-file"); return }
        val digest = withContext(Dispatchers.IO) { attachments.sha256(a) } ?: run { fail("bad-file"); return }
        val group = if (m.chatId.startsWith("g-")) _state.value.chats.find { it.id == m.chatId } else null
        if (m.chatId.startsWith("g-") && (group == null || me !in group.members || m.chatId in _state.value.departedGroups)) return
        val peers = if (group != null) group.members.filter { it != me && it !in m.acceptedBy }
            else if (m.chatId == me) emptyList() else listOf(m.chatId)
        fun stillSending() = _state.value.profile?.token == profile.token &&
            _state.value.messages[m.chatId].orEmpty().any { it.id==m.id && it.fromMe && it.status!=MsgStatus.FAILED }
        val body = JSONObject().put("text",m.text).put("reply",m.replyText.orEmpty()).put("name",profile.name)
            .put("att",JSONObject().put("kind",a.kind).put("name",a.name).put("mime",a.mime)
                .put("size",a.size).put("rh",digest))
        if(group != null) body.put("gid",group.id).put("gt",group.title).put("gm",JSONArray(group.members))
            .put("go",group.groupOwner).put("gr",group.groupRevision)
        suspend fun upload(peer:String,key:ByteArray,wireId:String,kind:String,manifestBody:String, sync:Boolean):String? {
            if (!stillSending() || signaling.state.value!=ConnState.ONLINE) return "network"
            val manifest=withContext(Dispatchers.Default) { Crypto.sealText(key,aad(kind,me,peer,wireId),manifestBody) }
            if (manifest.length > 32768) return "bad-file"
            val begin=chunkRequest("large-begin",peer,wireId,JSONObject().put("size",a.size).put("manifest",manifest))
                ?:return "network"
            if (begin.optBoolean("skip") && sync) return null
            begin.optString("reason").takeIf { it.isNotBlank() }?.let { return it }
            val count=ChunkedAttachment.count(a.size)
            val first=begin.optInt("next",-1)
            if(first !in 0..count) return "bad-file"
            val src=withContext(Dispatchers.IO) { java.io.RandomAccessFile(local,"r") }
            try {
                for(i in first until count) {
                    if (!stillSending()) return "network"
                    val bytes=withContext(Dispatchers.IO) {
                        ByteArray(ChunkedAttachment.length(a.size,i)).also { src.seek(i.toLong()*ChunkedAttachment.CHUNK); src.readFully(it) }
                    }
                    val enc=withContext(Dispatchers.Default) { ChunkedAttachment.seal(key,me,peer,wireId,a.size,i,bytes) }
                    val ack=chunkRequest("large-put",peer,wireId,JSONObject().put("index",i).put("enc",enc)) ?: return "network"
                    ack.optString("reason").takeIf { it.isNotBlank() }?.let { return it }
                    if(ack.optInt("next",-1)!=i+1) return "file-order"
                    delay(130L)
                }
            } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { src.close() } }
            val finished=chunkRequest("large-finish",peer,wireId,JSONObject()) ?:return "network"
            finished.optString("reason").takeIf { it.isNotBlank() }?.let { return it }
            if(!finished.optBoolean("done")||finished.optInt("next")!=count) return "file-incomplete"
            if(!stillSending()) return "network"
            val packet=JSONObject().put("type",kind).put("to",peer).put("id",wireId).put("enc",manifest).put("largeFile",true)
            if(!sendMessageFrame(m,packet,reportOversize=!sync)) return "network"
            if(!sync) noteAcceptance(m)
            return null
        }

        for(peer in peers) {
            val key=keyFor(peer) ?: run {
                when(messagePeerKey(peer)) {
                    MessagePeerKey.READY -> keyFor(peer) ?: return
                    MessagePeerKey.UNAVAILABLE -> { fail("unknown-account"); return }
                    MessagePeerKey.RETRY -> return
                }
            }
            val reason=upload(peer,key,m.id,"msg",body.toString(),false)
            if(reason!=null) {
                if (retryableChunkRejection(reason)) {
                    // Resume at the server's acknowledged index. No hot loop
                    // over hashes/uploads on transient storage or busy responses.
                    if (isOutgoingPending(_state.value.messages[m.chatId].orEmpty().find { it.id == m.id } ?: return))
                        acceptanceWatchdog.defer(m.chatId to m.id, android.os.SystemClock.elapsedRealtime())
                } else fail(reason)
                return
            }
        }
        // Best effort sync: legacy linked devices cannot receive >5 MiB. Never
        // send an oversized eager frame or falsely advertise compatibility.
        if (_devices.value.any { !it.current }) keyFor(me)?.let { own ->
            val syncId="s-"+m.id
            if(validMessageId(syncId)) {
                val reason=upload(me,own,syncId,"sync",JSONObject(body.toString()).put("k","msg")
                    .put("peer",m.chatId).put("mid",m.id).put("ts",m.time).toString(),true)
                if(reason!=null && appInForeground && reason !in setOf("network","busy"))
                    android.widget.Toast.makeText(ctx,tr("Большой файл не синхронизирован с другими устройствами: ")+chunkError(reason),android.widget.Toast.LENGTH_LONG).show()
            }
        }
        if(m.chatId==me) setStatus(m.chatId,m.id,MsgStatus.DELIVERED,MsgStatus.SENDING)
    }

    fun retry(m: Message) {
        val live = _state.value.messages[m.chatId].orEmpty().find { it.id == m.id && it.fromMe } ?: return
        if (live.status !in setOf(MsgStatus.SENDING, MsgStatus.FAILED)) return
        acceptanceWatchdog.forget(m.chatId to m.id)
        // A stale context menu cannot turn an accepted message into pending.
        setStatus(m.chatId, m.id, MsgStatus.SENDING, onlyFrom = MsgStatus.FAILED)
        if (signaling.state.value != ConnState.ONLINE) {
            scope.launch(Dispatchers.IO) { writeState() }
            if (signaling.hasSession) signaling.retryPendingConnection() else connectIfReady()
        }
        resend(live.copy(status = MsgStatus.SENDING))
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
        if (c?.draft == text || (c == null && text.isBlank())) s
        else if (c == null && validAccountId(chat)) s.copy(chats = s.chats + Chat(chat, draft = text))
        else if (c == null) s else s.copy(chats = s.chats.map { if (it.id == chat) it.copy(draft = text) else it })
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
        sendPrivacy()
    }

    fun storageBytes(): Long = (if (file.exists()) file.length() else 0L) + attachments.sizeBytes() + avatars.sizeBytes()

    fun clearAttachments() {
        attachments.clear()
        // Keep the encrypted manifest so an explicitly cleared incoming file
        // can be downloaded again while the server's retention window lasts.
        mutate { state -> state.copy(messages = state.messages.mapValues { (_, list) ->
            list.map { msg -> val a = msg.att; if (a?.remoteSha256 != null) msg.copy(att = a.copy(path = null)) else msg }
        }) }
    }

    /** Last-device logout cannot be recovered without another authorized device. */
    fun canLogout(): Boolean = _devices.value.any { !it.current && it.online }
    /** Выход из аккаунта на этом устройстве: все локальные данные удаляются. */
    fun logout(force: Boolean = false) {
        if (!force && !canLogout()) {
            _persistenceError.value = tr("Сначала подключите другое устройство и проверьте доступ к аккаунту.")
            return
        }
        sendTimer.clear()
        DeveloperBiometricVault(ctx).clear()
        saveJob?.cancel()
        signaling.stop()
        _storyPolicyConfirmed.value = null
        attachmentDownloadJob?.cancel()
        _attachmentDownloads.value = emptyMap()
        _state.value = AppState(settings = Settings(serverUrl = BuildConfig.DEFAULT_SERVER))
        attachments.clear(); avatars.clear()
        vault.clear(); privB64 = null; keyCache.clear(); strangerPubs.clear(); _devices.value = emptyList()
        Transcriber.clearAll(ctx)
        synchronized(saveLock) { persistedSnapshot = null; atomicState.delete(); pendingRegistration.delete() }
        clearPresence(); _typing.value = emptySet()
        _state.value = AppState(settings = Settings(serverUrl = BuildConfig.DEFAULT_SERVER))
        _persistenceError.value = null
    }
    fun setArchived(id: String, v: Boolean) = updateChat(id) { it.copy(archived = v, pinned = if (v) false else it.pinned) }

    // ---------------- статусы ----------------
    /** Server supports up to eight 24-hour cards, text <=500 and bounded JPEG. */
    suspend fun postStory(text: String, color: Int, img: String? = null, repostFrom: String? = null, repostTime: Long = 0L): Boolean {
        val me = myId ?: return false
        val current = _state.value
        val audience = current.settings.storyAudience
        if (storageBlocked || current.pendingAudienceUpdate ||
            (audience == "contacts" && (current.pendingContactsUpdate || signaling.state.value != ConnState.ONLINE ||
                _storyPolicyConfirmed.value != "contacts"))) return false
        val message = text.trim().take(500)
        if (message.isBlank() && img == null) return false
        if (img != null) {
            if (img.length !in 101..160_000) return false
            val jpeg = withContext(Dispatchers.Default) {
                runCatching { android.util.Base64.decode(img, android.util.Base64.DEFAULT) }.getOrNull()
            } ?: return false
            if (jpeg.size < 3 || (jpeg[0].toInt() and 255) != 255 || (jpeg[1].toInt() and 255) != 216) return false
        }
        if (myId != me || _state.value.settings.storyAudience != audience) return false
        if (pruneStories(_state.value.stories).count { it.authorId == me } >= 8) return false
        val st = Story(UUID.randomUUID().toString(), me, message, color.coerceAtLeast(0), System.currentTimeMillis(), img, repostFrom, repostTime)
        val pending = op("status", me, st.sid, JSONObject().put("sid", st.sid).put("text", st.text).put("color", st.color)
            .put("_audience", audience) // local-only privacy precondition; stripped before sending
            .apply { img?.let { put("img", it) }; if (repostFrom != null) put("rf", repostFrom).put("rt", repostTime) })
        mutate { it.copy(stories = pruneStories(it.stories + st), pendingOps = it.pendingOps + pending).tidyStories() }
        if (!withContext(Dispatchers.IO) { writeState() }) {
            mutate { it.copy(stories = it.stories.filterNot { story -> story.sid == st.sid },
                pendingOps = it.pendingOps.filterNot { operation -> operation.id == pending.id }).tidyStories() }
            return false
        }
        drainOps()
        return true
    }

    /** Репост чужого статуса к себе; у репоста репоста источником остаётся первый автор. */
    suspend fun repostStory(src: Story) = postStory(src.text, src.color, src.img, src.repostFrom ?: src.authorId, if (src.repostFrom != null) src.repostTime else src.time)

    fun deleteStory(sid: String) {
        val me = myId ?: return
        if (_state.value.stories.none { it.sid == sid && it.authorId == me }) return
        val delete = op("status-del", me, sid, JSONObject().put("sid", sid))
        mutate { s -> s.copy(stories = s.stories.filterNot { it.sid == sid && it.authorId == me },
            pendingOps = s.pendingOps.filterNot { it.type == "status" && it.targetId == sid } + delete).tidyStories() }
        drainOps()
    }

    /** Комментарий под статусом: виден автору и всем, кто видит статус. Показывается сразу, сервер разошлёт остальным. */
    fun commentStory(st: Story, text: String) {
        val me = myId ?: return
        val t = text.trim().take(300)
        if (t.isEmpty()) return
        val cid = UUID.randomUUID().toString().replace("-", "").take(24)
        val c = StoryComment(cid, st.sid, st.authorId, me, t, System.currentTimeMillis())
        mutate { it.copy(storyComments = it.storyComments + c) }
        persistOps(listOf(op("status-comment", st.authorId, st.sid, JSONObject().put("author", st.authorId).put("sid", st.sid).put("cid", cid).put("text", t))))
    }

    /** Удалить комментарий: свой или (автору статуса) любой. */
    fun deleteStoryComment(c: StoryComment) {
        mutate { s -> s.copy(storyComments = s.storyComments.filterNot { it.cid == c.cid }) }
        persistOps(listOf(op("status-comment-del", c.authorId, c.sid, JSONObject().put("author", c.authorId).put("sid", c.sid).put("cid", c.cid))))
    }

    /** Реакция на чужой статус; пустая строка снимает её. Автор видит её в списке просмотров. */
    fun reactStory(st: Story, emoji: String) {
        if (st.authorId == myId) return
        mutate { s -> s.copy(storyMyReact = if (emoji.isBlank()) s.storyMyReact - st.sid else s.storyMyReact + (st.sid to emoji), storySeen = s.storySeen + st.sid) }
        persistOps(listOf(op("status-react", st.authorId, st.sid, JSONObject().put("author", st.authorId).put("sid", st.sid).put("emoji", emoji))))
    }

    /** Отметка «просмотрено»: кольцо в ленте становится серым, автор видит меня в списке просмотров (если это не отключено). */
    fun markStorySeen(st: Story) {
        if (st.authorId == myId || st.sid in _state.value.storySeen) return
        mutate { it.copy(storySeen = it.storySeen + st.sid) }
        if (_state.value.settings.storyViews) persistOps(listOf(op("status-view", st.authorId, st.sid, JSONObject().put("author", st.authorId).put("sid", st.sid))))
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
        val att = st.img?.let { runCatching { attachments.saveIncoming(id, "photo", "status.jpg", "image/jpeg", it) }.getOrNull() }
        val origin = if (st.authorId == myId) _state.value.profile?.name.orEmpty() else stableNameOf(st.authorId)
        sendMessage(target, st.text.ifBlank { if (att == null) "Статус" else "" }, if (origin.isBlank()) FWD_MARK else "$FWD_MARK от $origin", att, id)
    }

    /** Фото статуса для сохранения в галерею (JPEG). */
    fun storyPhotoBytes(st: Story): ByteArray? = st.img?.takeIf { it.length in 101..160_000 }?.let {
        runCatching { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }.getOrNull()
            ?.takeIf { bytes -> bytes.size >= 3 && (bytes[0].toInt() and 255) == 255 && (bytes[1].toInt() and 255) == 216 }
    }

    // ---------------- звонки ----------------
    fun addCallLog(log: CallLog) = mutate { it.copy(calls = it.calls + log) }
    fun clearCallLog() = mutate { it.copy(calls = emptyList()) }
}
