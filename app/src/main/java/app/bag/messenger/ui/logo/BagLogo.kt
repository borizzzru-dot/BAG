package app.bag.messenger.ui.logo

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.bag.messenger.R
import kotlin.math.PI
import kotlin.math.sin

/**
 * Анимированный знак BAG (оригинальный логотип приложения):
 *  - мягкое «дыхание» (масштаб + лёгкий поворот);
 *  - блик, пробегающий по лентам;
 *  - три точки в центре «печатают» (подпрыгивают по очереди).
 * Все анимации лёгкие: только graphicsLayer и рисование поверх готового битмапа.
 */
@Composable
fun BagLogo(modifier: Modifier = Modifier, size: Dp = 160.dp, animated: Boolean = true) {
    val bmp: ImageBitmap = ImageBitmap.imageResource(R.drawable.bag_logo)
    val t = rememberInfiniteTransition(label = "bag-logo")
    val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe")
    val sweep by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3600, easing = LinearEasing)), label = "sweep")
    val dots by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "dots")

    val b = if (animated) breathe else 0f
    val painter = remember(bmp) { BitmapPainter(bmp) }

    Image(
        painter = painter,
        contentDescription = "BAG",
        contentScale = ContentScale.Fit,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = 1f + 0.035f * b
                scaleX = s; scaleY = s
                rotationZ = -3f + 6f * b
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .clip(RoundedCornerShape(size * 0.22f))
            .drawWithContent {
                drawContent()
                if (!animated) return@drawWithContent
                val w = this.size.width
                val h = this.size.height

                // 1) Блик: диагональная светлая полоса, режется по непрозрачным пикселям
                val x = -w * 0.6f + (w * 2.2f) * sweep
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.28f), Color.Transparent),
                        start = Offset(x, 0f), end = Offset(x + w * 0.5f, h * 0.5f),
                    ),
                    blendMode = BlendMode.SrcAtop,
                )

                // 2) Три точки в центре (в исходной картинке 860x860: y=438, x=353/431/510, r≈27)
                val k = w / 860f
                val cy = 438f * k
                val xs = floatArrayOf(353f, 431f, 510f)
                val r = 28f * k
                // закрашиваем исходные точки цветом фона центра
                for (px in xs) drawCircle(Color(0xFF14002F), radius = r * 1.25f, center = Offset(px * k, cy))
                xs.forEachIndexed { i, px ->
                    val phase = ((dots - i * 0.18f) % 1f + 1f) % 1f
                    val bounce = if (phase < 0.4f) sin(phase / 0.4f * PI.toFloat()) else 0f
                    drawCircle(
                        color = Color(0xFFF1E4FF),
                        radius = r * (0.9f + 0.18f * bounce),
                        center = Offset(px * k, cy - bounce * 16f * k),
                    )
                }
            },
    )
}
