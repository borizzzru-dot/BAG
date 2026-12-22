@file:OptIn(ExperimentalHazeMaterialsApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

/** Окружение темы Liquid Glass: источник размытия (фон) и признак тёмной темы. null — обычная тема. */
class GlassEnv(val state: HazeState, val dark: Boolean)

val LocalGlass = compositionLocalOf<GlassEnv?> { null }

/** «Жидкое стекло»: размытие того, что лежит под элементом, подсветка и светлая граница. В обычных темах ничего не меняет. */
@Composable
fun Modifier.glassPanel(shape: Shape = RoundedCornerShape(28.dp)): Modifier {
    val env = LocalGlass.current ?: return this
    val dark = env.dark
    val border = Color.White.copy(alpha = if (dark) 0.20f else 0.55f)
    return this
        .shadow(if (dark) 14.dp else 10.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) 0.45f else 0.14f), spotColor = Color(0xFF1B2F66).copy(alpha = if (dark) 0.55f else 0.22f))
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
        .shadow(if (mine) 6.dp else 4.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (dark) 0.35f else 0.10f), spotColor = (if (mine) tint else Color(0xFF1B2F66)).copy(alpha = if (dark) 0.45f else 0.30f))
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
) {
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
