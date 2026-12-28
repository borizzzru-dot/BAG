package app.bag.messenger.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.glassPanel

/** A common shape and spacing language for the main destinations, not just a palette change. */
@Composable
fun Modifier.bagTile(
    selected: Boolean = false,
    hero: Boolean = false,
    touch: Boolean = true,
    shape: Shape = RoundedCornerShape(24.dp),
): Modifier {
    val colors = MaterialTheme.colorScheme
    val surface = if (selected) colors.primaryContainer else colors.surfaceContainerLow
    val glass = LocalGlass.current != null
    return if (glass) {
        // The expensive refraction is reserved for a single hero, never every scrolling row.
        // Repeated rows still have the same smoked surface, rim and shape via the common renderer.
        // A selected tile uses the renderer's bounded tint plus an accent rim.
        // Stacking a second tinted fill on top would make it less transparent
        // and reduce text contrast against a custom accent.
        glassPanel(shape, liveBackdrop = hero, tint = if (selected) colors.primary else null, touchGlow = touch).clip(shape).then(
            if (selected) Modifier.border(2.dp, colors.primary, shape) else Modifier
        )
    } else clip(shape).background(surface).border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), shape)
}

/** Avatar initials are decorative (the accessible contact name is beside the avatar).
 * Keep the monogram inside its circle, even at the system's 200% type size. */
@Composable
fun TileAvatar(name: String, id: String, size: Dp, online: Boolean = false) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        Avatar(name, id, size, online)
    }
}

@Composable
fun TileSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title, modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Consistent 48dp independent control; accessibility label never depends on an adjacent label. */
@Composable
fun TileIconAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                   tint: Color = MaterialTheme.colorScheme.primary) {
    IconButton(onClick, modifier.size(48.dp)) {
        Box(
            Modifier.size(40.dp).bagTile(hero = true, shape = RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, Modifier.size(22.dp), tint = tint) }
    }
}

@Composable
fun TileGlyph(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(
        modifier.size(44.dp).bagTile(shape = RoundedCornerShape(16.dp), touch = false),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = tint) }
}

@Composable
fun ActionTile(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().bagTile().clickable(onClick = onClick)
            .defaultMinSize(minHeight = 68.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TileGlyph(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CompactEmptyTile(title: String, subtitle: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().bagTile(touch = false).padding(horizontal = 22.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        app.bag.messenger.ui.logo.BagLogo(size = 64.dp, animated = false)
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
        if (action != null) action()
    }
}
