package app.bag.messenger

import app.bag.messenger.i18n.tr

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Локальные уведомления. Без push-сервиса работают, пока процесс приложения жив. */
object Notifier {
    const val CH_MESSAGES = "messages"
    const val CH_CALLS = "calls"
    const val CH_ONGOING = "ongoing"
    const val CH_ONLINE = "online_v2"
    const val ID_ONLINE = 7003
    const val ID_CALL = 7001
    const val ID_ONGOING = 7002
    private const val ID_WAKE_PENDING = 7004
    const val EXTRA_CHAT = "chat"
    const val EXTRA_CALL_ACTION = "call_action"

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        runCatching { nm.deleteNotificationChannel("online") }   // прежний канал был «минимальным» и значка не показывал
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES, tr("Сообщения"), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_CALLS, tr("Входящие звонки"), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_ONGOING, tr("Текущий звонок"), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ONLINE, tr("Соединение в фоне"), NotificationManager.IMPORTANCE_LOW))
    }

    private fun allowed(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** Recheck immediately before posting: permission can be revoked while building notification. */
    private fun post(ctx: Context, id: Int, notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        try {
            NotificationManagerCompat.from(ctx).notify(id, notification)
        } catch (_: SecurityException) {
            // A revocation between check and notify must not crash a background event.
        }
    }

    fun openIntent(ctx: Context, chat: String?, requestCode: Int = 0): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (chat != null) i.putExtra(EXTRA_CHAT, chat)
        return PendingIntent.getActivity(ctx, requestCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun message(ctx: Context, chatId: String, name: String, text: String, silent: Boolean = false) {
        if (!allowed(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_bag)
            .setContentTitle(name).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup("bag_messages").setAutoCancel(true).setSilent(silent)
            .setContentIntent(openIntent(ctx, chatId, chatId.hashCode()))
            .build()
        post(ctx, chatId.hashCode(), n)
    }

    fun reminder(ctx: Context, chatId: String, name: String, text: String, id: String) {
        if (!allowed(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_bag)
            .setContentTitle(tr("Напоминание: ⟦1⟧", name)).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openIntent(ctx, chatId, id.hashCode()))
            .build()
        post(ctx, ("r$id").hashCode(), n)
    }

    fun onlineNotification(ctx: Context) = NotificationCompat.Builder(ctx, CH_ONLINE)
        .setSmallIcon(R.drawable.ic_stat_bag)
        .setContentTitle(tr("BAG на связи")).setContentText(tr("Сообщения и звонки приходят в фоне"))
        .setOngoing(true).setPriority(NotificationCompat.PRIORITY_LOW).setSilent(true).setShowWhen(false)
        .setContentIntent(openIntent(ctx, null, 5))
        .build()

    /** Generic fallback only; the wake payload contains no conversation or call content. */
    fun wakePending(ctx: Context) {
        if (!allowed(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_bag)
            .setContentTitle("BAG")
            .setContentText(tr("Откройте BAG для подключения и получения событий"))
            .setContentIntent(openIntent(ctx, null, 6)).setAutoCancel(true).setOnlyAlertOnce(true)
            .build()
        post(ctx, ID_WAKE_PENDING, n)
    }

    fun incomingCall(ctx: Context, name: String, video: Boolean, group: Boolean = false, silent: Boolean = false) {
        if (!allowed(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_CALLS)
            .setSmallIcon(R.drawable.ic_stat_bag)
            .setContentTitle(name).setContentText(if (group) (if (video) tr("Входящий групповой видеозвонок") else tr("Входящий групповой звонок")) else if (video) tr("Входящий видеозвонок") else tr("Входящий звонок"))
            .setCategory(NotificationCompat.CATEGORY_CALL).setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(silent)
            .apply {
                // Android 14+ can prohibit full-screen intents independently of notification permission.
                // An ordinary high-priority call notification remains the safe fallback.
                val fullScreenAllowed = Build.VERSION.SDK_INT < 34 ||
                    ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
                if (!silent && fullScreenAllowed) setFullScreenIntent(openIntent(ctx, null, 4), true)
            }
            .setContentIntent(openIntent(ctx, null, 1))
            .build()
        post(ctx, ID_CALL, n)
    }

    fun silenceIncomingCall(ctx: Context, name: String, video: Boolean, group: Boolean = false) {
        // Cancel any channel alert currently sounding, then retain an actionable
        // silent notification without another full-screen launch.
        cancelIncomingCall(ctx)
        incomingCall(ctx, name, video, group, silent = true)
    }

    fun cancelIncomingCall(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_CALL)
    fun cancelChat(ctx: Context, chatId: String) = NotificationManagerCompat.from(ctx).cancel(chatId.hashCode())
}
