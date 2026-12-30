package app.bag.messenger

import app.bag.messenger.i18n.tr

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.bag.messenger.data.AppState
import app.bag.messenger.data.AttachmentStore
import app.bag.messenger.ui.theme.BagTheme
import app.bag.messenger.ui.theme.resolveTheme
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * A distinct Sharesheet entry point. No permissions are requested here and no
 * message is sent until a BAG recipient and the send button are selected.
 * MainActivity retains its existing singleTask call/deep-link lifecycle.
 */
class ShareMediaActivity : ComponentActivity() {
    private data class Media(val uri: Uri, val mime: String, val name: String, val size: Long?)
    private val app get() = application as BagApp
    private var files by mutableStateOf(emptyList<Media>())
    private var loading by mutableStateOf(true)
    private var selectedPeer by mutableStateOf<String?>(null)
    private var problem by mutableStateOf<String?>(null)
    private var sending by mutableStateOf(false)
    private var submitted by mutableStateOf(false)
    private var stopRequested by mutableStateOf(false)
    private var processed by mutableIntStateOf(0)
    private var queued by mutableIntStateOf(0)
    private var selectedAccount: String? = null
    private var selectedServer: String? = null
    private var prepareJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val oldPeer = savedInstanceState?.getString("sharePeer")
        val oldAccount = savedInstanceState?.getString("shareAccount")
        val oldServer = savedInstanceState?.getString("shareServer")
        if (savedInstanceState?.getBoolean("shareSubmitted") == true) {
            // A process death can interrupt a batch after some messages were
            // queued. Never replay or automatically send the same intent.
            loading = false
            submitted = true
            selectedPeer = oldPeer
            selectedAccount = oldAccount
            selectedServer = oldServer
            queued = savedInstanceState.getInt("shareQueued")
            problem = tr("Отправка могла быть прервана. Проверьте чат перед повторной отправкой.")
        } else {
            val state = app.repo.state.value
            prepare(intent, oldPeer.takeIf { oldAccount == state.profile?.id && oldServer == state.accountServer })
        }
        setContent {
            val state by app.repo.state.collectAsStateWithLifecycle()
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val (themeKey, dark) = resolveTheme(state.settings, isSystemInDarkTheme(), hour >= 21 || hour < 7)
            BagTheme(dark, themeKey, state.settings.accent, state.settings.bubbleRadius,
                glassQuality = state.settings.glassQuality, glassTouchGlow = state.settings.glassTouchGlow,
                glassCustomization = state.settings.glassCustomization) {
                ShareScreen(state)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (sending) {
            Toast.makeText(this, tr("Дождитесь текущей отправки и повторите выбор файлов."), Toast.LENGTH_SHORT).show()
            return
        }
        setIntent(intent)
        prepare(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("sharePeer", selectedPeer)
        outState.putString("shareAccount", selectedAccount)
        outState.putString("shareServer", selectedServer)
        outState.putBoolean("shareSubmitted", submitted)
        outState.putInt("shareQueued", queued)
        super.onSaveInstanceState(outState)
    }

    private fun fail(message: String): Nothing = throw IOException(message)

    @Suppress("DEPRECATION")
    private fun streams(source: Intent): List<Uri> {
        val action = source.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE)
            fail(tr("Выберите фото или видео через меню «Поделиться»."))
        if (!ShareMediaPolicy.allowedIntentMime(source.type) ||
            source.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0)
            fail(tr("Галерея не предоставила безопасный доступ к фото или видео."))

        val fromExtra = if (source.hasExtra(Intent.EXTRA_STREAM)) {
            if (action == Intent.ACTION_SEND) {
                val single = if (Build.VERSION.SDK_INT >= 33)
                    source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else source.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                listOf(single ?: fail(tr("Не удалось получить выбранный файл.")))
            } else {
                if (Build.VERSION.SDK_INT >= 33)
                    source.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                        ?: fail(tr("Не удалось получить выбранные файлы."))
                else source.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                    ?: fail(tr("Не удалось получить выбранные файлы."))
            }
        } else {
            // Some gallery providers use ClipData instead of EXTRA_STREAM.
            val clip = source.clipData ?: fail(tr("Файлы не выбраны."))
            if (clip.itemCount !in 1..SHARE_MAX_ITEMS) fail(tr("Можно отправить до 10 файлов за раз."))
            (0 until clip.itemCount).map { i -> clip.getItemAt(i).uri ?: fail(tr("Поддерживаются только фото и видео.")) }
        }

        if (fromExtra.size !in 1..SHARE_MAX_ITEMS || (action == Intent.ACTION_SEND && fromExtra.size != 1))
            fail(tr("Можно отправить до 10 файлов за раз."))
        val chosen = fromExtra.distinct()
        chosen.forEach { uri ->
            if (uri.scheme != "content" || uri.authority.isNullOrBlank() ||
                uri.authority == packageName + ".files" || uri.toString().length > 4096 ||
                checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED)
                fail(tr("Галерея не предоставила доступ к одному из выбранных файлов."))
        }
        return chosen
    }

    private fun prepare(source: Intent, previousPeer: String? = null) {
        prepareJob?.cancel()
        files = emptyList()
        problem = null
        loading = true
        sending = false
        submitted = false
        stopRequested = false
        processed = 0
        queued = 0
        selectedPeer = null
        val state = app.repo.state.value
        selectedAccount = state.profile?.id
        selectedServer = state.accountServer
        prepareJob = lifecycleScope.launch {
            try {
                val entries = withContext(Dispatchers.IO) {
                    var knownSize = 0L
                    streams(source).map { uri ->
                        val mime = ShareMediaPolicy.normalizedMediaMime(contentResolver.getType(uri))
                        if (!ShareMediaPolicy.accepts(source.type, mime))
                            fail(tr("В выборе есть неподдерживаемый файл. Можно отправлять только фото и видео."))
                        val metadata = runCatching {
                            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                                null, null, null)?.use { cursor ->
                                if (!cursor.moveToFirst()) null else {
                                    val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                    val sizeCol = cursor.getColumnIndex(OpenableColumns.SIZE)
                                    (if (nameCol >= 0) cursor.getString(nameCol) else null) to
                                        (if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol).takeIf { it >= 0L } else null)
                                }
                            }
                        }.getOrNull()
                        val name = AttachmentStore.cleanName(metadata?.first ?: if (mime!!.startsWith("image/")) "Фото" else "Видео")
                        val size = metadata?.second
                        if (size != null) {
                            if (size == 0L || size > AttachmentStore.MAX_BYTES)
                                fail(tr("Пустой или слишком большой файл. Лимит: ") + (AttachmentStore.MAX_BYTES / 1048576) + tr(" МБ."))
                            knownSize += size
                            if (knownSize > SHARE_BATCH_MAX_BYTES) fail(tr("Суммарный размер превышает 300 МБ. Выберите меньше файлов."))
                        }
                        Media(uri, mime!!, name, size)
                    }
                }
                if (selectedAccount != app.repo.myId || selectedServer != app.repo.state.value.accountServer)
                    fail(tr("Аккаунт изменился. Поделитесь файлами заново."))
                files = entries
                selectedPeer = previousPeer?.takeIf { it in ShareMediaPolicy.recipientIds(app.repo.state.value) }
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                problem = e.message ?: tr("Не удалось прочитать выбор из галереи.")
                loading = false
            } catch (_: Exception) {
                problem = tr("Не удалось прочитать выбранные фото или видео.")
                loading = false
            }
        }
    }

    private fun canSend(peer: String?): Boolean {
        val state = app.repo.state.value
        return peer != null && selectedAccount != null && selectedAccount == state.profile?.id &&
            selectedServer == state.accountServer && peer in ShareMediaPolicy.recipientIds(state)
    }

    /** An untrusted provider may lie about the size. Count bytes on disk while
     * copying, never hold the complete file in memory, and never open it as code. */
    private suspend fun stage(item: Media, folder: File, remaining: Long): Pair<Uri, Long> {
        if (checkUriPermission(item.uri, android.os.Process.myPid(), android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED)
            fail(tr("Доступ к файлу отозван."))
        val types = MimeTypeMap.getSingleton()
        val suffix = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val providerSuffix = types.getExtensionFromMimeType(item.mime)?.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,10}")) }
        val extension = suffix.takeIf { it.matches(Regex("[a-z0-9]{1,10}")) &&
            types.getMimeTypeFromExtension(it) == item.mime } ?: providerSuffix ?: suffix.takeIf {
            it.matches(Regex("[a-z0-9]{1,10}"))
        } ?: "bin"
        val stem = AttachmentStore.cleanName(item.name.substringBeforeLast('.', item.name)).take(44)
        val dest = File(folder, stem + "." + extension)
        val limit = minOf(AttachmentStore.MAX_BYTES, remaining)
        var total = 0L
        val input = contentResolver.openInputStream(item.uri) ?: fail(tr("Не удалось открыть файл."))
        input.use { from ->
            dest.outputStream().buffered().use { to ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val n = from.read(buffer)
                    if (n < 0) break
                    if (n == 0) fail(tr("Не удалось прочитать файл."))
                    total += n
                    if (total > limit) fail(tr("Превышен лимит размера файлов."))
                    to.write(buffer, 0, n)
                }
            }
        }
        if (total == 0L) fail(tr("Файл пуст."))
        return FileProvider.getUriForFile(this, packageName + ".files", dest) to total
    }

    private fun sendSelected() {
        val peer = selectedPeer ?: return
        val chosen = files
        if (loading || sending || submitted || problem != null || chosen.isEmpty() || !canSend(peer)) return
        submitted = true
        sending = true
        lifecycleScope.launch {
            var remaining = SHARE_BATCH_MAX_BYTES
            val scratch = File(cacheDir, "shared_inbox").apply { mkdirs() }
            var activeFolder: File? = null
            try {
                // Only clean this feature's abandoned staging directories.
                withContext(Dispatchers.IO) {
                    val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
                    scratch.listFiles()?.filter { it.isDirectory && it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
                }
                for (item in chosen) {
                    if (stopRequested || !canSend(peer) || remaining <= 0L) break
                    val folder = File(scratch, UUID.randomUUID().toString())
                    activeFolder = folder
                    val result = withContext(Dispatchers.IO) {
                        try {
                            if (!folder.mkdirs()) fail(tr("Не удалось подготовить файл."))
                            val (uri, bytes) = stage(item, folder, remaining)
                            if (!canSend(peer)) return@withContext false to bytes
                            val photo = item.mime.startsWith("image/") && item.mime != "image/gif"
                            // Photo compression matches BAG's in-app gallery.
                            // If Android cannot decode the image, send the original
                            // as a file; GIF and videos are always sent unchanged.
                            val ok = if (photo) app.repo.sendPhoto(peer, uri) ||
                                (canSend(peer) && app.repo.sendFile(peer, uri, "file"))
                            else app.repo.sendFile(peer, uri, "file")
                            ok to bytes
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false to 0L
                        } finally {
                            folder.deleteRecursively()
                        }
                    }
                    activeFolder = null
                    remaining -= result.second
                    if (result.first) queued++
                    processed++
                }
                withContext(Dispatchers.IO) { app.repo.flush() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = tr("Отправка прервана. Проверьте чат перед повтором.")
            } finally {
                activeFolder?.deleteRecursively()
                sending = false
            }
            if (queued == chosen.size && problem == null && canSend(peer)) {
                Toast.makeText(this@ShareMediaActivity, tr("В очередь добавлено: ⟦1⟧", queued), Toast.LENGTH_SHORT).show()
                openBag(peer)
            } else if (problem == null) {
                problem = tr("В очередь добавлено ⟦1⟧ из ⟦2⟧. ", queued, chosen.size) +
                    if (stopRequested) tr("Отправка остановлена.") else tr("Проверьте доступ к файлам, размер и чат.")
            }
        }
    }

    private fun openBag(peer: String? = null) {
        val target = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (canSend(peer)) putExtra(Notifier.EXTRA_CHAT, peer)
        }
        startActivity(target)
        finish()
    }

    @Composable
    private fun ShareScreen(state: AppState) {
        val ids = remember(state.chats, state.contacts, state.profile?.id, state.departedGroups) {
            ShareMediaPolicy.recipientIds(state)
        }
        BackHandler(enabled = sending) { stopRequested = true }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(tr("Поделиться через BAG"), style = MaterialTheme.typography.headlineSmall)
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(tr("Читаем выбранные фото и видео…"))
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { finish() }, Modifier.fillMaxWidth()) { Text(tr("Отмена")) }
                } else if (sending) {
                    Text(tr("Добавлено в очередь: ⟦1⟧ из ⟦2⟧", queued, files.size))
                    LinearProgressIndicator(progress = { processed.toFloat() / files.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                    Text(if (stopRequested) tr("Останавливаем после текущего файла…") else tr("Готовим файлы для отправки…"))
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { stopRequested = true }, Modifier.fillMaxWidth(), enabled = !stopRequested) {
                        Text(tr("Остановить после текущего файла"))
                    }
                } else if (problem != null || submitted || state.profile == null ||
                    selectedAccount != state.profile.id || selectedServer != state.accountServer) {
                    Text(problem ?: tr("Сначала войдите в BAG, затем поделитесь фото или видео повторно."))
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { openBag(selectedPeer) }, Modifier.fillMaxWidth()) {
                        Text(if (canSend(selectedPeer) && submitted) tr("Открыть чат") else tr("Открыть BAG"))
                    }
                    OutlinedButton(onClick = { finish() }, Modifier.fillMaxWidth()) { Text(tr("Закрыть")) }
                } else {
                    Text(tr("Выбрано файлов: ⟦1⟧", files.size), style = MaterialTheme.typography.titleMedium)
                    Text(files.take(3).joinToString("\n") { it.name }, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (files.size > 3) Text(tr("И ещё ⟦1⟧", files.size - 3))
                    HorizontalDivider()
                    Text(tr("Кому отправить?"), style = MaterialTheme.typography.titleMedium)
                    LazyColumn(Modifier.weight(1f)) {
                        items(ids, key = { it }) { id ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(
                                    selected = id == selectedPeer, onClick = { selectedPeer = id }, role = Role.RadioButton
                                ).padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = id == selectedPeer, onClick = null)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(app.repo.nameOf(id), style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (id != state.profile?.id && !id.startsWith("g-"))
                                        Text("@$id", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    Button(onClick = ::sendSelected, enabled = selectedPeer in ids, modifier = Modifier.fillMaxWidth()) { Text(tr("Отправить")) }
                    OutlinedButton(onClick = { finish() }, Modifier.fillMaxWidth()) { Text(tr("Отмена")) }
                }
            }
        }
    }
}
