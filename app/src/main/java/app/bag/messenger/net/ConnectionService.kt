package app.bag.messenger.net

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.bag.messenger.BagApp
import app.bag.messenger.Notifier

/** Держит процесс живым, чтобы соединение с сервером (сообщения, входящие звонки) не обрывалось в фоне. */
class ConnectionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as BagApp
        val state = app.repo.state.value
        val persistent = state.settings.keepAlive && state.profile != null
        // A call wake is allowed to be temporary even with background messages
        // switched off. Push owns its bounded lease and does not stop an active call.
        if (!persistent && (state.profile == null || intent?.action != ACTION_CALL_WAKE)) {
            stopSelf(); return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        runCatching { ServiceCompat.startForeground(this, Notifier.ID_ONLINE, Notifier.onlineNotification(this), type) }
            .onFailure { stopSelf(); return START_NOT_STICKY }
        app.repo.connectIfReady()
        return if (persistent) START_STICKY else START_NOT_STICKY
    }

    companion object {
        private const val ACTION_CALL_WAKE = "app.bag.messenger.CALL_WAKE"
        fun start(ctx: Context, callWake: Boolean = false) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, ConnectionService::class.java).apply {
                if (callWake) action = ACTION_CALL_WAKE
            }) }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, ConnectionService::class.java)) }
    }
}
