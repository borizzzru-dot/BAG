package app.bag.messenger.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Settings
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.glassPanel

/** Settings screen inspired by the visual-texture controls shown by the user. */
@Composable
fun GlassVisualTextureSection() {
    val repo = LocalRepo.current
    val state by repo.state.collectAsStateWithLifecycle()
    val cfg = state.settings
    Column(Modifier.fillMaxWidth()) {
        if (cfg.palette != "glass") {
            SettingsTile(Modifier.padding(12.dp, 8.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Liquid Glass", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Полупрозрачные панели с мягким светом и преломлением. Включите тему, чтобы увидеть эффекты во всём BAG.",
                        style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { repo.updateSettings { it.copy(palette = "glass") } }, modifier = Modifier.fillMaxWidth()) {
                        Text("Применить Liquid Glass")
                    }
                }
            }
        }
        GlassVisualTextureOptions(cfg) { change -> repo.updateSettings(change) }
    }
}

@Composable
internal fun GlassVisualTextureOptions(cfg: Settings, onChange: ((Settings) -> Settings) -> Unit) {
    SwitchRow("Высококачественные текстуры",
        "Размытие, световые кромки и преломление на поддерживаемых устройствах. При необходимости BAG использует облегчённый эффект.",
        cfg.glassQuality != "soft") { enabled ->
        onChange { it.copy(glassQuality = if (enabled) "realistic" else "soft") }
    }
    TexturePreview(cfg.glassQuality)
    val modes = listOf(
        Triple("realistic", "Реалистичный", "Более заметное преломление и световые блики."),
        Triple("natural", "Естественный", "Умеренная глубина и более спокойные отражения."),
        Triple("soft", "Мягкий", "Лёгкое матовое стекло, меньше эффектов."),
    )
    SettingsTile(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column {
            modes.forEach { (key, label, description) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .selectable(selected = cfg.glassQuality == key, role = Role.RadioButton) {
                        onChange { it.copy(glassQuality = key) }
                    }.padding(horizontal = 15.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    RadioButton(selected = cfg.glassQuality == key, onClick = null)
                }
                if (key != modes.last().first) androidx.compose.material3.HorizontalDivider(Modifier.padding(horizontal = 15.dp),
                    color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    SwitchRow("Светится при касании", "Краткий световой эффект на интерактивных стеклянных элементах.",
        cfg.glassTouchGlow) { value -> onChange { it.copy(glassTouchGlow = value) } }
    Text(if (Build.VERSION.SDK_INT >= 33) "На Android 13 и новее поддерживается полноценная линза при наличии ресурсов устройства."
        else "На этой версии Android применяется безопасное матовое стекло без полноценной линзы.",
        Modifier.padding(horizontal = 18.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TexturePreview(quality: String) {
    // Original abstract copper/violet illustration, not a third-party wallpaper.
    val glass = LocalGlass.current != null
    val radius = RoundedCornerShape(24.dp)
    val fill = if (quality == "soft") .23f else if (quality == "natural") .17f else .10f
    val rim = if (quality == "realistic") .62f else .38f
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).aspectRatio(1.85f)
        .clip(radius).background(Brush.linearGradient(listOf(Color(0xFF291B30), Color(0xFF9A552D), Color(0xFFCB8B63), Color(0xFF3E294F))))){
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFFFFC58D).copy(alpha = .45f), Color.Transparent))))
        Row(Modifier.align(Alignment.Center).fillMaxWidth(.88f), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(40.dp))
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = fill + .12f), Color.White.copy(alpha = fill))))
                .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = rim), Color.White.copy(alpha = .12f))), RoundedCornerShape(40.dp)),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(26.dp), tint = Color.White)
                Icon(Icons.Outlined.Edit, null, Modifier.size(26.dp), tint = Color.White)
                Icon(Icons.Outlined.Search, null, Modifier.size(26.dp), tint = Color.White)
            }
            Box(Modifier.size(60.dp).clip(CircleShape)
                .background(Color.White.copy(alpha = fill + .08f))
                .border(1.dp, Color.White.copy(alpha = rim), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(28.dp), tint = Color(0xFFFFE0A4))
            }
        }
        Text(if (glass) "Liquid Glass · пример текстуры" else "Предпросмотр Liquid Glass",
            Modifier.align(Alignment.BottomCenter).padding(10.dp), color = Color.White,
            style = MaterialTheme.typography.labelSmall)
    }
}
