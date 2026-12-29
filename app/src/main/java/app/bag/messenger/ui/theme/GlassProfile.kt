package app.bag.messenger.ui.theme

import app.bag.messenger.data.GlassCustomization

/** A stable setting token, independent of Android API or device performance. */
enum class GlassQuality(val key: String) {
    REALISTIC("realistic"), NATURAL("natural"), SOFT("soft");

    companion object {
        fun fromKey(key: String): GlassQuality = entries.firstOrNull { it.key == key } ?: REALISTIC
    }
}

enum class GlassRenderMode { REFRACTION, BLUR, FROSTED }
internal enum class GlassSurface { CHROME, CARD, MESSAGE }

/** One shared quality profile for the whole screen; it never creates a per-message blur. */
data class GlassProfile(
    val quality: GlassQuality,
    val mode: GlassRenderMode,
    val blurDp: Float,
    val lensHeightDp: Float,
    val lensAmountDp: Float,
    val dispersion: Boolean,
    val darkAlpha: Float,
    val lightAlpha: Float,
    val darkCardAlpha: Float,
    val lightCardAlpha: Float,
    val darkMessageAlpha: Float,
    val lightMessageAlpha: Float,
    val highlightScale: Float = 1f,
) {
    internal fun surfaceAlpha(dark: Boolean, surface: GlassSurface): Float =
        when (surface) {
            GlassSurface.CHROME -> if (dark) darkAlpha else lightAlpha
            GlassSurface.CARD -> if (dark) darkCardAlpha else lightCardAlpha
            GlassSurface.MESSAGE -> if (dark) darkMessageAlpha else lightMessageAlpha
        }
}

/**
 * RuntimeShader exists from API 33; RenderEffect blur from API 31.
 * Old/low-memory/software/power-save rendering is deliberately inexpensive.
 */
fun resolveGlassProfile(
    key: String,
    sdk: Int,
    hardwareAccelerated: Boolean,
    lowRam: Boolean,
    powerSave: Boolean,
    customization: GlassCustomization = GlassCustomization(),
    systemHighContrast: Boolean = false,
): GlassProfile {
    val custom = customization.normalized()

    val requested = GlassQuality.fromKey(key)
    val inexpensive = requested == GlassQuality.SOFT || sdk < 31 || !hardwareAccelerated || lowRam || powerSave || custom.readable || systemHighContrast
    val quality = if (inexpensive) GlassQuality.SOFT else requested
    val mode = when {
        inexpensive -> GlassRenderMode.FROSTED
        sdk >= 33 -> GlassRenderMode.REFRACTION
        else -> GlassRenderMode.BLUR
    }
    // The realistic mode reveals the optical field: low-opacity clear light
    // glass, a smoked dark scrim, and a separate thick message material.
    // Natural has calmer reflections; soft never constructs a GPU effect.
    val base = when (quality) {
        GlassQuality.REALISTIC -> GlassProfile(quality, mode, 2.4f,
            if (mode == GlassRenderMode.REFRACTION) 18f else 0f,
            if (mode == GlassRenderMode.REFRACTION) 30f else 0f,
            mode == GlassRenderMode.REFRACTION, 0.47f, 0.22f, 0.50f, 0.29f, 0.86f, 0.89f)
        GlassQuality.NATURAL -> GlassProfile(quality, mode, if (mode == GlassRenderMode.REFRACTION) 4f else 11f,
            if (mode == GlassRenderMode.REFRACTION) 9f else 0f,
            if (mode == GlassRenderMode.REFRACTION) 13f else 0f,
            false, 0.61f, 0.50f, 0.65f, 0.57f, 0.89f, 0.92f)
        GlassQuality.SOFT -> GlassProfile(quality, mode, 0f, 0f, 0f, false, 0.83f, 0.88f, 0.85f, 0.89f, 0.93f, 0.95f)
    }
    if (custom.readable || systemHighContrast) return base.copy(
        darkAlpha = .96f, lightAlpha = .96f, darkCardAlpha = .97f, lightCardAlpha = .97f,
        darkMessageAlpha = .98f, lightMessageAlpha = .98f, highlightScale = .4f,
    )
    // Restrict transparency against the contrast-tested worst ambient and any chat wallpaper.
    // Below 50 interpolate to an opaque scrim; above 50 approach (never cross) safe limits.
    fun value(baseAlpha: Float, minimum: Float, maximum: Float): Float = when {
        custom.transparency < 50 -> baseAlpha + (maximum - baseAlpha) * ((50 - custom.transparency) / 50f)
        custom.transparency > 50 -> baseAlpha - (baseAlpha - minimum.coerceAtMost(baseAlpha)) * ((custom.transparency - 50) / 50f)
        else -> baseAlpha
    }
    val soft = mode == GlassRenderMode.FROSTED
    val depth = if (custom.depth <= 50) custom.depth / 50f else 1f + (custom.depth - 50) / 100f
    val blur = if (soft) 0f else if (custom.blur <= 50) base.blurDp * custom.blur / 50f
        else base.blurDp + (18f - base.blurDp) * (custom.blur - 50) / 50f
    return base.copy(
        blurDp = blur,
        lensHeightDp = base.lensHeightDp * depth,
        lensAmountDp = base.lensAmountDp * depth,
        dispersion = base.dispersion && depth > 0f,
        darkAlpha = value(base.darkAlpha, if (soft) .74f else .45f, .95f),
        lightAlpha = value(base.lightAlpha, if (soft) .78f else .20f, .95f),
        darkCardAlpha = value(base.darkCardAlpha, if (soft) .77f else .47f, .96f),
        lightCardAlpha = value(base.lightCardAlpha, if (soft) .81f else .23f, .96f),
        darkMessageAlpha = value(base.darkMessageAlpha, if (soft) .91f else .86f, .98f),
        lightMessageAlpha = value(base.lightMessageAlpha, if (soft) .93f else .89f, .98f),
        // Cap highlights at the conservative values covered by the contrast tests.
        highlightScale = .25f + .75f * (custom.highlight / 100f),
    )
}

// Palette endpoints, shared by both the rendering and contrast regression tests.
internal const val GlassDarkFrost = 0xFF101722L
internal const val GlassLightFrost = 0xFFF2F6FDL
internal const val GlassDarkText = 0xFFF7F9FDL
internal const val GlassLightText = 0xFF142337L
internal const val GlassDarkMuted = 0xFFE0E8F6L
internal const val GlassLightMuted = 0xFF34445AL

/** Size scaling changes layout, not text; every interactive surface keeps a 48dp floor. */
internal fun scaledGlassHeight(base: Float, scale: Int): Float =
    (base * scale.coerceIn(85, 120) / 100f).coerceAtLeast(48f)
