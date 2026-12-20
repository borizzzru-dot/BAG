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
import app.bag.messenger.call.Phase
import app.bag.messenger.data.ThemeMode
import app.bag.messenger.ui.BagRoot
import app.bag.messenger.ui.common.Actions
import app.bag.messenger.ui.common.LocalActions
import app.bag.messenger.ui.common.LocalCalls
import app.bag.messenger.ui.common.LocalRepo
import app.bag.messenger.ui.common.LocalUpdater
import app.bag.messenger.ui.theme.BagTheme

class MainActivity : ComponentActivity() {
    private val openChat = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openChat.value = intent?.getStringExtra(Notifier.EXTRA_CHAT)
        val app = application as BagApp
        lifecycleScope.launch {
            app.calls.session.collect { sess ->
                if (Build.VERSION.SDK_INT >= 27) {
                    setShowWhenLocked(sess != null)
                    setTurnScreenOn(sess?.incoming == true && sess.phase == Phase.RINGING)
                }
            }
        }
        setContent {
            val state by app.repo.state.collectAsStateWithLifecycle()
            val dark = when (state.settings.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(transparent, transparent) { dark },
                    navigationBarStyle = SystemBarStyle.auto(transparent, transparent) { dark },
                )
                onDispose {}
            }
            BagTheme(dark, state.settings.palette) {
                CompositionLocalProvider(
                    LocalRepo provides app.repo,
                    LocalCalls provides app.calls,
                    LocalUpdater provides app.updater,
                    LocalActions provides rememberActions(app),
                ) {
                    BagRoot(openChat = openChat.value, onChatOpened = { openChat.value = null })
                }
            }
        }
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
            if (res.values.all { it }) p?.invoke()
            else if (p != null) toast("Нужен доступ к микрофону и камере для звонка")
        }
        val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

        fun withPerms(video: Boolean, block: () -> Unit) {
            val need = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (video) add(Manifest.permission.CAMERA)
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
            )
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
