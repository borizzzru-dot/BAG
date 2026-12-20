package app.bag.messenger.data

import android.content.Context
import app.bag.messenger.BuildConfig
import app.bag.messenger.net.ConnState
import app.bag.messenger.net.Signaling
import app.bag.messenger.Notifier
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

data class LookupResult(val id: String, val found: Boolean, val name: String?, val online: Boolean)

/** Единый источник данных: состояние, хранение в файле, обмен через сервер сигналинга. */
class BagRepository(private val ctx: Context, val scope: CoroutineScope) {
    val signaling = Signaling(scope)
    val avatars = Avatars(ctx)
    val attachments = AttachmentStore(ctx)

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
    }

    // ---------------- хранение ----------------
    private fun load(): AppState {
        val def = BuildConfig.DEFAULT_SERVER
        return runCatching { appStateFromJson(JSONObject(file.readText()), def) }
            .getOrElse { AppState(settings = Settings(serverUrl = def)) }
    }

    private fun mutate(f: (AppState) -> AppState) {
        _state.update(f)
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            delay(250)
            runCatching { file.writeText(_state.value.toJson().toString()) }
        }
    }

    // ---------------- соединение ----------------
    fun connectIfReady() {
        val s = _state.value
        val p = s.profile ?: return
        if (signaling.state.value != ConnState.OFFLINE || s.settings.serverUrl.isBlank()) return
        signaling.start(s.settings.serverUrl, p.id, p.name, p.token)
    }

    fun disconnect() { signaling.stop(); _online.value = emptySet() }

    fun reconnect() {
        val s = _state.value
        val p = s.profile ?: return
        if (s.settings.serverUrl.isBlank()) return
        signaling.start(s.settings.serverUrl, p.id, p.name, p.token)
    }

    /** Регистрация: создаёт профиль и ждёт подтверждения от сервера. */
    suspend fun register(name: String, id: String, bio: String, serverUrl: String): Result<Unit> {
        val url = normalizeServerUrl(serverUrl)
        if (url.isEmpty()) return Result.failure(IllegalStateException("no-url"))
        val profile = Profile(name.trim(), id.trim().lowercase(), bio.trim(), UUID.randomUUID().toString())
        helloWaiter = CompletableDeferred()
        signaling.start(url, profile.id, profile.name, profile.token)
        val code = withTimeoutOrNull(12_000) { helloWaiter?.await() } ?: "timeout"
        helloWaiter = null
        if (code != "ok") {
            val reason = signaling.lastError
            signaling.stop()
            return Result.failure(IllegalStateException(if (code == "network" && reason != null) "network:$reason" else code))
        }
        mutate { it.copy(profile = profile, settings = it.settings.copy(serverUrl = url)) }
        return Result.success(Unit)
    }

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

    private fun subscribeAll() {
        val ids = _state.value.contacts.map { it.id }
        if (ids.isNotEmpty()) signaling.send(JSONObject().put("type", "subscribe").put("ids", JSONArray(ids)))
    }

    // ---------------- события сервера ----------------
    /** Временные данные TURN-сервера, выданные сигнальным сервером (null — TURN не настроен). */
    @Volatile var turn: JSONObject? = null

    private fun handle(m: JSONObject) {
        when (m.optString("type")) {
            "hello-ok" -> {
                turn = m.optJSONObject("turn")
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
            }
            "presence" -> {
                val id = m.getString("id")
                _online.update { if (m.optBoolean("online")) it + id else it - id }
            }
            "lookup-result" -> lookups.remove(m.getString("id"))?.complete(
                LookupResult(m.getString("id"), m.optBoolean("found"), m.optString("name").ifBlank { null }, m.optBoolean("online"))
            )
            "avatar" -> avatars.saveBase64(m.getString("id"), m.getString("data"))
            "msg" -> onIncomingMessage(m)
            "vote" -> onVote(m)
            "queued" -> {}
            "ack" -> setStatus(m.getString("from"), m.getString("id"), MsgStatus.DELIVERED)
            "typing" -> onTyping(m.getString("from"))
            "status" -> onStatus(m)
            "undelivered" -> {
                val kind = m.optString("kind")
                if (kind == "msg") setStatus(m.getString("to"), m.optString("id"), MsgStatus.FAILED)
                else if (kind == "ack" || kind == "vote") {}
                else if (kind.startsWith("call") || kind == "ice") _callSignals.tryEmit(m)
            }
            "call-offer", "call-sdp", "call-answer", "ice", "call-end", "call-reject" -> _callSignals.tryEmit(m)
        }
    }

    private fun onIncomingMessage(m: JSONObject) {
        val from = m.getString("from")
        val me = from.lowercase()
        val id = m.getString("id")
        val att = m.optJSONObject("att")?.let { a ->
            when (val k = a.optString("kind")) {
                "photo", "file", "music" ->
                    attachments.saveIncoming(id, k, a.optString("name", "file"), a.optString("mime"), a.optString("data"))
                        ?: Attachment(k, a.optString("name", "file"), a.optString("mime"), 0, null)
                "contact", "poll" -> Attachment(k, extra = a.optString("extra"))
                else -> null
            }
        }
        val msg = Message(
            id = id, chatId = me, fromMe = false, text = m.optString("text"),
            time = m.optLong("ts", 0L).takeIf { it > 0 } ?: System.currentTimeMillis(), status = MsgStatus.DELIVERED,
            replyText = m.optString("reply").ifBlank { null }, att = att,
        )
        ensureContact(me, m.optString("name").ifBlank { me })
        val reading = openChatId == me && appInForeground
        var added = false
        mutate { s ->
            if (s.messages[me].orEmpty().any { it.id == msg.id }) return@mutate s
            added = true
            val chat = s.chats.find { it.id == me } ?: Chat(me)
            s.copy(
                messages = s.messages + (me to (s.messages[me].orEmpty() + msg).sortedBy { it.time }),
                chats = upsertChat(s.chats, chat.copy(unread = if (reading) 0 else chat.unread + 1, lastTime = maxOf(chat.lastTime, msg.time))),
            )
        }
        if (_state.value.settings.sendReceipts) signaling.send(JSONObject().put("type", "ack").put("to", me).put("id", msg.id))
        _typing.update { it - me }
        val st = _state.value
        val chat = st.chats.find { it.id == me }
        if (added && !reading && !appInForeground && st.settings.notifyMessages && !isMuted(chat)) {
            val text = if (st.settings.notifyPreview) msg.preview() else "Новое сообщение"
            Notifier.message(ctx, me, nameOf(me), text, silent = chat?.silent == true)
        }
    }

    private fun onVote(m: JSONObject) {
        val from = m.getString("from").lowercase()
        val id = m.getString("id")
        val opt = m.optInt("opt", -1)
        updateMessage(from, id) { msg -> applyVote(msg, from, opt) }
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

    private fun onTyping(from: String) {
        _typing.update { it + from }
        typingJobs[from]?.cancel()
        typingJobs[from] = scope.launch { delay(3500); _typing.update { it - from } }
    }

    private fun onStatus(m: JSONObject) {
        val from = m.getString("from")
        if (_state.value.contacts.none { it.id == from }) return
        val story = Story(m.optString("sid", UUID.randomUUID().toString()), from, m.getString("text"), m.optInt("color"), System.currentTimeMillis())
        mutate { s -> if (s.stories.any { it.sid == story.sid }) s else s.copy(stories = pruneStories(s.stories + story)) }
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

    fun addContact(id: String, name: String) {
        ensureContact(id.lowercase(), name)
        mutate { s -> if (s.chats.any { it.id == id }) s else s.copy(chats = s.chats + Chat(id.lowercase())) }
    }

    private fun ensureContact(id: String, name: String) {
        if (id == myId || _state.value.contacts.any { it.id == id }) return
        mutate { it.copy(contacts = it.contacts + Contact(id, name)) }
        signaling.send(JSONObject().put("type", "subscribe").put("ids", JSONArray(listOf(id))))
    }

    fun removeContact(id: String) = mutate { it.copy(contacts = it.contacts.filterNot { c -> c.id == id }) }
    fun toggleFavorite(id: String) = mutate { s ->
        s.copy(contacts = s.contacts.map { if (it.id == id) it.copy(favorite = !it.favorite) else it })
    }

    fun nameOf(id: String): String {
        val s = _state.value
        if (id == s.profile?.id) return "Избранное"
        return s.contacts.find { it.id == id }?.name ?: id
    }

    // ---------------- сообщения ----------------
    private fun upsertChat(list: List<Chat>, chat: Chat): List<Chat> =
        if (list.any { it.id == chat.id }) list.map { if (it.id == chat.id) chat else it } else list + chat

    fun sendMessage(peer: String, text: String, replyText: String? = null, att: Attachment? = null, id: String = UUID.randomUUID().toString()) {
        val t = text.trim()
        if (t.isEmpty() && att == null) return
        val self = peer == myId
        val msg = Message(
            id, peer, true, t, System.currentTimeMillis(),
            if (self) MsgStatus.DELIVERED else MsgStatus.SENDING, replyText, att,
        )
        mutate { s ->
            val chat = s.chats.find { it.id == peer } ?: Chat(peer)
            s.copy(
                messages = s.messages + (peer to (s.messages[peer].orEmpty() + msg)),
                chats = upsertChat(s.chats, chat.copy(lastTime = msg.time, archived = false)),
            )
        }
        if (!self) resend(msg)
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

    fun sendPoll(peer: String, question: String, options: List<String>) {
        val o = JSONObject().put("q", question.trim()).put("opts", JSONArray(options.map { it.trim() })).put("votes", JSONObject())
        sendMessage(peer, "", null, Attachment("poll", extra = o.toString()))
    }

    fun vote(chat: String, msgId: String, opt: Int) {
        val me = myId ?: return
        updateMessage(chat, msgId) { applyVote(it, me, opt) }
        if (chat != me) signaling.send(JSONObject().put("type", "vote").put("to", chat).put("id", msgId).put("opt", opt))
    }

    private fun resend(m: Message) {
        val o = JSONObject().put("type", "msg").put("to", m.chatId).put("id", m.id).put("text", m.text)
            .put("name", _state.value.profile?.name.orEmpty()).put("reply", m.replyText.orEmpty())
        m.att?.let { a ->
            val ao = JSONObject().put("kind", a.kind)
            when (a.kind) {
                "photo", "file", "music" -> {
                    val data = attachments.base64(a)
                    if (data == null) { setStatus(m.chatId, m.id, MsgStatus.FAILED); return }
                    ao.put("name", a.name).put("mime", a.mime).put("data", data)
                }
                else -> ao.put("extra", a.extra.orEmpty())
            }
            o.put("att", ao)
        }
        val ok = signaling.send(o)
        if (ok) setStatus(m.chatId, m.id, MsgStatus.SENT, onlyFrom = MsgStatus.SENDING)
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

    fun markUnread(chat: String) = mutate { s -> s.copy(chats = s.chats.map { if (it.id == chat) it.copy(unread = maxOf(1, it.unread)) else it }) }

    fun sendTyping(peer: String) {
        val now = System.currentTimeMillis()
        if (peer == myId || !_state.value.settings.sendTyping || now - lastTypingSent < 2500) return
        lastTypingSent = now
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
        runCatching { file.delete() }
        _online.value = emptySet(); _typing.value = emptySet()
        _state.value = AppState(settings = Settings(serverUrl = BuildConfig.DEFAULT_SERVER))
    }
    fun setArchived(id: String, v: Boolean) = updateChat(id) { it.copy(archived = v, pinned = if (v) false else it.pinned) }

    // ---------------- статусы ----------------
    fun postStory(text: String, color: Int) {
        val me = myId ?: return
        val st = Story(UUID.randomUUID().toString(), me, text.trim(), color, System.currentTimeMillis())
        mutate { it.copy(stories = pruneStories(it.stories + st)) }
        signaling.send(JSONObject().put("type", "status").put("sid", st.sid).put("text", st.text).put("color", color))
    }

    // ---------------- звонки ----------------
    fun addCallLog(log: CallLog) = mutate { it.copy(calls = it.calls + log) }
    fun clearCallLog() = mutate { it.copy(calls = emptyList()) }
}
