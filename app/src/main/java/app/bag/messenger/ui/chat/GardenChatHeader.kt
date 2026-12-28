package app.bag.messenger.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.bag.messenger.ui.theme.GlassTopAppBar

/** Three independent floating capsules: Back, profile/status, call and overflow. */
@Composable
internal fun GardenChatHeader(
    garden: Boolean,
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    if (!garden) {
        GlassTopAppBar(title, navigationIcon, actions)
        return
    }
    val shape = RoundedCornerShape(32.dp)
    val fill = MaterialTheme.colorScheme.surface.copy(alpha = .96f)
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = shape, color = fill, shadowElevation = 3.dp) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { navigationIcon() }
        }
        Surface(shape = shape, color = fill, shadowElevation = 3.dp, modifier = Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp, vertical = 5.dp), contentAlignment = Alignment.CenterStart) { title() }
        }
        Surface(shape = shape, color = fill, shadowElevation = 3.dp) {
            Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}
