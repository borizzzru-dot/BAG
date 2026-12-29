package app.bag.messenger.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.bag.messenger.data.GlassCustomization
import app.bag.messenger.data.normalizeGlassColor
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.GlassEnv
import app.bag.messenger.ui.theme.GlassRenderMode
import app.bag.messenger.ui.theme.GlassAmbientViewport
import app.bag.messenger.ui.theme.opticalAmbientSource
import app.bag.messenger.ui.theme.glassPanel
import app.bag.messenger.ui.theme.glassAccent
import app.bag.messenger.ui.theme.parseAccent
import app.bag.messenger.ui.theme.rememberResolvedGlassProfile
import app.bag.messenger.ui.theme.glassWindowHeight
import app.bag.messenger.ui.theme.GlassDarkText
import app.bag.messenger.ui.theme.GlassLightText
import kotlin.math.roundToInt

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
    var draft by remember(cfg.glassCustomization) { mutableStateOf(cfg.glassCustomization.normalized()) }
    TexturePreview(cfg.copy(glassCustomization = draft))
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
    FineGlassControls(draft, onDraft = { draft = it }, onCommit = { next ->
        onChange { it.copy(glassCustomization = next.normalized()) }
    })
    SwitchRow("Светится при касании", "Краткий световой эффект на интерактивных стеклянных элементах.",
        cfg.glassTouchGlow) { value -> onChange { it.copy(glassTouchGlow = value) } }
    TextButton(onClick = {
        draft = GlassCustomization()
        onChange { it.copy(glassQuality = "realistic", glassTouchGlow = true, glassCustomization = GlassCustomization()) }
    }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { Text("Сбросить настройки стекла") }
    Text(if (Build.VERSION.SDK_INT >= 33) "На Android 13 и новее поддерживается полноценная линза при наличии ресурсов устройства."
        else "На этой версии Android применяется безопасное матовое стекло без полноценной линзы.",
        Modifier.padding(horizontal = 18.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Slider updates the sample live, but saves one small settings transaction when released. */
@Composable
private fun FineGlassControls(
    cfg: GlassCustomization,
    onDraft: (GlassCustomization) -> Unit,
    onCommit: (GlassCustomization) -> Unit,
) {
    fun commit(next: GlassCustomization) { onDraft(next); onCommit(next) }
    val colors = listOf(
        "theme" to "Из темы",
        "#58A6FF" to "Лёд",
        "#30BDA7" to "Мята",
        "#9B74DC" to "Аметист",
        "#E39052" to "Янтарь",
        "#DF7BA8" to "Розовое",
        "#7E899A" to "Дымчатое",
    )
    var hex by remember(cfg.color) { mutableStateOf(if (cfg.color == "theme") "" else cfg.color) }
    val validated = normalizeGlassColor(hex)?.takeUnless { it == "theme" }
    SettingsTile(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Цвет стекла", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Оттенок оптического фона, панелей и акцентных элементов. Контраст текста адаптируется автоматически.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                colors.forEach { (key, label) ->
                    FilterChip(
                        selected = cfg.color == key,
                        onClick = { commit(cfg.copy(color = key)) },
                        label = { Text(label) },
                        leadingIcon = {
                            Box(Modifier.size(18.dp).clip(CircleShape)
                                .background(parseAccent(key) ?: MaterialTheme.colorScheme.primary)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                        },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = hex, onValueChange = { hex = it.take(7) },
                    modifier = Modifier.weight(1f),
                    singleLine = true, label = { Text("HEX-цвет") },
                    placeholder = { Text("#58A6FF") },
                    isError = hex.isNotBlank() && validated == null,
                )
                TextButton(onClick = { validated?.let { commit(cfg.copy(color = it)) } }, enabled = validated != null) {
                    Text("Применить")
                }
            }
        }
    }
    SettingsTile(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text("Геометрия панелей", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            GlassSlider("Размер окошек", "Высота существующих стеклянных панелей, без изменения размера шрифта.",
                cfg.scale, 85..120, 5, { onDraft(cfg.copy(scale = it)) }) { onCommit(cfg.copy(scale = it)) }
            GlassSlider("Округлость", "Форма стеклянных окон; круглые аватары и кнопки остаются круглыми.",
                cfg.corners, 60..150, 10, { onDraft(cfg.copy(corners = it)) }) { onCommit(cfg.copy(corners = it)) }
        }
    }
    SettingsTile(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text("Оптический материал", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            GlassSlider("Прозрачность", "Более прозрачные или плотные поверхности. Читаемость сообщений сохраняется.",
                cfg.transparency, 0..100, 10, { onDraft(cfg.copy(transparency = it)) }, enabled = !cfg.readable) { onCommit(cfg.copy(transparency = it)) }
            GlassSlider("Размытие", "Мягкость оптического фона в поддерживаемых режимах.",
                cfg.blur, 0..100, 10, { onDraft(cfg.copy(blur = it)) }, enabled = !cfg.readable) { onCommit(cfg.copy(blur = it)) }
            GlassSlider("Преломление", "Глубина линзы по краям панели на совместимых устройствах.",
                cfg.depth, 0..100, 10, { onDraft(cfg.copy(depth = it)) }, enabled = !cfg.readable) { onCommit(cfg.copy(depth = it)) }
            GlassSlider("Световые блики", "Интенсивность световой кромки и отражений.",
                cfg.highlight, 0..100, 10, { onDraft(cfg.copy(highlight = it)) }, enabled = !cfg.readable) { onCommit(cfg.copy(highlight = it)) }
        }
    }
    SwitchRow("Повышенная читаемость", "Более плотное матовое стекло без преломления. Системная настройка высокого контраста также учитывается.",
        cfg.readable) { commit(cfg.copy(readable = it)) }
}

@Composable
private fun GlassSlider(
    label: String, hint: String, value: Int, range: IntRange, increment: Int,
    onValue: (Int) -> Unit, enabled: Boolean = true, onFinished: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text("$value%", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val finish by androidx.compose.runtime.rememberUpdatedState(onFinished)
    var latest by remember(value) { mutableStateOf(value) }
    Slider(
        value = latest.toFloat(), onValueChange = { latest = it.roundToInt().coerceIn(range); onValue(latest) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = ((range.last - range.first) / increment - 1).coerceAtLeast(0),
        onValueChangeFinished = { finish(latest) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
    )
}

@Composable
private fun TexturePreview(cfg: Settings) {
    // Same independent ambient raster, same measured shape/rim and same fallback
    // as the application. A preview is available even before applying Liquid Glass.
    val appGlass = LocalGlass.current
    val systemDark = isSystemInDarkTheme()
    var dark by remember { mutableStateOf(appGlass?.dark ?: systemDark) }
    val custom = cfg.glassCustomization.normalized()
    val tint = parseAccent(custom.color)
    val accent = glassAccent(dark, tint ?: parseAccent(cfg.accent))
    val rawAccent = tint ?: accent
    val profile = rememberResolvedGlassProfile(true, cfg.glassQuality, custom)
    val viewport = remember { mutableStateOf<GlassAmbientViewport?>(null) }
    val currentView = LocalView.current
    val previewGlass = remember(dark, profile, cfg.glassTouchGlow, accent, viewport, currentView, custom, tint) {
        GlassEnv(dark, profile, cfg.glassTouchGlow, accent, ambientViewport = viewport, ambientView = currentView,
            customization = custom, materialTint = tint)
    }
    val radius = RoundedCornerShape(24.dp)
    val fg = Color(if (dark) GlassDarkText else GlassLightText)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !dark, onClick = { dark = false }, label = { Text("Светлый пример") })
        FilterChip(selected = dark, onClick = { dark = true }, label = { Text("Тёмный пример") })
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(radius)) {
        Box(Modifier.matchParentSize()
            .background(Brush.linearGradient(if (dark) listOf(Color(0xFF08111E), Color(0xFF192C40))
                else listOf(Color(0xFFE8F5FC), Color(0xFFF6F3FE))))
            .opticalAmbientSource(viewport, dark, rawAccent))
        CompositionLocalProvider(LocalGlass provides previewGlass) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = glassWindowHeight(60.dp))
                        .semantics { contentDescription = "Демонстрация стекла: капсула" }
                        .glassPanel(RoundedCornerShape(40.dp)),
                        horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(25.dp), tint = fg)
                        Icon(Icons.Outlined.Edit, null, Modifier.size(25.dp), tint = fg)
                        Icon(Icons.Outlined.Search, null, Modifier.size(25.dp), tint = fg)
                    }
                    Box(Modifier.size(glassWindowHeight(60.dp))
                        .semantics { contentDescription = "Демонстрация стекла: круг" }
                        .glassPanel(CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(27.dp), tint = accent)
                    }
                }
                Column(Modifier.fillMaxWidth().glassPanel(RoundedCornerShape(26.dp), liveBackdrop = false)
                    .padding(12.dp)) {
                    Text("Сообщения BAG", style = MaterialTheme.typography.titleSmall, color = fg, fontWeight = FontWeight.Medium)
                    Text("Цвет, форма и глубина стекла", style = MaterialTheme.typography.bodySmall, color = fg)
                }
                Text(when (profile.mode) {
                    GlassRenderMode.REFRACTION -> "Liquid Glass · преломление"
                    GlassRenderMode.BLUR -> "Liquid Glass · размытие"
                    GlassRenderMode.FROSTED -> "Liquid Glass · мягкий режим"
                }, color = fg, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
