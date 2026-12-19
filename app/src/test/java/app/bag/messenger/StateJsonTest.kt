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
