@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

private data class DeviceMedia(val uri: Uri, val name: String, val video: Boolean, val added: Long)
private enum class GalleryAccess { NONE, SELECTED, IMAGES, VIDEO, ALL }
private fun galleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}
private fun galleryAccess(ctx: Context): GalleryAccess {
    fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    if (Build.VERSION.SDK_INT < 33) return if (has(Manifest.permission.READ_EXTERNAL_STORAGE)) GalleryAccess.ALL else GalleryAccess.NONE
    val images = has(Manifest.permission.READ_MEDIA_IMAGES)
    val video = has(Manifest.permission.READ_MEDIA_VIDEO)
    val selected = Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    return when {
        images && video -> GalleryAccess.ALL
        selected -> GalleryAccess.SELECTED
        images -> GalleryAccess.IMAGES
        video -> GalleryAccess.VIDEO
        else -> GalleryAccess.NONE
    }
}

/** Query only Android's granted image/video collections; never walk private or arbitrary files. */
private fun queryGallery(ctx: Context, access: GalleryAccess, limit: Int): List<DeviceMedia> {
    val result = mutableListOf<DeviceMedia>()
    fun query(collection: Uri, video: Boolean) {
        runCatching {
            ctx.contentResolver.query(collection, arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED),
                null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC")?.use { cursor ->
                var count = 0
                while (count < limit && cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1).orEmpty().ifBlank { if (video) tr("Видео") else tr("Фото") }
                    result += DeviceMedia(ContentUris.withAppendedId(collection, id), name, video, cursor.getLong(2))
                    count++
                }
            }
        }
    }
    if (access in setOf(GalleryAccess.ALL, GalleryAccess.IMAGES, GalleryAccess.SELECTED))
        query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
    if (access in setOf(GalleryAccess.ALL, GalleryAccess.VIDEO, GalleryAccess.SELECTED))
        query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
    return result.sortedByDescending { it.added }.take(limit)
}
private fun mediaThumbnail(ctx: Context, media: DeviceMedia): ImageBitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= 29) return@runCatching ctx.contentResolver.loadThumbnail(media.uri, Size(240,240), null).asImageBitmap()
    if (media.video) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(ctx, media.uri)
            if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)?.asImageBitmap()
            else null // Avoid allocating unbounded video frames on API 26; icon remains.
        } finally { runCatching { retriever.release() } }
    } else {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(media.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth !in 1..32768 || opts.outHeight !in 1..32768) return@runCatching null
        var scale = 1
        while (maxOf(opts.outWidth, opts.outHeight) / scale > 480) scale *= 2
        ctx.contentResolver.openInputStream(media.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = scale }) }?.asImageBitmap()
    }
}.getOrNull()

@Composable
private fun DeviceMediaTile(media: DeviceMedia, order: Int, click: () -> Unit) {
    val ctx = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, media.uri) {
        value = withContext(Dispatchers.IO) { mediaThumbnail(ctx, media) }
    }
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .then(if (order > 0) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
        .semantics { contentDescription = media.name; selected = order > 0 }.clickable(onClick = click),
        contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Icon(if (media.video) Icons.Outlined.Videocam else Icons.Outlined.Image, null, Modifier.size(32.dp))
        if (media.video) {
            Surface(Modifier.align(Alignment.BottomStart).padding(5.dp), shape = RoundedCornerShape(10.dp), color = Color.Black.copy(alpha = .60f)) {
                Icon(Icons.Outlined.Videocam, tr("Видео"), Modifier.padding(4.dp).size(20.dp), tint = Color.White)
            }
        }
        Surface(Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp), shape = CircleShape,
            color = if (order > 0) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = .32f),
            border = androidx.compose.foundation.BorderStroke(1.5.dp, Color.White)) {
            Box(contentAlignment = Alignment.Center) {
                if (order > 0) Text(order.toString(), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CapturePhotoTile(onCamera: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics { contentDescription = tr("Сделать фото") }
            .clickable(onClick = onCamera).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(5.dp))
        Text(tr("Сделать фото"), style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Only the actual images/video grid and selected send action are shown with full access.
 * Use Android's own picker as a permission-denied alternative; partial permission can be reselected. */
@Composable
internal fun DeviceGallery(
    onSend: (List<Uri>) -> Unit,
    openSystemPicker: () -> Unit,
    onCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var generation by remember { mutableIntStateOf(0) }
    val access = remember(generation) { galleryAccess(ctx) }
    var chosen by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var limit by remember { mutableIntStateOf(300) }
    val gridState = rememberLazyGridState()
    val prefs = remember { ctx.getSharedPreferences("bag_gallery", Context.MODE_PRIVATE) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { generation++ }
    LaunchedEffect(Unit) {
        if (galleryAccess(ctx) == GalleryAccess.NONE && !prefs.getBoolean("requested_media", false)) {
            prefs.edit().putBoolean("requested_media", true).apply()
            permissions.launch(galleryPermissions())
        }
    }
    DisposableEffect(lifecycle, ctx) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) generation++ }
        lifecycle.addObserver(observer)
        val content = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { generation++ }
        }
        val images = runCatching { ctx.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, content) }.isSuccess
        val videos = runCatching { ctx.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, content) }.isSuccess
        onDispose {
            lifecycle.removeObserver(observer)
            if (images || videos) runCatching { ctx.contentResolver.unregisterContentObserver(content) }
        }
    }
    val media by produceState<List<DeviceMedia>?>(null, generation, access, limit) {
        value = withContext(Dispatchers.IO) { queryGallery(ctx, access, limit) }
    }
    LaunchedEffect(gridState, media, limit) {
        val count = media?.size ?: 0
        if (count >= limit) snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last -> if (last >= count - 18 && limit == count) limit += 300 }
    }
    LaunchedEffect(media) {
        media?.let { available -> chosen = chosen.filter { uri -> available.any { it.uri == uri } } }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (access == GalleryAccess.NONE) {
            Column(Modifier.fillMaxWidth().weight(1f).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                OutlinedButton(onCamera, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.PhotoCamera, null)
                    Spacer(Modifier.width(8.dp))
                    Text(tr("Сделать фото"))
                }
                Spacer(Modifier.height(8.dp))
                Text(tr("Разрешите BAG показывать фото и видео"), style = MaterialTheme.typography.bodyLarge)
                Button({ permissions.launch(galleryPermissions()) }, modifier = Modifier.padding(top = 10.dp)) { Text(tr("Разрешить доступ")) }
                TextButton(openSystemPicker) { Text(tr("Выбрать через системную галерею")) }
            }
        } else {
            if (access != GalleryAccess.ALL) {
                TextButton({ permissions.launch(galleryPermissions()) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(if (access == GalleryAccess.SELECTED) tr("Изменить выбранные фото и видео") else tr("Разрешить остальные медиа"))
                }
            }
            val list = media
            LazyVerticalGrid(
                columns = GridCells.Adaptive(102.dp), state = gridState, modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                item(key = "capture_photo") { CapturePhotoTile(onCamera) }
                items(list.orEmpty(), key = { it.uri.toString() }) { item ->
                    DeviceMediaTile(item, chosen.indexOf(item.uri) + 1) {
                        chosen = if (item.uri in chosen) chosen - item.uri else if (chosen.size < 10) chosen + item.uri else chosen
                    }
                }
            }
            if (chosen.isNotEmpty()) Button({ onSend(chosen) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(min=48.dp),
                shape = RoundedCornerShape(26.dp)) {
                Icon(Icons.Default.Check, null)
                Spacer(Modifier.width(8.dp))
                Text(tr("Отправить · ⟦1⟧", chosen.size))
            }
        }
    }
}
