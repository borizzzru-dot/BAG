package app.bag.messenger.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.bag.messenger.ui.theme.LocalGlass
import app.bag.messenger.ui.theme.glassPanel

/** Flexible, three independent floating capsules across palettes and screen widths. */
@Composable
internal fun GardenChatHeader(
    garden: Boolean,
    actionsVisible: Boolean = true,
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val glass = LocalGlass.current != null
    val shape = RoundedCornerShape(32.dp)
    val fill = when {
        glass -> Color.Transparent
        garden -> MaterialTheme.colorScheme.surface.copy(alpha = .98f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .98f)
    }
    @Composable
    fun chrome(modifier: Modifier): Modifier = if (glass) modifier.glassPanel(shape) else modifier
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(modifier = chrome(Modifier), shape = shape, color = fill, shadowElevation = if (glass) 0.dp else 4.dp) {
            Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) { navigationIcon() }
        }
        Surface(modifier = chrome(Modifier.weight(1f)), shape = shape, color = fill, shadowElevation = if (glass) 0.dp else 4.dp) {
            Box(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 9.dp, vertical = 5.dp), contentAlignment = Alignment.CenterStart) { title() }
        }
        if (actionsVisible) Surface(modifier = chrome(Modifier), shape = shape, color = fill, shadowElevation = if (glass) 0.dp else 4.dp) {
            Row(Modifier.heightIn(min = 54.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}
