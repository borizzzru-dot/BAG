@file:OptIn(ExperimentalHazeMaterialsApi::class)

package app.bag.messenger.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
        .clip(shape)
        .hazeEffect(env.state, HazeMaterials.thin(containerColor = Color.White.copy(alpha = if (dark) 0.08f else 0.50f)))
        .background(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.12f else 0.40f), Color.White.copy(alpha = if (dark) 0.03f else 0.18f))),
            shape,
        )
        .border(1.dp, Brush.verticalGradient(listOf(border, border.copy(alpha = 0.05f))), shape)
}
