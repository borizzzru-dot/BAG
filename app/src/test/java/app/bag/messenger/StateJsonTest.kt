package app.bag.messenger

import app.bag.messenger.data.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StateJsonTest {
    private val settings = Settings(serverUrl = "wss://x.test")

    @Test fun roundTripKeepsEverything() {
        val msg = Message("m1", "bob_user", true, "привет", 1000L, MsgStatus.DELIVERED, "цитата")
        val s = AppState(
            profile = Profile("Аня", "anya_1", "bio", "tok"),
            contacts = listOf(Contact("bob_user", "Боб", true)),
            chats = listOf(Chat("bob_user", pinned = true, unread = 2, lastTime = 1000L)),
            messages = mapOf("bob_user" to listOf(msg)),
            stories = listOf(Story("s1", "bob_user", "текст", 2, 5L)),
            calls = listOf(CallLog("bob_user", true, true, CallResult.MISSED, 7L, 0)),
            settings = settings.copy(theme = ThemeMode.DARK, notifyCalls = false),
        )
        val back = appStateFromJson(JSONObject(s.toJson().toString()), "wss://default")
        assertEquals(s, back)
    }

    @Test fun attachmentsAndMuteSurviveRoundTrip() {
        val poll = Attachment("poll", extra = """{"q":"Идём?","opts":["да","нет"],"votes":{"a":0}}""")
        val photo = Attachment("photo", "photo.jpg", "image/jpeg", 1234L, "/data/att/x.jpg")
        val s = AppState(
            chats = listOf(Chat("a", muteUntil = 99L, silent = true)),
            messages = mapOf("a" to listOf(
                Message("1", "a", false, "", 1L, MsgStatus.DELIVERED, att = poll),
                Message("2", "a", true, "подпись", 2L, MsgStatus.SENT, att = photo),
            )),
            settings = settings.copy(webrtcCalls = false, hideOnline = true, textScale = 1.2f, keepAlive = false),
        )
        val back = appStateFromJson(JSONObject(s.toJson().toString()), "d")
        assertEquals(s, back)
        assertEquals("Опрос: Идём?", back.messages["a"]!![0].preview())
        assertEquals("Фото: подпись", back.messages["a"]!![1].preview())
    }

    @Test fun sendingMessagesBecomeFailedAfterRestart() {
        val s = AppState(messages = mapOf("a" to listOf(Message("1", "a", true, "t", 1L, MsgStatus.SENDING))), settings = settings)
        val back = appStateFromJson(JSONObject(s.toJson().toString()), "d")
        assertEquals(MsgStatus.FAILED, back.messages["a"]!!.single().status)
    }

    @Test fun emptyStateUsesDefaultServer() {
        val back = appStateFromJson(JSONObject("{}"), "wss://default")
        assertNull(back.profile)
        assertEquals("wss://default", back.settings.serverUrl)
    }
}

class ServerUrlTest {
    @Test fun normalizes() {
        assertEquals("wss://bag.onrender.com", normalizeServerUrl(" bag.onrender.com "))
        assertEquals("wss://bag.onrender.com", normalizeServerUrl("https://bag.onrender.com/"))
        assertEquals("ws://192.168.1.5:8080", normalizeServerUrl("http://192.168.1.5:8080"))
        assertEquals("wss://x.test", normalizeServerUrl("wss://x.test"))
        assertEquals("", normalizeServerUrl("  "))
    }
}

class UpdaterVersionTest {
    @Test fun compares() {
        val n = app.bag.messenger.net.Updater.Companion::isNewer
        org.junit.Assert.assertTrue(n("v0.2.0", "0.1.2"))
        org.junit.Assert.assertTrue(n("v0.10.0", "0.9.9"))
        org.junit.Assert.assertTrue(!n("v0.2.0", "0.2.0"))
        org.junit.Assert.assertTrue(!n("v0.1.9", "0.2.0"))
    }
}
