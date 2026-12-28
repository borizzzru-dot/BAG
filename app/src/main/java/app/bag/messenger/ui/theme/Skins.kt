package app.bag.messenger.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Готовая цветовая тема с собственными цветами (как «скины» в VAV): фон, панели, пузыри, акцент. */
class Skin(
    val key: String, val title: String, val dark: Boolean,
    val bg: Color, val side: Color, val card: Color, val line: Color, val text: Color, val mute: Color,
    val bar: Color, val inBubble: Color, val outBubble: Color, val accent: Color, val link: Color,
)

private fun skin(key: String, title: String, dark: Boolean, c: String): Skin {
    val p = c.split(' ').map { Color(("FF" + it.removePrefix("#")).toLong(16)) }
    return Skin(key, title, dark, p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], p[8], p[9], p[10])
}

// фон, поверхность, карточки, линии, текст, вторичный текст, шапка, чужой пузырь, свой пузырь, акцент, ссылки
val Skins: List<Skin> = listOf(
    skin("garden", "BAG · Сад", false, "#e5efd1 #fffef8 #f2f6e9 #ccdabb #1e3024 #62725d #f9fcf3 #ffffff #e2f5d2 #287e4e #256a42"),
    skin("ios", "Дневная (iPhone)", false, "#ffffff #ffffff #f2f2f7 #d1d1d6 #000000 #8e8e93 #f9f9f9 #ffffff #3a8ee6 #3a8ee6 #3a8ee6"),
    skin("iosnight", "Ночная (iPhone)", true, "#000000 #000000 #1c1c1e #38383a #ffffff #8e8e93 #1c1c1e #262628 #4ea1f2 #4ea1f2 #6fb6ff"),
    skin("pure", "Pure White", false, "#f6f7f9 #ffffff #eef1f5 #e5e9ef #12161c #5f6976 #ffffff #ffffff #dbe7ff #2f5fe0 #2455c9"),
    skin("milk", "Milk White", false, "#f5f2ea #fdfbf6 #eeeadf #e4ded0 #201c16 #6c6558 #fdfbf6 #fffdf8 #ffe1cd #b34a1b #9c4117"),
    skin("pearl", "Pearl White", false, "#f0eff5 #fbfaff #e9e7f1 #dcd9e8 #1b1a22 #656275 #fbfaff #ffffff #e3ddfa #6450bd #5541a8"),
    skin("cream", "Warm Cream", false, "#f7f0e0 #fffaf0 #f1e8d3 #e7dbc0 #2a2113 #71644a #fffaf0 #fffdf7 #fbe5b0 #8c5d08 #7d5206"),
    skin("beige", "Soft Beige", false, "#eee6dd #f8f2eb #e7ddd1 #dbcebd #2a221b #6b5e54 #f8f2eb #fcf8f3 #e8d2bd #85563a #774c31"),
    skin("ice", "Ice Blue", false, "#e9f2f9 #f8fcff #e0edf7 #cfe1ee #0f2230 #4f697b #f8fcff #ffffff #cbe7fb #12679a #0f5b89"),
    skin("mint", "Mint Breeze", false, "#e9f5f0 #f8fdfb #deefe8 #cbe4da #10241d #49685c #f8fdfb #ffffff #c6eedb #0e7054 #0b624a"),
    skin("lavender", "Lavender Light", false, "#f1edfb #fcfaff #eae4f8 #dcd3f0 #211b33 #645b7f #fcfaff #ffffff #e4d8fc #7043c0 #6139ac"),
    skin("sand", "Sand Light", false, "#f1e9da #fbf5e9 #eadfca #ded0b5 #2b2314 #6c5f44 #fbf5e9 #fefaf1 #edd8a8 #7d5712 #714e10"),
    skin("arctic", "Arctic Minimal", false, "#ffffff #ffffff #f3f5f7 #e9ecef #0b0d10 #5f666e #ffffff #f1f3f5 #e0e6ec #1c2530 #0b5fad"),
    skin("geek", "Geek Dark", true, "#0b0c10 #111318 #161a20 #272c36 #eaeaea #9aa0ab #111318 #161a20 #2b1519 #d43737 #ff5c5c"),
    skin("night", "Ночная", true, "#0f1720 #17212b #222e3b #2b3947 #f2f5f8 #8595a6 #17212b #1f2b38 #47352f #ff7a45 #ff9a70"),
    skin("amoled", "Чёрная (AMOLED)", true, "#000000 #000000 #15171b #22252b #f2f3f5 #8b8f98 #000000 #15171b #352118 #ff7a45 #ff9a70"),
)

fun skinFor(key: String): Skin? = Skins.firstOrNull { it.key == key }

fun parseAccent(v: String): Color? =
    if (v.startsWith("#") && v.length == 7) runCatching { Color(("FF" + v.drop(1)).toLong(16)) }.getOrNull() else null

private fun onAccent(c: Color) = if (c.luminance() > 0.45f) Color(0xFF1B0D05) else Color.White

/** Material-схема из цветов скина (и своего акцента, если он выбран). */
fun skinScheme(k: Skin, accentOverride: Color? = null): ColorScheme {
    val accent = accentOverride ?: k.accent
    val out = if (accentOverride == null) k.outBubble else accentOverride.copy(alpha = if (k.dark) 0.36f else 0.22f).compositeOver(k.side)
    val c = if (k.dark) darkColorScheme(primary = accent) else lightColorScheme(primary = accent)
    return c.copy(
        primary = accent, onPrimary = onAccent(accent),
        primaryContainer = out, onPrimaryContainer = k.text,
        secondary = accent, onSecondary = onAccent(accent),
        secondaryContainer = out, onSecondaryContainer = k.text,
        tertiary = k.link, onTertiary = onAccent(k.link),
        tertiaryContainer = k.card, onTertiaryContainer = k.text,
        background = k.bg, onBackground = k.text,
        surface = k.side, onSurface = k.text,
        surfaceVariant = k.card, onSurfaceVariant = k.mute,
        surfaceTint = accent,
        outline = k.mute, outlineVariant = k.line,
        surfaceContainerLowest = k.bg, surfaceContainerLow = k.side, surfaceContainer = k.card,
        surfaceContainerHigh = k.card, surfaceContainerHighest = k.line,
        surfaceBright = k.side, surfaceDim = k.bg,
    )
}

/** Цвета пузырей и скругление: их читает экран чата и предпросмотр. */
class ChatColors(val inBubble: Color, val outBubble: Color, val dark: Boolean, val radius: Dp = 18.dp)
