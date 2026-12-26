package app.bag.messenger.call

import app.bag.messenger.data.AppState
import app.bag.messenger.data.Settings
import app.bag.messenger.data.appStateFromJson
import app.bag.messenger.data.toJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSettingsTest {
    private val base = Settings(serverUrl = "wss://x.test")
    private fun kv(c: org.webrtc.MediaConstraints) = c.mandatory.associate { it.key to it.value }

    @Test fun constraintsFollowSettings() {
        val on = kv(voiceConstraints(base))
        assertEquals("true", on["googEchoCancellation"]); assertEquals("true", on["googNoiseSuppression"])
        assertEquals("true", on["googAutoGainControl"]); assertEquals("true", on["googHighpassFilter"])
        val off = kv(voiceConstraints(base.copy(callAec = false, callNs = false, callAgc = false)))
        assertEquals("false", off["googEchoCancellation"]); assertEquals("false", off["googNoiseSuppression"]); assertEquals("false", off["googAutoGainControl"])
    }

    @Test fun deviceAudioModeKeepsOnlyEchoCancellation() {
        val m = kv(voiceConstraints(base, voice = false))
        assertEquals("true", m["googEchoCancellation"])
        assertEquals("false", m["googNoiseSuppression"]); assertEquals("false", m["googAutoGainControl"]); assertEquals("false", m["googHighpassFilter"])
    }

    @Test fun audioSettingsSurviveSaveAndOldFilesGetDefaults() {
        val st = AppState(settings = base.copy(callAec = false, callNs = false, callAgc = false, callHwNs = true, callHwAec = false))
        val json = JSONObject(st.toJson().toString())
        assertEquals(st, appStateFromJson(json, "wss://default"))
        val old = JSONObject(st.toJson().toString())
        listOf("cae", "cns", "cag", "chn", "cha").forEach { old.getJSONObject("settings").remove(it) }
        val s = appStateFromJson(old, "wss://default").settings
        assertEquals(true, s.callAec); assertEquals(true, s.callNs); assertEquals(true, s.callAgc)
        assertEquals(false, s.callHwNs); assertEquals(true, s.callHwAec)
    }
}
