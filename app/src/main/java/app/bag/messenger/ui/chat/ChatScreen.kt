@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Poll
import androidx.compose.material.icons.outlined.ViewSidebar
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import app.bag.messenger.data.BoundedImages
import app.bag.messenger.data.Attachment
import app.bag.messenger.data.forwarded
import app.bag.messenger.data.fwdFrom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import app.bag.messenger.ui.theme.GlassTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.testTag
import app.bag.messenger.ui.theme.mainNavigationChromeHeight
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bag.messenger.Notifier
import app.bag.messenger.data.Message
import app.bag.messenger.data.MsgStatus
import app.bag.messenger.data.parseBagLocation
import app.bag.messenger.data.locationDisplayText
import app.bag.messenger.net.ConnState
import app.bag.messenger.ui.common.Avatar
import app.bag.messenger.ui.common.ConfirmDialog
import app.bag.messenger.ui.common.EmptyState
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.dayLabel
import app.bag.messenger.ui.common.dayOf
import app.bag.messenger.ui.common.timeText
import kotlin.math.roundToInt
import app.bag.messenger.ui.theme.glassPanel
import app.bag.messenger.ui.theme.glassSource
import app.bag.messenger.ui.theme.glassBubble
import app.bag.messenger.ui.theme.LocalGardenChat
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.filled.Mic
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.bag.messenger.ui.common.LocalCalls
import app.bag.messenger.call.GROUP_MAX
import app.bag.messenger.ui.call.GroupCallPicker
import kotlinx.coroutines.delay

@Composable
fun ChatScreen(peerId: String, onBack: () -> Unit, onOpenProfile: (String) -> Unit) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val online by repo.online.collectAsStateWithLifecycle()
    val connection by repo.connection.collectAsStateWithLifecycle()
    val typing by repo.typing.collectAsStateWithLifecycle()
    val self = peerId == repo.myId
    val isGroup = peerId.startsWith("g-")
    val departed = isGroup && peerId in state.departedGroups
    val name = repo.nameOf(peerId)
    val msgs = state.messages[peerId].orEmpty()
    var selectedIds by remember(peerId) { mutableStateOf<Set<String>>(emptySet()) }
    var contextMenu by remember(peerId) { mutableStateOf<OpenMessageMenu?>(null) }
    var chatHostBounds by remember { mutableStateOf(Rect.Zero) }
    var messageViewportBounds by remember { mutableStateOf(Rect.Zero) }
    val selectionItems = selectedMessages(msgs, selectedIds)
    val selectionMode = selectionItems.isNotEmpty()
    var deleteSelection by remember(peerId) { mutableStateOf<DeleteSelection?>(null) }
    val selectionClipboard = LocalClipboardManager.current
    fun clearSelection() { selectedIds = emptySet() }
    LaunchedEffect(peerId, msgs) {
        selectedIds = selectedIds.intersect(msgs.map { it.id }.toSet())
    }
    val pendingCount = msgs.count { it.fromMe && it.status == MsgStatus.SENDING }
    val chat = state.chats.find { it.id == peerId }
    val contact = state.contacts.find { it.id == peerId }

    var text by remember(peerId) { mutableStateOf(state.chats.find { it.id == peerId }?.draft.orEmpty()) }
    var reply by remember { mutableStateOf<Message?>(null) }
    var editing by remember { mutableStateOf<Message?>(null) }
    var forwarding by remember(peerId) { mutableStateOf<List<Message>?>(null) }
    var remindMsg by remember { mutableStateOf<Message?>(null) }
    var attach by remember { mutableStateOf(false) }
    var mediaPicker by remember { mutableStateOf(false) }
    var klipyReportRef by remember(peerId) { mutableStateOf<KlipyReference?>(null) }
    var openedAttachmentId by remember(peerId) { mutableStateOf<String?>(null) }
    var recordVideo by remember(peerId) { mutableStateOf(false) }
    val garden = LocalGardenChat.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun leaveChat() {
        // Dismiss the current text input before switching screen. Existing draft
        // disposal and recording handlers continue to own their respective state.
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        onBack()
    }
    fun showAttachments() { keyboard?.hide(); focusManager.clearFocus(); mediaPicker = false; attach = true }
    fun showMedia() { keyboard?.hide(); focusManager.clearFocus(); attach = false; mediaPicker = true }
    fun updateDraft(value: String) {
        text = value.take(4000)
        if (text.isNotEmpty()) repo.sendTyping(peerId)
    }
    fun sendDraft() {
        if (text.isBlank()) return
        val e = editing
        if (e != null) { repo.editMessage(peerId, e.id, text); editing = null }
        else { repo.sendMessage(peerId, text, reply?.text?.let(::chatDisplayText)); reply = null }
        text = ""
        mediaPicker = false
    }
    var dialog by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val webrtc = state.settings.webrtcCalls
    val scale = state.settings.textScale
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("all") }   // фильтр поиска по вложениям
    var menu by remember { mutableStateOf(false) }
    var groupInfo by remember { mutableStateOf(false) }
    var gcPick by remember { mutableStateOf<Boolean?>(null) }   // выбор участников группового звонка (true — видео)
    var confirm by remember { mutableStateOf<String?>(null) }
    var favFilter by remember(peerId) { mutableStateOf("all") }   // раздел «Избранного»: all / notes / other / src:Имя
    var savedPanel by remember { mutableStateOf(false) }
    var favAsChats by remember(peerId) { mutableStateOf(false) }   // «Избранное» в виде списка чатов
    var favList by remember(peerId) { mutableStateOf(false) }      // сейчас показан список разделов, а не лента
    var wallRev by remember { mutableStateOf(0) }
    val wallPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
                    val sample = BoundedImages.sampleSize(bounds.outWidth, bounds.outHeight, 1600) ?: error(tr("Фото слишком большое"))
                    val bmp = ctx.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                    } ?: error(tr("Невозможно прочитать фото"))
                    try {
                        val buf = java.io.ByteArrayOutputStream()
                        check(bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, buf))
                        app.bag.messenger.crypto.KeyVault.atomicWrite(android.util.AtomicFile(app.bag.messenger.ui.theme.customWallFile(ctx)), buf.toByteArray())
                    } finally { bmp.recycle() }
                }
                wallRev++
                repo.updateSettings { it.copy(wall = "custom") }
            }.onFailure { actions.toast(tr("Не удалось загрузить картинку")) }
        }
    }
    fun pinShortcut() {
        if (!androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) { actions.toast(tr("Лаунчер не поддерживает ярлыки")); return }
        val open = Intent(ctx, app.bag.messenger.MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(Notifier.EXTRA_CHAT, peerId)
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, "chat_$peerId")
            .setShortLabel(name.take(24).ifBlank { tr("Чат") }).setLongLabel(name.ifBlank { tr("Чат") })
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(ctx, app.bag.messenger.R.mipmap.ic_launcher))
            .setIntent(open).build()
        androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
    }
    // в режиме «чатов» системная «назад» из раздела возвращает к списку разделов
    androidx.activity.compose.BackHandler(enabled = self && favAsChats && !favList && !searching) { favFilter = "all"; favList = true }

    // черновик: сохраняется при наборе и при выходе из чата
    val latestText by androidx.compose.runtime.rememberUpdatedState(text)
    val latestEditing by androidx.compose.runtime.rememberUpdatedState(editing)
    LaunchedEffect(text, editing) { if (editing == null) { kotlinx.coroutines.delay(500); repo.setDraft(peerId, text) } }
    DisposableEffect(peerId) { onDispose { if (latestEditing == null) repo.setDraft(peerId, latestText) } }
    DisposableEffect(peerId) {
        repo.openChatId = peerId
        onDispose { if (repo.openChatId == peerId) repo.openChatId = null }
    }
    LaunchedEffect(peerId, msgs.size) { repo.markRead(peerId); Notifier.cancelChat(ctx, peerId) }

    fun sendAsync(job: () -> Boolean) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { job() }
            if (!ok) actions.toast(tr("Не удалось отправить: файл превышает допустимый размер или недоступен"))
        }
    }
    // ---- запись голоса и видеокружков (по удержанию кнопки) ----
    val calls = LocalCalls.current
    val groupCalls = app.bag.messenger.ui.common.LocalGroupCalls.current
    val voiceRec = remember(peerId) { VoiceRecorder(ctx) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val activeCall by calls.session.collectAsStateWithLifecycle()
    val activeGroupCall by groupCalls.session.collectAsStateWithLifecycle()
    val callCompanion = app.bag.messenger.ui.call.LocalCallCompanion.current
    val inPip by app.bag.messenger.PipState.active.collectAsStateWithLifecycle()
    var recMode by remember(peerId) { mutableStateOf<String?>(null) }
    var recSec by remember { mutableIntStateOf(0) }
    var recordingPaused by remember { mutableStateOf(false) }
    var dragDx by remember { mutableFloatStateOf(0f) }
    var vctl by remember(peerId) { mutableStateOf<VideoNoteController?>(null) }
    val cancelPx = with(LocalDensity.current) { 90.dp.toPx() }
    val permLauncher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
        actions.toast(if (granted.values.all { it }) tr("Доступ разрешён — повторите действие для записи") else tr("Без разрешения запись невозможна"))
    }
    fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    DisposableEffect(peerId) {
        onDispose { voiceRec.stop(true); vctl?.cancel() }
    }
    DisposableEffect(lifecycleOwner, peerId) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                // Backgrounding or leaving the screen cancels unfinished capture.
                if (recMode != null) {
                    voiceRec.stop(true)
                    vctl?.cancel()
                    vctl = null; recMode = null; recordingPaused = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(recMode) {
        if (recMode == null || recMode == "video") recSec = 0
        while (recMode == "voice" || recMode == "voiceLocked") {
            recSec = (voiceRec.elapsedMs() / 1000).toInt()
            if (recMode == "voiceLocked" && !recordingPaused && voiceRec.elapsedMs() >= 118_000L) {
                recordingPaused = voiceRec.pause()
                if (recordingPaused) actions.toast(tr("Достигнут предел записи. Отправьте сообщение или отмените."))
            }
            delay(250)
        }
    }
    val sendRecorded: (java.io.File, String) -> Unit = { f, kind ->
        val job = scope.launch {
            val ok = withContext(Dispatchers.IO) { repo.sendRecorded(peerId, f, kind) }
            if (!ok) actions.toast(tr("Не удалось отправить запись: проверьте размер и доступность файла"))
        }
        // Also removes a draft if the screen is disposed before IO starts.
        job.invokeOnCompletion { if (f.exists()) f.delete() }
    }
    fun finishVoice(cancel: Boolean) {
        val result = voiceRec.stop(cancel)
        recMode = null; recordingPaused = false; dragDx = 0f
        if (result != null) sendRecorded(result.first, "voice")
        else if (!cancel) actions.toast(tr("Запись слишком короткая или недоступна"))
    }
    fun cancelRoundVideo() {
        val c = vctl
        recMode = null; vctl = null; dragDx = 0f
        c?.cancel()
    }
    fun reviewRoundVideo() {
        val c = vctl ?: return
        if (c.phase == RoundVideoPhase.CAPTURING) {
            recMode = "videoStopping"
            c.review()
        }
    }
    fun sendRoundVideo() {
        val c = vctl ?: return
        val file = c.takeForSend()
        if (file == null) { actions.toast(tr("Видеокружок ещё не готов")); return }
        recMode = null; vctl = null; dragDx = 0f
        sendRecorded(file, "vnote")
    }
    fun startRoundVideo(locked: Boolean): Boolean {
        if (recMode != null || vctl != null) return false
        if (calls.session.value != null || groupCalls.session.value != null) {
            actions.toast(tr("Нельзя записывать во время звонка"))
            return false
        }
        if (!has(Manifest.permission.RECORD_AUDIO) || !has(Manifest.permission.CAMERA)) {
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
            return false
        }
        keyboard?.hide(); focusManager.clearFocus()
        dragDx = 0f
        recordVideo = true
        vctl = VideoNoteController(ctx)
        recMode = if (locked) "videoLocked" else "video"
        return true
    }
    val round = vctl
    LaunchedEffect(round, round?.phase) {
        val c = round ?: return@LaunchedEffect
        if (vctl !== c) return@LaunchedEffect
        when (c.phase) {
            RoundVideoPhase.CAPTURING -> Unit
            RoundVideoPhase.FINISHING -> recMode = "videoStopping"
            RoundVideoPhase.READY -> recMode = "videoReview"
            RoundVideoPhase.CANCELLED -> {
                c.error?.let { actions.toast(it) }
                vctl = null; recMode = null; dragDx = 0f
            }
            RoundVideoPhase.SENT -> Unit
        }
    }
    androidx.activity.compose.BackHandler(enabled = recMode != null) {
        if (vctl != null) cancelRoundVideo() else finishVoice(true)
    }
    androidx.activity.compose.BackHandler(enabled = selectionMode) { clearSelection() }
    LaunchedEffect(activeCall != null, activeGroupCall != null, callCompanion != null, inPip) {
        // An incoming/full-screen call takes priority, but an explicitly minimized
        // call allows local attachments and keeps the selected media stable.
        if ((activeCall != null || activeGroupCall != null) && callCompanion == null && !inPip) {
            openedAttachmentId = null; contextMenu = null
        }
        if (recMode != null && (activeCall != null || activeGroupCall != null)) {
            if (vctl != null) cancelRoundVideo() else finishVoice(true)
            actions.toast(tr("Запись отменена: начался звонок"))
        }
    }
    fun startLockedVoice() {
        when {
            recMode != null -> Unit
            calls.session.value != null || groupCalls.session.value != null -> actions.toast(tr("Нельзя записывать во время звонка"))
            !has(Manifest.permission.RECORD_AUDIO) -> permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            voiceRec.start() -> { recordingPaused = false; dragDx = 0f; recordVideo = false; recMode = "voiceLocked" }
            else -> actions.toast(tr("Не удалось начать запись"))
        }
    }
    val phonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use {
                    if (it.moveToFirst()) repo.sendPhoneContact(peerId, it.getString(0).orEmpty(), it.getString(1).orEmpty())
                }
            }.onFailure { actions.toast(tr("Не удалось прочитать контакт")) }
        }
    }
    var previewBatch by remember(peerId) { mutableStateOf<PreviewBatch?>(null) }
    var previewAccount by remember(peerId) { mutableStateOf<String?>(null) }
    var previewServer by remember(peerId) { mutableStateOf<String?>(null) }
    var previewPreparing by remember(peerId) { mutableStateOf(false) }
    fun previewOwnerValid(): Boolean {
        val current = repo.state.value
        return previewAccount != null && previewAccount == current.profile?.id &&
            previewServer == current.accountServer && peerId !in current.departedGroups
    }
    fun openMediaPreview(uris: List<android.net.Uri>, cameraDraft: java.io.File? = null, original: Boolean = false) {
        if (uris.isEmpty() || previewPreparing || previewBatch != null) {
            cameraDraft?.delete()
            return
        }
        attach = false
        keyboard?.hide(); focusManager.clearFocus()
        previewAccount = repo.myId
        previewServer = repo.state.value.accountServer
        if (!previewOwnerValid()) { cameraDraft?.delete(); return }
        previewPreparing = true
        val choice = uris.distinct().take(MAX_PREVIEW_ITEMS)
        val job = scope.launch {
            var held: PreviewBatch? = null
            try {
                withContext(Dispatchers.IO) { held = stageMediaPreview(ctx, choice, cameraDraft, original) }
                if (previewOwnerValid()) { previewBatch = held; held = null }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { actions.toast(e.message ?: tr("Не удалось открыть выбранные фото или видео")) }
            finally {
                held?.close()
                cameraDraft?.delete()
                previewPreparing = false
            }
        }
        job.invokeOnCompletion { cameraDraft?.delete() }
        if (uris.size > MAX_PREVIEW_ITEMS) actions.toast(tr("За один раз можно выбрать до 10 файлов"))
    }
    fun sendPicked(uris: List<android.net.Uri>, kind: String) {
        if (uris.isEmpty()) return
        if (kind == "gallery") { openMediaPreview(uris); return }
        attach = false
        scope.launch {
            var sent = 0
            val chosen = uris.distinct().take(10)
            for (uri in chosen) {
                val ok = withContext(Dispatchers.IO) { runCatching { repo.sendFile(peerId, uri, kind) }.getOrDefault(false) }
                if (ok) sent++
            }
            if (sent != chosen.size) actions.toast(tr("Отправлено ⟦1⟧ из ⟦2⟧: проверьте доступность и размер файлов", sent, chosen.size))
            if (uris.size > 10) actions.toast(tr("За один раз отправляются не более 10 файлов"))
        }
    }
    val capturePhoto = rememberChatPhotoCapture(
        peerId = peerId,
        onCameraOpening = { attach = false; keyboard?.hide(); focusManager.clearFocus() },
        canOpen = { recMode == null && calls.session.value == null && groupCalls.session.value == null },
        onCaptured = { file -> openMediaPreview(listOf(android.net.Uri.fromFile(file)), file) },
        onError = { actions.toast(it) },
    )
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris -> sendPicked(uris, "gallery") }
    val originalPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> openMediaPreview(uris, original = true) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> sendPicked(uris, "file") }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> sendPicked(uris, "music") }
    val gifPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { mediaPicker = false; sendAsync { repo.sendFile(peerId, uri, "file") } }
    }
    val recentAttachments by androidx.compose.runtime.produceState<List<Attachment>>(emptyList(), state.messages, attach) {
        value = withContext(Dispatchers.IO) {
            val opened = AttachmentHistory.snapshot(ctx)
            state.messages.values.asSequence().flatMap { list ->
                val newest = list.asReversed().asSequence().filter { it.att?.path != null }.take(30)
                val explicit = if (opened.isEmpty()) emptySequence() else list.asSequence().filter { msg ->
                    msg.att?.path?.let { it in opened } == true
                }
                newest + explicit
            }.sortedByDescending { msg -> maxOf(msg.time, msg.att?.path?.let { opened[it] } ?: 0L) }
                .mapNotNull { it.att }.distinctBy { it.path }
                .filter { it.path?.let { path -> java.io.File(path).isFile } == true }.take(100).toList()
        }
    }
    fun sendRecent(a: Attachment) {
        attach = false; mediaPicker = false
        if (a.path?.let { java.io.File(it).isFile } != true) { actions.toast(tr("Файл недоступен")); return }
        repo.sendMessage(peerId, "", att = a)
    }
    val linkRe = remember { Regex("https?://\\S+|www\\.\\S+") }
    fun kindOk(m: Message) = when (kind) {
        "photo" -> m.att?.kind == "photo"
        "file" -> m.att?.kind == "file"
        "music" -> m.att?.kind == "music"
        "voice" -> m.att?.kind == "voice" || m.att?.kind == "vnote"
        "link" -> linkRe.containsMatchIn(m.text)
        else -> true
    }
    LaunchedEffect(msgs.isEmpty()) { if (msgs.isEmpty()) { favFilter = "all"; favList = false } }
    val listBase = if (self && favFilter != "all") msgs.filter(savedFilter(favFilter)) else msgs
    val shown = if (searching && (query.isNotBlank() || kind != "all")) listBase.filter { kindOk(it) && (query.isBlank() || (it.preview() + " " + it.text).contains(query.trim(), ignoreCase = true)) } else listBase
    val rev = shown.asReversed()
    val listState = rememberLazyListState()
    val inlineEnvironmentAllowed = inlineVideoEnvironmentAllowed()
    // At most one settled, mostly visible local video. No decoder for an
    // offscreen item's prefetched composition, a modal, scroll or a call.
    // The KLIPY grid now lives inside GardenMediaSheet (mediaPicker), not a
    // separate picker. Its report dialog and the new staged-media editor also
    // own the foreground, even when the original attachment sheet is closed.
    val inlineModalOpen = openedAttachmentId != null || attach || mediaPicker ||
        klipyReportRef != null || previewPreparing || previewBatch != null ||
        contextMenu != null || selectionMode || recMode != null ||
        activeCall != null || activeGroupCall != null || favList || savedPanel ||
        dialog != null || menu || groupInfo || gcPick != null || confirm != null ||
        forwarding != null || deleteSelection != null || remindMsg != null
    val inlineCandidate by remember(listState, rev, state.settings.inlineVideoAutoplay, inlineEnvironmentAllowed,
        inlineModalOpen) {
        androidx.compose.runtime.derivedStateOf {
            if (!state.settings.inlineVideoAutoplay || !inlineEnvironmentAllowed || listState.isScrollInProgress ||
                inlineModalOpen) null
            else {
                val info = listState.layoutInfo
                mostVisibleVideo(info.viewportStartOffset, info.viewportEndOffset,
                    info.visibleItemsInfo.mapNotNull { item ->
                        val m = rev.getOrNull(item.index) ?: return@mapNotNull null
                        val a = m.att ?: return@mapNotNull null
                        if (item.key != m.id || a.path == null || a.size !in 1..INLINE_VIDEO_LIMIT_BYTES ||
                            !galleryMediaCandidate(a) || attachmentPreviewKind(a.kind, a.name, a.mime) != AttachmentPreviewKind.VIDEO)
                            return@mapNotNull null
                        VisibleVideoItem(m.id, item.offset, item.size)
                    })
            }
        }
    }
    var inlineActive by remember(peerId) { mutableStateOf<String?>(null) }
    LaunchedEffect(inlineCandidate) {
        inlineActive = null
        if (inlineCandidate != null) {
            delay(500)
            inlineActive = inlineCandidate
        }
    }
    LaunchedEffect(msgs.size) {
        if (!searching && !selectionMode && contextMenu == null) {
            // The outgoing bubble should be visible immediately, even from
            // deep in history. Its actual delivery status remains unchanged.
            if (msgs.lastOrNull()?.fromMe == true) listState.scrollToItem(0)
            else listState.animateScrollToItem(0)
        }
    }
    LaunchedEffect(contextMenu?.id, shown, selectionMode, recMode) {
        val id = contextMenu?.id
        if (id != null && (shown.none { it.id == id } || selectionMode || recMode != null)) contextMenu = null
    }

    fun openMessageAttachment(m: Message, explicitDownload: Boolean = false) {
        if (!app.bag.messenger.ui.call.allowAttachmentOpen(selectionMode, recMode != null,
            activeCall != null || activeGroupCall != null, callCompanion != null, inPip)) return
        val a = m.att ?: return
        val local = repo.attachments.fileOf(a)
        val action = attachmentOpenAction(local != null, a.remoteSha256 != null, a.size, explicitDownload)
        keyboard?.hide(); focusManager.clearFocus()
        openedAttachmentId = m.id
        if (action == AttachmentOpenAction.FETCH) repo.downloadAttachment(m.chatId, m.id)
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { chatHostBounds = it.boundsInRoot() }) {
    Scaffold(
        modifier = if (contextMenu != null) Modifier.clearAndSetSemantics {} else Modifier,
        containerColor = if (garden) Color.Transparent else MaterialTheme.colorScheme.background,
        topBar = {
            if (selectionMode) MessageSelectionBar(
                messages = selectionItems, departed = departed, pinnedId = chat?.pinMsg,
                onClose = ::clearSelection,
                onCopy = {
                    selectionClipboard.setText(AnnotatedString(selectionItems.joinToString("\n\n") { it.text.ifBlank { it.preview() } }))
                    actions.toast(tr("Скопировано: ⟦1⟧", selectionItems.size))
                    clearSelection()
                },
                onForward = { forwarding = selectionItems.toList() },
                onDelete = { deleteSelection = DeleteSelection(selectionItems.map { it.id }.toSet()) },
                onReply = { reply = it; clearSelection() },
                onEdit = { editing = it; reply = null; text = it.text; clearSelection() },
                onRetry = { repo.retry(it); clearSelection() },
                onPin = { repo.pinMessage(peerId, it.id, chat?.pinMsg != it.id); clearSelection() },
                onRemind = { remindMsg = it; dialog = "remind"; clearSelection() },
                onReact = { m, e -> repo.react(peerId, m.id, e); clearSelection() },
            ) else if (searching) GlassTopAppBar(
                navigationIcon = { IconButton({ searching = false; query = ""; kind = "all" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } },
                title = {
                    TextField(query, { query = it }, singleLine = true, placeholder = { Text(tr("Поиск в чате")) },
                        colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent), modifier = Modifier.fillMaxWidth())
                },
            ) else GardenChatHeader(
                garden = garden,
                actionsVisible = recMode == null,
                navigationIcon = { IconButton({ if (vctl != null) cancelRoundVideo() else if (recMode != null) finishVoice(true) else leaveChat() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад")) } },
                title = {
                    BoxWithConstraints(Modifier.fillMaxWidth().clickable(enabled = !self && recMode == null) {
                        if (isGroup) groupInfo = true else onOpenProfile(peerId)
                    }) {
                      val showAvatar = maxWidth >= 112.dp
                      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showAvatar) Avatar(name, peerId, if (garden) 36.dp else 40.dp)
                        Column(Modifier.weight(1f)) {
                            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            if (isGroup) {
                                val tp = peerId in typing
                                Text(
                                    if (tp) tr("⟦1⟧ печатает…", repo.typingWho[peerId] ?: tr("Кто-то")) else tr("⟦1⟧ участн.", chat?.members?.size ?: 0),
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = if (tp) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            else if (!self) Text(
                                when { peerId in typing -> tr("печатает…"); peerId in online -> tr("в сети"); else -> tr("не в сети") },
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (peerId in typing || peerId in online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                      }
                    }
                },
                actions = {
                    if (!self && !isGroup && webrtc && recMode == null) {
                        IconButton({ actions.startCall(peerId, false) }) { Icon(Icons.Default.Call, tr("Звонок")) }
                        IconButton({ actions.startCall(peerId, true) }) { Icon(Icons.Default.Videocam, tr("Видеозвонок")) }
                    }
                    if (isGroup && !departed && webrtc && recMode == null) {
                        val others = chat?.members.orEmpty().filter { it != repo.myId }
                        if (others.isNotEmpty()) {
                            IconButton({ if (others.size < GROUP_MAX) actions.startGroupCall(others, false) else gcPick = false }) { Icon(Icons.Default.Call, tr("Групповой звонок")) }
                            IconButton({ if (others.size < GROUP_MAX) actions.startGroupCall(others, true) else gcPick = true }) { Icon(Icons.Default.Videocam, tr("Групповой видеозвонок")) }
                        }
                    }
                    if (recMode == null) Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, tr("Меню")) }
                        DropdownMenu(menu, { menu = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            if (self) DropdownMenuItem({ Text(tr("Разделы избранного")) }, { menu = false; savedPanel = true })
                            DropdownMenuItem(
                                { Text(tr("Уведомления")) },
                                { menu = false; dialog = "notify" },
                                leadingIcon = { Icon(if (repo.isMuted(chat)) Icons.Default.NotificationsOff else Icons.Default.Notifications, null) },
                            )
                            if (isGroup) DropdownMenuItem({ Text(tr("Состав группы")) }, { menu = false; groupInfo = true })
                            DropdownMenuItem({ Text(tr("Поиск")) }, { menu = false; searching = true }, leadingIcon = { Icon(Icons.Default.Search, null) })
                            run {
                                val n = state.scheduled.count { it.chatId == peerId } + state.reminders.count { it.chatId == peerId }
                                if (n > 0) DropdownMenuItem({ Text(tr("Отложенные и напоминания (⟦1⟧)", n)) }, { menu = false; dialog = "sched" })
                            }
                            DropdownMenuItem({ Text(tr("Очистить историю")) }, { menu = false; confirm = "clear" })
                            DropdownMenuItem({ Text(tr("Удалить чат"), color = MaterialTheme.colorScheme.error) }, { menu = false; confirm = "delete" })
                        }
                    }
                },
            )
        },
        bottomBar = {
            val glassOn = app.bag.messenger.ui.theme.LocalGlass.current != null
            if (selectionMode) {
                // Hide the composer without changing its draft while messages are selected.
                Spacer(Modifier.navigationBarsPadding())
            } else if (departed) {
                Text(tr("Вы покинули группу. История доступна для чтения."), Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Column(
                Modifier.imePadding().navigationBarsPadding().then(
                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            ) {
                val queueNotice = outboxNotice(connection, pendingCount)
                if (queueNotice != null && !self && recMode == null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(queueNotice, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (connection == ConnState.OFFLINE) TextButton({ repo.reconnect() }) {
                            Text(tr("Повторить"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                editing?.let { e ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp)
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Edit, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.tertiary)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(tr("Редактирование"), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelMedium)
                            Text(e.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ editing = null; text = "" }, Modifier.size(36.dp)) { Icon(Icons.Default.Close, tr("Отменить правку"), Modifier.size(20.dp)) }
                    }
                }
                reply?.let { r ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(3.dp).height(32.dp).background(MaterialTheme.colorScheme.primary))
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(if (r.fromMe) tr("Вы") else name, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                            Text(chatDisplayText(r.text), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ reply = null }) { Icon(Icons.Default.Close, tr("Отменить ответ")) }
                    }
                }
                contact?.takeIf { it.keyChanged }?.let { c ->
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Ключ шифрования собеседника изменился. Сверьте номер безопасности в профиле, прежде чем принять."), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton({ repo.acceptNewKey(c.id) }) { Text(tr("Принять")) }
                    }
                }
                if (vctl != null && recMode != "video") {
                    val c = vctl
                    val phase = c?.phase
                    Surface(shape = RoundedCornerShape(30.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shadowElevation = if (garden) 3.dp else 1.dp, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Videocam, null, tint = if (phase == RoundVideoPhase.CAPTURING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                Text(durationText(c?.seconds?.intValue ?: 0), Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                if (phase == RoundVideoPhase.CAPTURING) Icon(Icons.Default.Lock, tr("Запись закреплена"), modifier = Modifier.padding(end = 5.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                // The lock icon already announces "Запись закреплена".
                                // Keep the recording row clean: only timer and controls.
                                when (phase) {
                                    RoundVideoPhase.READY -> Text(tr("Просмотр видеокружка"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    RoundVideoPhase.FINISHING -> Text(tr("Сохраняю запись…"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    else -> Unit
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(::cancelRoundVideo) { Icon(Icons.Default.Close, null, Modifier.size(20.dp)); Spacer(Modifier.width(5.dp)); Text(tr("Отменить"), color = MaterialTheme.colorScheme.error) }
                                when (phase) {
                                    RoundVideoPhase.READY -> Button(::sendRoundVideo) { Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(19.dp)); Spacer(Modifier.width(7.dp)); Text(tr("Отправить")) }
                                    RoundVideoPhase.CAPTURING -> Button(::reviewRoundVideo) { Text(tr("Готово")) }
                                    else -> CircularProgressIndicator(Modifier.size(26.dp).padding(2.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                } else if (recMode == "voiceLocked") Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface, shadowElevation = if (garden) 2.dp else 0.dp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Mic, null, tint = if (recordingPaused) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                            Text(durationText(recSec), Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Text(if (recordingPaused) tr("На паузе") else tr("Запись голоса"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ finishVoice(true) }) { Text(tr("Отмена"), color = MaterialTheme.colorScheme.error) }
                            IconButton({
                                if (recordingPaused) {
                                    if (recSec >= 118) actions.toast(tr("Достигнут предел записи"))
                                    else if (voiceRec.resume()) recordingPaused = false
                                } else if (voiceRec.pause()) recordingPaused = true
                            }) { Icon(if (recordingPaused) Icons.Default.PlayArrow else Icons.Default.Pause, if (recordingPaused) tr("Продолжить запись") else tr("Пауза записи"), tint = MaterialTheme.colorScheme.primary) }
                            Button({ finishVoice(false) }) { Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Отправить")) }
                        }
                    }
                } else BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    // Match the main Chats header capsule, not the deliberately
                    // taller four-tab bottom navigation. Multiline text can still grow.
                    val topHeight = mainNavigationChromeHeight().value
                    val chrome = chatComposerMetrics(maxWidth.value, topHeight, LocalDensity.current.fontScale)
                    val actionDiameter = chrome.actionDp.dp
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(chrome.gapDp.dp),
                    ) {
                    Surface(
                        shape = RoundedCornerShape(34.dp),
                        color = if (glassOn) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .98f),
                        shadowElevation = if (glassOn) 0.dp else 4.dp,
                        modifier = Modifier.weight(1f).testTag("bag-chat-input-panel")
                            .semantics { testTagsAsResourceId = true; contentDescription = tr("Панель ввода сообщения") }
                            .then(if (glassOn) Modifier.glassPanel(RoundedCornerShape(34.dp)) else Modifier),
                    ) {
                        Row(Modifier.fillMaxWidth().heightIn(min = chrome.heightDp.dp).padding(horizontal = chrome.panelPaddingDp.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (recMode == null && chrome.compactTools) {
                                // A tiny split-screen still needs actual typing space,
                                // so keep the same tools in an explicit, accessible menu.
                                var toolsOpen by remember { mutableStateOf(false) }
                                Box {
                                    IconButton({ toolsOpen = true }, Modifier.size(48.dp)) {
                                        Icon(Icons.Default.MoreVert, tr("Действия сообщения"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    DropdownMenu(toolsOpen, { toolsOpen = false }) {
                                        DropdownMenuItem({ Text(tr("Эмодзи")) }, { toolsOpen = false; showMedia() },
                                            leadingIcon = { Icon(Icons.Outlined.SentimentSatisfied, null) })
                                        DropdownMenuItem({ Text(tr("Прикрепить")) }, { toolsOpen = false; showAttachments() },
                                            leadingIcon = { Icon(Icons.Outlined.AttachFile, null) })
                                        if (recordVideo && text.isBlank()) DropdownMenuItem(
                                            { Text(tr("Записать видеокружок без удержания")) },
                                            { toolsOpen = false; startRoundVideo(true) },
                                            leadingIcon = { Icon(Icons.Default.Lock, null) })
                                    }
                                }
                            } else if (recMode == null) IconButton(::showMedia, Modifier.size(48.dp).testTag("bag-chat-emoji-action")
                                .semantics { testTagsAsResourceId = true; contentDescription = tr("Эмодзи") }) {
                                Icon(Icons.Outlined.SentimentSatisfied, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (recMode != null) {
                                val cancelling = dragDx < -cancelPx
                                Row(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                                    Text(durationText(if (recMode == "video") (vctl?.seconds?.intValue ?: 0) else recSec),
                                        Modifier.padding(start = 8.dp), fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.weight(1f))
                                    Column(Modifier.weight(3f)) {
                                        if (recMode != "video") Text(tr("Голосовое"), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                        Text(if (cancelling) tr("Отмена") else tr("↑ закрепить · ← отмена"),
                                            style = MaterialTheme.typography.labelSmall, color = if (cancelling) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (recMode == "video") IconButton(::cancelRoundVideo, Modifier.size(44.dp)) { Icon(Icons.Default.Close, tr("Отменить видеокружок"), tint = MaterialTheme.colorScheme.error) }
                                }
                            } else {
                                Box(Modifier.weight(1f).padding(vertical = 12.dp, horizontal = chrome.textPaddingDp.dp)) {
                                    if (text.isEmpty()) Text(tr("Сообщение"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    BasicTextField(
                                        text, ::updateDraft,
                                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                                        maxLines = 6, modifier = Modifier.fillMaxWidth(),
                                        keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                                    )
                                }
                                // Keep hands-free recording available as a compact icon,
                                // without the separate "Видеокружок / Записать без удержания" panel.
                                if (recordVideo && text.isBlank() && chrome.directLock) IconButton({ startRoundVideo(true) }, Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Lock, tr("Записать видеокружок без удержания"), tint = MaterialTheme.colorScheme.primary)
                                }
                                if (!chrome.compactTools) IconButton(::showAttachments, Modifier.size(48.dp).testTag("bag-chat-attachment-action")
                                    .semantics { testTagsAsResourceId = true; contentDescription = tr("Прикрепить") }) {
                                    Icon(Icons.Outlined.AttachFile, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    if (text.isNotBlank() && recMode == null) {
                        Box(
                            Modifier.size(actionDiameter).testTag("bag-chat-round-action")
                                .semantics { testTagsAsResourceId = true }
                                .clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                                .combinedClickable(
                                    onClick = ::sendDraft,
                                    onLongClick = { if (editing == null && text.isNotBlank()) dialog = "later" },
                                ), contentAlignment = Alignment.Center,
                        ) { Icon(Icons.AutoMirrored.Filled.Send, tr("Отправить"), tint = MaterialTheme.colorScheme.onPrimary) }
                    } else {
                        val isVideoMode = recMode == "video" || (recMode == null && recordVideo)
                        Box(
                            Modifier.size(actionDiameter).testTag("bag-chat-round-action")
                                .semantics {
                                    testTagsAsResourceId = true
                                    contentDescription = if (isVideoMode) tr("Видеокружок: нажать для смены режима, удерживать для записи")
                                        else tr("Голосовое сообщение: нажать для смены режима, удерживать для записи")
                                    if (recMode == null) {
                                        onClick(label = tr("Переключить режим записи")) {
                                            recordVideo = !recordVideo
                                            if (recordVideo) { keyboard?.hide(); focusManager.clearFocus() }
                                            true
                                        }
                                        customActions = listOf(CustomAccessibilityAction(
                                            if (recordVideo) tr("Записать видеокружок без удержания") else tr("Записать голос без удержания"),
                                        ) {
                                            if (recordVideo) startRoundVideo(true) else startLockedVoice()
                                            true
                                        })
                                    }
                                }
                                .clip(CircleShape).background(if (recMode != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                .pressToRecord(
                                    cancelPx,
                                    onToggle = { if (recMode == null) { recordVideo = !recordVideo; if (recordVideo) { keyboard?.hide(); focusManager.clearFocus() } } },
                                    onStart = {
                                        when {
                                            recMode != null -> false
                                            calls.session.value != null || groupCalls.session.value != null -> { actions.toast(tr("Нельзя записывать во время звонка")); false }
                                            recordVideo && (!has(Manifest.permission.RECORD_AUDIO) || !has(Manifest.permission.CAMERA)) -> {
                                                permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)); false
                                            }
                                            !recordVideo && !has(Manifest.permission.RECORD_AUDIO) -> {
                                                permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)); false
                                            }
                                            recordVideo -> startRoundVideo(false)
                                            voiceRec.start() -> { recordingPaused = false; dragDx = 0f; recMode = "voice"; true }
                                            else -> { actions.toast(tr("Не удалось начать запись")); false }
                                        }
                                    },
                                    onDrag = { dragDx = it },
                                    onEnd = { cancel ->
                                        when (recMode) {
                                            "video" -> if (cancel) cancelRoundVideo() else reviewRoundVideo()
                                            "voice" -> finishVoice(cancel)
                                        }
                                    },
                                    onLock = {
                                        when (recMode) {
                                            "voice" -> { recMode = "voiceLocked"; dragDx = 0f; true }
                                            "video" -> { recMode = "videoLocked"; dragDx = 0f; true }
                                            else -> false
                                        }
                                    },
                                ), contentAlignment = Alignment.Center,
                        ) { Icon(if (isVideoMode) Icons.Default.Videocam else Icons.Default.Mic, null, tint = MaterialTheme.colorScheme.onPrimary) }
                    }
                    }
                }
            }
        },
    ) { pad ->
      val glassUnder = app.bag.messenger.ui.theme.LocalGlass.current != null
      Box(Modifier.fillMaxSize().glassSource()) {
        if (state.settings.wall != "custom") androidx.compose.runtime.key(wallRev) { app.bag.messenger.ui.theme.ChatWallpaper(state.settings.wall) }
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).clipToBounds()) {
          val pinnedMsg = chat?.pinMsg?.takeIf { it.isNotEmpty() }?.let { id -> msgs.find { it.id == id } }
          if (pinnedMsg != null && !searching && !favList && vctl == null && !selectionMode) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth()
                    .then(if (glassUnder) Modifier.glassPanel(RoundedCornerShape(22.dp)) else Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(22.dp)))
                    .clickable {
                        val idx = rev.indexOfFirst { it.id == pinnedMsg.id }
                        if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
                    }.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.PushPin, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(tr("Закреплённое сообщение"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    Text(chatDisplayText(pinnedMsg.text).ifBlank { pinnedMsg.preview() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ repo.pinMessage(peerId, pinnedMsg.id, false) }, Modifier.size(42.dp)) { Icon(Icons.Default.Close, tr("Открепить"), Modifier.size(20.dp)) }
            }
          }
          if (self && !favList && !searching && (favFilter != "all" || favAsChats) && vctl == null && !selectionMode) Row(
              Modifier.align(Alignment.CenterHorizontally).padding(vertical = 5.dp)
                  .then(if (glassUnder) Modifier.glassPanel(RoundedCornerShape(20.dp)) else Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(20.dp)))
                  .clickable { favFilter = "all"; favList = favAsChats }.padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
          ) {
              Text(tr("Показано: ") + savedTitle(favFilter), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 240.dp))
              Icon(Icons.Default.Close, tr("Показать всё"), Modifier.padding(start = 6.dp).size(18.dp))
          }
          if (searching && vctl == null && !selectionMode) androidx.compose.foundation.lazy.LazyRow(
              Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth(),
          ) {
              val kinds = listOf("all" to tr("Всё"), "photo" to tr("Фото"), "file" to tr("Файлы"), "music" to tr("Музыка"), "voice" to tr("Голосовые"), "link" to tr("Ссылки"))
              items(kinds.size) { i ->
                  androidx.compose.material3.FilterChip(
                      selected = kind == kinds[i].first, onClick = { kind = kinds[i].first }, label = { Text(kinds[i].second) },
                      modifier = Modifier.padding(end = 8.dp),
                      colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface),
                  )
              }
          }
          Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()
              .onGloballyPositioned { messageViewportBounds = it.boundsInRoot() }) {
            if (state.settings.wall == "custom") androidx.compose.runtime.key(wallRev) { app.bag.messenger.ui.theme.ChatWallpaper(state.settings.wall) }
            if (msgs.isEmpty()) EmptyState(tr("Напишите первое сообщение"), if (self) tr("Сохраняйте здесь заметки и ссылки") else tr("Здесь появится ваша переписка с ⟦1⟧", name))
            else if (self && favList && !searching) SavedList(
                msgs, PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) { favFilter = it; favList = false }
            else LazyColumn(
                Modifier.fillMaxSize(), state = listState, reverseLayout = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                userScrollEnabled = vctl == null && contextMenu == null,
            ) {
                itemsIndexed(rev, key = { _, m -> m.id }) { i, m ->
                    val older = rev.getOrNull(i + 1)
                    val newer = rev.getOrNull(i - 1)
                    Column(Modifier.fillMaxWidth()) {
                        if (older == null || dayOf(older.time) != dayOf(m.time)) {
                            Surface(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 10.dp), shape = RoundedCornerShape(20.dp),
                                color = if (garden) Color(0xB381A978) else MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Text(dayLabel(m.time), Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium,
                                    color = if (garden) Color(0xFF173A26) else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                            }
                        }
                        Spacer(Modifier.height(if (older != null && older.fromMe != m.fromMe) 9.dp else 3.dp))
                        Bubble(m, scale, state.contacts.any { it.id == peerId || it.id == contactIdOf(m) }, onReply = { if (!departed) reply = m },
                            myId = repo.myId.orEmpty(), onReact = { e -> if (!departed) repo.react(peerId, m.id, e) },
                            onVote = { opt -> repo.vote(peerId, m.id, opt) }, onRsvp = { a -> repo.rsvp(peerId, m.id, a) }, tag = chat?.tags?.get(m.from).orEmpty(), onAddContact = { id, n -> repo.addContact(id, n); actions.toast(tr("Контакт добавлен")) },
                            selectionEnabled = recMode == null, selectionMode = selectionMode, selectedMessage = m.id in selectedIds,
                            onOpenMenu = { bounds ->
                                if (recMode == null && !selectionMode &&
                                    bounds.width > 0f && bounds.height > 0f) {
                                    keyboard?.hide(); focusManager.clearFocus(); menu = false
                                    contextMenu = OpenMessageMenu(m.id, bounds)
                                }
                            },
                            onAnchorChanged = { bounds ->
                                val open = contextMenu
                                if (open?.id == m.id && open.anchor != bounds) contextMenu = open.copy(anchor = bounds)
                            },
                            onToggleSelection = { selectedIds = toggleSelectedMessage(selectedIds, m.id) },
                            onOpenAttachment = { openMessageAttachment(m) },
                            onDownloadAttachment = { openMessageAttachment(m, explicitDownload = true) },
                            autoplayVideo = inlineCandidate == m.id && inlineActive == m.id,
                            onVideoPreviewFinished = { if (inlineActive == m.id) inlineActive = null })
                    }
                }
            }
            val showDown by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 220 } }
            if (showDown && !favList && vctl == null && !selectionMode) Surface(
                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).size(50.dp),
                shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp,
            ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.KeyboardArrowDown, tr("К последнему сообщению"), Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary) } }
            if (savedPanel && vctl == null) SavedPanel(
                msgs, favFilter, favAsChats,
                onSelect = { favFilter = it; favList = false },
                onAsChats = { favAsChats = !favAsChats; favFilter = "all"; favList = favAsChats },
                onWallpaper = { wallPicker.launch("image/*") },
                onShortcut = { pinShortcut() },
                onClear = { savedPanel = false; confirm = "clear" },
                onDismiss = { savedPanel = false },
            )
            vctl?.let { c -> RoundVideoOverlay(c, lifecycleOwner, holding = recMode == "video",
                onLock = { if (vctl === c && recMode == "video") { recMode = "videoLocked"; dragDx = 0f } }, modifier = Modifier.matchParentSize()) }
          }
        }
      }
    }
    contextMenu?.let { opened ->
        val item = msgs.firstOrNull { it.id == opened.id }
        if (item != null && chatHostBounds.width > 0f && chatHostBounds.height > 0f &&
            messageViewportBounds.width > 0f && messageViewportBounds.height > 0f) {
            val localAvailable = item.att?.let { it.remoteSha256 == null || repo.attachments.fileOf(it) != null } ?: true
            AnchoredMessageMenu(
                anchor = opened.anchor, viewport = messageViewportBounds, host = chatHostBounds,
                mine = item.fromMe,
                actions = messageMenuActions(item, departed, chat?.pinMsg, localAvailable),
                reactions = messageMenuCanReact(item, departed),
                onDismiss = { contextMenu = null },
                onReact = { emoji -> contextMenu = null; if (messageMenuCanReact(item, departed)) repo.react(peerId, item.id, emoji) },
                onAction = { action ->
                    contextMenu = null
                    val live = repo.state.value.messages[peerId].orEmpty().firstOrNull { it.id == opened.id }
                    if (live != null) {
                        val liveDeparted = peerId in repo.state.value.departedGroups
                        val livePinned = repo.state.value.chats.find { it.id == peerId }?.pinMsg
                        val available = live.att?.let { it.remoteSha256 == null || repo.attachments.fileOf(it) != null } ?: true
                        if (action in messageMenuActions(live, liveDeparted, livePinned, available)) when (action) {
                            MessageMenuAction.REPLY -> reply = live
                            MessageMenuAction.COPY -> {
                                selectionClipboard.setText(AnnotatedString(live.text.ifBlank { live.preview() }))
                                actions.toast(tr("Скопировано"))
                            }
                            MessageMenuAction.FORWARD -> forwarding = listOf(live)
                            MessageMenuAction.PIN -> repo.pinMessage(peerId, live.id, true)
                            MessageMenuAction.UNPIN -> repo.pinMessage(peerId, live.id, false)
                            MessageMenuAction.EDIT -> { editing = live; reply = null; text = live.text }
                            MessageMenuAction.REMIND -> { remindMsg = live; dialog = "remind" }
                            MessageMenuAction.RETRY -> repo.retry(live)
                            MessageMenuAction.REPORT_GIF -> klipyReportRef = KlipyReference.parse(live.text)
                             MessageMenuAction.SELECT -> selectedIds = setOf(live.id)
                            MessageMenuAction.DELETE -> deleteSelection = DeleteSelection(setOf(live.id))
                        }
                    }
                },
            )
        }
    }
    }

    forwarding?.let { fm ->
        val targets = (state.chats.map { it.id } + state.contacts.map { it.id }).distinct().filterNot { it in state.departedGroups }
        AlertDialog(
            onDismissRequest = { forwarding = null },
            title = { Text(if (fm.size == 1) tr("Переслать в…") else tr("Переслать сообщения (⟦1⟧) в…", fm.size)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(targets) { id ->
                        Text(
                            if (id == repo.myId) tr("Избранное") else repo.nameOf(id),
                            Modifier.fillMaxWidth().clickable {
                                fm.forEach { repo.forwardMessage(id, it) }
                                forwarding = null; clearSelection()
                                actions.toast(tr("Переслано: ⟦1⟧", fm.size))
                            }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton({ forwarding = null }) { Text(tr("Отмена")) } },
        )
    }
    if (previewPreparing) AlertDialog(
        onDismissRequest = {},
        title = { Text(tr("Подготовка выбранных файлов")) },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        confirmButton = {},
    )
    previewBatch?.let { batch ->
        DisposableEffect(batch) { onDispose { batch.close() } }
        MediaSendPreview(batch, name, ::previewOwnerValid, onDismiss = { previewBatch = null },
            onFinished = { sent, total ->
                previewBatch = null
                actions.toast(tr("Добавлено в очередь: ⟦1⟧ из ⟦2⟧", sent, total))
            },
            send = { uri, mime, compressed, caption ->
                if (!previewOwnerValid()) false
                else if (compressed) repo.sendPhoto(peerId, uri, caption, ::previewOwnerValid)
                else repo.sendFile(peerId, uri, "file", caption, mime, ::previewOwnerValid)
            },
        )
    }
    if (attach && !departed) GardenAttachmentSheet(
        peerId, recentAttachments, state.contacts.filter { it.id != peerId }, onDismiss = { attach = false },
        onGallery = { attach = false; photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
        onGalleryUris = { sendPicked(it, "gallery") },
        onCamera = capturePhoto,
        onOriginalImage = { attach = false; originalPicker.launch(arrayOf("image/*", "video/*")) },
        onFile = { attach = false; filePicker.launch(arrayOf("*/*")) },
        onMusic = { attach = false; musicPicker.launch(arrayOf("audio/*")) },
        onPhone = { attach = false; phonePicker.launch(Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) },
        onRecent = { selected -> selected.take(10).forEach { sendRecent(it) } }, onContact = { repo.sendContact(peerId, it); attach = false },
        onText = { repo.sendMessage(peerId, it); attach = false },
        onEvent = { title, at, place -> repo.sendEvent(peerId, title, at, place); attach = false },
    )
    if (mediaPicker && !departed) GardenMediaSheet(
        recentAttachments.filter { it.mime.equals("image/gif", true) },
        draft = text, onDraftChange = ::updateDraft, onSendDraft = ::sendDraft,
         draftContext = if (editing != null) tr("Редактирование") else reply?.let { tr("Ответ: ⟦1⟧", chatDisplayText(it.text).take(70)) },
         onDismiss = { mediaPicker = false }, onEmoji = { e -> if (text.length + e.length <= 4000) updateDraft(text + e) },
        onArt = { key, gif ->
            mediaPicker = false
            sendAsync {
                val id = java.util.UUID.randomUUID().toString()
                val file = stageBagArt(ctx, key, repo.myId.orEmpty()) ?: return@sendAsync false
                val a = repo.attachments.adopt(id, "file", file, "bag-$key", if (gif) "image/gif" else "image/png") ?: return@sendAsync false
                repo.sendMessage(peerId, "", att = a, id = id); true
            }
        },
        onGifFile = { mediaPicker = false; gifPicker.launch(arrayOf("image/gif")) }, onRecent = { sendRecent(it) },
        onKlipy = { ref ->
            if (repo.myId != null && peerId !in repo.state.value.departedGroups) {
                repo.sendMessage(peerId, ref.message(), reply?.text?.let(::chatDisplayText))
                reply = null
            }
            mediaPicker = false
        },
    )
    klipyReportRef?.let { ref -> KlipyReportReference(ref, { klipyReportRef = null }, actions.toast) }
    if (groupInfo) GroupInfoSheet(peerId, { groupInfo = false }, ::leaveChat)
    gcPick?.let { v ->
        GroupCallPicker(chat?.members.orEmpty().filter { it != repo.myId }, v, { ids -> gcPick = null; actions.startGroupCall(ids, v) }, { gcPick = null })
    }
    when (dialog) {
        "notify" -> NotifyDialog(
            current = when {
                chat?.muted == true -> "off"
                (chat?.muteUntil ?: 0L) > System.currentTimeMillis() -> "3h"
                chat?.silent == true -> "silent"
                else -> "on"
            },
            onPick = { repo.setChatNotify(peerId, it); dialog = null }, onDismiss = { dialog = null },
        )
        "later" -> WhenDialog(tr("Отправить позже"), sendLaterOptions(), onPick = { at ->
            repo.scheduleSend(peerId, text, at); text = ""; reply = null; dialog = null
            actions.toast(tr("Отправится ") + whenText(at))
        }, onDismiss = { dialog = null })
        "remind" -> remindMsg?.let { rm ->
            WhenDialog(tr("Напомнить о сообщении"), remindOptions(), onPick = { at ->
                repo.addReminder(peerId, rm.id, chatDisplayText(rm.text).ifBlank { rm.preview() }, at); remindMsg = null; dialog = null
                actions.toast(tr("Напомню ") + whenText(at))
            }, onDismiss = { remindMsg = null; dialog = null })
        }
        "sched" -> ScheduledListDialog(
            state.scheduled.filter { it.chatId == peerId }, state.reminders.filter { it.chatId == peerId },
            onCancelScheduled = { repo.cancelScheduled(it) }, onCancelReminder = { repo.cancelReminder(it) }, onDismiss = { dialog = null },
        )
        "event" -> EventDialog(onDismiss = { dialog = null }, onCreate = { t, at, place -> repo.sendEvent(peerId, t, at, place); dialog = null })
        "poll" -> PollFullDialog(peerId,onDismiss = { dialog = null })
        "contact" -> ContactPickDialog(
            contacts = state.contacts.filter { it.id != peerId }.map { it.id to it.name },
            onDismiss = { dialog = null }, onPick = { repo.sendContact(peerId, it); dialog = null },
            onPhone = { dialog = null; phonePicker.launch(Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) },
        )
    }

    deleteSelection?.let { request ->
        // Resolve again against live messages; remote deletion is permitted only
        // for an entirely eligible selection (my own accepted messages).
        val targets = selectedMessages(msgs, request.ids)
        DeleteSelectedDialog(targets, departed, request.preferEveryone,
            onDismiss = { deleteSelection = null },
            onDelete = { everyone ->
                val live = selectedMessages(repo.state.value.messages[peerId].orEmpty(), request.ids)
                if (!everyone || canDeleteSelectionForEveryone(live, departed)) {
                    live.forEach { m ->
                        if (everyone) repo.deleteForEveryone(peerId, m.id) else repo.deleteMessage(peerId, m.id)
                    }
                    val removed = live.map { it.id }.toSet()
                    if (reply?.id?.let { it in removed } == true) reply = null
                    if (editing?.id?.let { it in removed } == true) { editing = null; text = "" }
                    selectedIds = selectedIds - removed
                } else actions.toast(tr("Не все сообщения можно удалить у всех"))
                deleteSelection = null
            },
        )
    }

    confirm?.let { c ->
        if (c == "clear") ConfirmDialog(tr("Очистить переписку?"), tr("Все сообщения будут удалены с этого устройства."), tr("Очистить"), { repo.clearChat(peerId) }, { confirm = null })
        else ConfirmDialog(tr("Удалить чат?"), tr("Чат и переписка будут удалены с этого устройства."), tr("Удалить"), { repo.deleteChat(peerId); leaveChat() }, { confirm = null })
    }

    // One viewer per chat, not per lazy-list bubble. It stays stable if a new
    // message arrives/scrolls underneath and dismisses if the selected message is removed.
    if (!inPip) openedAttachmentId?.let { id ->
        val message = msgs.firstOrNull { it.id == id }
        val a = message?.att
        if (a == null || message == null) LaunchedEffect(id) { openedAttachmentId = null }
        else {
            val downloads by repo.attachmentDownloads.collectAsStateWithLifecycle()
            val local = repo.attachments.fileOf(a)
            // Only this conversation's existing checked local files are swipe
            // neighbors. A large/deferred file is never downloaded by a swipe.
            val galleryIds by produceState<List<String>>(emptyList(), msgs, local?.path) {
                value = withContext(Dispatchers.IO) {
                    msgs.mapNotNull { candidate ->
                        val item = candidate.att ?: return@mapNotNull null
                        if (!galleryEligibleAttachment(item)) return@mapNotNull null
                        val f = repo.attachments.fileOf(item) ?: return@mapNotNull null
                        val p = localAttachmentPresentation(item.kind, item.name, item.mime, f)
                        candidate.id.takeIf { !p.active && p.mime != "image/gif" && p.kind in setOf(AttachmentPreviewKind.IMAGE, AttachmentPreviewKind.VIDEO) }
                    }
                }
            }
            val idx = galleryIds.indexOf(id)
            val mediaInfo = if (galleryEligibleAttachment(a)) ChatMediaInfo(
                sender = if (message.fromMe) tr("Вы") else repo.nameOf(message.from.ifBlank { peerId }),
                chat = name,
                date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                    .format(java.util.Date(message.time)),
                index = idx.coerceAtLeast(0), count = if (idx >= 0) galleryIds.size else 1,
                caption = message.text.take(4000),
                previous = galleryIds.getOrNull(idx - 1)?.let { prev -> { openedAttachmentId = prev } },
                next = if (idx >= 0) galleryIds.getOrNull(idx + 1)?.let { next -> { openedAttachmentId = next } } else null,
            ) else null
            androidx.compose.runtime.key(id) {
                AttachmentViewer(a, local, { openedAttachmentId = null }, actions.toast,
                    download = downloads[peerId to id],
                    onDownload = if (a.remoteSha256 != null && local == null && a.size > 0L) ({ repo.downloadAttachment(message.chatId, id) }) else null,
                    mediaInfo = mediaInfo,
                )
            }
        }
    }
}

private fun contactIdOf(m: Message): String? {
    val a = m.att ?: return null
    if (a.kind != "contact") return null
    return runCatching { JSONObject(a.extra.orEmpty()).optString("id") }.getOrNull()
}

@Composable
private fun AttachItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(38.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text(label, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NotifyDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val items = listOf("on" to tr("Включить звук"), "silent" to tr("Выключить звук"), "3h" to tr("Отключить на 3 часа"), "off" to tr("Отключить уведомления"))
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(tr("Уведомления")) },
        text = {
            Column {
                items.forEach { (k, label) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(k) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(current == k, { onPick(k) })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Закрыть")) } },
    )
}

@Composable
private fun ContactPickDialog(contacts: List<Pair<String, String>>, onDismiss: () -> Unit, onPick: (String) -> Unit, onPhone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(tr("Отправить контакт")) },
        text = {
            Column {
            OutlinedButton(onPhone, Modifier.fillMaxWidth()) { Text(tr("Из контактов телефона")) }
            if (contacts.isEmpty()) Text(tr("В списке BAG пока никого нет"), Modifier.padding(top = 12.dp))
            else LazyColumn(Modifier.heightIn(max = 320.dp).padding(top = 8.dp)) {
                items(contacts) { (id, name) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(id) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(name, id, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column { Text(name, fontWeight = FontWeight.Medium); Text("@$id", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Закрыть")) } },
    )
}

private fun chatDisplayText(text: String): String = if (KlipyReference.parse(text) != null) "GIF" else locationDisplayText(text)

private fun sizeText(b: Long): String = when {
    b >= 1_000_000 -> tr("%.1f МБ").format(b / 1_000_000.0)
    b >= 1000 -> tr("⟦1⟧ КБ", b / 1000)
    else -> tr("⟦1⟧ Б", b)
}

@Composable
private fun AttachmentContent(m: Message, a: Attachment, inContacts: Boolean, onVote: (Int) -> Unit, onAddContact: (String, String) -> Unit, onRsvp: (String) -> Unit, onOpen: () -> Unit, onDownload: () -> Unit, onLong: () -> Unit = {},
    autoplayVideo: Boolean = false, onVideoPreviewFinished: () -> Unit = {}) {
    val ctx = LocalContext.current
    val actions = LocalActions.current
    val repo = LocalRepo.current
    val fileKind = a.kind in setOf("photo", "file", "music", "voice", "vnote")
    val local = if (fileKind) repo.attachments.fileOf(a) else null
    val metadata = remember(a.kind, a.name, a.mime) { attachmentPresentation(a.kind, a.name, a.mime) }
    val presented by produceState(metadata, a.kind, a.name, a.mime, local?.path) {
        value = metadata
        if (local != null) value = withContext(Dispatchers.IO) { localAttachmentPresentation(a.kind, a.name, a.mime, local) }
    }
    if (fileKind && local == null) {
        val downloads by repo.attachmentDownloads.collectAsStateWithLifecycle()
        val download = downloads[m.chatId to m.id]
        val loading = download?.loading == true
        val remote = a.remoteSha256 != null && a.size > 0L
        Column(
            Modifier.widthIn(max = 240.dp).combinedClickable(onClick = onOpen, onLongClick = onLong).padding(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(
                        when (metadata.kind) {
                            AttachmentPreviewKind.IMAGE -> Icons.Outlined.Image
                            AttachmentPreviewKind.VIDEO -> Icons.Default.Videocam
                            AttachmentPreviewKind.AUDIO -> Icons.Outlined.MusicNote
                            else -> Icons.Outlined.Description
                        }, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Column(Modifier.padding(start = 10.dp).weight(1f, fill = false)) {
                    Text(a.name.ifBlank { tr("Вложение") }, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(sizeText(a.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (loading) {
                val progress = download?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(tr("Загрузка… ⟦1⟧%", (progress * 100).toInt()), style = MaterialTheme.typography.bodySmall)
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(tr("Загрузка…"), style = MaterialTheme.typography.bodySmall)
                }
            } else if (remote) {
                download?.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (a.size > ATTACHMENT_AUTO_DOWNLOAD_BYTES && download?.error == null) Text(tr("Нужно загрузить файл"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onDownload) {
                    Text(if (download?.error == null) tr("Загрузить") else tr("Повторить"))
                }
            } else {
                Text(tr("Файл недоступен"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onOpen) { Text(tr("Подробнее")) }
            }
        }
        return
    }
    if (local != null && !presented.active && a.kind in setOf("photo", "file") &&
        presented.kind in setOf(AttachmentPreviewKind.IMAGE, AttachmentPreviewKind.VIDEO)) {
        val image = presented.kind == AttachmentPreviewKind.IMAGE
        if (image && (presented.mime == "image/gif" || (presented.mime == "image/png" && (a.name.startsWith("bag-sticker_") || a.name.startsWith("bag-emoji_"))))) {
            InlineBagMedia(a.copy(path = local.path, mime = presented.mime), onOpen)
            return
        }
        val thumbnail by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, local.path, presented.kind) {
            value = null
            value = withContext(Dispatchers.IO) {
                if (image) BoundedImages.decodeFile(local.path, 800)?.asImageBitmap()
                else null
            }
        }
        val videoMeta by produceState<InlineVideoMeta?>(null, local.path, image) {
            value = if (image) null else withContext(Dispatchers.IO) { readInlineVideoMeta(local) }
        }
        val bmp = if (image) thumbnail else videoMeta?.thumbnail?.asImageBitmap()
        val map = image && a.name == "location-map.png" && parseBagLocation(m.text) != null
        Column(Modifier.widthIn(max = 240.dp).combinedClickable(onClick = onOpen, onLongClick = onLong)) {
            Box(
                Modifier.width(240.dp).then(if (map) Modifier.aspectRatio(320f / 210f)
                    else if (!image) Modifier.aspectRatio(videoMeta?.let { if (it.width > 0 && it.height > 0) (it.width.toFloat()/it.height).coerceIn(.75f, 2f) else 16f/9f } ?: 16f/9f)
                    else if (bmp == null) Modifier.aspectRatio(16f / 9f)
                    else Modifier.heightIn(max = 320.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) Image(bmp, if (map) tr("Карта с отметкой местоположения") else if (image) tr("Фото") else tr("Видео: ⟦1⟧", a.name),
                    if (image && !map) Modifier.width(240.dp).heightIn(max = 320.dp) else Modifier.fillMaxSize(),
                    contentScale = if (map) ContentScale.Fit else ContentScale.Crop)
                if (!image) {
                    if (autoplayVideo && videoMeta?.permitsPreview(local.length()) == true) {
                        val meta = videoMeta!!
                        MutedInlineVideo(local, meta.width.toFloat() / meta.height, Modifier.fillMaxSize(), onVideoPreviewFinished)
                    }
                    Box(Modifier.size(46.dp).background(Color.Black.copy(alpha = .50f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PlayArrow, tr("Открыть видео: ⟦1⟧", a.name), Modifier.size(28.dp), tint = Color.White)
                    }
                    Row(Modifier.align(Alignment.TopStart).padding(6.dp)
                        .background(Color.Black.copy(alpha = .64f), RoundedCornerShape(12.dp)).padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (videoMeta?.durationMs?.let { it > 0L } == true) Text(inlineVideoDuration(videoMeta!!.durationMs),
                            color = Color.White, style = MaterialTheme.typography.labelSmall)
                        Icon(Icons.Default.VolumeOff, tr("Без звука"), Modifier.size(14.dp), tint = Color.White)
                    }
                } else if (bmp == null) Icon(Icons.Outlined.Image, tr("Открыть фото"), Modifier.size(38.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        return
    }
    when (a.kind) {
        "photo", "file", "music" -> Row(Modifier.combinedClickable(onClick = onOpen, onLongClick = onLong).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(when (presented.kind) {
                    AttachmentPreviewKind.IMAGE -> Icons.Outlined.Image
                    AttachmentPreviewKind.VIDEO -> Icons.Default.Videocam
                    AttachmentPreviewKind.AUDIO -> Icons.Outlined.MusicNote
                    else -> Icons.Outlined.Description
                }, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            Column(Modifier.padding(start = 10.dp).widthIn(max = 200.dp)) {
                Text(a.name.ifBlank { tr("Файл") }, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(sizeText(a.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        "voice" -> VoiceBubble(a, { actions.toast(tr("Файл недоступен")) }, fwd = if (m.forwarded) (m.fwdFrom ?: "") else null)
        "vnote" -> VideoNoteBubble(
            a, { actions.toast(tr("Файл недоступен")) },
            fwd = if (m.forwarded) (m.fwdFrom ?: "") else null, mine = m.fromMe, onLong = onLong,
            footer = if (m.text.isBlank() && m.status != MsgStatus.FAILED) ({ MetaChip(m) }) else null,
        )
        "contact" -> {
            val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull()
            val id = o?.optString("id").orEmpty()
            val phone = o?.optString("phone").orEmpty()
            val name = o?.optString("name").orEmpty().ifBlank { id.ifBlank { phone } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, id.ifBlank { phone }, 44.dp)
                Column(Modifier.padding(start = 10.dp)) {
                    Text(name, fontWeight = FontWeight.Medium)
                    Text(if (id.isNotBlank()) "@$id" else phone, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (phone.isNotBlank()) {
                TextButton({
                    runCatching {
                        ctx.startActivity(Intent(android.provider.ContactsContract.Intents.Insert.ACTION).setType(android.provider.ContactsContract.Contacts.CONTENT_TYPE)
                            .putExtra(android.provider.ContactsContract.Intents.Insert.NAME, name)
                            .putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, phone).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { actions.toast(tr("Не удалось открыть контакты")) }
                }, contentPadding = PaddingValues(0.dp)) { Text(tr("Сохранить в телефон")) }
            }
            if (id.isNotEmpty() && id != repo.myId) {
                if (inContacts) Text(tr("Уже в контактах"), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                else TextButton({ onAddContact(id, name) }, contentPadding = PaddingValues(0.dp)) { Text(tr("Добавить в контакты")) }
            }
        }
        "event" -> {
            val o = runCatching { JSONObject(a.extra.orEmpty()) }.getOrNull()
            val at = o?.optLong("at") ?: 0L
            val place = o?.optString("p").orEmpty()
            val title = o?.optString("t").orEmpty()
            val rsvp = o?.optJSONObject("rsvp")
            val answers = rsvp?.keys()?.asSequence()?.associateWith { rsvp.optString(it) }.orEmpty()
            val mine = answers[repo.myId.orEmpty()].orEmpty()
            fun names(kind: String) = answers.filterValues { it == kind }.keys.map { if (it == repo.myId) tr("Вы") else repo.nameOf(it) }
            Column(Modifier.widthIn(min = 230.dp)) {
                Text("📅 $title", fontWeight = FontWeight.SemiBold)
                Text(whenText(at), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
                if (place.isNotBlank()) Text("📍 $place", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("yes" to tr("Приду"), "maybe" to tr("Возможно"), "no" to tr("Не смогу")).forEach { (k, label) ->
                        val n = answers.values.count { it == k }
                        androidx.compose.material3.FilterChip(
                            selected = mine == k, onClick = { onRsvp(k) },
                            label = { Text(if (n > 0) "$label $n" else label, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
                names("yes").takeIf { it.isNotEmpty() }?.let { Text(tr("Придут: ") + it.joinToString(", "), style = MaterialTheme.typography.bodySmall) }
                names("maybe").takeIf { it.isNotEmpty() }?.let { Text(tr("Возможно: ") + it.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (at > System.currentTimeMillis() + 3_600_000L) TextButton({
                    repo.addReminder(m.chatId, m.id, tr("Через час: ⟦1⟧", title), at - 3_600_000L); actions.toast(tr("Напомню за час до начала"))
                }, contentPadding = PaddingValues(0.dp)) { Text(tr("Напомнить за час")) }
            }
        }
        "poll" -> PollContent(m,a,onLong=onLong)
    }
}

private fun deliveryLabel(status: MsgStatus): String = when (status) {
    MsgStatus.SENDING -> tr("Ожидает подтверждения сервера")
    MsgStatus.SENT -> tr("Принято сервером")
    MsgStatus.DELIVERED -> tr("Доставлено на устройство")
    MsgStatus.FAILED -> tr("Не отправлено")
}

/** Время и галочки на тёмной полупрозрачной плашке — для кружка, который показывается без пузыря. */
@Composable
private fun MetaChip(m: Message) {
    NoteChip {
        Text(timeText(m.time), color = Color.White, fontSize = 12.sp)
        if (m.fromMe) {
            Spacer(Modifier.width(4.dp))
            val icon = when (m.status) {
                MsgStatus.SENDING -> Icons.Default.Schedule
                MsgStatus.SENT -> Icons.Default.Done
                MsgStatus.DELIVERED -> Icons.Default.DoneAll
                MsgStatus.FAILED -> Icons.Default.ErrorOutline
            }
            Icon(icon, deliveryLabel(m.status), Modifier.size(14.dp), tint = Color.White)
        }
    }
}

@Composable
private fun Bubble(
    m: Message, scale: Float, inContacts: Boolean,
    onReply: () -> Unit,
    onVote: (Int) -> Unit, onAddContact: (String, String) -> Unit, onRsvp: (String) -> Unit = {}, tag: String = "",
    myId: String = "", onReact: (String) -> Unit = {},
    selectionEnabled: Boolean = true, selectionMode: Boolean = false, selectedMessage: Boolean = false,
    onOpenMenu: (Rect) -> Unit = {}, onAnchorChanged: (Rect) -> Unit = {},
    onToggleSelection: () -> Unit = {}, onOpenAttachment: () -> Unit = {}, onDownloadAttachment: () -> Unit = {},
    autoplayVideo: Boolean = false, onVideoPreviewFinished: () -> Unit = {},
) {
    val density = LocalDensity.current
    var bounds by remember(m.id) { mutableStateOf(Rect.Zero) }
    var dx by remember { mutableFloatStateOf(0f) }
    val threshold = with(density) { 72.dp.toPx() }
    val mine = m.fromMe
    val location = remember(m.text) { parseBagLocation(m.text) }
    fun showContext() { if (selectionEnabled && !selectionMode && bounds.width > 0f && bounds.height > 0f) onOpenMenu(bounds) }
    LaunchedEffect(selectionMode) { if (selectionMode) dx = 0f }
    val cc = app.bag.messenger.ui.theme.LocalChatColors.current
    val bg = cc?.let { if (mine) it.outBubble else it.inBubble } ?: if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val glassOn = app.bag.messenger.ui.theme.LocalGlass.current != null
    val garden = LocalGardenChat.current
    val r = (cc?.radius ?: 18.dp).let { if (glassOn) maxOf(it, 22.dp) else maxOf(it, 15.dp) }
    val tail = minOf(4.dp, r / 3)
    val shape = RoundedCornerShape(r, r, if (mine) tail else r, if (mine) r else tail)
    // кружок без подписи показывается без пузыря: время и галочки лежат прямо на кружке
    val bare = m.att?.kind == "vnote" && m.text.isBlank() && m.status != MsgStatus.FAILED

    BoxWithConstraints(Modifier.fillMaxWidth()
        .then(if (selectedMessage) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = .16f), RoundedCornerShape(12.dp)) else Modifier)
        .then(if (selectionMode) Modifier.clearAndSetSemantics {
            contentDescription = tr("Сообщение: ") + m.preview().ifBlank { tr("Без текста") }.take(180)
            selected = selectedMessage
            onClick(label = if (selectedMessage) tr("Снять выделение") else tr("Выделить")) { onToggleSelection(); true }
        } else Modifier)
    ) {
    val cap = minOf((maxWidth - 10.dp).coerceAtLeast(0.dp) * (if (bare) .80f else .84f), if (bare) 320.dp else 430.dp)
    Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp), horizontalArrangement = if (mine) androidx.compose.foundation.layout.Arrangement.End else androidx.compose.foundation.layout.Arrangement.Start) {
        Box(
            Modifier.onGloballyPositioned {
                    val measured = it.boundsInRoot()
                    bounds = measured
                    onAnchorChanged(measured)
                }.padding(bottom = if (m.reacts.isNotEmpty()) 14.dp else 0.dp).offset { IntOffset(dx.roundToInt(), 0) }
                .messageLongPress(selectionEnabled && !selectionMode, ::showContext)
                .then(if (selectionMode) Modifier else Modifier.pointerInput(m.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = { if (dx > threshold) onReply(); dx = 0f },
                        onDragCancel = { dx = 0f },
                    ) { _, d -> dx = (dx + d).coerceIn(0f, threshold * 1.4f) }
                })
        ) {
            Column(
                Modifier.widthIn(max = cap).then(
                    if (bare) Modifier
                    else if (m.status == MsgStatus.FAILED) Modifier.background(MaterialTheme.colorScheme.errorContainer, shape)
                    else if (garden) Modifier.drawBehind {
                        val tip = 8.dp.toPx()
                        val h = 13.dp.toPx()
                        val edge = if (mine) size.width else 0f
                        val direction = if (mine) 1f else -1f
                        val p = Path().apply {
                            moveTo(edge - direction * 12.dp.toPx(), size.height - h)
                            quadraticBezierTo(edge + direction * 1.dp.toPx(), size.height - 2.dp.toPx(), edge + direction * tip, size.height - 1.dp.toPx())
                            quadraticBezierTo(edge - direction * 2.dp.toPx(), size.height + 2.dp.toPx(), edge - direction * 16.dp.toPx(), size.height)
                            close()
                        }
                        drawPath(p, bg)
                    }.background(bg, shape)
                    else Modifier.glassBubble(shape, app.bag.messenger.ui.theme.GlassAccent, mine, bg)
                )
                    .combinedClickable(
                        onClick = {
                            // Ordinary text opens the adjacent menu. File/photo/video
                            // keeps its normal viewer on short tap; nested poll/link/
                            // audio controls still consume their own clicks.
                            if (!selectionMode && selectionEnabled) {
                                if (m.status != MsgStatus.FAILED && m.att?.kind?.let { it in setOf("photo", "file", "music") } == true) onOpenAttachment()
                                else showContext()
                            }
                        },
                        onLongClick = ::showContext,
                    )
                    .then(if (bare) Modifier else Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            ) {
                if (!mine && m.from.isNotBlank()) Text(
                    LocalRepo.current.nameOf(m.from) + if (tag.isNotBlank()) " · $tag" else "", color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = if (bare) 8.dp else 0.dp, bottom = 2.dp),
                )
                m.replyText?.let {
                    val chipForm = m.forwarded && (m.att?.kind == "voice" || m.att?.kind == "vnote")   // у голосового и кружка — круглая метка сбоку
                    if (m.forwarded && !chipForm) Text(
                        m.fwdFrom?.let { origin -> tr("↪ Переслано от ⟦1⟧", origin) } ?: tr("↪ Переслано"), Modifier.padding(bottom = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                    ) else if (!m.forwarded) Row(Modifier.padding(bottom = 4.dp)) {
                        Box(Modifier.width(3.dp).height(28.dp).background(MaterialTheme.colorScheme.primary))
                        Text(chatDisplayText(it), Modifier.padding(start = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                m.att?.let { a -> AttachmentContent(m, a, inContacts, onVote, onAddContact, onRsvp, onOpen = onOpenAttachment, onDownload = onDownloadAttachment, onLong = ::showContext,
                    autoplayVideo = autoplayVideo, onVideoPreviewFinished = onVideoPreviewFinished) }
                val providerGif = remember(m.text, m.att) { if (m.att == null) KlipyReference.parse(m.text) else null }
                if (location != null) {
                    Text(tr("Геопозиция"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (m.att == null) LocationMapPreview(location, Modifier.width(240.dp), enabled = !selectionMode)
                    OpenLocationMapButton(location, enabled = !selectionMode)
                } else if (providerGif != null) {
                    KlipyChatCard(providerGif, enabled = !selectionMode)
                } else if (m.text.isNotBlank()) {
                    val st = MaterialTheme.typography.bodyLarge
                    val emojiCount = remember(m.text, m.att) { if (m.att == null) animatedEmojiCount(m.text) else 0 }
                    if (emojiCount > 0) {
                        AnimatedEmojiGlyph(
                            value = m.text,
                            messageKey = "${m.chatId}:${m.id}",
                            modifier = Modifier.padding(vertical = 3.dp),
                            style = st.copy(
                                fontSize = (if (emojiCount == 1) 40.sp else 32.sp) * scale,
                                lineHeight = (if (emojiCount == 1) 50.sp else 42.sp) * scale,
                            ),
                        )
                    } else Text(m.text, style = st.copy(fontSize = st.fontSize * scale, lineHeight = st.lineHeight * scale), modifier = Modifier.padding(top = if (m.att != null) 4.dp else 0.dp))
                    if (m.text.startsWith("📝 ")) {
                        val link = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(m.text)?.value
                        if (link != null) {
                            val context = LocalContext.current
                            TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link))) } }) {
                                Text(tr("Открыть ссылку"))
                            }
                        }
                    }
                }
                if (!bare) Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    if (m.edited) Text(tr("изм. "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(timeText(m.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (mine) {
                        Spacer(Modifier.width(4.dp))
                        val (icon, tint) = when (m.status) {
                            MsgStatus.SENDING -> Icons.Default.Schedule to MaterialTheme.colorScheme.onSurfaceVariant
                            MsgStatus.SENT -> Icons.Default.Done to MaterialTheme.colorScheme.onSurfaceVariant
                            MsgStatus.DELIVERED -> Icons.Default.DoneAll to MaterialTheme.colorScheme.primary
                            MsgStatus.FAILED -> Icons.Default.ErrorOutline to MaterialTheme.colorScheme.error
                        }
                        Icon(icon, deliveryLabel(m.status), Modifier.size(14.dp), tint = tint)
                    }
                }
            }
            if (m.reacts.isNotEmpty()) {
                // реакции сгруппированы по эмодзи: «👍 2»
                Row(Modifier.align(if (mine) Alignment.BottomEnd else Alignment.BottomStart).offset(y = 12.dp).padding(horizontal = 8.dp)) {
                    m.reacts.values.groupingBy { it }.eachCount().forEach { (e, n) ->
                        val mineReact = m.reacts[myId] == e
                        Surface(
                            Modifier.padding(end = 3.dp).clickable { onReact(e) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (mineReact) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shadowElevation = 2.dp,
                        ) { Text(if (n > 1) "$e $n" else e, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 13.sp) }
                    }
                }
            }
        }
    }
    if (selectionMode) {
        // Topmost hit target spans the whole message row, including media and
        // whitespace. It prevents votes, playback, reply swipes and file opens
        // from consuming a selection tap. Normal media interactions return
        // unchanged when the user leaves selection mode.
        Box(Modifier.matchParentSize().clickable(onClick = onToggleSelection))
        Box(
            Modifier.align(if (mine) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 5.dp).size(24.dp)
                .background(
                    if (selectedMessage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selectedMessage) Icon(Icons.Default.Done, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onPrimary)
            else Box(Modifier.size(14.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
}
}


@Composable
private fun EventDialog(onDismiss: () -> Unit, onCreate: (String, Long, String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var at by remember { mutableStateOf(0L) }
    var picking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Новое событие")) },
        text = {
            Column {
                OutlinedTextField(title, { title = it.take(60) }, label = { Text(tr("Название")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(place, { place = it.take(80) }, label = { Text(tr("Место (необязательно)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TextButton({ picking = true }) { Text(if (at == 0L) tr("Выбрать дату и время") else tr("Когда: ") + whenText(at)) }
            }
        },
        confirmButton = { TextButton({ onCreate(title, at, place) }, enabled = title.isNotBlank() && at > System.currentTimeMillis()) { Text(tr("Создать")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Отмена")) } },
    )
    if (picking) WhenDialog(tr("Когда"), eventOptions(), onPick = { at = it; picking = false }, onDismiss = { picking = false })
}
