@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.settings

import app.bag.messenger.i18n.tr

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.data.Settings
import app.bag.messenger.data.ThemeMode
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.theme.ChatColors
import app.bag.messenger.ui.theme.ChatWallpaper
import app.bag.messenger.ui.theme.LocalChatColors
import app.bag.messenger.ui.theme.Palettes
import app.bag.messenger.ui.theme.Skins
import app.bag.messenger.ui.theme.Walls
import app.bag.messenger.ui.theme.customWallFile
import app.bag.messenger.ui.theme.resolveTheme
import app.bag.messenger.ui.theme.skinFor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Accents = listOf("theme", "#FF7A45", "#3390EC", "#8B5CF6", "#22A06B", "#E8497A", "#E0A800")
private const val BASE_SP = 16f

/** Раздел «Оформление»: размер текста, предпросмотр чата, обои, акцент, темы, скругления, список чатов, смахивание, ночь. */
@Composable
fun AppearanceSection() {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val s = state.settings
    val systemDark = isSystemInDarkTheme()
    val (effective, isDark) = resolveTheme(s, systemDark, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY).let { it >= 21 || it < 7 })
    var wallRev by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
                    val sample = app.bag.messenger.data.BoundedImages.sampleSize(bounds.outWidth, bounds.outHeight, 1600)
                        ?: error(tr("Слишком большое изображение"))
                    val image = ctx.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                    } ?: error(tr("Не удалось прочитать фото"))
                    try {
                        val output = java.io.ByteArrayOutputStream()
                        check(image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, output))
                        app.bag.messenger.crypto.KeyVault.atomicWrite(android.util.AtomicFile(customWallFile(ctx)), output.toByteArray())
                    } finally { image.recycle() }
                }
                wallRev++
                repo.updateSettings { it.copy(wall = "custom") }
            }.onFailure { actions.toast(tr("Не удалось загрузить картинку")) }
        }
    }

    // ---- размер текста + предпросмотр
    val sizeSp = (s.textScale * BASE_SP).roundToInt().coerceIn(12, 24)
    Row(Modifier.padding(16.dp, 16.dp, 16.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("Размер текста"), Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Text(sizeSp.toString(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    }
    Slider(
        sizeSp.toFloat(), { v -> repo.updateSettings { it.copy(textScale = v.roundToInt() / BASE_SP) } },
        valueRange = 12f..24f, steps = 11, modifier = Modifier.padding(horizontal = 16.dp),
    )
    ChatPreview(s, wallRev)

    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TileButton(tr("Изменить обои"), Modifier.weight(1f)) { pick.launch("image/*") }
        TileButton(if (isDark) tr("Дневная тема") else tr("Ночная тема"), Modifier.weight(1f)) {
            repo.updateSettings { if (isDark) it.copy(palette = it.dayTheme) else it.copy(palette = it.nightTheme) }
        }
    }

    // ---- обои
    Header(tr("Обои чата"))
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WallTile(if (effective == "garden") tr("По теме") else tr("Нет"), s.wall == "none", { repo.updateSettings { it.copy(wall = "none") } }) {
            if (effective == "garden") ChatWallpaper("none") else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
        WallTile(tr("Узор"), s.wall == "pattern", { repo.updateSettings { it.copy(wall = "pattern") } }) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            ChatWallpaper("pattern")
        }
        Walls.forEach { w ->
            WallTile(tr(w.title), s.wall == w.key, { repo.updateSettings { it.copy(wall = w.key) } }) { ChatWallpaper(w.key) }
        }
        WallTile(tr("Своя"), s.wall == "custom", { pick.launch("image/*") }) {
            if (customWallFile(ctx).exists()) ChatWallpaper("custom") else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PhotoLibrary, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    // ---- акцент
    Header(tr("Цвет акцента"))
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Accents.forEach { a ->
            val color = if (a == "theme") skinFor(effective)?.accent ?: MaterialTheme.colorScheme.primary else Color(("FF" + a.drop(1)).toLong(16))
            val sel = s.accent == a
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(color).border(if (sel) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), CircleShape)
                    .clickable { repo.updateSettings { it.copy(accent = a) } },
                contentAlignment = Alignment.Center,
            ) {
                if (a == "theme") Text(tr("А"), color = Color.White, fontWeight = FontWeight.Bold)
                else if (sel) Icon(Icons.Default.Check, null, tint = Color.White)
            }
        }
    }
    Text(tr("Первый кружок — цвет из выбранной темы."), Modifier.padding(16.dp, 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    // ---- темы
    Header(tr("Цветовая тема"))
    val cards = buildList {
        add(ThemeEntry("dynamic", tr("Как в системе"), null, null))
        Skins.forEach { add(ThemeEntry(it.key, tr(it.title), it, null)) }
        Palettes.filter { it.key != "dynamic" }.forEach { add(ThemeEntry(it.key, tr(it.title), null, it.swatch)) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
      val columns = if (maxWidth < 330.dp || LocalDensity.current.fontScale > 1.25f) 2 else 3
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { e ->
                    Box(Modifier.weight(1f)) {
                        ThemeCard(e, s.palette == e.key, isDark) {
                            repo.updateSettings {
                                var n = it.copy(palette = e.key)
                                // запоминаем выбор как дневную или ночную тему — для автоматической смены ночью
                                if (e.skin != null) n = if (e.skin.dark) n.copy(nightTheme = e.key) else n.copy(dayTheme = e.key)
                                n
                            }
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
      }
    }
    if (skinFor(s.palette) == null) {
        Header(tr("Режим"))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ThemeMode.SYSTEM to tr("Системный"), ThemeMode.LIGHT to tr("Светлый"), ThemeMode.DARK to tr("Тёмный")).forEach { (m, l) ->
                FilterChip(selected = s.theme == m, onClick = { repo.updateSettings { it.copy(theme = m) } }, label = { Text(l) })
            }
        }
    }
    if (s.palette == "glass") {
        Header(tr("Визуальная текстура Liquid Glass"))
        GlassVisualTextureOptions(s) { change -> repo.updateSettings(change) }
    }

    SwitchRow(tr("Смена темы ночью"), tr("С 21:00 до 07:00 включается ночная тема, днём — дневная. Выбранные вами светлая и тёмная темы запоминаются."), s.autoNight) { v ->
        repo.updateSettings { it.copy(autoNight = v) }
    }

    // ---- скругление
    Row(Modifier.padding(16.dp, 16.dp, 16.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("Углы блоков с сообщениями"), Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Text(s.bubbleRadius.toString(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    }
    Slider(
        s.bubbleRadius.toFloat(), { v -> repo.updateSettings { it.copy(bubbleRadius = v.roundToInt()) } },
        valueRange = 4f..28f, steps = 23, modifier = Modifier.padding(horizontal = 16.dp),
    )

    // ---- список чатов
    Header(tr("Список чатов"))
    ChoiceRow(tr("Двустрочный"), tr("Имя и одна строка сообщения"), s.listStyle == "two") { repo.updateSettings { it.copy(listStyle = "two") } }
    ChoiceRow(tr("Трёхстрочный"), tr("Имя и до двух строк сообщения"), s.listStyle == "three") { repo.updateSettings { it.copy(listStyle = "three") } }

    Header(tr("Смахивание влево в списке чатов"))
    ChoiceRow(tr("Архивировать"), null, s.swipe == "archive") { repo.updateSettings { it.copy(swipe = "archive") } }
    ChoiceRow(tr("Закрепить"), null, s.swipe == "pin") { repo.updateSettings { it.copy(swipe = "pin") } }
    ChoiceRow(tr("Прочитано / не прочитано"), null, s.swipe == "read") { repo.updateSettings { it.copy(swipe = "read") } }
    Spacer(Modifier.height(24.dp))
}

private class ThemeEntry(val key: String, val title: String, val skin: app.bag.messenger.ui.theme.Skin?, val swatch: Color?)

@Composable
private fun TileButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium) }
}

@Composable
private fun ChoiceRow(title: String, sub: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column(Modifier.padding(start = 8.dp)) {
            Text(title)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WallTile(title: String, selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp, 92.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
                .border(BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(12.dp)),
        ) { content() }
        Text(title, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Карточка темы: мини-чат в её цветах, как на экране «Внешний вид» в VAV. */
@Composable
private fun ThemeCard(e: ThemeEntry, selected: Boolean, currentDark: Boolean, onClick: () -> Unit) {
    val k = e.skin
    val dark = k?.dark ?: currentDark
    val bg = k?.bg ?: if (e.key == "dynamic") (if (dark) Color(0xFF16161A) else Color(0xFFF4F4F8)) else if (dark) Color(0xFF111114) else Color(0xFFF8F7FA)
    val inB = k?.inBubble ?: if (dark) Color(0xFF2A2A30) else Color.White
    val accent = k?.accent ?: e.swatch ?: MaterialTheme.colorScheme.primary
    val outB = k?.outBubble ?: accent.copy(alpha = if (dark) 0.40f else 0.25f).compositeOver(bg)
    val bar = k?.bar ?: bg
    val line = k?.line ?: Color.Gray.copy(alpha = 0.3f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.78f).clip(RoundedCornerShape(14.dp)).background(bg).clickable(onClick = onClick)
                .border(BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else line), RoundedCornerShape(14.dp)),
        ) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(14.dp).background(bar)) {
                    Box(Modifier.align(Alignment.CenterStart).padding(start = 6.dp).size(6.dp).background(accent, CircleShape))
                }
                Column(Modifier.weight(1f).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth(0.62f).height(16.dp).background(inB, RoundedCornerShape(8.dp)))
                    Box(Modifier.fillMaxWidth(0.5f).height(12.dp).background(inB, RoundedCornerShape(8.dp)))
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.fillMaxWidth(0.66f).height(16.dp).align(Alignment.End).background(outB, RoundedCornerShape(8.dp)))
                }
            }
            if (selected) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Text(e.title, Modifier.padding(top = 4.dp), fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 1, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

/** Живой предпросмотр чата: обои, пузыри, размер текста и скругление из настроек. */
@Composable
private fun ChatPreview(s: Settings, rev: Int) {
    val cc = LocalChatColors.current ?: ChatColors(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.primaryContainer, false)
    val r = s.bubbleRadius.dp
    val tail = minOf(4.dp, r / 3)
    val fs = (s.textScale * BASE_SP).sp
    Box(Modifier.padding(16.dp).fillMaxWidth().height(190.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.background)) {
        key(rev) { ChatWallpaper(s.wall) }
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.background(cc.inBubble, RoundedCornerShape(r, r, r, tail)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                Text(tr("Доброе утро! 👋"), fontSize = fs, color = MaterialTheme.colorScheme.onSurface)
            }
            Box(Modifier.background(cc.inBubble, RoundedCornerShape(r, r, r, tail)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                Text(tr("Во сколько сегодня созвонимся?"), fontSize = fs, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.align(Alignment.End).background(cc.outBubble, RoundedCornerShape(r, r, tail, r)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                Text(tr("В 12:00 — подойдёт?"), fontSize = fs, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
