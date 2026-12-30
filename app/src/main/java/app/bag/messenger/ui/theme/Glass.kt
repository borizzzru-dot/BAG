package app.bag.messenger.ui.theme

import app.bag.messenger.i18n.tr

import android.view.View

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
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.ExperimentalComposeUiApi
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import app.bag.messenger.data.GlassCustomization
import app.bag.messenger.ui.common.MAIN_GLASS_TOP_INSET_DP
import app.bag.messenger.ui.common.MAIN_CHROME_PADDING_DP
import app.bag.messenger.ui.common.mainChromeHeight
import app.bag.messenger.ui.common.MAIN_TOP_BAR_HEIGHT_DP
import com.kyant.backdrop.Backdrop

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
    val customization: GlassCustomization = GlassCustomization(),
    val materialTint: Color? = null,
)

val LocalGlass = compositionLocalOf<GlassEnv?> { null }

@Composable
internal fun glassWindowHeight(base: Dp): Dp = LocalGlass.current?.let {
    scaledGlassHeight(base.value, it.customization.scale).dp
} ?: base

@Composable
internal fun glassSpacing(base: Dp): Dp = LocalGlass.current?.let {
    (base.value * it.customization.scale.coerceIn(85,120) / 100f).dp
} ?: base

private data class ScaledGlassCorner(val source: CornerSize, val factor: Float) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float =
        (source.toPx(shapeSize, density) * factor).coerceIn(0f, shapeSize.minDimension * .5f)
}

internal fun customizedGlassShape(shape: Shape, corners: Int): Shape {
    // Circle geometry is intentional for avatars and icon controls.
    if (shape == CircleShape || shape !is CornerBasedShape || corners == 100) return shape
    val factor = corners.coerceIn(60,150) / 100f
    return shape.copy(
        topStart = ScaledGlassCorner(shape.topStart, factor),
        topEnd = ScaledGlassCorner(shape.topEnd, factor),
        bottomEnd = ScaledGlassCorner(shape.bottomEnd, factor),
        bottomStart = ScaledGlassCorner(shape.bottomStart, factor),
    )
}

/** Actual compact main search/header capsule height, including minimum interactive icon height. */
@Composable
internal fun mainNavigationChromeHeight(): Dp = mainChromeHeight(
    glassWindowHeight(MAIN_TOP_BAR_HEIGHT_DP.dp).value,
    glassSpacing(MAIN_CHROME_PADDING_DP.dp).value,
).dp

/** For a surrounding Surface, use this same shape for Surface clipping and the glass renderer. */
@Composable
internal fun glassShape(shape: Shape): Shape = LocalGlass.current?.let {
    customizedGlassShape(shape, it.customization.corners)
} ?: shape

private fun GlassEnv.frost(tint: Color?, surface: GlassSurface): Color {
    val neutral = Color(if (dark) GlassDarkFrost else GlassLightFrost)
    // Accent colour influences the glass, but can never replace the contrast scrim.
    val mix = if (surface == GlassSurface.MESSAGE) 0.07f else 0.035f
    val chosen = tint ?: materialTint
    val c = if (chosen != null) lerp(neutral, chosen.copy(alpha = 1f), mix) else neutral
    return c.copy(alpha = profile.surfaceAlpha(dark, surface))
}

/** Directional but quiet, shape-conforming rim using the proven Compose border pipeline. */
private fun GlassEnv.rim() = Brush.linearGradient(
    0f to Color.White.copy(alpha = (if (dark) .78f else .86f) * profile.highlightScale),
    .24f to lerp(Color(0xFFE8F7FF), materialTint ?: Color(0xFFE8F7FF), .35f).copy(alpha = (if (dark) .35f else .42f) * profile.highlightScale),
    .50f to Color(0xFFD3E5F5).copy(alpha = .10f * profile.highlightScale),
    .76f to Color(0xFFD8ECFF).copy(alpha = (if (dark) .18f else .24f) * profile.highlightScale),
    1f to lerp(Color(if (dark) 0xFF9EC5EC else 0xFF5481AB), materialTint ?: Color(if (dark) 0xFF9EC5EC else 0xFF5481AB), .5f).copy(alpha = (if (dark) .44f else .36f) * profile.highlightScale),
)

private fun GlassEnv.innerSheen() = Brush.linearGradient(
    0f to Color.White.copy(alpha = (if (dark) .16f else .30f) * profile.highlightScale),
    .45f to Color.Transparent,
    .70f to Color.Transparent,
    1f to lerp(Color(0xFFB9E7FF), materialTint ?: Color(0xFFB9E7FF), .4f).copy(alpha = (if (dark) .14f else .24f) * profile.highlightScale),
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
                Color.White.copy(alpha = (if (env.dark) 0.025f else 0.18f) * env.profile.highlightScale),
                Color.White.copy(alpha = (if (env.dark) 0.012f else 0.08f) * env.profile.highlightScale),
                Color.Transparent,
            ),
            center = Offset(size.width * 0.10f, -size.height * 0.12f),
            radius = maxOf(near * 1.45f, size.width * 0.56f),
        )
        val colored = Brush.radialGradient(
            colors = listOf(
                lerp(env.accent, Color(0xFFB8E7FE), 0.35f).copy(alpha = (if (env.dark) 0.025f else 0.055f) * env.profile.highlightScale),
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
private fun Modifier.glassTouch(env: GlassEnv, enabled: Boolean, renderer: Modifier): Modifier {
    if (!enabled || !env.touchGlow) return then(renderer)
    val press = remember { mutableStateOf<Offset?>(null) }
    return then(renderer)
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
                    listOf(glow.copy(alpha = (if (env.dark) 0.06f else 0.08f) * env.profile.highlightScale), Color.Transparent),
                    center = point, radius = radius,
                ),
                radius = radius, center = point,
            )
        }
}

/**
 * Actual rounded refraction of the shared bounded texture, sampled as pixels
 * before an ordinary canvas bitmap draw. No dynamic GPU shader or capture.
 * Nested badges, messages and different windows retain only the shape finish.
 */
@Composable
fun Modifier.glassPanel(
    shape: Shape = RoundedCornerShape(28.dp),
    liveBackdrop: Boolean = true,
    tint: Color? = null,
    touchGlow: Boolean = true,
    opticalBackdrop: Boolean = true,
    shapeAdjusted: Boolean = false,
): Modifier {
    val env = LocalGlass.current ?: return this
    val p = env.profile
    val sameWindow = env.ambientView == null || LocalView.current.rootView === env.ambientView.rootView
    val resolved = if (shapeAdjusted) shape else customizedGlassShape(shape, env.customization.corners)
    val optical = opticalBackdrop && sameWindow && env.ambientViewport != null &&
        p.mode != GlassRenderMode.FROSTED && resolved is CornerBasedShape
    val base = Modifier.clip(resolved)
    val refracted = if (optical && resolved is CornerBasedShape) base.opticalAmbientLens(env, resolved, chrome = liveBackdrop)
        else base
    val renderer = refracted.glassFinish(env, resolved, tint, surface = if (liveBackdrop) GlassSurface.CHROME else GlassSurface.CARD)
    return this.glassTouch(env, enabled = touchGlow, renderer = renderer)
}

/** Chat text sits on a thicker readable material, with no per-message GPU backdrop. */
@Composable
fun Modifier.glassBubble(shape: Shape, tint: Color, mine: Boolean, fallback: Color): Modifier {
    val env = LocalGlass.current ?: return this.background(fallback, shape)
    val accent = if (mine) (if (tint == GlassAccent) env.accent else tint) else null
    val resolved = customizedGlassShape(shape, env.customization.corners)
    val renderer = Modifier.clip(resolved).glassFinish(env, resolved, accent, surface = GlassSurface.MESSAGE)
    return this.glassTouch(env, enabled = true, renderer = renderer)
}

/**
 * Measured floating app bar; content is never drawn underneath the title or
 * actions. A compact bar can grow with accessibility/font settings.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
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
                Modifier.fillMaxWidth().heightIn(min = mainNavigationChromeHeight())
                    .testTag("bag-main-top-bar").semantics {
                        testTagsAsResourceId = true
                        contentDescription = tr("Верхняя панель")
                    }
                    .padding(horizontal = 4.dp, vertical = glassSpacing(MAIN_CHROME_PADDING_DP.dp)),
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
            Box(Modifier.statusBarsPadding().padding(horizontal = MAIN_GLASS_TOP_INSET_DP.dp, vertical = 4.dp)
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
            expandedHeight = glassWindowHeight(64.dp),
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
