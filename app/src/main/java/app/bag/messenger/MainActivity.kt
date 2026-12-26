package app.bag.messenger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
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
    private val projectionLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == RESULT_OK && d != null) {
            val a = application as BagApp
            // показ экрана идёт в тот звонок, который сейчас активен: групповой или обычный
            if (a.groupCalls.active) a.groupCalls.startScreenShare(r.resultCode, d) else a.calls.startScreenShare(r.resultCode, d)
        }
        else android.widget.Toast.makeText(this, "Показ экрана отменён", android.widget.Toast.LENGTH_SHORT).show()
    }

    private val openChat = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openChat.value = intent?.getStringExtra(Notifier.EXTRA_CHAT)
        val app = application as BagApp
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(app.calls.session, app.groupCalls.session) { a, b -> a to b }.collect { (sess, grp) ->
                if (Build.VERSION.SDK_INT >= 27) {
                    setShowWhenLocked(sess != null || grp != null)
                    setTurnScreenOn((sess?.incoming == true && sess.phase == Phase.RINGING) || (grp?.incoming == true && grp.phase == GPhase.RINGING))
                }
            }
        }
        lifecycleScope.launch {
            // при видеозвонке приложение само уходит в окно «картинка в картинке», когда его сворачивают
            app.calls.session.collect { sess -> updatePip(sess?.video == true) }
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
            BagTheme(dark, themeKey, state.settings.accent, state.settings.bubbleRadius) {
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

    override fun onStop() {
        super.onStop()
        // состояние (в том числе отзеркаливание видео) сохраняется до того, как систему потянет убить процесс
        runCatching { (application as BagApp).repo.flush() }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val s = (application as BagApp).calls.session.value
        if (Build.VERSION.SDK_INT in 26..30 && s != null && s.video && s.phase != Phase.RINGING) {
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
        openChat.value = intent.getStringExtra(Notifier.EXTRA_CHAT)
    }

    @Composable
    private fun rememberActions(app: BagApp): Actions {
        var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
            val p = pending; pending = null
            val required = res.filterKeys { it != Manifest.permission.BLUETOOTH_CONNECT }
            if (required.values.all { it }) p?.invoke()
            else if (p != null) toast("Нужен доступ к микрофону и камере для звонка")
        }
        val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

        fun withPerms(video: Boolean, block: () -> Unit) {
            val need = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (video) add(Manifest.permission.CAMERA)
                // доступ к Bluetooth-гарнитуре; отказ не мешает звонку
                if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            }.filter { ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED }
            if (need.isEmpty()) block() else { pending = block; launcher.launch(need.toTypedArray()) }
        }

        return remember {
            Actions(
                startCall = { peer, video -> withPerms(video) { app.calls.startCall(peer, video) } },
                acceptCall = {
                    val video = app.calls.session.value?.video == true
                    withPerms(video) { app.calls.accept() }
                },
                requestNotifications = {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
                share = { text ->
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                },
                toast = { toast(it) },
                enableCamera = { withPerms(true) { app.calls.enableCamera() } },
                startGroupCall = { ids, video -> withPerms(video) { app.groupCalls.start(ids, video) } },
                acceptGroupCall = {
                    val video = app.groupCalls.session.value?.video == true
                    withPerms(video) { app.groupCalls.accept(true) }
                },
                enableGroupCamera = { withPerms(true) { app.groupCalls.toggleCamera() } },
                shareScreen = {
                    // для звука устройства (AudioPlaybackCapture) нужен доступ к записи звука: запрашиваем до системного окна показа экрана
                    withPerms(false) {
                        val mpm = getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
                        projectionLauncher.launch(mpm.createScreenCaptureIntent())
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
