@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.bag.messenger.ui.more

import app.bag.messenger.i18n.tr

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.ui.common.TileAvatar
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.TileGlyph
import app.bag.messenger.ui.common.TileSectionTitle
import app.bag.messenger.ui.common.bagTile
import app.bag.messenger.ui.theme.glassWindowHeight
import app.bag.messenger.ui.theme.glassSpacing
import app.bag.messenger.ui.theme.GlassTopAppBar
import app.bag.messenger.ui.theme.LocalGlass

/** Профиль и быстрые разделы: стеклянная карточка пользователя, действия и плитки. */
@Composable
fun ProfileScreen(
    onEdit: () -> Unit, onCalls: () -> Unit, onArchive: () -> Unit,
    onFavorites: () -> Unit, onStatuses: () -> Unit, onAccount: () -> Unit,
) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val state by repo.state.collectAsStateWithLifecycle()
    val me = state.profile ?: return
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) actions.toast(if (repo.setMyAvatar(uri)) tr("Фото обновлено") else tr("Не удалось загрузить фото"))
    }
    val changePhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    Scaffold(
        containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = { GlassTopAppBar(compact = true, title = { Text(tr("Профиль"), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }) },
        // The account shortcut belongs to Profile, remains visible at the bottom,
        // and the scrollable profile body takes the remaining space.
        bottomBar = {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center) {
                Row(Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    .bagTile(shape = RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button, onClick = onAccount)
                    .defaultMinSize(minHeight = glassWindowHeight(52.dp))
                    .testTag("bag-profile-account").semantics { testTagsAsResourceId = true }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.Person, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(tr("Аккаунт"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    ) { pad ->
        // Account has 4dp top padding. Another 4dp here gives the same
        // 8dp gutter as between the tiles. The footer never scrolls.
        BoxWithConstraints(
            Modifier.padding(pad).fillMaxSize().padding(horizontal = 12.dp)
                .padding(top = 8.dp, bottom = 4.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            val viewport = constraints.maxHeight
            val grid = maxWidth >= 320.dp && LocalDensity.current.fontScale <= 1.15f
            Layout(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().clipToBounds()
                    .verticalScroll(rememberScrollState()),
                content = {
                    BoxWithConstraints(
                        Modifier.fillMaxWidth().bagTile(hero = true, shape = RoundedCornerShape(32.dp)).padding(glassSpacing(14.dp)),
                    ) {
                        val stacked = maxWidth < 320.dp || LocalDensity.current.fontScale > 1.25f
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(contentAlignment = Alignment.BottomEnd) {
                                TileAvatar(me.name, me.id, if (stacked) 88.dp else 100.dp)
                                Box(
                                    Modifier.size(48.dp).bagTile(selected = true, shape = RoundedCornerShape(18.dp), optical = false)
                                        .clickable(role = Role.Button) { changePhoto() },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Default.PhotoCamera, tr("Изменить фото"), Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary) }
                            }
                            Text(me.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            Box(Modifier.bagTile(shape = RoundedCornerShape(20.dp), optical = false, touch = false).padding(horizontal = 12.dp, vertical = 6.dp)) {
                                Text("@${me.id}", style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                            }
                            if (me.bio.isNotBlank()) Text(me.bio, Modifier.padding(horizontal = 6.dp),
                                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                            if (stacked) {
                                ProfileButton(Icons.Default.PhotoCamera, tr("Выбрать фото"), changePhoto)
                                ProfileButton(Icons.Default.Edit, tr("Редактировать профиль"), onEdit, selected = true)
                            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ProfileButton(Icons.Default.PhotoCamera, tr("Выбрать фото"), changePhoto, Modifier.weight(1f))
                                ProfileButton(Icons.Default.Edit, tr("Изменить"), onEdit, Modifier.weight(1f), selected = true)
                            }
                        }
                    }
                    TileSectionTitle(tr("Ваши разделы"))
                    if (grid) {
                        Shortcut(Icons.Default.Star, tr("Избранное"), tr("Заметки для себя"), onFavorites, profileTag("favorites"))
                        Shortcut(Icons.Default.Update, tr("Статусы"), tr("Статусы контактов"), onStatuses, profileTag("statuses"))
                        Shortcut(Icons.Default.Call, tr("Звонки"), tr("История звонков"), onCalls, profileTag("calls"))
                        Shortcut(Icons.Default.Archive, tr("Архив"), tr("Скрытые чаты"), onArchive, profileTag("archive"))
                    } else {
                        CompactProfileShortcut(Icons.Default.Star, tr("Избранное"), tr("Заметки для себя"), onFavorites, profileTag("favorites"))
                        CompactProfileShortcut(Icons.Default.Update, tr("Статусы"), tr("Ваш статус и статусы контактов"), onStatuses, profileTag("statuses"))
                        CompactProfileShortcut(Icons.Default.Call, tr("Звонки"), tr("История звонков"), onCalls, profileTag("calls"))
                        CompactProfileShortcut(Icons.Default.Archive, tr("Архив"), tr("Скрытые чаты"), onArchive, profileTag("archive"))
                    }
                },
            ) { items, limits ->
                val gap = 8.dp.roundToPx()
                val width = limits.maxWidth
                val full = Constraints(minWidth = width, maxWidth = width)
                val hero = items[0].measure(full)
                val heading = items[1].measure(full)
                val top = hero.height + heading.height + 2 * gap
                val columns = if (grid) 2 else 1
                val cellWidth = (width - gap * (columns - 1)) / columns
                val cells = items.drop(2)
                val minimum = cells.maxOf { it.minIntrinsicHeight(cellWidth) }
                val heights = profileRowHeights(viewport - top, minimum, gap, cells.size / columns)
                val tiles = cells.mapIndexed { index, item ->
                    val w = if (columns == 2 && index % 2 == 1) width - gap - cellWidth else cellWidth
                    item.measure(Constraints.fixed(w, heights[index / columns]))
                }
                layout(width, top + heights.sum() + gap * (heights.size - 1)) {
                    hero.placeRelative(0, 0)
                    heading.placeRelative(0, hero.height + gap)
                    var y = top
                    heights.forEachIndexed { row, h ->
                        for (col in 0 until columns) {
                            tiles[row * columns + col].placeRelative(col * (cellWidth + gap), y)
                        }
                        y += h + gap
                    }
                }
            }
        }
    }
}

private fun profileTag(name: String) =
    Modifier.testTag("bag-profile-$name").semantics { testTagsAsResourceId = true }

/** Distribute spare pixels evenly. At large font scales and short heights
 * keep the tallest label readable and scroll instead of clipping. */
internal fun profileRowHeights(available: Int, minimum: Int, gap: Int, rows: Int): IntArray {
    val space = maxOf(minimum * rows, available - gap * (rows - 1))
    return IntArray(rows) { space / rows + if (it < space % rows) 1 else 0 }
}

@Composable
private fun ProfileButton(icon: ImageVector, title: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) {
    Row(
        modifier.fillMaxWidth().bagTile(selected = selected, shape = RoundedCornerShape(20.dp), optical = false)
            .clickable(role = Role.Button, onClick = onClick).defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
            fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Shortcut(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.bagTile(shape = RoundedCornerShape(26.dp)).clickable(role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = glassWindowHeight(108.dp)).padding(glassSpacing(10.dp)),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.Start,
    ) {
        TileGlyph(icon, Modifier.size(34.dp))
        Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Full-width fallback avoids cramped cells on split-screen and large font settings. */
@Composable
private fun CompactProfileShortcut(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().bagTile(shape = RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = glassWindowHeight(56.dp)).padding(horizontal = 12.dp, vertical = glassSpacing(8.dp)),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TileGlyph(icon, Modifier.size(34.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
