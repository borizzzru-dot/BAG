package app.bag.messenger.ui.theme

import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassProfileTest {
    private fun profile(key: String, sdk: Int = 35, hw: Boolean = true, low: Boolean = false, save: Boolean = false) =
        resolveGlassProfile(key, sdk, hw, low, save)

    @Test fun supportsRealRefractionOnlyFromApi33() {
        assertEquals(GlassRenderMode.FROSTED, profile("realistic", 26).mode)
        assertEquals(GlassRenderMode.FROSTED, profile("realistic", 30).mode)
        val p31 = profile("realistic", 31)
        assertEquals(GlassRenderMode.BLUR, p31.mode)
        assertEquals(0f, p31.lensAmountDp, 0f)
        assertFalse(p31.dispersion)
        assertEquals(GlassRenderMode.BLUR, profile("natural", 32).mode)
        val p33 = profile("realistic", 33)
        assertEquals(GlassRenderMode.REFRACTION, p33.mode)
        assertTrue(p33.lensAmountDp > 0)
        assertTrue(p33.dispersion)
        assertEquals(GlassRenderMode.REFRACTION, profile("natural", 35).mode)
    }

    @Test fun lowPowerAndOldGpuFallbackNeverRequestEffects() {
        for (p in listOf(profile("realistic", hw = false), profile("natural", low = true),
            profile("realistic", save = true), profile("soft"), profile("realistic", 28))) {
            assertEquals(GlassQuality.SOFT, p.quality)
            assertEquals(GlassRenderMode.FROSTED, p.mode)
            assertEquals(0f, p.blurDp, 0f)
            assertEquals(0f, p.lensAmountDp, 0f)
            assertFalse(p.dispersion)
        }
    }

    @Test fun qualityModesAndSurfaceOpacityAreMeaningfullyDifferent() {
        val r = profile("realistic"); val n = profile("natural"); val s = profile("soft")
        assertTrue(r.lensAmountDp > n.lensAmountDp)
        assertTrue(n.blurDp > r.blurDp)
        assertTrue(r.darkAlpha < n.darkAlpha && n.darkAlpha < s.darkAlpha)
        assertTrue(r.lightAlpha < n.lightAlpha && n.lightAlpha < s.lightAlpha)
        assertTrue(r.darkAlpha < 0.65f && r.lightAlpha < 0.70f)
        for (p in listOf(r, n, s)) for (dark in listOf(true, false)) {
            assertTrue(p.surfaceAlpha(dark, GlassSurface.CHROME) < p.surfaceAlpha(dark, GlassSurface.CARD))
            assertTrue(p.surfaceAlpha(dark, GlassSurface.CARD) < p.surfaceAlpha(dark, GlassSurface.MESSAGE))
            assertTrue(p.surfaceAlpha(dark, GlassSurface.MESSAGE) < 1f)
        }
        assertEquals(GlassQuality.REALISTIC, profile("unknown").quality)
    }

    @Test fun destinationCardsRevealAmbientWhileMessagesRetainContrast() {
        val realistic = profile("realistic")
        assertTrue(realistic.surfaceAlpha(false, GlassSurface.CARD) <= .30f)
        assertTrue(realistic.surfaceAlpha(true, GlassSurface.CARD) <= .51f)
        val natural = profile("natural")
        assertTrue(natural.surfaceAlpha(false, GlassSurface.CARD) <= .58f)
        assertTrue(natural.surfaceAlpha(true, GlassSurface.CARD) <= .66f)
        assertEquals(.22f, realistic.surfaceAlpha(false, GlassSurface.CHROME), 0f)
        assertEquals(.47f, realistic.surfaceAlpha(true, GlassSurface.CHROME), 0f)
        assertEquals(.89f, realistic.surfaceAlpha(false, GlassSurface.MESSAGE), 0f)
        assertEquals(.86f, realistic.surfaceAlpha(true, GlassSurface.MESSAGE), 0f)
    }

    private fun rgb(c: Long) = DoubleArray(3) { i -> ((c shr (16 - i * 8)) and 0xFF).toDouble() / 255 }
    private fun blend(back: DoubleArray, front: DoubleArray, alpha: Double) =
        DoubleArray(3) { i -> (1 - alpha) * back[i] + alpha * front[i] }
    private fun lum(c: DoubleArray) = c.map {
        if (it < 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4)
    }.zip(listOf(.2126, .7152, .0722)).sumOf { (x, w) -> x * w }
    private fun contrast(a: DoubleArray, b: DoubleArray): Double {
        val x = lum(a); val y = lum(b)
        return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
    }

    /**
     * Bound the neutral/colored ambient field using each actual gradient's maximum
     * opacity independently, including a fully white/black custom accent. This is
     * more conservative than inspecting a handful of screen coordinates.
     */
    private fun adverseAmbient(dark: Boolean): DoubleArray {
        fun extremum(a: Double, b: Double): Double = if (dark) maxOf(a, b) else minOf(a, b)
        fun extremum(a: DoubleArray, b: DoubleArray) = DoubleArray(3) { i -> extremum(a[i], b[i]) }
        val base = if (dark) listOf(0x08111EL, 0x192C40L, 0x10182AL, 0x0A1D28L)
            else listOf(0xE8F5FCL, 0xDFEBF9L, 0xF6F3FEL, 0xE5F4F3L)
        var bg = base.map(::rgb).reduce(::extremum)
        val adverseAccent = rgb(if (dark) 0xFFFFFFL else 0L)
        val blue = blend(adverseAccent, rgb(if (dark) 0x448BD2L else 0x94BCF3L), .74)
        val colors = listOf(
            blue to if (dark) .50 else .52,
            rgb(if (dark) 0x287C91L else 0xA3E0DBL) to if (dark) .48 else .70,
            rgb(if (dark) 0x75619BL else 0xC8BFF0L) to if (dark) .43 else .56,
            rgb(if (dark) 0x206C75L else 0xAFE6E8L) to if (dark) .47 else .66,
            rgb(0xFFFFFFL) to if (dark) .05 else .33,
            rgb(if (dark) 0x102B44L else 0x4D85B8L) to .10,
            rgb(if (dark) 0x102B44L else 0x4D85B8L) to .10,
            rgb(if (dark) 0xC6E0FEL else 0xFFFFFFL) to if (dark) .06 else .18,
            rgb(if (dark) 0xC6E0FEL else 0xFFFFFFL) to if (dark) .06 else .18,
        )
        for ((c, alpha) in colors) bg = extremum(bg, blend(bg, c, alpha))
        return bg
    }

    private fun adverseGlass(p: GlassProfile, dark: Boolean, surface: GlassSurface): DoubleArray {
        val worst = rgb(if (dark) 0xFFFFFFL else 0L)
        val palette = if (surface == GlassSurface.MESSAGE) worst else adverseAmbient(dark)
        val neutral = rgb(if (dark) GlassDarkFrost else GlassLightFrost)
        val tint = if (surface == GlassSurface.MESSAGE) .07 else .035
        var bg = blend(palette, blend(neutral, worst, tint), p.surfaceAlpha(dark, surface).toDouble())
        if (dark) {
            // Broad highlight, coloured reflection and pressed glow: bound them
            // by white at maximum opacity. The pale rim is limited to the edge, away from text.
            for (alpha in listOf(.025, .025, .06)) bg = blend(bg, worst, alpha)
        } else {
            // Exclude the bright specular highlight (which only helps dark text).
            bg = blend(bg, blend(worst, rgb(0xB8E7FEL), .35), .055)
            bg = blend(bg, blend(worst, rgb(0xFFFFFFL), .5), .08)
        }
        return bg
    }

    @Test fun selectedDockTextRemainsReadableOverClearChrome() {
        for (p in listOf(profile("realistic"), profile("natural"), profile("soft"))) {
            for (dark in listOf(false, true)) {
                val bg = adverseGlass(p, dark, GlassSurface.CHROME)
                val selected = blend(bg, rgb(if (dark) 0xFFFFFFL else 0L), if (dark) .07 else .12)
                val fg = rgb(if (dark) GlassDarkText else GlassLightText)
                assertTrue("Selected dock ${p.quality}, dark=$dark contrast=${contrast(fg, selected)}", contrast(fg, selected) >= 4.5)
            }
        }
    }

    @Test fun readableEvenWithPressedGlintAndWorstAmbientOrCustomWallpaper() {
        for (p in listOf(profile("realistic"), profile("natural"), profile("soft"))) {
            for (dark in listOf(false, true)) {
                for (surface in GlassSurface.entries) {
                    val bg = adverseGlass(p, dark, surface)
                    for (fg in listOf(
                        rgb(if (dark) GlassDarkText else GlassLightText),
                        rgb(if (dark) GlassDarkMuted else GlassLightMuted),
                    )) {
                        val ratio = contrast(fg, bg)
                        assertTrue("${p.quality}, dark=$dark, $surface contrast=$ratio", ratio >= 4.5)
                    }
                }
            }
        }
    }

    @Test fun allCustomizationExtremesKeepContrastAndFallbacks() {
        for (key in listOf("realistic", "natural", "soft")) {
            for (sdk in listOf(26, 32, 35)) {
                for (transparency in listOf(0, 20, 50, 80, 100)) {
                    for (highlight in listOf(0, 50, 100)) {
                        val custom = app.bag.messenger.data.GlassCustomization(
                            color = "#FFFFFF", transparency = transparency, highlight = highlight, blur = 100, depth = 100,
                        )
                        val p = resolveGlassProfile(key, sdk, true, false, false, custom)
                        for (dark in listOf(true, false)) {
                            for (surface in GlassSurface.entries) {
                                val bg = adverseGlass(p, dark, surface)
                                for (fg in listOf(rgb(if (dark) GlassDarkText else GlassLightText),
                                    rgb(if (dark) GlassDarkMuted else GlassLightMuted))) {
                                    assertTrue("$key sdk=$sdk t=$transparency $surface dark=$dark ratio=${contrast(fg,bg)}",
                                        contrast(fg, bg) >= 4.5)
                                }
                            }
                            val base = adverseGlass(p, dark, GlassSurface.CHROME)
                            val selected = blend(base, rgb(if (dark) 0xFFFFFFL else 0L), if (dark) .07 else .12)
                            assertTrue(contrast(rgb(if (dark) GlassDarkText else GlassLightText), selected) >= 4.5)
                        }
                        if (sdk < 31 || key == "soft") {
                            assertEquals(GlassRenderMode.FROSTED, p.mode)
                            assertEquals(0f, p.blurDp, 0f)
                            assertEquals(0f, p.lensAmountDp, 0f)
                        }
                    }
                }
            }
        }
    }

    @Test fun customizationHasMeaningfulMonotonicControlsAndSafeReset() {
        fun p(t: Int, b: Int, d: Int, h: Int) =
            resolveGlassProfile("realistic", 35, true, false, false,
                app.bag.messenger.data.GlassCustomization(transparency = t, blur = b, depth = d, highlight = h))
        val opaque = p(0, 0, 0, 0)
        val normal = p(50, 50, 50, 100)
        val clear = p(100, 100, 100, 100)
        assertEquals(profile("realistic"), normal)
        assertTrue(opaque.darkAlpha > normal.darkAlpha && normal.darkAlpha > clear.darkAlpha)
        assertTrue(opaque.lightCardAlpha > normal.lightCardAlpha && normal.lightCardAlpha > clear.lightCardAlpha)
        assertTrue(opaque.blurDp < normal.blurDp && normal.blurDp < clear.blurDp)
        assertTrue(opaque.lensAmountDp < normal.lensAmountDp && normal.lensAmountDp < clear.lensAmountDp)
        assertTrue(opaque.highlightScale < normal.highlightScale)
        val a = resolveGlassProfile("realistic", 35, true, false, false,
            app.bag.messenger.data.GlassCustomization(readable = true))
        val b = resolveGlassProfile("realistic", 35, true, false, false, systemHighContrast = true)
        assertEquals(a, b)
        assertEquals(GlassRenderMode.FROSTED, a.mode)
        assertTrue(a.darkAlpha >= .95f && a.lightAlpha >= .95f)
        assertTrue(a.blurDp == 0f && a.lensAmountDp == 0f)
        assertEquals(48f, scaledGlassHeight(48f, 85), 0f)
        assertEquals(51f, scaledGlassHeight(60f, 85), 0f)
        assertEquals(72f, scaledGlassHeight(60f, 120), 0f)
    }
}
