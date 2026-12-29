package app.bag.messenger.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GlassCustomizationTest {
    @Test fun roundTripAndOldSettingsMigration() {
        val custom = GlassCustomization("#C0FFEE", 115, 140, 80, 30, 90, 70, true)
        val state = AppState(settings = Settings("wss://x.test", palette = "glass",
            glassQuality = "natural", glassTouchGlow = false, glassCustomization = custom))
        assertEquals(state, appStateFromJson(JSONObject(state.toJson().toString()), "wss://default"))
        val old = appStateFromJson(JSONObject("""{"settings":{"pal":"glass","gq":"natural","gtg":false}}"""), "wss://default")
        assertEquals(GlassCustomization(), old.settings.glassCustomization)
        assertEquals("natural", old.settings.glassQuality)
        assertFalse(old.settings.glassTouchGlow)
    }

    @Test fun malformedSavedValuesAreClampedAndColorsAreNormalized() {
        val custom = GlassCustomization.fromJson(JSONObject("""{"color":"javascript:bad","scale":-1000,"corners":9999,"transparency":999,"blur":-5,"depth":999,"highlight":-1}"""))
        assertEquals(GlassCustomization("theme", 85, 150, 100, 0, 100, 0, false), custom)
        assertEquals("#AABBCC", normalizeGlassColor("aabbcc"))
        assertEquals("#000000", normalizeGlassColor("#000000"))
        assertNull(normalizeGlassColor("#00ff00ff"))
        assertNull(normalizeGlassColor("<bad>"))
    }
}
