package app.bag.messenger

import app.bag.messenger.i18n.tr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import app.bag.messenger.call.GPhase
import app.bag.messenger.call.Phase
import app.bag.messenger.data.ThemeMode
import app.bag.messenger.ui.theme.resolveTheme
import app.bag.messenger.ui.BagRoot
import app.bag.messenger.ui.common.Actions
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalCalls
import app.bag.messenger.ui.common.LocalGroupCalls
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.LocalUpdater
import app.bag.messenger.ui.theme.BagTheme

/** Находится ли приложение в окне «картинка в картинке». */
object PipState { val active = kotlinx.coroutines.flow.MutableStateFlow(false) }

class MainActivity : ComponentActivity() {
    private var projectionTarget: Pair<String, String>? = null
    private var swallowedVolumeDown = false
    private val projectionLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        val target = projectionTarget
        projectionTarget = null
        val a = application as BagApp
        if (r.resultCode == RESULT_OK && d != null && target != null && target == currentProjectionTarget(a)) {
            if (target.first == "group") a.groupCalls.startScreenShare(r.resultCode, d) else a.calls.startScreenShare(r.resultCode, d)
        } else toast(tr("Показ экрана отменён или звонок завершён"))
    }

    private val openChat = mutableStateOf<String?>(null)

    private fun currentProjectionTarget(app: BagApp): Pair<String, String>? {
        val group = app.groupCalls.session.value
        if (group?.phase == GPhase.ACTIVE) return "group" to group.gid
        val single = app.calls.session.value
        if (single?.phase == Phase.ACTIVE) return app.calls.sessionIdentity()?.let { "single" to it }
        return null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openChat.value = chatFromIntent(intent)
        val app = application as BagApp
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(app.calls.session, app.groupCalls.session) { a, b -> a to b }.collect { (sess, grp) ->
                // Activity-only keep-awake. Android still allows explicit locking,
                // proximity blackout and normal sleep while BAG is backgrounded.
                val ongoing = (sess != null && !(sess.incoming && sess.phase == Phase.RINGING)) ||
                    grp?.phase == GPhase.ACTIVE
                if (ongoing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (Build.VERSION.SDK_INT >= 27) {
                    setShowWhenLocked(sess != null || grp != null)
                    setTurnScreenOn((sess?.incoming == true && sess.phase == Phase.RINGING) || (grp?.incoming == true && grp.phase == GPhase.RINGING))
                }
            }
        }
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(app.calls.session, app.groupCalls.session) { s, g ->
                (s?.video == true && s.phase == Phase.ACTIVE) || (g?.video == true && g.phase == GPhase.ACTIVE)
            }.collect { updatePip(it) }
        }
        setContent {
            val state by app.repo.state.collectAsStateWithLifecycle()
            val night by androidx.compose.runtime.produceState(isNightNow()) {
                while (true) { value = isNightNow(); kotlinx.coroutines.delay(60_000) }
            }
            val (themeKey, dark) = resolveTheme(state.settings, isSystemInDarkTheme(), night)
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(transparent, transparent) { dark },
                    navigationBarStyle = SystemBarStyle.auto(transparent, transparent) { dark },
                )
                onDispose {}
            }
            BagTheme(dark, themeKey, state.settings.accent, state.settings.bubbleRadius,
                glassQuality = state.settings.glassQuality, glassTouchGlow = state.settings.glassTouchGlow,
                glassCustomization = state.settings.glassCustomization) {
                CompositionLocalProvider(
                    LocalRepo provides app.repo,
                    LocalCalls provides app.calls,
                    LocalGroupCalls provides app.groupCalls,
                    LocalUpdater provides app.updater,
                    LocalActions provides rememberActions(app),
                ) {
                    BagRoot(openChat = openChat.value, onChatOpened = { openChat.value = null })
                }
            }
        }
    }

    private fun pipParams(auto: Boolean): android.app.PictureInPictureParams =
        android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(9, 16)).apply {
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(auto)
        }.build()

    private fun updatePip(videoCall: Boolean) {
        if (Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(pipParams(videoCall)) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) swallowedVolumeDown = (application as BagApp).silenceIncomingCall()
            if (swallowedVolumeDown) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && swallowedVolumeDown) {
            swallowedVolumeDown = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onStop() {
        super.onStop()
        // состояние (в том числе отзеркаливание видео) сохраняется до того, как систему потянет убить процесс
        runCatching { (application as BagApp).repo.flush() }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val app = application as BagApp
        val s = app.calls.session.value
        val g = app.groupCalls.session.value
        val activeVideo = (s?.video == true && s.phase == Phase.ACTIVE) || (g?.video == true && g.phase == GPhase.ACTIVE)
        if (Build.VERSION.SDK_INT in 26..30 && activeVideo) {
            runCatching { enterPictureInPictureMode(pipParams(true)) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PipState.active.value = isInPictureInPictureMode
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openChat.value = chatFromIntent(intent)
    }

    private fun chatFromIntent(source: Intent?): String? = runCatching {
        source?.getStringExtra(Notifier.EXTRA_CHAT)?.takeIf { id ->
            id.isNotBlank() && id.length <= 128 && id.none { it.isISOControl() }
        }
    }.getOrNull()

    @Composable
    private fun rememberActions(app: BagApp): Actions {
        var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
        var cameraRequired by remember { mutableStateOf(false) }
        fun granted(permission: String) = ContextCompat.checkSelfPermission(this@MainActivity, permission) == PackageManager.PERMISSION_GRANTED
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val p = pending
            pending = null
            if (granted(Manifest.permission.RECORD_AUDIO) && (!cameraRequired || granted(Manifest.permission.CAMERA))) p?.invoke()
            else if (p != null) toast(if (cameraRequired) tr("Для включения камеры нужен доступ к камере и микрофону") else tr("Для звонка нужен доступ к микрофону"))
        }
        val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

        fun withPerms(askCamera: Boolean, requireCamera: Boolean = false, block: () -> Unit) {
            val need = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (askCamera || requireCamera) add(Manifest.permission.CAMERA)
                if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            }.filter { !granted(it) }
            if (need.isEmpty()) block()
            else if (pending == null) { pending = block; cameraRequired = requireCamera; launcher.launch(need.toTypedArray()) }
        }

        fun videoCamera(video: Boolean) = video && app.repo.state.value.settings.vidStartCam

        return remember {
            Actions(
                startCall = { peer, video -> withPerms(videoCamera(video)) { app.calls.startCall(peer, video) } },
                acceptCall = {
                    val target = app.calls.sessionIdentity()
                    val video = app.calls.session.value?.video == true
                    withPerms(videoCamera(video)) { if (target != null && app.calls.sessionIdentity() == target) app.calls.accept() }
                },
                requestNotifications = {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
                share = { text ->
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                },
                toast = { toast(it) },
                enableCamera = { withPerms(true, requireCamera = true) { app.calls.enableCamera() } },
                startGroupCall = { ids, video -> withPerms(videoCamera(video)) { app.groupCalls.start(ids, video) } },
                acceptGroupCall = {
                    val target = app.groupCalls.session.value
                    val video = target?.video == true
                    withPerms(videoCamera(video)) {
                        if (target != null && app.groupCalls.session.value?.gid == target.gid)
                            app.groupCalls.accept(videoCamera(video) && granted(Manifest.permission.CAMERA))
                    }
                },
                enableGroupCamera = { withPerms(true, requireCamera = true) { app.groupCalls.toggleCamera() } },
                shareScreen = {
                    // для звука устройства (AudioPlaybackCapture) нужен доступ к записи звука: запрашиваем до системного окна показа экрана
                    val target = currentProjectionTarget(app)
                    if (target != null) withPerms(false) {
                        if (currentProjectionTarget(app) == target) {
                            val mpm = getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
                            projectionTarget = target
                            runCatching { projectionLauncher.launch(mpm.createScreenCaptureIntent()) }.onFailure {
                                projectionTarget = null
                                toast(tr("Не удалось открыть системный выбор экрана"))
                            }
                        }
                    }
                },
            )
        }
    }

    private fun isNightNow(): Boolean {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return h >= 21 || h < 7
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
