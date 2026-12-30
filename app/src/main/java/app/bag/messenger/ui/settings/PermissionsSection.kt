package app.bag.messenger.ui.settings

import app.bag.messenger.i18n.tr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Optional permission setup. Never request broad filesystem or contact access. */
@Composable
fun PermissionsSection(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    fun allowed(permission: String) = ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED
    val microphone = remember(revision) { allowed(Manifest.permission.RECORD_AUDIO) }
    val camera = remember(revision) { allowed(Manifest.permission.CAMERA) }
    val notifications = remember(revision) { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
    val location = remember(revision) { allowed(Manifest.permission.ACCESS_COARSE_LOCATION) || allowed(Manifest.permission.ACCESS_FINE_LOCATION) }
    val galleryStatus = remember(revision) {
        when {
            Build.VERSION.SDK_INT >= 33 && allowed(Manifest.permission.READ_MEDIA_IMAGES) && allowed(Manifest.permission.READ_MEDIA_VIDEO) -> tr("Все фото и видео")
            Build.VERSION.SDK_INT >= 34 && allowed(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> tr("Выбранные фото и видео")
            Build.VERSION.SDK_INT >= 33 && allowed(Manifest.permission.READ_MEDIA_IMAGES) -> tr("Только фото")
            Build.VERSION.SDK_INT >= 33 && allowed(Manifest.permission.READ_MEDIA_VIDEO) -> tr("Только видео")
            Build.VERSION.SDK_INT < 33 && allowed(Manifest.permission.READ_EXTERNAL_STORAGE) -> tr("Доступ разрешён")
            else -> tr("Не разрешено; доступен системный выбор")
        }
    }
    val micRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    val camRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    val notifRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    fun openSettings() {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
        }.onFailure {
            Toast.makeText(ctx, tr("Откройте настройки приложений Android → BAG"), Toast.LENGTH_SHORT).show()
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Ваши данные доступны BAG только с вашего разрешения или когда вы сами выбираете файл. Чат работает и без дополнительных разрешений."),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PermissionCard(tr("Уведомления"), tr("О новых сообщениях и входящих звонках."),
            if (notifications) tr("Разрешено") else tr("Не разрешено"),
            if (notifications) null else tr("Разрешить")) {
            if (Build.VERSION.SDK_INT >= 33 && !allowed(Manifest.permission.POST_NOTIFICATIONS))
                notifRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openSettings()
        }
        PermissionCard(tr("Микрофон"), tr("Голосовые сообщения и разговоры."),
            if (microphone) tr("Разрешено") else tr("Не разрешено"), if (microphone) null else tr("Разрешить")) {
            micRequest.launch(Manifest.permission.RECORD_AUDIO)
        }
        PermissionCard(tr("Камера"), tr("Фото, видеозвонки и запись видеокружков."),
            if (camera) tr("Разрешено") else tr("Не разрешено"), if (camera) null else tr("Разрешить")) {
            camRequest.launch(Manifest.permission.CAMERA)
        }
        PermissionCard(tr("Фото и видео"),
            tr("Встроенная галерея показывает медиа, доступные по разрешению Android. Можно дать частичный доступ на Android 14+, отказать и использовать системный выбор. Отправляются только выбранные вами элементы."),
            galleryStatus, null) {}
        PermissionCard(tr("Документы и музыка"),
            tr("Системный выбор предоставляет доступ только к выбранным файлам."),
            tr("Доступ по выбору"), null) {}
        PermissionCard(tr("Контакты"), tr("Можно выбрать отдельный контакт из телефонной книги. Вся адресная книга не запрашивается."),
            tr("Доступ по выбору"), null) {}
        PermissionCard(tr("Геопозиция"), tr("Запрашивается по кнопке «Моя геопозиция». Можно указать координаты вручную."),
            if (location) tr("Разрешено") else tr("Запрашивается при использовании"), null) {}
        OutlinedButton(onClick = ::openSettings, modifier = Modifier.fillMaxWidth()) {
            Text(tr("Управление разрешениями в Android"))
        }
        Text(tr("Отказ от камеры, микрофона или геопозиции ограничивает только соответствующую функцию. Разрешения можно отозвать в любой момент."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PermissionCard(title: String, explanation: String, status: String, action: String?, onRequest: () -> Unit) {
    SettingsTile(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(explanation, style = MaterialTheme.typography.bodyMedium)
            Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            if (action != null) OutlinedButton(onClick = onRequest) { Text(action) }
        }
    }
}
