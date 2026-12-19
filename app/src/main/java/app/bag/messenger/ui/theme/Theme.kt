package app.bag.messenger.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun BagTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, shapes = BagShapes, content = content)
}
