package app.bag.messenger.ui.theme

import android.os.Build
import android.os.PowerManager
import android.app.ActivityManager
import android.app.UiModeManager
import android.view.accessibility.AccessibilityManager
import app.bag.messenger.data.GlassCustomization
import androidx.compose.foundation.shape.CornerBasedShape
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.Surface
import androidx.core.content.ContextCompat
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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

/** Contrast-aware accent adapts a custom colour to the glass's readable surface. */
internal fun glassAccent(dark: Boolean, override: Color?): Color {
    // Conservative pressed-glass endpoints; even customised accent labels
    // should remain readable over the brightest/darkest glass surfaces.
    val reference = if (dark) Color(0xFF606877) else Color(0xFFA7B1BD)
    val target = if (dark) Color.White else Color(0xFF101D32)
    fun ratio(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
    }
    var candidate = (override ?: if (dark) Color(0xFFCEE5FF) else Color(0xFF184384)).copy(alpha = 1f)
    repeat(16) {
        if (ratio(candidate, reference) >= 4.5f) return candidate
        candidate = lerp(candidate, target, 0.16f)
    }
    return target
}

private fun glassScheme(dark: Boolean, customAccent: Color?) : androidx.compose.material3.ColorScheme {
    val a = glassAccent(dark, customAccent)
    val low = Color(if (dark) GlassDarkFrost else GlassLightFrost)
    val fg = Color(if (dark) GlassDarkText else GlassLightText)
    val mute = Color(if (dark) GlassDarkMuted else GlassLightMuted)
    // Only the page background is transparent: native menus/dialogs and ordinary
    // surfaces have reliable contrast even when they are not wrapped in glass.
    val chosenOnAccent = if (a.luminance() > 0.18f) Color(0xFF061126) else Color.White
    val accentContainer = lerp(low, a, if (dark) 0.22f else 0.16f)
    return if (dark) darkColorScheme(
        primary = a, onPrimary = chosenOnAccent,
        primaryContainer = accentContainer, onPrimaryContainer = fg,
        secondary = Color(GlassDarkMuted), onSecondary = Color(0xFF10203A),
        secondaryContainer = Color(0xFF293950), onSecondaryContainer = fg,
        tertiary = Color(0xFFCBF5FB), onTertiary = Color(0xFF103441),
        background = Color.Transparent, surface = Color(0xFF172336),
        onSurface = fg, onBackground = fg,
        surfaceVariant = Color(0xD8243043), onSurfaceVariant = mute,
        surfaceContainerLowest = Color(0xE8111926), surfaceContainerLow = Color(0xDB182436),
        surfaceContainer = Color(0xE01C2A3D), surfaceContainerHigh = Color(0xF2233045),
        surfaceContainerHighest = Color(0xF829384D),
        surfaceBright = Color(0xFF29394D), surfaceDim = Color(0xFF111A29),
        surfaceTint = a,
        outline = Color(0xA7B8CBE3), outlineVariant = Color(0x657F98B7),
        inverseSurface = Color(0xFFF0F5FC), inverseOnSurface = Color(GlassLightText),
        inversePrimary = Color(0xFF2459AD),
    ) else lightColorScheme(
        primary = a, onPrimary = chosenOnAccent,
        primaryContainer = accentContainer, onPrimaryContainer = fg,
        secondary = Color(0xFF243B5C), onSecondary = Color.White,
        secondaryContainer = Color(0xFFD8E7F6), onSecondaryContainer = fg,
        tertiary = Color(0xFF0B4254), onTertiary = Color.White,
        background = Color.Transparent, surface = Color(0xFFF2F6FD),
        onSurface = fg, onBackground = fg,
        surfaceVariant = Color(0xE9E6EEF9), onSurfaceVariant = mute,
        surfaceContainerLowest = Color(0xF6FFFFFF), surfaceContainerLow = Color(0xDEF4F8FF),
        surfaceContainer = Color(0xF0E9F1FC), surfaceContainerHigh = Color(0xF8F1F6FD),
        surfaceContainerHighest = Color(0xFFF6F9FE),
        surfaceBright = Color(0xFFFBFCFF), surfaceDim = Color(0xFFDAE5F3),
        surfaceTint = a,
        outline = Color(0x98607795), outlineVariant = Color(0x705B7898),
        inverseSurface = Color(0xFF192638), inverseOnSurface = Color(GlassDarkText),
        inversePrimary = Color(0xFFB5D2FF),
    )
}

/**
 * The actual optical field is a single independent, window-sized layer. It has
 * colour gradients at different focal locations, so a moving glass panel picks
 * up local blues, aquas and lilacs rather than a generic flat tint. No continuous
 * wallpaper animation or capture of foreground text is required.
 */
private fun Modifier.glassAmbient(dark: Boolean, accent: Color): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val m = size.minDimension.coerceAtLeast(1f)
    val base = Brush.linearGradient(
        colors = if (dark) listOf(Color(0xFF08111E), Color(0xFF192C40), Color(0xFF10182A), Color(0xFF0A1D28))
        else listOf(Color(0xFFE8F5FC), Color(0xFFDFEBF9), Color(0xFFF6F3FE), Color(0xFFE5F4F3)),
        start = Offset(0f, 0f), end = Offset(w, h),
    )
    fun light(color: Color, x: Float, y: Float, radius: Float) = Brush.radialGradient(
        0f to color, 0.45f to color.copy(alpha = color.alpha * 0.46f), 1f to Color.Transparent,
        center = Offset(w * x, h * y), radius = m * radius,
    )
    val blue = light(
        lerp(accent, Color(if (dark) 0xFF448BD2 else 0xFF94BCF3), 0.74f)
            .copy(alpha = if (dark) 0.50f else 0.52f), 0.88f, 0.18f, 1.03f,
    )
    val teal = light(
        Color(if (dark) 0xFF287C91 else 0xFFA3E0DB).copy(alpha = if (dark) 0.48f else 0.70f),
        0.14f, 0.43f, 0.95f,
    )
    val pearl = light(
        Color(if (dark) 0xFF75619B else 0xFFC8BFF0).copy(alpha = if (dark) 0.43f else 0.56f),
        0.76f, 0.69f, 0.90f,
    )
    val low = light(
        Color(if (dark) 0xFF206C75 else 0xFFAFE6E8).copy(alpha = if (dark) 0.47f else 0.66f),
        0.21f, 1.01f, 1.05f,
    )
    val lightEdge = Brush.linearGradient(
        0.00f to Color.Transparent,
        0.34f to Color.Transparent,
        0.54f to Color.White.copy(alpha = if (dark) 0.05f else 0.33f),
        0.71f to Color.Transparent,
        1.00f to Color.Transparent,
        start = Offset(w, 0f), end = Offset(0f, h),
    )
    // Two gentle optical bands supply a local feature for the lens to bend.
    // They are immutable geometry, not transparent foreground labels or a
    // captured screenshot. Contrast tests bound all four strokes.
    val ribbonA = Path().apply {
        moveTo(-w * .10f, h * .23f)
        cubicTo(w * .18f, h * .04f, w * .67f, h * .47f, w * 1.12f, h * .31f)
    }
    val ribbonB = Path().apply {
        moveTo(-w * .10f, h * .89f)
        cubicTo(w * .21f, h * .48f, w * .62f, h * .93f, w * 1.15f, h * .65f)
    }
    val ribbonShade = Color(if (dark) 0xFF102B44 else 0xFF4D85B8).copy(alpha = .10f)
    val ribbonLight = Color(if (dark) 0xFFC6E0FE else 0xFFFFFFFF).copy(alpha = if (dark) .06f else .18f)
    onDrawBehind {
        drawRect(base)
        drawRect(blue)
        drawRect(teal)
        drawRect(pearl)
        drawRect(low)
        drawRect(lightEdge)
        drawPath(ribbonA, ribbonShade, style = Stroke(width = m * .075f))
        drawPath(ribbonB, ribbonShade, style = Stroke(width = m * .11f))
        drawPath(ribbonA, ribbonLight, style = Stroke(width = 1.5.dp.toPx()))
        drawPath(ribbonB, ribbonLight, style = Stroke(width = 1.2.dp.toPx()))
    }
}

@Composable
private fun rememberGlassHardware(glass: Boolean): Boolean {
    val view = LocalView.current
    var hw by remember(view, glass) { mutableStateOf(view.isHardwareAccelerated) }
    DisposableEffect(view, glass) {
        val refresh = Runnable { hw = view.isHardwareAccelerated }
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.post(refresh) }
            override fun onViewDetachedFromWindow(v: View) { v.removeCallbacks(refresh) }
        }
        if (glass) {
            view.addOnAttachStateChangeListener(listener)
            view.post(refresh)
        }
        onDispose {
            view.removeCallbacks(refresh)
            if (glass) view.removeOnAttachStateChangeListener(listener)
        }
    }
    return hw
}

private fun powerSaveEnabled(context: Context): Boolean =
    runCatching { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }.getOrDefault(false)

@Composable
private fun rememberGlassPowerSave(glass: Boolean): Boolean {
    val ctx = LocalContext.current
    var enabled by remember(ctx, glass) { mutableStateOf(powerSaveEnabled(ctx)) }
    DisposableEffect(ctx, glass) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                enabled = powerSaveEnabled(ctx)
            }
        }
        val registered = glass && runCatching {
            ContextCompat.registerReceiver(ctx, receiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
            true
        }.getOrDefault(false)
        onDispose { if (registered) runCatching { ctx.unregisterReceiver(receiver) } }
    }
    return enabled
}

/**
 * One foreground-only sensor for the whole theme. No location, storage or
 * other permission; a static glint is used when gravity is unavailable.
 * Publish only meaningful changes at 10 Hz and read them in drawing code.
 */
@Composable
private fun rememberGlassLight(active: Boolean): State<Offset> {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val light = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(context, view, lifecycle, active) {
        // Virtual devices have no physical screen orientation; their mock
        // sensor service need not be started at all for a static glint.
        val virtualHardware = Build.HARDWARE.lowercase().let { "goldfish" in it || "ranchu" in it }
        val manager = if (active && !virtualHardware) context.getSystemService(SensorManager::class.java) else null
        val candidate = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val sensor = candidate?.takeUnless {
            (it.name + " " + it.vendor).lowercase().let { value ->
                "goldfish" in value || "emulator" in value || "virtual" in value
            }
        }
        var registered = false
        var current = Offset.Zero
        var lastSample = 0L
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 2 || (lastSample != 0L && event.timestamp - lastSample < 100_000_000L)) return
                lastSample = event.timestamp
                val x = (event.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
                val y = (event.values[1] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
                if (!x.isFinite() || !y.isFinite()) return
                val target = when (view.display?.rotation ?: Surface.ROTATION_0) {
                    Surface.ROTATION_90 -> Offset(y, x)
                    Surface.ROTATION_180 -> Offset(-x, y)
                    Surface.ROTATION_270 -> Offset(-y, -x)
                    else -> Offset(x, -y)
                }
                current = Offset(current.x * .70f + target.x * .30f, current.y * .70f + target.y * .30f)
                if ((current - light.value).getDistance() >= .035f) light.value = current
            }
        }
        fun unregister() {
            if (registered) runCatching { manager?.unregisterListener(listener) }
            registered = false
        }
        fun register() {
            if (!registered && sensor != null && manager != null) {
                registered = runCatching { manager.registerListener(listener, sensor, 100_000) }.getOrDefault(false)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> register()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> unregister()
                else -> Unit
            }
        }
        if (active) {
            lifecycle.addObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) register()
        } else light.value = Offset.Zero
        onDispose {
            lifecycle.removeObserver(observer)
            unregister()
        }
    }
    return light
}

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
private fun rememberSystemGlassContrast(active: Boolean): Boolean {
    val ctx = LocalContext.current
    var high by remember(ctx, active) { mutableStateOf(false) }
    DisposableEffect(ctx, active) {
        if (!active) return@DisposableEffect onDispose {}
        if (Build.VERSION.SDK_INT >= 34) {
            val service = ctx.getSystemService(UiModeManager::class.java)
            high = runCatching { (service?.contrast ?: 0f) >= .5f }.getOrDefault(false)
            val listener = UiModeManager.ContrastChangeListener { high = it >= .5f }
            runCatching { service?.addContrastChangeListener(ctx.mainExecutor, listener) }
            onDispose { runCatching { service?.removeContrastChangeListener(listener) } }
        } else onDispose {}
    }
    // API 36 exposes the outline/high-contrast text preference as a public listener.
    if (Build.VERSION.SDK_INT >= 36) {
        val accessibility = ctx.getSystemService(AccessibilityManager::class.java)
        var outlined by remember(ctx, active) {
            mutableStateOf(active && runCatching { accessibility?.isHighContrastTextEnabled == true }.getOrDefault(false))
        }
        DisposableEffect(accessibility, active) {
            val listener = AccessibilityManager.HighContrastTextStateChangeListener { outlined = it }
            if (active) runCatching { accessibility?.addHighContrastTextStateChangeListener(ctx.mainExecutor, listener) }
            onDispose { if (active) runCatching { accessibility?.removeHighContrastTextStateChangeListener(listener) } }
        }
        return high || outlined
    }
    return high
}

@Composable
internal fun rememberResolvedGlassProfile(
    active: Boolean, quality: String, customization: GlassCustomization,
): GlassProfile {
    val ctx = LocalContext.current
    val hardware = rememberGlassHardware(active)
    val powerSave = rememberGlassPowerSave(active)
    val lowRam = remember(ctx) {
        runCatching { ctx.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }.getOrDefault(false)
    }
    val systemContrast = rememberSystemGlassContrast(active)
    return remember(quality, hardware, lowRam, powerSave, customization, systemContrast) {
        resolveGlassProfile(quality, Build.VERSION.SDK_INT, hardware, lowRam, powerSave, customization, systemContrast)
    }
}

@Composable
fun BagTheme(
    dark: Boolean = isSystemInDarkTheme(), palette: String = "dynamic",
    accent: String = "theme", bubbleRadius: Int = 18,
    glassQuality: String = "realistic", glassTouchGlow: Boolean = true,
    glassCustomization: GlassCustomization = GlassCustomization(),
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val skin = skinFor(palette)
    val accentColor = parseAccent(accent)
    val custom = glassCustomization.normalized()
    val glassTint = if (palette == "glass") parseAccent(custom.color) else null
    val base = when {
        skin != null -> skinScheme(skin, accentColor)
        else -> null
    }
    val scheme = base ?: when (palette) {
        "glass" -> glassScheme(dark, glassTint ?: accentColor)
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
    }.let { if (palette != "glass" && skin == null && accentColor != null) it.copy(primary = accentColor, secondary = accentColor, onPrimary = if (accentColor.luminance() > 0.45f) Color(0xFF1B0D05) else Color.White) else it }
    val chat = if (skin != null) ChatColors(skin.inBubble, scheme.primaryContainer, skin.dark, bubbleRadius.dp)
    else if (palette == "glass") ChatColors(scheme.surfaceVariant, scheme.primaryContainer, dark, bubbleRadius.dp)
    else ChatColors(scheme.surfaceVariant, if (accentColor != null) accentColor.copy(alpha = if (dark) 0.36f else 0.22f).compositeOver(scheme.background) else scheme.primaryContainer, dark, bubbleRadius.dp)
    val glass = palette == "glass"
    val profile = rememberResolvedGlassProfile(glass, glassQuality, custom)
    // All modes share the exact same bounded bitmap wallpaper. Realistic
    // and Natural sample its rounded optical displacement directly; no
    // per-row GPU RenderEffect, shader program, or recursive capture.
    val viewport = remember(glass) { mutableStateOf<GlassAmbientViewport?>(null) }
    val ambientView = LocalView.current
    val light = rememberGlassLight(glass && profile.mode == GlassRenderMode.REFRACTION)
    val env = if (glass) remember(dark, profile, glassTouchGlow, scheme.primary, light, viewport, ambientView, custom, glassTint) {
        GlassEnv(dark, profile, glassTouchGlow, scheme.primary, lightOffset = light,
            ambientViewport = viewport, ambientView = ambientView, customization = custom, materialTint = glassTint)
    } else null
    val shapes = remember(glass, custom.corners) {
        if (!glass) BagShapes else Shapes(
            extraSmall = customizedGlassShape(BagShapes.extraSmall, custom.corners) as CornerBasedShape,
            small = customizedGlassShape(BagShapes.small, custom.corners) as CornerBasedShape,
            medium = customizedGlassShape(BagShapes.medium, custom.corners) as CornerBasedShape,
            large = customizedGlassShape(BagShapes.large, custom.corners) as CornerBasedShape,
            extraLarge = customizedGlassShape(BagShapes.extraLarge, custom.corners) as CornerBasedShape,
        )
    }
    val ambientAccent = glassTint ?: scheme.primary
    MaterialTheme(colorScheme = scheme, shapes = shapes) {
        CompositionLocalProvider(LocalChatColors provides chat, LocalGardenChat provides (palette == "garden" && !dark)) {
            // Keep content separate from the backdrop on every theme, preserving
            // navigation and screen state during a style/quality change.
            Box(Modifier.fillMaxSize()) {
                if (glass) {
                    Box(Modifier.fillMaxSize().glassAmbient(dark, ambientAccent)
                        .opticalAmbientSource(viewport, dark, ambientAccent))
                }
                CompositionLocalProvider(LocalGlass provides env) { content() }
            }
        }
    }
}
