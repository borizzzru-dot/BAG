@file:OptIn(ExperimentalMaterial3Api::class)

package app.bag.messenger.ui.more

import app.bag.messenger.i18n.tr

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bag.messenger.R
import app.bag.messenger.data.QrLoginTarget
import app.bag.messenger.data.parseQrLogin
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.ActionTile
import app.bag.messenger.ui.common.bagTile
import app.bag.messenger.ui.theme.GlassTopAppBar
import app.bag.messenger.ui.theme.LocalGlass
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** Ссылка на профиль, которую кодирует QR. Её же понимает сканер BAG. */
fun profileLink(id: String) = "bag://u/$id"

/** Достаёт ID из текста QR (bag://u/<id> или просто ID). */
fun parseProfileQr(raw: String?): String? {
    val s = raw?.trim().orEmpty()
    val id = when {
        s.startsWith("bag://u/", ignoreCase = true) -> s.substring(8)
        Regex("^[A-Za-z0-9_]{4,20}$").matches(s) -> s
        else -> return null
    }.lowercase()
    return id.takeIf { Regex("^[a-z0-9_]{4,20}$").matches(it) }
}

/** Системный сканер Google (камера и разрешение не нужны приложению). QR входа нового устройства уходит в onLogin. */
fun startQrScan(ctx: Context, onId: (String) -> Unit, onLogin: ((QrLoginTarget) -> Unit)? = null, onFail: (String) -> Unit) {
    val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
    GmsBarcodeScanning.getClient(ctx, opts).startScan()
        .addOnSuccessListener { b ->
            val login = parseQrLogin(b.rawValue)
            if (login != null && onLogin != null) { onLogin(login); return@addOnSuccessListener }
            val id = parseProfileQr(b.rawValue)
            if (id != null) onId(id) else onFail(if (login != null) tr("Это QR-код входа. Откройте Настройки → Устройства и отсканируйте его там") else tr("Это не QR-код профиля BAG"))
        }
        .addOnFailureListener { e ->
            val msg = e.message.orEmpty()
            if (msg.contains("cancel", true)) return@addOnFailureListener
            onFail(tr("Не удалось открыть сканер: ") + msg.ifBlank { tr("нужны сервисы Google Play") })
        }
}

@Composable
fun QrScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    var scanned by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var loginTarget by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<QrLoginTarget?>(null) }
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val st by repo.state.collectAsStateWithLifecycle()
    val me = st.profile ?: return
    scanned?.let { ScannedContactDialog(it, { scanned = null }, onOpenChat) }
    loginTarget?.let { QrLoginDialog(it) { loginTarget = null } }
    val link = profileLink(me.id)
    val logo = ImageBitmap.imageResource(R.drawable.bag_logo)
    Scaffold(
        containerColor = if (LocalGlass.current != null) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            GlassTopAppBar(
                compact = true,
                title = { Text(tr("Мой QR-код"), fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().clipToBounds().verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.widthIn(max = 440.dp).fillMaxWidth().bagTile(hero = true, shape = RoundedCornerShape(32.dp)).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // QR remains on a fully opaque white quiet zone for reliable camera detection.
                Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f)
                    .background(Color.White, RoundedCornerShape(26.dp)).padding(28.dp)) { QrCode(link, logo) }
                Text(me.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text("@${me.id}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                Text(tr("Покажите код другу: он наведёт камеру через «Сканировать QR-код» и добавит вас в контакты."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            ActionTile(
                Icons.Filled.QrCodeScanner, tr("Сканировать QR-код"), tr("Найти профиль или подтвердить вход"),
                Modifier.widthIn(max = 440.dp),
                onClick = { startQrScan(ctx, { scanned = it }, { loginTarget = it }) { actions.toast(it) } },
            )
            ActionTile(
                Icons.AutoMirrored.Filled.Send, tr("Поделиться профилем"), tr("Отправить BAG ID и ссылку"),
                Modifier.widthIn(max = 440.dp), onClick = {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(Intent.EXTRA_TEXT, tr("Я в BAG: @⟦1⟧\n⟦2⟧", me.id, link))
                    }, tr("Поделиться профилем")))
                },
            )
        }
    }
}

/** QR в стиле Telegram: скруглённые модули, фирменные «глаза», в центре знак BAG. */
@Composable
fun QrCode(text: String, logo: ImageBitmap, modifier: Modifier = Modifier.fillMaxSize()) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H, EncodeHintType.MARGIN to 0))
    }
    Canvas(modifier) {
        val n = matrix.width
        val cell = size.minDimension / n
        val dark = Color.Black
        fun isEye(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
        val mid = n / 2f
        val clear = n * 0.115f      // половина стороны пустой области под знаком (в модулях)
        for (y in 0 until n) for (x in 0 until n) {
            if (!matrix.get(x, y) || isEye(x, y)) continue
            if (kotlin.math.abs(x + 0.5f - mid) < clear + 0.6f && kotlin.math.abs(y + 0.5f - mid) < clear + 0.6f) continue
            drawRoundRect(dark, Offset(x * cell + cell * 0.04f, y * cell + cell * 0.04f), Size(cell * 0.92f, cell * 0.92f), CornerRadius(cell * 0.42f))
        }
        // «глаза»: внешнее кольцо + внутренний квадрат со скруглением
        fun eye(ex: Int, ey: Int) {
            val o = Offset(ex * cell, ey * cell)
            drawRoundRect(dark, o, Size(cell * 7, cell * 7), CornerRadius(cell * 2.2f))
            drawRoundRect(Color.White, o + Offset(cell, cell), Size(cell * 5, cell * 5), CornerRadius(cell * 1.5f))
            drawRoundRect(dark, o + Offset(cell * 2, cell * 2), Size(cell * 3, cell * 3), CornerRadius(cell * 1.1f))
        }
        eye(0, 0); eye(n - 7, 0); eye(0, n - 7)
        // знак BAG в белом круге по центру
        val d = clear * 2 * cell
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(Color.White, d * 0.62f, c)
        val s = (d * 0.95f).toInt()
        drawImage(logo, dstOffset = IntOffset((c.x - s / 2f).toInt(), (c.y - s / 2f).toInt()), dstSize = IntSize(s, s))
    }
}

/** Диалог после сканирования: ищем пользователя, предлагаем добавить и открыть чат. */
@Composable
fun ScannedContactDialog(id: String, onDismiss: () -> Unit, onOpenChat: (String) -> Unit) {
    val repo = LocalRepo.current
    var res by androidx.compose.runtime.remember(id) { androidx.compose.runtime.mutableStateOf<app.bag.messenger.data.LookupResult?>(null) }
    var failed by androidx.compose.runtime.remember(id) { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(id) {
        if (id == repo.myId) { failed = true; return@LaunchedEffect }
        val r = repo.lookup(id)
        if (r == null || !r.found) failed = true else res = r
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Добавить контакт")) },
        text = {
            when {
                id == repo.myId -> Text(tr("Это ваш собственный QR-код"))
                failed -> Text(tr("Пользователь @⟦1⟧ не найден или нет связи с сервером", id))
                res == null -> androidx.compose.material3.CircularProgressIndicator()
                else -> Text("${res!!.name ?: id} (@$id)")
            }
        },
        confirmButton = {
            val r = res
            if (r != null) androidx.compose.material3.TextButton({ repo.addContact(r.id, r.name ?: r.id); onDismiss(); onOpenChat(r.id) }) { Text(tr("Добавить и написать")) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onDismiss) { Text(tr("Закрыть")) } },
    )
}
