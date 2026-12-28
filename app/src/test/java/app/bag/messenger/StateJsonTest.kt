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

    @Test fun pendingMessagesRemainPendingAfterRestart() {
        val s = AppState(messages = mapOf("a" to listOf(Message("1", "a", true, "t", 1L, MsgStatus.SENDING))), settings = settings)
        val back = appStateFromJson(JSONObject(s.toJson().toString()), "d")
        assertEquals(MsgStatus.SENDING, back.messages["a"]!!.single().status)
    }

    @Test fun historyAndOutboxAreNotSilentlyTruncated() {
        val messages = (1..601).map { Message("m$it", "a", true, "text", it.toLong(), MsgStatus.SENDING) }
        val calls = (1..220).map { CallLog("a", true, false, CallResult.DONE, it.toLong(), 1) }
        val ops = listOf(PendingOp("o1", "vote", "a", "m1", "{}"))
        val group = Chat("g-abc", members = listOf("a", "b"), groupOwner = "a", groupRevision = 3)
        val s = AppState(chats = listOf(group), messages = mapOf("a" to messages), calls = calls,
            settings = settings, pendingOps = ops, deliveredOps = setOf("d1"), departedGroups = setOf("g-old"))
        assertEquals(s, appStateFromJson(JSONObject(s.toJson().toString()), "d"))
    }

    @Test fun gardenThemeDefaultMigratesOnlyLegacyUncustomizedPalette() {
        assertEquals("garden", settings.palette)
        fun read(raw: String) = appStateFromJson(JSONObject(raw), "wss://default").settings
        assertEquals("garden", read("""{"settings":{"pal":"dynamic","theme":"SYSTEM","wall":"none","acc":"theme"}}""").palette)
        assertEquals("dynamic", read("""{"settings":{"pal":"dynamic","theme":"SYSTEM","gardenDefaultApplied":true}}""").palette)
        assertEquals("dynamic", read("""{"settings":{"pal":"dynamic","theme":"DARK"}}""").palette)
        assertEquals("glass", read("""{"settings":{"pal":"glass"}}""").palette)
        assertEquals("dynamic", read("""{"settings":{"pal":"dynamic","wall":"custom"}}""").palette)
        val custom = AppState(settings = settings.copy(palette = "dynamic"))
        assertEquals(custom, appStateFromJson(custom.toJson(), "d"))
    }

    @Test fun glassVisualSettingsSurviveRestartAndRejectUnknownModes() {
        val custom = AppState(settings = settings.copy(palette = "glass", glassQuality = "soft", glassTouchGlow = false))
        assertEquals(custom, appStateFromJson(custom.toJson(), "d"))
        val invalid = appStateFromJson(JSONObject("""{"settings":{"pal":"glass","gq":"invalid"}}"""), "d")
        assertEquals("realistic", invalid.settings.glassQuality)
        assertEquals(true, invalid.settings.glassTouchGlow)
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
        assertEquals("", normalizeServerUrl("http://192.168.1.5:8080"))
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
