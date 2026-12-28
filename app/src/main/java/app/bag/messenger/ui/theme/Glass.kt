package app.bag.messenger.ui.theme

import android.os.Build
import android.view.View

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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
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
    val ambientViewport: State<GlassAmbientViewport?>? = null,
    val ambientView: View? = null,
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
 * cancelling immediately as a drag begins. The spring changes the glint,
 * never layout, hit targets or an offscreen layer.
 */
@Composable
private fun Modifier.glassTouch(
    env: GlassEnv,
    enabled: Boolean,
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
    return observed.then(renderer).drawBehind {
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
 * Direct, bounded AGSL refraction of the actual analytic wallpaper on API 33+.
 * No per-card capture or offscreen RenderEffect. The separate texture preview
 * retains a single captured source with Kyant blur/lens; API 31–32 use only
 * sparse chrome blur. Messages and nested badges do not sample any backdrop.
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
    val sameWindow = env.ambientView == null || LocalView.current.rootView === env.ambientView.rootView
    val direct = opticalBackdrop && sameWindow && env.ambientViewport != null &&
        p.mode == GlassRenderMode.REFRACTION && Build.VERSION.SDK_INT >= 33 && shape is CornerBasedShape
    val captured = opticalBackdrop && sameWindow && liveBackdrop && bd != null && p.mode != GlassRenderMode.FROSTED
    val base = Modifier.clip(shape)
    val refracted = when {
        direct && shape is CornerBasedShape && Build.VERSION.SDK_INT >= 33 ->
            base.opticalAmbientLens(env, shape, chrome = liveBackdrop)
        captured && bd != null -> base.drawPlainBackdrop(
            backdrop = bd,
            shape = { shape },
            effects = {
                if (size != Size.Unspecified && size.width > 0f && size.height > 0f) {
                    runCatching { blur(p.blurDp.dp.toPx()) }
                    if (p.mode == GlassRenderMode.REFRACTION && shape is CornerBasedShape) {
                        val height = minOf(p.lensHeightDp.dp.toPx(), size.minDimension * .30f)
                        val amount = minOf(p.lensAmountDp.dp.toPx(), size.minDimension * .46f)
                        // Captured preview remains a single-sample lens. Avoid
                        // extra dispersion and transformed RenderNodes on OEM GPUs.
                        runCatching { lens(height, amount, depthEffect = false, chromaticAberration = false) }
                    }
                }
            },
        )
        else -> base
    }
    val renderer = refracted.glassFinish(env, shape, tint, surface = if (liveBackdrop) GlassSurface.CHROME else GlassSurface.CARD)
    // The direct shaders and captured layers stay geometrically stable during
    // touch and scroll. The spring animates the light only, not an offscreen
    // graphics layer, to avoid allocating/transforming buffers on taps.
    return this.glassTouch(env, enabled = touchGlow, renderer = renderer)
}

/** Chat text sits on a thicker readable material, with no per-message GPU backdrop. */
@Composable
fun Modifier.glassBubble(shape: Shape, tint: Color, mine: Boolean, fallback: Color): Modifier {
    val env = LocalGlass.current ?: return this.background(fallback, shape)
    val accent = if (mine) (if (tint == GlassAccent) env.accent else tint) else null
    val renderer = Modifier.clip(shape).glassFinish(env, shape, accent, surface = GlassSurface.MESSAGE)
    return this.glassTouch(env, enabled = true, renderer = renderer)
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
