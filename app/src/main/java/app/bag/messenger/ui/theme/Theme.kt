package app.bag.messenger.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.hazeSource
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.chrisbanes.haze.rememberHazeState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

// Палитра из логотипа BAG
val BagViolet = Color(0xFF9B3DFF)
val BagMagenta = Color(0xFFFF3DC8)
val BagCyan = Color(0xFF19E6E0)
val BagLime = Color(0xFFA6F020)
val BagOrange = Color(0xFFFF9A1F)
val BagDeep = Color(0xFF0B001D)

private val Light = lightColorScheme(
    primary = Color(0xFF7B2FE0), onPrimary = Color.White,
    primaryContainer = Color(0xFFEBDDFF), onPrimaryContainer = Color(0xFF26005A),
    secondary = Color(0xFFC21FA0), tertiary = Color(0xFF008F8B),
    background = Color(0xFFFFFBFF), surface = Color(0xFFFFFBFF),
    surfaceVariant = Color(0xFFEDE4F2), onSurfaceVariant = Color(0xFF4A4452),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFD3B3FF), onPrimary = Color(0xFF3F0089),
    primaryContainer = Color(0xFF5A1AB0), onPrimaryContainer = Color(0xFFEBDDFF),
    secondary = Color(0xFFFFA9E6), tertiary = Color(0xFF55E8E2),
    background = Color(0xFF0F0B16), surface = Color(0xFF0F0B16),
    surfaceVariant = Color(0xFF2B2433), onSurfaceVariant = Color(0xFFCDC3D6),
)

private val BagShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Тема оформления: ключ хранится в настройках. */
class PaletteInfo(val key: String, val title: String, val swatch: Color)

val Palettes = listOf(
    PaletteInfo("dynamic", "Как в системе", Color(0xFF6750A4)),
    PaletteInfo("bag", "BAG", BagViolet),
    PaletteInfo("glass", "Liquid Glass", Color(0xFF4C8DFF)),
    PaletteInfo("ocean", "Океан", Color(0xFF0A7FC2)),
    PaletteInfo("forest", "Лес", Color(0xFF2E7D32)),
    PaletteInfo("sunset", "Закат", Color(0xFFE65100)),
    PaletteInfo("rose", "Роза", Color(0xFFC2185B)),
    PaletteInfo("graphite", "Графит", Color(0xFF546E7A)),
)

private fun seeded(primaryL: Long, primaryD: Long, containerL: Long, containerD: Long, bgL: Long, bgD: Long, surfL: Long, surfD: Long, dark: Boolean) =
    if (dark) darkColorScheme(
        primary = Color(primaryD), onPrimary = Color(0xFF101014), primaryContainer = Color(containerD), onPrimaryContainer = Color(0xFFF2F2F7),
        secondary = Color(primaryD), tertiary = Color(primaryD),
        background = Color(bgD), surface = Color(bgD), surfaceVariant = Color(surfD), onSurfaceVariant = Color(0xFFCFCFD6),
    ) else lightColorScheme(
        primary = Color(primaryL), onPrimary = Color.White, primaryContainer = Color(containerL), onPrimaryContainer = Color(0xFF101014),
        secondary = Color(primaryL), tertiary = Color(primaryL),
        background = Color(bgL), surface = Color(bgL), surfaceVariant = Color(surfL), onSurfaceVariant = Color(0xFF45464F),
    )

/** Акцент Liquid Glass. */
val GlassAccent = Color(0xFF4C8DFF)

private fun glassScheme(dark: Boolean) = if (dark) darkColorScheme(
    primary = Color(0xFF8DB8FF), onPrimary = Color(0xFF06142E),
    primaryContainer = GlassAccent.copy(alpha = 0.50f), onPrimaryContainer = Color.White,
    secondary = Color(0xFF8DB8FF), tertiary = Color(0xFF7FE0FF),
    background = Color.Transparent, surface = Color.Transparent, onSurface = Color(0xFFF1F4FB), onBackground = Color(0xFFF1F4FB),
    surfaceVariant = Color.White.copy(alpha = 0.12f), onSurfaceVariant = Color(0xFFC9D2E6),
    surfaceContainer = Color.White.copy(alpha = 0.10f), surfaceContainerLow = Color.White.copy(alpha = 0.06f),
    surfaceContainerHigh = Color(0xF2171C2B), surfaceContainerHighest = Color(0xF21C2233),
    outline = Color.White.copy(alpha = 0.30f), outlineVariant = Color.White.copy(alpha = 0.16f),
) else lightColorScheme(
    primary = Color(0xFF1F63E0), onPrimary = Color.White,
    primaryContainer = GlassAccent.copy(alpha = 0.75f), onPrimaryContainer = Color.White,
    secondary = Color(0xFF1F63E0), tertiary = Color(0xFF008FB8),
    background = Color.Transparent, surface = Color.Transparent, onSurface = Color(0xFF111827), onBackground = Color(0xFF111827),
    surfaceVariant = Color.White.copy(alpha = 0.60f), onSurfaceVariant = Color(0xFF3B4558),
    surfaceContainer = Color.White.copy(alpha = 0.55f), surfaceContainerLow = Color.White.copy(alpha = 0.40f),
    surfaceContainerHigh = Color(0xF2F4F8FF), surfaceContainerHighest = Color(0xF2FFFFFF),
    outline = Color.Black.copy(alpha = 0.25f), outlineVariant = Color.Black.copy(alpha = 0.12f),
)

private fun glassBackground(dark: Boolean) = Brush.verticalGradient(
    if (dark) listOf(Color(0xFF0B0D12), Color(0xFF151A27), Color(0xFF0B0D12))
    else listOf(Color(0xFFE3EEFF), Color(0xFFF4F7FC), Color(0xFFE8F0FE))
)

val LocalChatColors = compositionLocalOf<ChatColors?> { null }
/** Новый светлый дизайн чата; остальные темы сохраняют прежние панели. */
val LocalGardenChat = compositionLocalOf { false }

/** Что показывать на самом деле: с учётом автоматической ночной темы. Возвращает (тема, тёмная ли). */
fun resolveTheme(s: app.bag.messenger.data.Settings, systemDark: Boolean, night: Boolean): Pair<String, Boolean> {
    val key = if (s.autoNight && night) s.nightTheme else s.palette
    val sk = skinFor(key)
    val dark = sk?.dark ?: when (s.theme) {
        app.bag.messenger.data.ThemeMode.SYSTEM -> systemDark
        app.bag.messenger.data.ThemeMode.LIGHT -> false
        app.bag.messenger.data.ThemeMode.DARK -> true
    }
    return key to dark
}

@Composable
fun BagTheme(
    dark: Boolean = isSystemInDarkTheme(), palette: String = "dynamic",
    accent: String = "theme", bubbleRadius: Int = 18, content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val skin = skinFor(palette)
    val accentColor = parseAccent(accent)
    val base = when {
        skin != null -> skinScheme(skin, accentColor)
        else -> null
    }
    val scheme = base ?: when (palette) {
        "glass" -> glassScheme(dark)
        "bag" -> if (dark) Dark else Light
        "ocean" -> seeded(0xFF0A6CAA, 0xFF8CCBFF, 0xFFCDE5FF, 0xFF0B4F7C, 0xFFF8FBFF, 0xFF0B1319, 0xFFE0EAF3, 0xFF1D2A35, dark)
        "forest" -> seeded(0xFF2E7D32, 0xFF9AD79D, 0xFFD2EDD3, 0xFF245A28, 0xFFF8FCF7, 0xFF0D140D, 0xFFE0EBDF, 0xFF1F2B1F, dark)
        "sunset" -> seeded(0xFFC74600, 0xFFFFB58C, 0xFFFFDBC8, 0xFF8A3200, 0xFFFFFBF8, 0xFF16100C, 0xFFF0E1D9, 0xFF2E2019, dark)
        "rose" -> seeded(0xFFB0124F, 0xFFFFB0CB, 0xFFFFD9E4, 0xFF8A0F3E, 0xFFFFFBFC, 0xFF170D11, 0xFFF1DFE5, 0xFF2D1D24, dark)
        "graphite" -> seeded(0xFF455A64, 0xFFB0BEC5, 0xFFD6DEE2, 0xFF37474F, 0xFFFAFBFC, 0xFF0F1214, 0xFFE3E7EA, 0xFF22282C, dark)
        else -> when {
            Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
            Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
            dark -> Dark
            else -> Light
        }
    }.let { if (skin == null && accentColor != null) it.copy(primary = accentColor, secondary = accentColor, onPrimary = if (accentColor.luminance() > 0.45f) Color(0xFF1B0D05) else Color.White) else it }
    val chat = if (skin != null) ChatColors(skin.inBubble, scheme.primaryContainer, skin.dark, bubbleRadius.dp)
    else ChatColors(scheme.surfaceVariant, if (accentColor != null) accentColor.copy(alpha = if (dark) 0.36f else 0.22f).compositeOver(scheme.background) else scheme.primaryContainer, dark, bubbleRadius.dp)
    val glass = palette == "glass"
    val haze = rememberHazeState()
    val lens = glass && Build.VERSION.SDK_INT >= 33
    val auroraBd = rememberLayerBackdrop()
    val contentBd = rememberLayerBackdrop()
    val combinedBd = rememberCombinedBackdrop(auroraBd, contentBd)
    val env = remember(haze, dark, lens, auroraBd, contentBd, combinedBd) {
        if (lens) GlassEnv(haze, dark, auroraBd, contentBd, combinedBd) else GlassEnv(haze, dark)
    }
    MaterialTheme(colorScheme = scheme, shapes = BagShapes) {
      CompositionLocalProvider(LocalChatColors provides chat, LocalGardenChat provides (palette == "garden" && !dark)) {
        // Структура дерева одинакова во всех темах: при смене темы экраны не пересоздаются и вас не выкидывает на главный экран
        Box(Modifier.fillMaxSize()) {
            if (glass) {
                val drift = rememberInfiniteTransition(label = "aurora")
                val t by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(48000, easing = LinearEasing), RepeatMode.Reverse), label = "t")
                // фон со светящимися пятнами, которые медленно плывут — его и размывают стеклянные панели
                Box(Modifier.fillMaxSize().hazeSource(haze).let { if (lens) it.layerBackdrop(auroraBd) else it }.background(glassBackground(dark)).drawBehind {
                    val a = if (dark) 0.55f else 0.38f
                    val m = size.minDimension
                    val w = (t * 2 * Math.PI).toFloat()
                    fun blob(color: Color, cx: Float, cy: Float, rad: Float) =
                        drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), Offset(cx, cy), rad), rad, Offset(cx, cy))
                    blob(GlassAccent.copy(alpha = a), size.width * (0.85f + 0.10f * kotlin.math.sin(w)), size.height * (0.18f + 0.06f * kotlin.math.cos(w)), m * 0.7f)
                    blob(Color(0xFFB04CFF).copy(alpha = a), size.width * (0.10f + 0.12f * kotlin.math.cos(w * 1.3f)), size.height * (0.55f + 0.08f * kotlin.math.sin(w * 1.3f)), m * 0.8f)
                    blob(Color(0xFF19E6E0).copy(alpha = a * 0.8f), size.width * (0.70f + 0.12f * kotlin.math.sin(w * 0.8f)), size.height * (0.92f - 0.07f * kotlin.math.cos(w * 0.8f)), m * 0.7f)
                })
            }
            CompositionLocalProvider(LocalGlass provides (if (glass) env else null)) { content() }
        }
      }
    }
}
