package app.bag.messenger.data

import app.bag.messenger.i18n.tr

import org.json.JSONArray
import org.json.JSONObject

data class Profile(val name: String, val id: String, val bio: String, val token: String, val pub: String = "")

/** pub — открытый ключ собеседника (запоминается при первом знакомстве); keyChanged — сервер прислал другой ключ. */
data class Contact(
    val id: String,
    val name: String,
    val favorite: Boolean = false,
    val pub: String = "",
    val keyChanged: Boolean = false,
    val pendingPub: String = "",
)

enum class MsgStatus { SENDING, SENT, DELIVERED, FAILED }

/**
 * Вложение сообщения. kind: photo | file | music | voice | vnote | contact | poll.
 * Для photo/file/music файл лежит локально (path); для contact/poll данные в extra (JSON).
 */
data class Attachment(
    val kind: String,
    val name: String = "",
    val mime: String = "",
    val size: Long = 0,
    val path: String? = null,
    val extra: String? = null,
    /** SHA-256 manifest for an explicitly downloadable encrypted attachment. */
    val remoteSha256: String? = null,
)

data class AttachmentDownloadState(val loading: Boolean, val error: String? = null, val progress: Float? = null)

data class Message(
    val id: String,
    val chatId: String,
    val fromMe: Boolean,
    val text: String,
    val time: Long,
    val status: MsgStatus,
    val replyText: String? = null,
    val att: Attachment? = null,
    /** Реакции: id участника → эмодзи. */
    val reacts: Map<String, String> = emptyMap(),
    val edited: Boolean = false,
    /** В группе: id автора (для своих — пусто). */
    val from: String = "",
    val acceptedBy: Set<String> = emptySet(),
    val deliveredBy: Set<String> = emptySet(),
) {
    /** Короткая подпись для списка чатов и уведомлений. */
    fun preview(): String {
        if (parseBagLocation(text) != null) return tr("Геопозиция")
        // A provider reference is encrypted chat transport, not a visible URL or notification body.
        if (att == null && app.bag.messenger.ui.chat.KlipyReference.parse(text) != null) return "GIF"
        val a = att ?: return text
        return when (a.kind) {
            "photo" -> if (text.isBlank()) tr("Фото") else tr("Фото: ⟦1⟧", text)
            "file" -> tr("Файл: ⟦1⟧", a.name)
            "music" -> tr("Музыка: ⟦1⟧", a.name)
            "voice" -> tr("Голосовое сообщение")
            "vnote" -> tr("Видеосообщение")
            "contact" -> tr("Контакт")
            "event" -> tr("Событие: ") + runCatching { JSONObject(a.extra.orEmpty()).optString("t") }.getOrDefault("")
            "poll" -> tr("Опрос: ") + runCatching { JSONObject(a.extra.orEmpty()).optString("q") }.getOrDefault("")
            else -> text
        }
    }
}

data class Chat(
    val id: String,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false,
    /** Уведомления отключены до этого времени (мс); 0 — не отключены. */
    val muteUntil: Long = 0L,
    /** Уведомления приходят без звука. */
    val silent: Boolean = false,
    val unread: Int = 0,
    val lastTime: Long = 0L,
    /** Неотправленный черновик. */
    val draft: String = "",
    /** Закреплённое сообщение (id), общее для обоих участников. */
    val pinMsg: String = "",
    /** Группа: название и участники (включая меня). У обычного чата пусто. */
    val title: String = "",
    val members: List<String> = emptyList(),
    /** Пользовательская папка (id из AppState.folders); пусто — вне папок. */
    val folder: String = "",
    /** Группа: метки участников (id → короткая подпись, которую участник задал себе сам). */
    val tags: Map<String, String> = emptyMap(),
    /** Account that owns membership changes; blank for groups migrated from legacy clients. */
    val groupOwner: String = "",
    val groupRevision: Long = 0L,
) {
    val isGroup get() = members.isNotEmpty()
}

/** Сообщение, отложенное до указанного времени (хранится только на устройстве). */
data class Scheduled(val id: String, val chatId: String, val text: String, val at: Long)

/** Напоминание о сообщении (msgId может быть пустым): уведомление в указанное время. */
data class Reminder(val id: String, val chatId: String, val msgId: String, val text: String, val at: Long)

/** Пользовательская папка чатов. */
data class Folder(val id: String, val name: String)

/** Статус. Для репоста repostFrom — автор оригинала, repostTime — когда оригинал был опубликован. */
data class Story(
    val sid: String, val authorId: String, val text: String, val color: Int, val time: Long, val img: String? = null,
    val repostFrom: String? = null, val repostTime: Long = 0L,
)

/** Комментарий под статусом: виден автору статуса и всем, кто этот статус видит. */
data class StoryComment(val cid: String, val sid: String, val authorId: String, val from: String, val text: String, val time: Long)

/** Сводка по своему статусу: кто смотрел (id → время) и кто поставил реакцию (id → эмодзи). */
data class StoryStat(val views: Map<String, Long> = emptyMap(), val reacts: Map<String, String> = emptyMap())

enum class CallResult { MISSED, DECLINED, DONE, FAILED }

data class CallLog(
    val peerId: String,
    val incoming: Boolean,
    val video: Boolean,
    val result: CallResult,
    val time: Long,
    val durationSec: Int,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Settings(
    val serverUrl: String,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Цветовая тема: garden | dynamic | bag | glass | ocean | forest | sunset | rose | graphite. */
    val palette: String = "garden",
    val notifyMessages: Boolean = true,
    val notifyCalls: Boolean = true,
    val autoUpdate: Boolean = true,
    /** Разрешены ли звонки по WebRTC (исходящие и входящие). */
    val webrtcCalls: Boolean = true,
    val notifyPreview: Boolean = true,
    /** Silent, bounded preview of already downloaded visible chat videos. */
    val inlineVideoAutoplay: Boolean = true,
    /** Масштаб текста в чатах. */
    val textScale: Float = 1f,
    val sendTyping: Boolean = true,
    val sendReceipts: Boolean = true,
    val hideOnline: Boolean = false,
    /** Держать соединение в фоне (уведомление «BAG на связи»). */
    val keepAlive: Boolean = true,
    /** Скругление пузырей сообщений, dp. */
    val bubbleRadius: Int = 18,
    /** Обои чата: none | pattern | w_* | custom. */
    val wall: String = "none",
    /** Цвет акцента: "theme" (из темы) или #RRGGBB. */
    val accent: String = "theme",
    /** Список чатов: two — две строки, three — три. */
    val listStyle: String = "two",
    /** Смахивание влево в списке чатов: archive | pin | read. */
    val swipe: String = "archive",
    /** Автоматически включать ночную тему вечером и ночью (21:00–07:00). */
    val autoNight: Boolean = false,
    val dayTheme: String = "garden",
    val nightTheme: String = "iosnight",
    /** Показ экрана: качество 720 | 1080 | native, кадры/с, звук устройства. */
    val shareRes: String = "1080",
    val shareFps: Int = 30,
    val shareAudio: Boolean = true,
    /** Видеозвонок: отзеркаливание своего и чужого видео, разрешение, кадры/с, потолок битрейта (кбит/с), камера, приоритет. */
    val vidMirrorSelf: Boolean = false,
    val vidMirrorRemote: Boolean = false,
    val vidRes: String = "720",
    val vidFps: Int = 30,
    val vidMaxKbps: Int = 2500,
    val vidFacing: String = "front",
    val vidDegrade: String = "fps",
    val vidAdaptive: Boolean = true,
    val vidShowSelf: Boolean = true,
    val vidStartCam: Boolean = true,
    /** Звук в звонке: эхоподавление, шумоподавление и автоусиление (программные, WebRTC), встроенные в телефон шумо- и эхоподавление. */
    val callAec: Boolean = true,
    val callNs: Boolean = true,
    val callAgc: Boolean = true,
    val callHwNs: Boolean = false,
    val callHwAec: Boolean = true,
    /** Шифровать кадры звонка (между Android-устройствами BAG). */
    val callEnc: Boolean = true,
    /** Сообщать авторам, что я посмотрел их статус (в списке просмотров). */
    val storyViews: Boolean = true,
    val storyAudience: String = "public",
    /** Three user-selectable visual texture levels; hardware may fall back automatically. */
    val glassQuality: String = "realistic",
    val glassTouchGlow: Boolean = true,
    val glassCustomization: GlassCustomization = GlassCustomization(),
)

data class AppState(
    val profile: Profile? = null,
    val contacts: List<Contact> = emptyList(),
    val chats: List<Chat> = emptyList(),
    val messages: Map<String, List<Message>> = emptyMap(),
    val stories: List<Story> = emptyList(),
    val storyComments: List<StoryComment> = emptyList(),
    /** sid своего статуса → просмотры и реакции (приходят с сервера). */
    val storyStats: Map<String, StoryStat> = emptyMap(),
    /** sid чужого статуса → моя реакция. */
    val storyMyReact: Map<String, String> = emptyMap(),
    val storySeen: Set<String> = emptySet(),
    /** Авторы, чьи статусы скрыты из ленты. */
    val storyHidden: Set<String> = emptySet(),
    val calls: List<CallLog> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val scheduled: List<Scheduled> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    val settings: Settings,
    /** Durable operations waiting for the signaling server, keyed by a stable operation ID. */
    val pendingOps: List<PendingOp> = emptyList(),
    /** IDs of already persisted deliveries; retained to suppress operation replay. */
    val deliveredOps: Set<String> = emptySet(),
    /** Identity of the server this account is bound to. */
    val accountServer: String = "",
    /** Removed group IDs are retained, preventing stale delayed messages rejoining them. */
    val departedGroups: Set<String> = emptySet(),
    val deferredActions: List<DeferredAction> = emptyList(),
    val pendingAudienceUpdate: Boolean = false,
    val pendingContactsUpdate: Boolean = false,
)

data class DeferredAction(val chat: String, val who: String, val mid: String, val body: String)

data class PendingOp(val id: String, val type: String, val to: String, val targetId: String, val body: String)

// ---------- JSON (без внешних библиотек) ----------

private fun <T> JSONArray.mapObjects(f: (JSONObject) -> T): List<T> =
    List(length()) { f(getJSONObject(it)) }

fun AppState.toJson(): JSONObject = JSONObject().apply {
    put("profile", profile?.let {
        JSONObject().put("name", it.name).put("id", it.id).put("bio", it.bio).put("token", it.token).put("pub", it.pub)
    })
    put("contacts", JSONArray(contacts.map {
        JSONObject().put("id", it.id).put("name", it.name).put("fav", it.favorite).put("pub", it.pub)
            .put("kc", it.keyChanged).put("pp", it.pendingPub)
    }))
    put("chats", JSONArray(chats.map {
        JSONObject().put("id", it.id).put("pin", it.pinned).put("mute", it.muted)
            .put("arch", it.archived).put("unread", it.unread).put("t", it.lastTime)
            .put("mu", it.muteUntil).put("si", it.silent).put("dr", if (it.draft.isBlank()) null else it.draft).put("pm", if (it.pinMsg.isBlank()) null else it.pinMsg)
            .put("gt", if (it.title.isBlank()) null else it.title).put("gm", if (it.members.isEmpty()) null else JSONArray(it.members)).put("fo", if (it.folder.isBlank()) null else it.folder).put("tg", if (it.tags.isEmpty()) null else JSONObject(it.tags as Map<*, *>)).put("go", it.groupOwner).put("gr", it.groupRevision)
    }))
    put("messages", JSONObject().also { o ->
        messages.forEach { (chat, list) ->
            o.put(chat, JSONArray(list.map { m ->
                JSONObject().put("id", m.id).put("me", m.fromMe).put("text", m.text).put("t", m.time)
                    .put("st", m.status.name).put("re", m.replyText)
                    .put("rx", if (m.reacts.isEmpty()) null else JSONObject(m.reacts)).put("ed", if (m.edited) true else null).put("fr", if (m.from.isBlank()) null else m.from).put("ab", JSONArray(m.acceptedBy.toList())).put("db", JSONArray(m.deliveredBy.toList()))
                    .put("att", m.att?.let { a ->
                        JSONObject().put("k", a.kind).put("n", a.name).put("m", a.mime).put("s", a.size)
                            .put("p", a.path).put("x", a.extra).put("rh", a.remoteSha256)
                    })
            }))
        }
    })
    put("stories", JSONArray(stories.map {
        JSONObject().put("sid", it.sid).put("a", it.authorId).put("text", it.text).put("c", it.color).put("t", it.time)
            .apply { it.img?.let { i -> put("img", i) }; it.repostFrom?.let { f -> put("rf", f).put("rt", it.repostTime) } }
    }))
    put("scm", JSONArray(storyComments.map { JSONObject().put("c", it.cid).put("s", it.sid).put("a", it.authorId).put("f", it.from).put("x", it.text).put("t", it.time) }))
    put("sst", JSONObject().also { o -> storyStats.forEach { (sid, st) -> o.put(sid, JSONObject().put("v", JSONObject(st.views.mapValues { it.value })).put("r", JSONObject(st.reacts.mapValues { it.value }))) } })
    put("smr", JSONObject(storyMyReact.mapValues { it.value }))
    put("ssn", JSONArray(storySeen.toList()))
    put("shd", JSONArray(storyHidden.toList()))
    put("calls", JSONArray(calls.map {
        JSONObject().put("p", it.peerId).put("in", it.incoming).put("v", it.video)
            .put("r", it.result.name).put("t", it.time).put("d", it.durationSec)
    }))
    put("folders", JSONArray(folders.map { JSONObject().put("id", it.id).put("n", it.name) }))
    put("sch", JSONArray(scheduled.map { JSONObject().put("id", it.id).put("c", it.chatId).put("x", it.text).put("t", it.at) }))
    put("rem", JSONArray(reminders.map { JSONObject().put("id", it.id).put("c", it.chatId).put("m", it.msgId).put("x", it.text).put("t", it.at) }))
    put("pendingOps", JSONArray(pendingOps.map { JSONObject().put("id", it.id).put("type", it.type).put("to", it.to).put("targetId", it.targetId).put("body", it.body) }))
    put("deliveredOps", JSONArray(deliveredOps.toList()))
    put("deferredActions", JSONArray(deferredActions.map { JSONObject().put("chat", it.chat).put("who", it.who).put("mid", it.mid).put("body", it.body) }))
    put("accountServer", accountServer)
    put("pendingAudienceUpdate", pendingAudienceUpdate)
    put("pendingContactsUpdate", pendingContactsUpdate)
    put("departedGroups", JSONArray(departedGroups.toList()))
    put("settings", JSONObject().put("server", settings.serverUrl).put("theme", settings.theme.name).put("pal", settings.palette).put("gardenDefaultApplied", true)
        .put("nm", settings.notifyMessages).put("nc", settings.notifyCalls).put("au", settings.autoUpdate)
        .put("wr", settings.webrtcCalls).put("np", settings.notifyPreview).put("iva", settings.inlineVideoAutoplay).put("ts", settings.textScale.toDouble())
        .put("st", settings.sendTyping).put("sr", settings.sendReceipts).put("ho", settings.hideOnline).put("ka", settings.keepAlive)
        .put("br", settings.bubbleRadius).put("wall", settings.wall).put("acc", settings.accent).put("ls", settings.listStyle)
        .put("sw", settings.swipe).put("an", settings.autoNight).put("dt", settings.dayTheme).put("nt", settings.nightTheme)
        .put("sres", settings.shareRes).put("sfps", settings.shareFps).put("saud", settings.shareAudio)
        .put("vms", settings.vidMirrorSelf).put("vmr", settings.vidMirrorRemote).put("vres", settings.vidRes).put("vfps", settings.vidFps)
        .put("vkb", settings.vidMaxKbps).put("vfc", settings.vidFacing).put("vdg", settings.vidDegrade).put("vad", settings.vidAdaptive)
        .put("vss", settings.vidShowSelf).put("vsc", settings.vidStartCam)
        .put("cae", settings.callAec).put("cns", settings.callNs).put("cag", settings.callAgc)
        .put("chn", settings.callHwNs).put("cha", settings.callHwAec).put("cen", settings.callEnc).put("svw", settings.storyViews).put("sa", settings.storyAudience).put("gq", settings.glassQuality).put("gtg", settings.glassTouchGlow).put("gc", settings.glassCustomization.toJson()))
}

fun appStateFromJson(o: JSONObject, defaultServer: String): AppState {
    val s = o.optJSONObject("settings")
    // Migrate the previous uncustomized default once; preserve explicitly styled profiles
    // and subsequent user selections, including choosing the original system palette.
    val oldPalette = s?.optString("pal").orEmpty()
    val useNewDefault = oldPalette.isBlank() || (
        oldPalette == "dynamic" && s?.optBoolean("gardenDefaultApplied") != true &&
        s?.optString("theme", "SYSTEM") == "SYSTEM" &&
        s?.optString("wall", "none") == "none" && s?.optString("acc", "theme") == "theme"
    )
    val settings = Settings(
        serverUrl = s?.optString("server").orEmpty().ifBlank { defaultServer },
        theme = runCatching { ThemeMode.valueOf(s?.optString("theme").orEmpty()) }.getOrDefault(ThemeMode.SYSTEM),
        palette = if (useNewDefault) "garden" else oldPalette,
        notifyMessages = s?.optBoolean("nm", true) ?: true,
        notifyCalls = s?.optBoolean("nc", true) ?: true,
        autoUpdate = s?.optBoolean("au", true) ?: true,
        webrtcCalls = s?.optBoolean("wr", true) ?: true,
        notifyPreview = s?.optBoolean("np", true) ?: true,
        inlineVideoAutoplay = s?.optBoolean("iva", true) ?: true,
        textScale = (s?.optDouble("ts", 1.0) ?: 1.0).toFloat().coerceIn(0.8f, 1.4f),
        sendTyping = s?.optBoolean("st", true) ?: true,
        sendReceipts = s?.optBoolean("sr", true) ?: true,
        hideOnline = s?.optBoolean("ho", false) ?: false,
        keepAlive = s?.optBoolean("ka", true) ?: true,
        bubbleRadius = (s?.optInt("br", 18) ?: 18).coerceIn(4, 28),
        wall = s?.optString("wall").orEmpty().ifBlank { "none" },
        accent = s?.optString("acc").orEmpty().ifBlank { "theme" },
        listStyle = s?.optString("ls").orEmpty().ifBlank { "two" },
        swipe = s?.optString("sw").orEmpty().ifBlank { "archive" },
        autoNight = s?.optBoolean("an", false) ?: false,
        dayTheme = s?.optString("dt").orEmpty().ifBlank { "garden" },
        nightTheme = s?.optString("nt").orEmpty().ifBlank { "iosnight" },
        shareRes = s?.optString("sres").orEmpty().ifBlank { "1080" },
        shareFps = (s?.optInt("sfps", 30) ?: 30).coerceIn(5, 60),
        shareAudio = s?.optBoolean("saud", true) ?: true,
        vidMirrorSelf = s?.optBoolean("vms", false) ?: false,
        vidMirrorRemote = s?.optBoolean("vmr", false) ?: false,
        vidRes = s?.optString("vres").orEmpty().ifBlank { "720" },
        vidFps = (s?.optInt("vfps", 30) ?: 30).coerceIn(10, 60),
        vidMaxKbps = (s?.optInt("vkb", 2500) ?: 2500).coerceIn(300, 8000),
        vidFacing = s?.optString("vfc").orEmpty().ifBlank { "front" },
        vidDegrade = s?.optString("vdg").orEmpty().ifBlank { "fps" },
        vidAdaptive = s?.optBoolean("vad", true) ?: true,
        vidShowSelf = s?.optBoolean("vss", true) ?: true,
        vidStartCam = s?.optBoolean("vsc", true) ?: true,
        callAec = s?.optBoolean("cae", true) ?: true,
        callNs = s?.optBoolean("cns", true) ?: true,
        callAgc = s?.optBoolean("cag", true) ?: true,
        callHwNs = s?.optBoolean("chn", false) ?: false,
        callHwAec = s?.optBoolean("cha", true) ?: true,
        callEnc = s?.optBoolean("cen", true) ?: true,
        storyViews = s?.optBoolean("svw", true) ?: true,
        storyAudience = s?.optString("sa", "public")?.takeIf { it in setOf("public", "contacts") } ?: "public",
        glassQuality = s?.optString("gq", "realistic")?.takeIf { it in setOf("realistic", "natural", "soft") } ?: "realistic",
        glassTouchGlow = s?.optBoolean("gtg", true) ?: true,
        glassCustomization = GlassCustomization.fromJson(s?.optJSONObject("gc")),
    )
    val msgs = o.optJSONObject("messages")?.let { mo ->
        mo.keys().asSequence().associateWith { chat ->
            mo.getJSONArray(chat).mapObjects { m ->
                Message(
                    id = m.getString("id"), chatId = chat, fromMe = m.getBoolean("me"),
                    text = m.getString("text"), time = m.getLong("t"),
                    status = runCatching { MsgStatus.valueOf(m.getString("st")) }.getOrDefault(MsgStatus.SENT),
                    replyText = if (m.isNull("re")) null else m.getString("re"),
                    reacts = m.optJSONObject("rx")?.let { r -> r.keys().asSequence().associateWith { r.optString(it) } }.orEmpty(),
                    edited = m.optBoolean("ed", false), from = m.optString("fr"),
                    acceptedBy = m.optJSONArray("ab")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
                    deliveredBy = m.optJSONArray("db")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
                    att = m.optJSONObject("att")?.let { a ->
                        Attachment(
                            a.optString("k"), a.optString("n"), a.optString("m"), a.optLong("s"),
                            if (a.isNull("p")) null else a.optString("p"), if (a.isNull("x")) null else a.optString("x"),
                            a.optString("rh").takeIf { it.matches(Regex("[0-9a-f]{64}")) },
                        )
                    },
                )
            }
        }
    } ?: emptyMap()
    return AppState(
        profile = o.optJSONObject("profile")?.let {
            Profile(it.getString("name"), it.getString("id"), it.optString("bio"), it.getString("token"), it.optString("pub"))
        },
        contacts = o.optJSONArray("contacts")?.mapObjects { Contact(it.getString("id"), it.getString("name"), it.optBoolean("fav"), it.optString("pub"), it.optBoolean("kc"), it.optString("pp")) }.orEmpty(),
        chats = o.optJSONArray("chats")?.mapObjects {
            Chat(it.getString("id"), it.optBoolean("pin"), it.optBoolean("mute"), it.optBoolean("arch"), it.optLong("mu"), it.optBoolean("si"), it.optInt("unread"), it.optLong("t"), it.optString("dr"), it.optString("pm"),
                it.optString("gt"), it.optJSONArray("gm")?.let { a -> (0 until a.length()).map { i -> a.getString(i) } }.orEmpty(), it.optString("fo"), it.optJSONObject("tg")?.let { o -> o.keys().asSequence().associateWith { k -> o.optString(k) } }.orEmpty(), it.optString("go"), it.optLong("gr"))
        }.orEmpty(),
        messages = msgs,
        stories = o.optJSONArray("stories")?.mapObjects {
            Story(it.getString("sid"), it.getString("a"), it.getString("text"), it.optInt("c"), it.getLong("t"), it.optString("img").ifBlank { null },
                it.optString("rf").ifBlank { null }, it.optLong("rt"))
        }.orEmpty(),
        storyComments = o.optJSONArray("scm")?.mapObjects { StoryComment(it.getString("c"), it.getString("s"), it.getString("a"), it.getString("f"), it.getString("x"), it.getLong("t")) }.orEmpty(),
        storyStats = o.optJSONObject("sst")?.let { so ->
            so.keys().asSequence().associateWith { sid ->
                val e = so.getJSONObject(sid)
                StoryStat(
                    e.optJSONObject("v")?.let { v -> v.keys().asSequence().associateWith { k -> v.optLong(k) } }.orEmpty(),
                    e.optJSONObject("r")?.let { r -> r.keys().asSequence().associateWith { k -> r.optString(k) } }.orEmpty(),
                )
            }
        }.orEmpty(),
        storyMyReact = o.optJSONObject("smr")?.let { r -> r.keys().asSequence().associateWith { k -> r.optString(k) } }.orEmpty(),
        storySeen = o.optJSONArray("ssn")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
        storyHidden = o.optJSONArray("shd")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
        calls = o.optJSONArray("calls")?.mapObjects {
            CallLog(it.getString("p"), it.getBoolean("in"), it.getBoolean("v"),
                runCatching { CallResult.valueOf(it.getString("r")) }.getOrDefault(CallResult.DONE), it.getLong("t"), it.optInt("d"))
        }.orEmpty(),
        folders = o.optJSONArray("folders")?.mapObjects { Folder(it.getString("id"), it.getString("n")) }.orEmpty(),
        scheduled = o.optJSONArray("sch")?.mapObjects { Scheduled(it.getString("id"), it.getString("c"), it.getString("x"), it.getLong("t")) }.orEmpty(),
        reminders = o.optJSONArray("rem")?.mapObjects { Reminder(it.getString("id"), it.getString("c"), it.optString("m"), it.getString("x"), it.getLong("t")) }.orEmpty(),
        settings = settings,
        pendingOps = o.optJSONArray("pendingOps")?.mapObjects { PendingOp(it.getString("id"), it.getString("type"), it.getString("to"), it.getString("targetId"), it.getString("body")) }.orEmpty(),
        deferredActions = o.optJSONArray("deferredActions")?.mapObjects { DeferredAction(it.getString("chat"), it.getString("who"), it.getString("mid"), it.getString("body")) }.orEmpty(),
        deliveredOps = o.optJSONArray("deliveredOps")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
        accountServer = o.optString("accountServer", settings.serverUrl),
        pendingAudienceUpdate = o.optBoolean("pendingAudienceUpdate"),
        pendingContactsUpdate = o.optBoolean("pendingContactsUpdate"),
        departedGroups = o.optJSONArray("departedGroups")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
    )
}

/** Пометка пересланного сообщения хранится в тексте ответа, поэтому её видят и другие клиенты (Windows). */
const val FWD_MARK = "↪ Переслано"

val Message.forwarded: Boolean get() = replyText?.startsWith(FWD_MARK) == true

/** От кого переслано, если это известно («↪ Переслано от Имя»). */
val Message.fwdFrom: String?
    get() = replyText?.takeIf { it.startsWith("$FWD_MARK от ") }?.removePrefix("$FWD_MARK от ")?.trim()?.ifBlank { null }
