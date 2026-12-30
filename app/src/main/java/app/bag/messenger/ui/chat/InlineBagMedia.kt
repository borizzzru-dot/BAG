package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.bag.messenger.data.Attachment
import app.bag.messenger.data.BoundedImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** GIF bytes are stored as ordinary attachments for compatibility with older BAG clients. */
@Composable
internal fun InlineBagMedia(a: Attachment, onOpen: () -> Unit) {
    val gif = a.mime.equals("image/gif", true)
    val customEmoji = a.name.startsWith("bag-emoji_") && !gif
    val modifier = (if (customEmoji) Modifier.size(60.dp) else Modifier.widthIn(max = 220.dp).fillMaxWidth().heightIn(min = 100.dp, max = 220.dp))
        .clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpen)
    val path = a.path
    if (gif && Build.VERSION.SDK_INT >= 28) {
        val drawable by produceState<Drawable?>(null, path) {
            value = withContext(Dispatchers.IO) {
                if (path == null) null else runCatching {
                    val file = File(path)
                    if (!file.isFile || file.length() > 2_000_000) null else
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                            val sample = BoundedImages.sampleSize(info.size.width, info.size.height, 360)
                                ?: throw IllegalArgumentException(tr("Слишком большое изображение"))
                            decoder.setTargetSampleSize(sample)
                        }
                }.getOrNull()
            }
        }
        val image = drawable
        if (image != null) {
            AndroidView(factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                modifier = modifier.aspectRatio(1f),
                update = { view ->
                    if (view.drawable !== image) { view.setImageDrawable(image); (image as? AnimatedImageDrawable)?.start() }
                })
            DisposableEffect(image) { onDispose { (image as? AnimatedImageDrawable)?.stop() } }
            Text("GIF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return
        }
    }
    val bitmap by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { path?.let { BoundedImages.decodeFile(it, 360)?.asImageBitmap() } }
    }
    val image = bitmap
    if (image != null) Image(image, if (gif) "GIF" else if (customEmoji) tr("Авторский эмодзи") else tr("Стикер"), modifier.aspectRatio(1f), contentScale = ContentScale.Fit)
    else Box(modifier, contentAlignment = Alignment.Center) { Text(if (gif) tr("Открыть GIF") else if (customEmoji) tr("Эмодзи") else tr("Открыть стикер")) }
}
