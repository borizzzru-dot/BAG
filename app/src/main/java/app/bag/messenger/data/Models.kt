package app.bag.messenger.data

import org.json.JSONArray
import org.json.JSONObject

data class Profile(val name: String, val id: String, val bio: String, val token: String)

data class Contact(val id: String, val name: String, val favorite: Boolean = false)

enum class MsgStatus { SENDING, SENT, DELIVERED, FAILED }

data class Message(
    val id: String,
    val chatId: String,
    val fromMe: Boolean,
    val text: String,
    val time: Long,
    val status: MsgStatus,
    val replyText: String? = null,
)

data class Chat(
    val id: String,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false,
    val unread: Int = 0,
    val lastTime: Long = 0L,
)

data class Story(val sid: String, val authorId: String, val text: String, val color: Int, val time: Long)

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
    val notifyMessages: Boolean = true,
    val notifyCalls: Boolean = true,
    val autoUpdate: Boolean = true,
)

data class AppState(
    val profile: Profile? = null,
    val contacts: List<Contact> = emptyList(),
    val chats: List<Chat> = emptyList(),
    val messages: Map<String, List<Message>> = emptyMap(),
    val stories: List<Story> = emptyList(),
    val calls: List<CallLog> = emptyList(),
    val settings: Settings,
)

// ---------- JSON (без внешних библиотек) ----------

private fun <T> JSONArray.mapObjects(f: (JSONObject) -> T): List<T> =
    List(length()) { f(getJSONObject(it)) }

fun AppState.toJson(): JSONObject = JSONObject().apply {
    put("profile", profile?.let {
        JSONObject().put("name", it.name).put("id", it.id).put("bio", it.bio).put("token", it.token)
    })
    put("contacts", JSONArray(contacts.map {
        JSONObject().put("id", it.id).put("name", it.name).put("fav", it.favorite)
    }))
    put("chats", JSONArray(chats.map {
        JSONObject().put("id", it.id).put("pin", it.pinned).put("mute", it.muted)
            .put("arch", it.archived).put("unread", it.unread).put("t", it.lastTime)
    }))
    put("messages", JSONObject().also { o ->
        messages.forEach { (chat, list) ->
            o.put(chat, JSONArray(list.takeLast(500).map { m ->
                JSONObject().put("id", m.id).put("me", m.fromMe).put("text", m.text).put("t", m.time)
                    .put("st", m.status.name).put("re", m.replyText)
            }))
        }
    })
    put("stories", JSONArray(stories.map {
        JSONObject().put("sid", it.sid).put("a", it.authorId).put("text", it.text).put("c", it.color).put("t", it.time)
    }))
    put("calls", JSONArray(calls.takeLast(200).map {
        JSONObject().put("p", it.peerId).put("in", it.incoming).put("v", it.video)
            .put("r", it.result.name).put("t", it.time).put("d", it.durationSec)
    }))
    put("settings", JSONObject().put("server", settings.serverUrl).put("theme", settings.theme.name)
        .put("nm", settings.notifyMessages).put("nc", settings.notifyCalls).put("au", settings.autoUpdate))
}

fun appStateFromJson(o: JSONObject, defaultServer: String): AppState {
    val s = o.optJSONObject("settings")
    val settings = Settings(
        serverUrl = s?.optString("server").orEmpty().ifBlank { defaultServer },
        theme = runCatching { ThemeMode.valueOf(s?.optString("theme").orEmpty()) }.getOrDefault(ThemeMode.SYSTEM),
        notifyMessages = s?.optBoolean("nm", true) ?: true,
        notifyCalls = s?.optBoolean("nc", true) ?: true,
        autoUpdate = s?.optBoolean("au", true) ?: true,
    )
    val msgs = o.optJSONObject("messages")?.let { mo ->
        mo.keys().asSequence().associateWith { chat ->
            mo.getJSONArray(chat).mapObjects { m ->
                Message(
                    id = m.getString("id"), chatId = chat, fromMe = m.getBoolean("me"),
                    text = m.getString("text"), time = m.getLong("t"),
                    status = runCatching { MsgStatus.valueOf(m.getString("st")) }.getOrDefault(MsgStatus.SENT)
                        .let { if (it == MsgStatus.SENDING) MsgStatus.FAILED else it },
                    replyText = if (m.isNull("re")) null else m.getString("re"),
                )
            }
        }
    } ?: emptyMap()
    return AppState(
        profile = o.optJSONObject("profile")?.let {
            Profile(it.getString("name"), it.getString("id"), it.optString("bio"), it.getString("token"))
        },
        contacts = o.optJSONArray("contacts")?.mapObjects { Contact(it.getString("id"), it.getString("name"), it.optBoolean("fav")) }.orEmpty(),
        chats = o.optJSONArray("chats")?.mapObjects {
            Chat(it.getString("id"), it.optBoolean("pin"), it.optBoolean("mute"), it.optBoolean("arch"), it.optInt("unread"), it.optLong("t"))
        }.orEmpty(),
        messages = msgs,
        stories = o.optJSONArray("stories")?.mapObjects { Story(it.getString("sid"), it.getString("a"), it.getString("text"), it.optInt("c"), it.getLong("t")) }.orEmpty(),
        calls = o.optJSONArray("calls")?.mapObjects {
            CallLog(it.getString("p"), it.getBoolean("in"), it.getBoolean("v"),
                runCatching { CallResult.valueOf(it.getString("r")) }.getOrDefault(CallResult.DONE), it.getLong("t"), it.optInt("d"))
        }.orEmpty(),
        settings = settings,
    )
}
