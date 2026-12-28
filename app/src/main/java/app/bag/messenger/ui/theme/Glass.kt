package app.bag.messenger.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens

/**
 * The sole backdrop is the independent wallpaper/ambient layer. It must never contain
 * text, dialogs or other glass panels: sampling one's own subtree produces recursion
 * and ghosted/doubled lettering.
 */
class GlassEnv(
    val dark: Boolean,
    val profile: GlassProfile,
    val touchGlow: Boolean,
    val accent: Color,
    val backdrop: Backdrop? = null,
)

val LocalGlass = compositionLocalOf<GlassEnv?> { null }

private fun GlassEnv.frost(tint: Color?, surface: GlassSurface): Color {
    val neutral = Color(if (dark) GlassDarkFrost else GlassLightFrost)
    // Accent colour influences the glass, but can never replace the contrast scrim.
    val mix = if (surface == GlassSurface.MESSAGE) 0.07f else 0.035f
    val c = if (tint != null) lerp(neutral, tint.copy(alpha = 1f), mix) else neutral
    return c.copy(alpha = profile.surfaceAlpha(dark, surface))
}

/** Light-reflecting tones: dark shadows outside the mask create rectangular corner artifacts. */
private fun GlassEnv.rim() = Brush.linearGradient(
    0f to Color.White.copy(alpha = if (dark) 0.90f else 0.98f),
    0.24f to Color(0xFFE8F7FF).copy(alpha = if (dark) 0.60f else 0.92f),
    0.50f to Color(0xFFD3E5F5).copy(alpha = if (dark) 0.22f else 0.55f),
    0.76f to Color(0xFFE6F3FF).copy(alpha = if (dark) 0.38f else 0.68f),
    1f to Color.White.copy(alpha = if (dark) 0.72f else 0.94f),
)

private fun GlassEnv.innerSheen() = Brush.linearGradient(
    0f to Color.White.copy(alpha = if (dark) .16f else .30f),
    .45f to Color.Transparent,
    .70f to Color.Transparent,
    1f to Color(0xFFB9E7FF).copy(alpha = if (dark) .14f else .24f),
)

/**
 * Shared glass finish: a restrained smoked contrast layer, broad highlights behind the
 * content, and a narrow specular rim. Brushes are cached for each measured surface.
 * No blur, texture allocation or continuous animation here.
 */
private fun Modifier.glassFinish(
    env: GlassEnv,
    shape: Shape,
    tint: Color?,
    surface: GlassSurface,
): Modifier = this
    .drawWithCache {
        val base = env.frost(tint, surface)
        val near = size.minDimension.coerceAtLeast(1f)
        val specular = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = if (env.dark) 0.025f else 0.18f),
                Color.White.copy(alpha = if (env.dark) 0.012f else 0.08f),
                Color.Transparent,
            ),
            center = Offset(size.width * 0.10f, -size.height * 0.12f),
            radius = maxOf(near * 1.45f, size.width * 0.56f),
        )
        val colored = Brush.radialGradient(
            colors = listOf(
                lerp(env.accent, Color(0xFFB8E7FE), 0.35f).copy(alpha = if (env.dark) 0.025f else 0.055f),
                Color.Transparent,
            ),
            center = Offset(size.width * 0.94f, size.height * 1.02f),
            radius = maxOf(near * 1.15f, size.width * 0.36f),
        )
        onDrawBehind {
            drawRect(base)
            drawRect(specular)
            drawRect(colored)
        }
    }
    .border(if (surface == GlassSurface.CHROME) 3.dp else 2.dp, env.innerSheen(), shape)
    .border(if (surface == GlassSurface.CHROME) 1.15.dp else 0.8.dp, env.rim(), shape)

/**
 * Observe, but never consume, taps. The built-in click/ripple/scroll gestures work
 * unchanged. No repeating animation: only the pressed surface redraws. Disable
 * the glint as soon as the finger moves (e.g. a scroll).
 */
@Composable
private fun Modifier.glassTouch(env: GlassEnv, enabled: Boolean): Modifier {
    if (!enabled || !env.touchGlow) return this
    val press = remember { mutableStateOf<Offset?>(null) }
    return this
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                press.value = down.position
                try {
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Final)
                        val change = ev.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed || (change.position - down.position).getDistance() > 12.dp.toPx()) {
                            press.value = null
                        }
                    } while (ev.changes.any { it.pressed })
                } finally {
                    press.value = null
                }
            }
        }
        .drawBehind {
            val point = press.value ?: return@drawBehind
            val radius = (size.minDimension * 0.95f).coerceIn(22.dp.toPx(), 96.dp.toPx())
            val glow = lerp(env.accent, Color.White, if (env.dark) 0.28f else 0.5f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(glow.copy(alpha = if (env.dark) 0.06f else 0.08f), Color.Transparent),
                    center = point, radius = radius,
                ),
                radius = radius, center = point,
            )
        }
}

/**
 * Real liquid glass for sparse, isolated chrome. On Android 13+ the lens refracts
 * only the true background; API 31–32 use real blur; low-power/older Android and
 * repeated list items use the inexpensive, still-transparent frosted finish.
 *
 * Set [liveBackdrop] to false for repeated elements. Never place these surfaces
 * inside a layer which records the same content.
 */
@Composable
fun Modifier.glassPanel(
    shape: Shape = RoundedCornerShape(28.dp),
    liveBackdrop: Boolean = true,
    tint: Color? = null,
    touchGlow: Boolean = true,
): Modifier {
    val env = LocalGlass.current ?: return this
    val p = env.profile
    val bd = env.backdrop
    val real = liveBackdrop && bd != null && p.mode != GlassRenderMode.FROSTED
    // Clip the whole optical pipeline at the outermost modifier, not only the
    // tint painted afterwards. The corners must remain the original background.
    // No black shadow is painted into the difference between shape and rectangle.
    val base = this.clip(shape)
    val refracted = if (real && bd != null) base.drawPlainBackdrop(
        backdrop = bd,
        shape = { shape },
        effects = {
            // The library calls this before its first measure too. Guard the
            // unspecified size, and gracefully keep just the scrim if an OEM
            // GPU cannot construct its RenderEffect or RuntimeShader.
            if (size != Size.Unspecified && size.width > 0f && size.height > 0f) {
                runCatching { blur(p.blurDp.dp.toPx()) }
                if (p.mode == GlassRenderMode.REFRACTION && shape is CornerBasedShape) {
                    val height = minOf(p.lensHeightDp.dp.toPx(), size.minDimension * 0.28f)
                    val amount = minOf(p.lensAmountDp.dp.toPx(), size.minDimension * 0.55f)
                    // Expensive dispersion only on modest chrome, never large
                    // scroll surfaces or a long list of message bubbles.
                    val smallSurface = size.width * size.height < 560.dp.toPx() * 180.dp.toPx()
                    runCatching {
                        lens(height, amount, depthEffect = false,
                            chromaticAberration = p.dispersion && smallSurface && size.minDimension >= 72.dp.toPx())
                    }
                }
            }
        },
    ) else base
    return refracted.glassFinish(env, shape, tint, surface = if (liveBackdrop) GlassSurface.CHROME else GlassSurface.CARD)
        .glassTouch(env, enabled = touchGlow)
}

/**
 * Message bubbles and list cards deliberately do not allocate a render-effect
 * layer each. Their translucent material reveals the actual wallpaper and
 * shares the same contrast, finish and touch style as refractive chrome.
 */
@Composable
fun Modifier.glassBubble(shape: Shape, tint: Color, mine: Boolean, fallback: Color): Modifier {
    val env = LocalGlass.current ?: return this.background(fallback, shape)
    val accent = if (mine) (if (tint == GlassAccent) env.accent else tint) else null
    return this.clip(shape)
        .glassFinish(env, shape, accent, surface = GlassSurface.MESSAGE)
        .glassTouch(env, enabled = true)
}

/**
 * Measured floating app bar; content is never drawn underneath the title or
 * actions. A compact bar can grow with accessibility/font settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassTopAppBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    compact: Boolean = false,
) {
    if (compact) {
        val glass = LocalGlass.current != null
        val row: @Composable () -> Unit = {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                navigationIcon()
                Box(Modifier.weight(1f).padding(horizontal = 8.dp).clipToBounds()) {
                    ProvideTextStyle(MaterialTheme.typography.titleMedium) { title() }
                }
                actions()
            }
        }
        if (glass) {
            Box(Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp)
                .glassPanel(RoundedCornerShape(24.dp))) { row() }
        } else {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).statusBarsPadding()) { row() }
        }
        return
    }
    if (LocalGlass.current == null) {
        TopAppBar(title = title, navigationIcon = navigationIcon, actions = actions)
        return
    }
    Box(Modifier.statusBarsPadding().padding(horizontal = 10.dp, vertical = 4.dp)
        .glassPanel(RoundedCornerShape(28.dp))) {
        TopAppBar(
            title = title, navigationIcon = navigationIcon, actions = actions,
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurface,
            ),
        )
    }
}

/**
 * Legacy modifier retained for source compatibility. Only BagTheme's independent
 * wallpaper is a backdrop source now; a list subtree can contain its own panels.
 */
@Composable
fun Modifier.glassSource(): Modifier = this

/** A dense glass list row retains the original external spacing and remains cheap. */
@Composable
fun Modifier.glassCard(shape: Shape, selected: Boolean, fallback: Color): Modifier {
    val env = LocalGlass.current ?: return this.background(fallback)
    return this.padding(horizontal = 10.dp, vertical = 3.dp)
        .clip(shape)
        .glassFinish(env, shape, if (selected) env.accent else null, surface = GlassSurface.CARD)
        .glassTouch(env, enabled = true)
}

/** Bottom inset is supplied by the root layout, never guessed by the renderer. */
val LocalBottomInset = compositionLocalOf { 0.dp }
