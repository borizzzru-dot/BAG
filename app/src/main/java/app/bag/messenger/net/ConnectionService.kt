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
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        runCatching { ServiceCompat.startForeground(this, Notifier.ID_ONLINE, Notifier.onlineNotification(this), type) }
            .onFailure { stopSelf(); return START_NOT_STICKY }
        (application as BagApp).repo.connectIfReady()
        return START_STICKY
    }

    companion object {
        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, ConnectionService::class.java)) }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, ConnectionService::class.java)) }
    }
}
