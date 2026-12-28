package app.bag.messenger.ui.theme

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.io.File

class Wall(val key: String, val title: String, val light: List<Color>, val dark: List<Color>)

/** Готовые обои чата. «none» — фон темы, «pattern» — узор поверх фона темы, «custom» — своя картинка. */
val Walls: List<Wall> = listOf(
    Wall("w_sky", "Небо", listOf(Color(0xFFDCEBFF), Color(0xFFB9D6FF)), listOf(Color(0xFF0E1B33), Color(0xFF18304F))),
    Wall("w_mint", "Мята", listOf(Color(0xFFD9F5E5), Color(0xFFB8E8D0)), listOf(Color(0xFF0C2A22), Color(0xFF16403A))),
    Wall("w_sunset", "Закат", listOf(Color(0xFFFFE3CF), Color(0xFFFFC2D6)), listOf(Color(0xFF2B1530), Color(0xFF4A2030))),
    Wall("w_lilac", "Сирень", listOf(Color(0xFFE8DFFF), Color(0xFFD2C2FF)), listOf(Color(0xFF1C1535), Color(0xFF30245A))),
    Wall("w_sand", "Песок", listOf(Color(0xFFF6EBD2), Color(0xFFE9D5A8)), listOf(Color(0xFF2A2314), Color(0xFF3F351E))),
    Wall("w_night", "Ночь", listOf(Color(0xFFC9D4EA), Color(0xFF8FA3C8)), listOf(Color(0xFF05070D), Color(0xFF111A2E))),
)

fun customWallFile(ctx: android.content.Context) = File(ctx.filesDir, "chat_wallpaper.jpg")

/** Фон области сообщений. */
@Composable
fun ChatWallpaper(wall: String, modifier: Modifier = Modifier.fillMaxSize()) {
    val dark = LocalChatColors.current?.dark ?: false
    val ctx = LocalContext.current
    when {
        wall == "none" && LocalGardenChat.current -> GardenWallpaper(modifier)
        wall == "pattern" && LocalGardenChat.current -> GardenWallpaper(modifier)
        wall == "custom" -> {
            val file = remember(wall) { customWallFile(ctx) }
            val bitmap by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, file.lastModified()) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    app.bag.messenger.data.BoundedImages.decodeFile(file.path, 1600)?.asImageBitmap()
                }
            }
            val bmp = bitmap
            if (bmp != null) Box(modifier) {
                Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (dark) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
            }
        }
        wall == "pattern" -> Canvas(modifier.alpha(0.5f)) {
            val c = if (dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.06f)
            val step = 56f * density
            var y = step / 2; var row = 0
            while (y < size.height + step) {
                var x = if (row % 2 == 0) step / 2 else step
                while (x < size.width + step) {
                    drawCircle(c, radius = 5f * density, center = Offset(x, y))
                    drawCircle(c, radius = 2f * density, center = Offset(x + step / 2, y + step / 4))
                    x += step
                }
                y += step / 2; row++
            }
        }
        else -> Walls.firstOrNull { it.key == wall }?.let {
            Box(modifier.background(Brush.verticalGradient(if (dark) it.dark else it.light)))
        }
    }
}
