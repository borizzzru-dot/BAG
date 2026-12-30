package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.bag.messenger.data.BagLocation
import app.bag.messenger.data.BagRepository
import java.util.UUID
import app.bag.messenger.data.LOCATION_MAP_HEIGHT
import app.bag.messenger.data.LOCATION_MAP_WIDTH
import app.bag.messenger.data.locationViewport
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.coroutineContext

/** Only called for a map the user explicitly requested. No geocoding, account data,
 * precise location parameters, cookies, referrals, background loading or prefetch. */
private object LocationTiles {
    @Volatile private var http: OkHttpClient? = null

    @Synchronized private fun client(ctx: Context): OkHttpClient = http ?: OkHttpClient.Builder()
        .cache(Cache(File(ctx.applicationContext.cacheDir, "map-tiles"), 12L * 1024 * 1024))
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.isSuccessful && response.header("Cache-Control") == null &&
                response.header("Expires") == null)
                response.newBuilder().header("Cache-Control", "public, max-age=604800").build()
            else response
        }
        .build().also { http = it }

    private fun readTile(ctx: Context, url: String): Bitmap {
        // This URL is produced solely from validated integer slippy-map tile indices.
        val req = Request.Builder().url(url)
            .header("User-Agent", "BAG-Messenger-map/1.0 (+https://github.com/borizzzru-dot/BAG)")
            .build()
        return client(ctx).newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Tile unavailable")
            val body = response.body ?: throw IOException("Empty tile")
            val bytes = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            body.byteStream().use { stream ->
                while (true) {
                    val read = stream.read(buf)
                    if (read < 0) break
                    if (bytes.size() + read > 512 * 1024) throw IOException("Tile too large")
                    bytes.write(buf, 0, read)
                }
            }
            val png = bytes.toByteArray()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
            if (bounds.outWidth != 256 || bounds.outHeight != 256 || bounds.outMimeType != "image/png")
                throw IOException("Unexpected tile format")
            BitmapFactory.decodeByteArray(png, 0, png.size) ?: throw IOException("Tile decode failed")
        }
    }

    suspend fun render(ctx: Context, point: BagLocation): Bitmap = withContext(Dispatchers.IO) {
        val viewport = locationViewport(point) ?: throw IOException("Map unavailable at this latitude")
        val bitmap = Bitmap.createBitmap(LOCATION_MAP_WIDTH, LOCATION_MAP_HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            for (tile in viewport.tiles) {
                coroutineContext.ensureActive()
                val image = readTile(ctx, tile.url())
                try { canvas.drawBitmap(image, tile.left.toFloat(), tile.top.toFloat(), null) }
                finally { image.recycle() }
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            // The pin and exact position never leave the device during tile requests.
            val x = viewport.pinX
            val y = viewport.pinY
            val centerY = if (y >= 34f) y - 17f else y + 17f
            paint.color = android.graphics.Color.WHITE
            canvas.drawCircle(x, centerY, 14f, paint)
            val tail = Path().apply {
                moveTo(x - 10f, centerY)
                lineTo(x, y)
                lineTo(x + 10f, centerY)
                close()
            }
            paint.color = android.graphics.Color.rgb(211, 42, 50)
            canvas.drawPath(tail, paint)
            canvas.drawCircle(x, centerY, 11.8f, paint)
            paint.color = android.graphics.Color.WHITE
            canvas.drawCircle(x, centerY, 4.5f, paint)
            // Attribution stays in the image even when encrypted and sent as an attachment.
            val attribution = "© OpenStreetMap contributors"
            val license = "openstreetmap.org/copyright"
            paint.textSize = 10f
            val w = maxOf(paint.measureText(attribution), paint.measureText(license)) + 10f
            paint.color = android.graphics.Color.WHITE
            canvas.drawRect(LOCATION_MAP_WIDTH - w, LOCATION_MAP_HEIGHT - 28f, LOCATION_MAP_WIDTH.toFloat(), LOCATION_MAP_HEIGHT.toFloat(), paint)
            paint.color = android.graphics.Color.BLACK
            canvas.drawText(attribution, LOCATION_MAP_WIDTH - w + 5f, LOCATION_MAP_HEIGHT - 16f, paint)
            canvas.drawText(license, LOCATION_MAP_WIDTH - w + 5f, LOCATION_MAP_HEIGHT - 5f, paint)
            bitmap
        } catch (e: Throwable) {
            bitmap.recycle()
            throw e
        }
    }
}

@Composable
internal fun LocationMapPreview(
    point: BagLocation,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onReady: (Bitmap) -> Unit = {},
) {
    val context = LocalContext.current
    val ready by rememberUpdatedState(onReady)
    var preview by remember(point) { mutableStateOf<Bitmap?>(null) }
    var attempt by remember(point) { mutableIntStateOf(0) }
    var loading by remember(point) { mutableStateOf(false) }
    var failed by remember(point) { mutableStateOf(false) }
    var consent by remember(point) { mutableStateOf(false) }
    LaunchedEffect(point, attempt) {
        if (attempt == 0) return@LaunchedEffect
        loading = true
        failed = false
        try {
            val image = LocationTiles.render(context.applicationContext, point)
            preview = image
            ready(image)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    Column(modifier.widthIn(max = 320.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val image = preview
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = tr("Карта с отметкой местоположения"),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(LOCATION_MAP_WIDTH.toFloat() / LOCATION_MAP_HEIGHT).clip(RoundedCornerShape(13.dp)),
            )
            Text("© OpenStreetMap contributors · ODbL", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"))) }
            }) { Text(tr("Лицензия карты"), style = MaterialTheme.typography.labelSmall) }
        } else {
            Box(Modifier.fillMaxWidth().height(106.dp).clip(RoundedCornerShape(13.dp))
                .background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator(Modifier.size(28.dp))
                else Icon(Icons.Outlined.LocationOn, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            if (failed) Text(tr("Карта недоступна. Точка сохранена."), style = MaterialTheme.typography.bodySmall)
            TextButton(
                onClick = { consent = true },
                enabled = !loading && enabled && locationViewport(point) != null,
            ) { Text(if (failed) tr("Повторить загрузку карты") else tr("Загрузить карту")) }
        }
    }
    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text(tr("Загрузить карту?")) },
        text = { Text(tr("OpenStreetMap получит ваш IP-адрес и номер участков карты (примерный район точки). Точные координаты и данные аккаунта не отправляются. Без загрузки точка остаётся доступна в BAG.")) },
        confirmButton = { TextButton({ consent = false; attempt++ }) { Text(tr("Загрузить")) } },
        dismissButton = { TextButton({ consent = false }) { Text(tr("Отмена")) } },
    )
}

/** Browser/map handoff is explicit. Use the reconstructed OSM URL, never a link in user text. */
@Composable
internal fun OpenLocationMapButton(point: BagLocation, enabled: Boolean = true) {
    val ctx = LocalContext.current
    var consent by remember(point) { mutableStateOf(false) }
    TextButton({ consent = true }, enabled = enabled) { Text(tr("Открыть карту")) }
    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text(tr("Открыть OpenStreetMap?")) },
        text = { Text(tr("Внешняя карта получит точные координаты этой точки и IP-адрес.")) },
        confirmButton = { TextButton({
            consent = false
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(point.mapUrl()))) }
        }) { Text(tr("Открыть")) } },
        dismissButton = { TextButton({ consent = false }) { Text(tr("Отмена")) } },
    )
}

/** The preview is a small ordinary PNG attachment, sent through BAG's existing encrypted
 * photo path alongside its legacy location text. Recipients need no map provider request. */
internal fun BagRepository.sendLocationMap(ctx: Context, peer: String, point: BagLocation, bitmap: Bitmap): Boolean {
    if (myId == null || peer in state.value.departedGroups) return false
    if (bitmap.width != LOCATION_MAP_WIDTH || bitmap.height != LOCATION_MAP_HEIGHT) return false
    val id = UUID.randomUUID().toString()
    val file = runCatching { File.createTempFile("bag-location-", ".png", ctx.cacheDir) }.getOrNull() ?: return false
    return try {
        val written = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (!written || file.length() > 512L * 1024) return false
        val attachment = attachments.adopt(id, "photo", file, "location-map.png", "image/png") ?: return false
        sendMessage(peer, point.message(), null, attachment, id)
        true
    } catch (_: Exception) {
        false
    } finally {
        file.delete()
    }
}
