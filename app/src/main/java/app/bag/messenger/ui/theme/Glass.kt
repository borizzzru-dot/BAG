package app.bag.messenger.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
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
import androidx.compose.runtime.State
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
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
    val lightOffset: State<Offset>? = null,
)

val LocalGlass = compositionLocalOf<GlassEnv?> { null }

private fun GlassEnv.frost(tint: Color?, surface: GlassSurface): Color {
    val neutral = Color(if (dark) GlassDarkFrost else GlassLightFrost)
    // Accent colour influences the glass, but can never replace the contrast scrim.
    val mix = if (surface == GlassSurface.MESSAGE) 0.07f else 0.035f
    val c = if (tint != null) lerp(neutral, tint.copy(alpha = 1f), mix) else neutral
    return c.copy(alpha = profile.surfaceAlpha(dark, surface))
}

/**
 * Optical finish confined to the true outline. A broad, inward bevel and
 * direction-dependent glints replace the uniform white card border. The lens
 * runs before this layer; neither text nor icons enter the source.
 *
 * The light position is sampled only in the draw phase, never in composition
 * or the AGSL effect scope: a device tilt changes reflections, not refraction
 * buffers or layout. Soft mode remains entirely static.
 */
private fun Modifier.glassFinish(
    env: GlassEnv,
    shape: Shape,
    tint: Color?,
    surface: GlassSurface,
): Modifier = drawWithCache {
    val base = env.frost(tint, surface)
    val near = size.minDimension.coerceAtLeast(1f)
    val outline = shape.createOutline(size, layoutDirection, this)
    val contour = when (outline) {
        is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
        is Outline.Generic -> outline.path
    }
    val soft = env.profile.quality == GlassQuality.SOFT
    val realistic = env.profile.quality == GlassQuality.REALISTIC
    val edgeWidth = when {
        surface == GlassSurface.MESSAGE -> 1.5.dp.toPx()
        realistic -> 8.dp.toPx()
        soft -> 2.dp.toPx()
        else -> 5.dp.toPx()
    }.coerceAtMost(near * .18f)
    val glintWidth = if (realistic && surface != GlassSurface.MESSAGE) 2.3.dp.toPx() else 1.6.dp.toPx()
    val specular = Brush.radialGradient(
        listOf(
            Color.White.copy(alpha = if (env.dark) .025f else .15f),
            Color.White.copy(alpha = if (env.dark) .012f else .06f),
            Color.Transparent,
        ),
        center = Offset(size.width * .08f, -size.height * .12f),
        radius = maxOf(near * 1.2f, size.width * .45f),
    )
    val colored = Brush.radialGradient(
        listOf(
            lerp(env.accent, Color(0xFFB8E7FE), .35f).copy(alpha = if (env.dark) .025f else .055f),
            Color.Transparent,
        ),
        center = Offset(size.width * .92f, size.height * 1.02f),
        radius = maxOf(near, size.width * .32f),
    )
    val edgeTint = if (tint != null) lerp(env.accent, Color(0xFFDCEDFF), .55f) else Color(0xFFD8ECFF)
    val opposite = if (env.dark) Color(0xFF9EC5EC) else Color(0xFF5481AB)
    onDrawBehind {
        drawRect(base)
        drawRect(specular)
        drawRect(colored)
        // Keep the top/left and bottom/right highlights asymmetric; real
        // reflection shifts when the device tilts. All strokes are clipped by
        // the outer outline, so even the shadow-colored side stays inside.
        val tilt = if (soft || surface == GlassSurface.MESSAGE) Offset.Zero else env.lightOffset?.value ?: Offset.Zero
        val start = Offset(size.width * (.10f + tilt.x * .28f), size.height * (-.14f + tilt.y * .30f))
        val end = Offset(size.width * (.86f - tilt.x * .18f), size.height * (1.10f - tilt.y * .20f))
        val bevel = Brush.linearGradient(
            0f to Color.White.copy(alpha = if (env.dark) .22f else .40f),
            .22f to Color.White.copy(alpha = if (env.dark) .06f else .10f),
            .50f to Color.Transparent,
            .78f to Color.Transparent,
            1f to opposite.copy(alpha = if (env.dark) .16f else .20f),
            start = start, end = end,
        )
        drawPath(contour, bevel, style = Stroke(width = edgeWidth))
        val rim = Brush.linearGradient(
            0f to Color.White.copy(alpha = if (env.dark) .78f else .86f),
            .19f to Color.White.copy(alpha = if (env.dark) .32f else .42f),
            .43f to edgeTint.copy(alpha = .09f),
            .63f to edgeTint.copy(alpha = .06f),
            .82f to edgeTint.copy(alpha = if (env.dark) .20f else .26f),
            1f to opposite.copy(alpha = if (env.dark) .50f else .46f),
            start = start, end = end,
        )
        drawPath(contour, rim, style = Stroke(width = glintWidth))
    }
}

/**
 * Observe but do not consume pointer gestures. Only a tapped surface animates,
 * cancelling immediately as a drag begins. The visual spring on isolated
 * controls never changes their layout or the underlying touch target.
 */
@Composable
private fun Modifier.glassTouch(
    env: GlassEnv,
    enabled: Boolean,
    deform: Boolean,
    renderer: Modifier,
): Modifier {
    if (!enabled || !env.touchGlow) return then(renderer)
    val press = remember { mutableStateOf(false) }
    val point = remember { mutableStateOf(Offset.Zero) }
    val intensity = animateFloatAsState(
        targetValue = if (press.value) 1f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "glassPress",
    )
    val observed = this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            point.value = down.position
            press.value = true
            try {
                do {
                    val ev = awaitPointerEvent(PointerEventPass.Final)
                    val change = ev.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed || (change.position - down.position).getDistance() > 12.dp.toPx()) {
                        press.value = false
                    }
                } while (ev.changes.any { it.pressed })
            } finally {
                press.value = false
            }
        }
    }
    val moving = if (deform && env.profile.quality != GlassQuality.SOFT) {
        observed.graphicsLayer {
            val amount = intensity.value.coerceIn(0f, 1.2f)
            scaleX = 1f - amount * .012f
            scaleY = 1f - amount * .018f
        }
    } else observed
    return moving.then(renderer).drawBehind {
        val amount = intensity.value.coerceIn(0f, 1f)
        if (amount <= .001f) return@drawBehind
        val center = point.value
        val radius = ((size.minDimension * .7f + amount * size.minDimension * .25f)
            .coerceIn(22.dp.toPx(), 96.dp.toPx()))
        val glow = lerp(env.accent, Color.White, if (env.dark) .28f else .50f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(glow.copy(alpha = amount * if (env.dark) .06f else .08f), Color.Transparent),
                center = center, radius = radius,
            ),
            radius = radius, center = center,
        )
    }
}

/**
 * Single independent source, true AGSL refraction on Android 13+, real blur
 * on Android 12, a lightweight shape finish elsewhere. Repeated destination
 * cards use a compact one-sample lens (no dispersion), not an opaque mock-up.
 * Messages, nested badges and dialog content deliberately do not add GPU layers.
 *
 * [liveBackdrop] selects the chrome versus card material; [opticalBackdrop]
 * disables source sampling on small controls inside a parent glass card.
 */
@Composable
fun Modifier.glassPanel(
    shape: Shape = RoundedCornerShape(28.dp),
    liveBackdrop: Boolean = true,
    tint: Color? = null,
    touchGlow: Boolean = true,
    opticalBackdrop: Boolean = true,
): Modifier {
    val env = LocalGlass.current ?: return this
    val p = env.profile
    val bd = env.backdrop
    val real = opticalBackdrop && bd != null && p.mode != GlassRenderMode.FROSTED
    // One outer shape clips the entire optical pipeline, including its glow.
    val base = Modifier.clip(shape)
    val refracted = if (real && bd != null) base.drawPlainBackdrop(
        backdrop = bd,
        shape = { shape },
        effects = {
            if (size != Size.Unspecified && size.width > 0f && size.height > 0f) {
                // A bounded, inexpensive lens on list cards. Chromatic
                // dispersion (seven samples) is reserved for isolated chrome.
                val smallSurface = size.width * size.height <= 560.dp.toPx() * 180.dp.toPx()
                val compactCard = !liveBackdrop
                val blurRadius = if (compactCard) minOf(p.blurDp, if (p.quality == GlassQuality.REALISTIC) 1.8f else 6f) else p.blurDp
                runCatching { blur(blurRadius.dp.toPx()) }
                if (p.mode == GlassRenderMode.REFRACTION && shape is CornerBasedShape) {
                    val lensHeight = if (compactCard) p.lensHeightDp * .72f else p.lensHeightDp
                    val lensAmount = if (compactCard) p.lensAmountDp * .72f else p.lensAmountDp
                    val height = minOf(lensHeight.dp.toPx(), size.minDimension * .30f)
                    val amount = minOf(lensAmount.dp.toPx(), size.minDimension * .46f)
                    runCatching {
                        lens(height, amount, depthEffect = p.quality == GlassQuality.REALISTIC,
                            chromaticAberration = liveBackdrop && p.dispersion && smallSurface && size.minDimension >= 72.dp.toPx())
                    }
                }
            }
        },
    ) else base
    val renderer = refracted.glassFinish(env, shape, tint, surface = if (liveBackdrop) GlassSurface.CHROME else GlassSurface.CARD)
    return this.glassTouch(env, enabled = touchGlow, deform = liveBackdrop && p.mode != GlassRenderMode.FROSTED, renderer = renderer)
}

/** Chat text sits on a thicker readable material, with no per-message GPU backdrop. */
@Composable
fun Modifier.glassBubble(shape: Shape, tint: Color, mine: Boolean, fallback: Color): Modifier {
    val env = LocalGlass.current ?: return this.background(fallback, shape)
    val accent = if (mine) (if (tint == GlassAccent) env.accent else tint) else null
    val renderer = Modifier.clip(shape).glassFinish(env, shape, accent, surface = GlassSurface.MESSAGE)
    return this.glassTouch(env, enabled = true, deform = false, renderer = renderer)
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
        .glassPanel(shape, liveBackdrop = false, tint = if (selected) env.accent else null)
}

/** Bottom inset is supplied by the root layout, never guessed by the renderer. */
val LocalBottomInset = compositionLocalOf { 0.dp }
