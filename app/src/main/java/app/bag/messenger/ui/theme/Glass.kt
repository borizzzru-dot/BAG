@file:OptIn(ExperimentalHazeMaterialsApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.shape.CornerBasedShape
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

/** Окружение темы Liquid Glass: источник размытия (фон) и признак тёмной темы. null — обычная тема. */
class GlassEnv(
    val state: HazeState, val dark: Boolean,
    /** Только Android 13+: слой фона для настоящего преломления (линза). На старых версиях null — работает размытие Haze. */
    val aurora: LayerBackdrop? = null, val content: LayerBackdrop? = null, val combined: Backdrop? = null,
)

val LocalGlass = compositionLocalOf<GlassEnv?> { null }

/** «Жидкое стекло»: размытие того, что лежит под элементом, подсветка и светлая граница. В обычных темах ничего не меняет. */
@Composable
fun Modifier.glassPanel(shape: Shape = RoundedCornerShape(28.dp)): Modifier {
    val env = LocalGlass.current ?: return this
    val dark = env.dark
    val border = Color.White.copy(alpha = if (dark) 0.20f else 0.55f)
    val bd = env.combined
    if (bd != null && shape is CornerBasedShape) {
        // Настоящее жидкое стекло: то, что под панелью, размывается, насыщается и преломляется по краям, как через линзу
        return this
            .outerGlow(shape, Color(0xFF1B2F66).copy(alpha = if (dark) 0.50f else 0.20f), spread = if (dark) 16.dp else 14.dp, dy = 5.dp)
            .drawBackdrop(
                backdrop = bd,
                shape = { shape },
                effects = {
                    vibrancy()
                    blur(8.dp.toPx())
                    lens(12.dp.toPx(), 24.dp.toPx())
                },
                onDrawSurface = {
                    drawRect(Color.White.copy(alpha = if (dark) 0.07f else 0.30f))
                },
            )
            .border(1.dp, Brush.verticalGradient(listOf(border, border.copy(alpha = 0.05f))), shape)
    }
    return this
        .outerGlow(shape, Color(0xFF1B2F66).copy(alpha = if (dark) 0.50f else 0.20f), spread = if (dark) 16.dp else 14.dp, dy = 5.dp)
        .clip(shape)
        .hazeEffect(env.state, HazeMaterials.thin(containerColor = Color.White.copy(alpha = if (dark) 0.08f else 0.50f)))
        .background(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.12f else 0.40f), Color.White.copy(alpha = if (dark) 0.03f else 0.18f))),
            shape,
        )
        .border(1.dp, Brush.verticalGradient(listOf(border, border.copy(alpha = 0.05f))), shape)
}

/**
 * Пузырь сообщения в теме Liquid Glass: полупрозрачная заливка с градиентом, мягкая тень и светлый блик по верхней кромке.
 * Вне темы Liquid Glass возвращает [fallback] — прежнюю сплошную заливку.
 */
@Composable
fun Modifier.glassBubble(shape: Shape, tint: Color, mine: Boolean, fallback: Color): Modifier {
    val env = LocalGlass.current ?: return this.background(fallback, shape)
    val dark = env.dark
    val top = if (mine) tint.copy(alpha = if (dark) 0.62f else 0.55f) else Color.White.copy(alpha = if (dark) 0.16f else 0.78f)
    val bottom = if (mine) tint.copy(alpha = if (dark) 0.38f else 0.30f) else Color.White.copy(alpha = if (dark) 0.07f else 0.46f)
    val edge = Color.White.copy(alpha = if (dark) 0.30f else 0.85f)
    return this
        .outerGlow(shape, (if (mine) tint else Color(0xFF1B2F66)).copy(alpha = if (dark) 0.40f else 0.24f), spread = 9.dp, dy = 3.dp, layers = 4)
        .background(Brush.verticalGradient(listOf(top, bottom)), shape)
        .border(1.dp, Brush.verticalGradient(listOf(edge, edge.copy(alpha = 0.06f))), shape)
}

/**
 * Верхняя панель. В теме Liquid Glass — парящая стеклянная «капсула» с отступами от краёв,
 * в остальных темах — обычный TopAppBar.
 */
@Composable
fun GlassTopAppBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    /** Тонкая панель: ниже и с более мелким заголовком (главный экран). */
    compact: Boolean = false,
) {
    if (compact) {
        val glass = LocalGlass.current != null
        val row: @Composable () -> Unit = {
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                navigationIcon()
                androidx.compose.foundation.layout.Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.MaterialTheme.typography.titleMedium) { title() }
                }
                actions()
            }
        }
        if (glass) Box(Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 2.dp).glassPanel(RoundedCornerShape(24.dp))) { row() }
        else Box(Modifier.fillMaxWidth().background(androidx.compose.material3.MaterialTheme.colorScheme.surface).statusBarsPadding()) { row() }
        return
    }
    if (LocalGlass.current == null) {
        TopAppBar(title = title, navigationIcon = navigationIcon, actions = actions)
        return
    }
    Box(Modifier.statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp).glassPanel(RoundedCornerShape(30.dp))) {
        TopAppBar(
            title = title, navigationIcon = navigationIcon, actions = actions,
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
        )
    }
}

/**
 * Мягкая тень строго СНАРУЖИ фигуры. Системная тень (Modifier.shadow) просвечивает сквозь полупрозрачное стекло
 * и даёт грязные тёмные пятна внутри, поэтому рисуем свою и вырезаем из неё область самой фигуры.
 */
fun Modifier.outerGlow(shape: Shape, color: Color, spread: Dp = 12.dp, dy: Dp = 4.dp, layers: Int = 5): Modifier = drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    val hole = Path().apply { addOutline(outline) }
    val r = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
    val sp = spread.toPx(); val off = dy.toPx()
    clipPath(hole, ClipOp.Difference) {
        for (i in 1..layers) {
            val f = i / layers.toFloat()
            val grow = sp * f
            drawRoundRect(
                color.copy(alpha = color.alpha * (1f - f) * 0.55f),
                topLeft = Offset(-grow, -grow + off),
                size = Size(size.width + 2 * grow, size.height + 2 * grow),
                cornerRadius = CornerRadius(r + grow),
            )
        }
    }
}

/** Помечает содержимое экрана источником для размытия: панели темы Liquid Glass размывают то, что прокручивается под ними. */
@Composable
fun Modifier.glassSource(): Modifier {
    val env = LocalGlass.current ?: return this
    val c = env.content
    return this.hazeSource(env.state).let { if (c != null) it.layerBackdrop(c) else it }
}

/** Карточка в списке (строка чата) в теме Liquid Glass: стеклянная плашка. Вне темы — обычный фон. */
@Composable
fun Modifier.glassCard(shape: Shape, selected: Boolean, fallback: Color): Modifier {
    if (LocalGlass.current == null) return this.background(fallback)
    return this.padding(horizontal = 10.dp, vertical = 3.dp).glassBubble(shape, GlassAccent, selected, fallback)
}

/** Высота нижней панели навигации, под которую уходит список (только в теме Liquid Glass на вкладке «Чаты»). */
val LocalBottomInset = androidx.compose.runtime.compositionLocalOf { 0.dp }
