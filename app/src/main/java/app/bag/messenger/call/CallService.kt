package app.bag.messenger.call

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.bag.messenger.BagApp
import app.bag.messenger.Notifier

/** Сервис переднего плана: пока идёт звонок, система не прерывает микрофон и камеру в фоне. */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SHARE) {
            (application as BagApp).let { it.calls.stopScreenShare(); it.groupCalls.stopScreenShare() }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_HANGUP) {
            val app = application as BagApp
            if (app.groupCalls.session.value != null) app.groupCalls.leave() else app.calls.hangUp()
            return START_NOT_STICKY
        }
        val video = intent?.getBooleanExtra(EXTRA_VIDEO, false) == true
        val hang = androidx.core.app.PendingIntentCompat.getService(
            this, 2, Intent(this, CallService::class.java).setAction(ACTION_HANGUP), 0, false
        )
        val share = intent?.getBooleanExtra(EXTRA_SHARE, false) == true
        val stopShare = androidx.core.app.PendingIntentCompat.getService(
            this, 3, Intent(this, CallService::class.java).setAction(ACTION_STOP_SHARE), 0, false
        )
        val n: Notification = NotificationCompat.Builder(this, Notifier.CH_ONGOING)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("BAG")
            .setContentText(if (share) "Вы показываете экран" else if (video) "Идёт видеозвонок" else "Идёт звонок")
            .setOngoing(true).setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(Notifier.openIntent(this, null, 3))
            .apply { if (share) addAction(android.R.drawable.ic_media_pause, "Остановить показ", stopShare) }
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Завершить", hang)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (video) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (intent?.getBooleanExtra(EXTRA_SHARE, false) == true) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            runCatching { startForeground(Notifier.ID_ONGOING, n, type) }.onFailure { stopSelf() }
        } else startForeground(Notifier.ID_ONGOING, n)
        if (share) (application as BagApp).let { it.calls.onShareServiceReady(); it.groupCalls.onShareServiceReady() }
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_VIDEO = "video"
        const val EXTRA_SHARE = "share"
        const val ACTION_STOP_SHARE = "app.bag.messenger.STOP_SHARE"
        const val ACTION_HANGUP = "app.bag.messenger.HANGUP"
        fun start(ctx: Context, video: Boolean, share: Boolean = false) =
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, CallService::class.java).putExtra(EXTRA_VIDEO, video).putExtra(EXTRA_SHARE, share)) }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, CallService::class.java)) }
    }
}
