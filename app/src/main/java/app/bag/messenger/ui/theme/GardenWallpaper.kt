package app.bag.messenger.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate

/** Original BAG line art. No external image assets or network lookup. */
@Composable
fun GardenWallpaper(modifier: Modifier) {
    Canvas(modifier.background(Brush.linearGradient(listOf(
        Color(0xFFF0ECC5), Color(0xFFDEEAC7), Color(0xFFC0E4C8), Color(0xFFB6DECB)
    )))) {
        val c = Color(0xFF658C69).copy(alpha = .18f)
        val step = 74f * density
        val stroke = 1.25f * density
        fun line(a: Offset, b: Offset) = drawLine(c, a, b, stroke, StrokeCap.Round)
        fun shape(path: Path) = drawPath(path, c, style = Stroke(stroke, cap = StrokeCap.Round))
        fun circle(x: Float, y: Float, r: Float) = drawCircle(c, r, Offset(x, y), style = Stroke(stroke))
        val u = density * 1.1f
        var row = 0
        var y = -step / 4
        while (y < size.height + step) {
            var col = 0
            var x = if (row % 2 == 0) step / 3 else 0f
            while (x < size.width + step) {
                val motif = (row * 5 + col * 7) % 9
                val angle = ((row * 17 + col * 23) % 48 - 24).toFloat()
                translate(x, y) {
                    rotate(angle, Offset.Zero) {
                        when (motif) {
                            0 -> { // leaf and stem
                                val p = Path().apply { moveTo(0f, 13*u); quadraticBezierTo(-19*u, -8*u, 0f, -22*u); quadraticBezierTo(19*u,-8*u,0f,13*u); close() }
                                shape(p); line(Offset(0f, 19*u), Offset(0f,-12*u)); line(Offset.Zero,Offset(8*u,-6*u))
                            }
                            1 -> { // little cat
                                shape(Path().apply { moveTo(-15*u, -5*u); lineTo(-14*u,-19*u); lineTo(-4*u,-12*u); quadraticBezierTo(0f,-14*u,5*u,-12*u); lineTo(15*u,-19*u); lineTo(15*u,-4*u); quadraticBezierTo(20*u,14*u,0f,15*u); quadraticBezierTo(-20*u,14*u,-15*u,-5*u); close() })
                                circle(-6*u,1*u,1.2f*u); circle(6*u,1*u,1.2f*u); line(Offset(-3*u,7*u),Offset(3*u,7*u))
                            }
                            2 -> { // flower
                                circle(0f,0f,4*u)
                                for (i in 0..4) rotate(i * 72f, Offset.Zero) {
                                    drawOval(c, Offset(-5*u,-17*u), Size(10*u,13*u), style = Stroke(stroke))
                                }
                                line(Offset(0f,17*u),Offset(0f,23*u))
                            }
                            3 -> { // fish
                                shape(Path().apply { moveTo(-19*u,0f); quadraticBezierTo(-3*u,-19*u,12*u,0f); quadraticBezierTo(-3*u,19*u,-19*u,0f); close() })
                                shape(Path().apply { moveTo(12*u,0f); lineTo(21*u,-9*u); lineTo(21*u,9*u); close() }); circle(-10*u,-1*u,1.4f*u)
                            }
                            4 -> { // butterfly
                                shape(Path().apply { moveTo(0f,0f); cubicTo(-25*u,-29*u,-29*u,6*u,0f,8*u); cubicTo(28*u,6*u,25*u,-29*u,0f,0f); close() })
                                line(Offset(0f,-5*u),Offset(0f,14*u)); line(Offset(0f,-5*u),Offset(-5*u,-13*u)); line(Offset(0f,-5*u),Offset(5*u,-13*u))
                            }
                            5 -> { // cloud
                                shape(Path().apply { moveTo(-19*u,5*u); cubicTo(-24*u,-4*u,-13*u,-12*u,-8*u,-7*u); cubicTo(-6*u,-23*u,9*u,-18*u,11*u,-7*u); cubicTo(24*u,-7*u,24*u,10*u,13*u,10*u); lineTo(-12*u,10*u); quadraticBezierTo(-19*u,10*u,-19*u,5*u); close() })
                            }
                            6 -> { // sprig
                                line(Offset(-9*u,18*u),Offset(9*u,-19*u))
                                for (i in 0..2) {
                                    val a = (-9+i*6)*u; val b = (15-i*10)*u
                                    shape(Path().apply { moveTo(a,b); quadraticBezierTo(a-14*u,b-7*u,a-10*u,b-15*u); quadraticBezierTo(a+2*u,b-10*u,a,b) })
                                    shape(Path().apply { moveTo(a,b); quadraticBezierTo(a+17*u,b-5*u,a+12*u,b-13*u); quadraticBezierTo(a+4*u,b-9*u,a,b) })
                                }
                            }
                            7 -> { // sun
                                circle(0f,0f,8*u)
                                for (i in 0..7) rotate(i * 45f, Offset.Zero) { line(Offset(0f,-13*u),Offset(0f,-19*u)) }
                            }
                            else -> { // paw
                                drawOval(c, Offset(-8*u,0f), Size(16*u,12*u), style = Stroke(stroke))
                                circle(-13*u,-5*u,3.8f*u); circle(-5*u,-12*u,3.8f*u)
                                circle(5*u,-12*u,3.8f*u); circle(13*u,-5*u,3.8f*u)
                            }
                        }
                    }
                    circle(step*.33f,step*.17f,1.6f*u)
                }
                x += step; col++
            }
            y += step*.82f; row++
        }
    }
}
