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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Settings
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.GlassEnv
import app.bag.messenger.ui.theme.GlassRenderMode
import app.bag.messenger.ui.theme.GlassAmbientViewport
import app.bag.messenger.ui.theme.opticalAmbientSource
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
    // Sample an independent abstract background, not itself or the foreground icons.
    // This is the same renderer and quality selected for the application.
    val appGlass = LocalGlass.current
    val viewport = remember { mutableStateOf<GlassAmbientViewport?>(null) }
    val currentView = LocalView.current
    val accent = Color(0xFFFFC18B)
    val previewGlass = appGlass?.let { GlassEnv(true, it.profile, it.touchGlow, accent,
        lightOffset = it.lightOffset, ambientViewport = viewport, ambientView = currentView) }
    val radius = RoundedCornerShape(24.dp)
    val fill = if (quality == "soft") .23f else if (quality == "natural") .17f else .10f
    val pill = RoundedCornerShape(40.dp)
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).aspectRatio(1.85f).clip(radius)) {
        Box(Modifier.matchParentSize()
            .background(Brush.linearGradient(listOf(Color(0xFF26132E), Color(0xFF945034), Color(0xFFF0A36C), Color(0xFF37234E))))
            .opticalAmbientSource(viewport, true, accent, preview = true))
        CompositionLocalProvider(LocalGlass provides previewGlass) {
            Row(Modifier.align(Alignment.Center).fillMaxWidth(.88f), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val capsuleFinish = if (previewGlass != null) Modifier.glassPanel(pill)
                else Modifier.clip(pill).background(Color.White.copy(alpha = fill)).border(1.dp, Color.White.copy(alpha=.65f), pill)
                Row(Modifier.weight(1f).heightIn(min = 60.dp).semantics { contentDescription = "Демонстрация стекла: капсула" }.then(capsuleFinish),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(26.dp), tint = Color.White)
                    Icon(Icons.Outlined.Edit, null, Modifier.size(26.dp), tint = Color.White)
                    Icon(Icons.Outlined.Search, null, Modifier.size(26.dp), tint = Color.White)
                }
                val circleFinish = if (previewGlass != null) Modifier.glassPanel(CircleShape)
                else Modifier.clip(CircleShape).background(Color.White.copy(alpha = fill)).border(1.dp, Color.White.copy(alpha=.65f), CircleShape)
                Box(Modifier.size(60.dp).semantics { contentDescription = "Демонстрация стекла: круг" }.then(circleFinish),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(28.dp), tint = Color(0xFFFFE0A4))
                }
            }
        }
        Text(when (appGlass?.profile?.mode) {
            GlassRenderMode.REFRACTION -> "Liquid Glass · преломление"
            GlassRenderMode.BLUR -> "Liquid Glass · размытие"
            GlassRenderMode.FROSTED -> "Liquid Glass · мягкий режим"
            null -> "Предпросмотр Liquid Glass"
        },
            Modifier.align(Alignment.BottomCenter).padding(10.dp), color = Color.White,
            style = MaterialTheme.typography.labelSmall)
    }
}
