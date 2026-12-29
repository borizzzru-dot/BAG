package app.bag.messenger.ui.chat

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val CAMERA_CACHE = "camera"
private const val CAMERA_PREFIX = "chat-camera-"
private const val STALE_CAMERA_MS = 24L * 60 * 60 * 1000
private val captureName = Regex("chat-camera-[0-9A-Za-z_-]+\\.jpg")

/** Only app-owned capture drafts can be reopened or removed. Persist a name, not an arbitrary path. */
internal fun chatCaptureFile(cache: File, name: String?): File? = runCatching {
    if (name == null || !captureName.matches(name)) return null
    val root = File(cache, CAMERA_CACHE).canonicalFile
    File(root, name).canonicalFile.takeIf { it.parentFile == root && it.name == name }
}.getOrNull()

/** Pending camera results survive activity recreation. Purge only stale camera drafts, not attachments. */
internal fun pruneChatCaptures(cache: File, now: Long = System.currentTimeMillis(), keep: String? = null) {
    File(cache, CAMERA_CACHE).listFiles()?.forEach { file ->
        if (file.name != keep && file.isFile && now - file.lastModified() > STALE_CAMERA_MS)
            chatCaptureFile(cache, file.name)?.delete()
    }
}

private class ChatTakePicture : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).apply {
            clipData = ClipData.newRawUri("BAG photo", input)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
}

/**
 * Launch the device camera after a deliberate tap and only then ask for permission.
 * Its own shutter/review acts as confirmation. Reuse the normal compressed photo
 * import and always remove the private temporary original (including cancel/failure).
 */
@Composable
internal fun rememberChatPhotoCapture(
    peerId: String,
    onCameraOpening: () -> Unit,
    canOpen: () -> Boolean,
    sendPhoto: (Uri) -> Boolean,
    onError: (String) -> Unit,
): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestPeer by rememberUpdatedState(peerId)
    val latestSend by rememberUpdatedState(sendPhoto)
    val latestOpening by rememberUpdatedState(onCameraOpening)
    val latestCanOpen by rememberUpdatedState(canOpen)
    val latestError by rememberUpdatedState(onError)
    var pendingName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPeer by rememberSaveable { mutableStateOf<String?>(null) }
    var permissionPeer by rememberSaveable { mutableStateOf<String?>(null) }

    val camera = rememberLauncherForActivityResult(remember { ChatTakePicture() }) { success ->
        val draft = chatCaptureFile(ctx.cacheDir, pendingName)
        val owner = pendingPeer
        pendingName = null
        pendingPeer = null
        if (draft != null) {
            runCatching {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", draft)
                ctx.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
        if (!success || owner != latestPeer) {
            draft?.delete()
        } else if (draft == null || !draft.isFile || draft.length() <= 0L) {
            draft?.delete()
            latestError("Камера не сохранила фото")
        } else {
            val sender = latestSend
            val job = scope.launch {
                try {
                    val sent = withContext(Dispatchers.IO) { runCatching { sender(Uri.fromFile(draft)) }.getOrDefault(false) }
                    if (!sent) latestError("Не удалось отправить фото")
                } finally {
                    draft.delete()
                }
            }
            // Handles a screen being disposed before the coroutine enters its body.
            job.invokeOnCompletion { draft.delete() }
        }
    }
    fun openCamera(owner: String) {
        if (owner != latestPeer || pendingName != null) return
        if (!latestCanOpen()) { latestError("Камера недоступна во время звонка или записи"); return }
        var draft: File? = null
        try {
            pruneChatCaptures(ctx.cacheDir)
            val dir = File(ctx.cacheDir, CAMERA_CACHE).apply { mkdirs() }
            val temp = File.createTempFile(CAMERA_PREFIX, ".jpg", dir)
            draft = temp
            pendingName = temp.name
            pendingPeer = owner
            latestOpening()
            camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", temp))
        } catch (_: Exception) {
            draft?.delete()
            pendingName = null
            pendingPeer = null
            latestError("Не удалось открыть камеру")
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val owner = permissionPeer
        permissionPeer = null
        if (owner != null && owner == latestPeer) {
            if (granted) openCamera(owner) else latestError("Разрешите доступ к камере или выберите фото из галереи")
        }
    }
    return {
        if (pendingName == null && permissionPeer == null) {
            if (!latestCanOpen()) latestError("Камера недоступна во время звонка или записи")
            else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                openCamera(latestPeer)
            else {
                permissionPeer = latestPeer
                try {
                    permission.launch(Manifest.permission.CAMERA)
                } catch (_: Exception) {
                    permissionPeer = null
                    latestError("Не удалось запросить доступ к камере")
                }
            }
        }
    }
}
