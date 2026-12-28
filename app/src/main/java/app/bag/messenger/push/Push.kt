package app.bag.messenger.push

import android.content.Context
import app.bag.messenger.BagApp
import app.bag.messenger.net.ConnectionService
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import app.bag.messenger.net.ConnState
import app.bag.messenger.Notifier

/** Токен FCM хранится локально и уходит серверу в приветствии (hello) и отдельным сообщением при смене. */
object Push {
    private const val PREF = "bag_push"
    fun token(ctx: Context): String = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("t", "") ?: ""
    private fun save(ctx: Context, t: String) { ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("t", t).apply() }

    /** Без google-services.json Firebase не настроен — тихо ничего не делаем. */
    fun init(ctx: Context) {
        runCatching {
            if (FirebaseApp.getApps(ctx).isEmpty() && FirebaseApp.initializeApp(ctx) == null) return
            FirebaseMessaging.getInstance().token.addOnSuccessListener { t -> onToken(ctx, t) }
        }
    }

    fun onToken(ctx: Context, t: String?) {
        if (t.isNullOrBlank() || t == token(ctx)) return
        save(ctx, t)
        val app = ctx.applicationContext as? BagApp ?: return
        app.scope.launch { runCatching { app.repo.sendPushToken(t) } }
    }
}

class BagMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) { Push.onToken(applicationContext, token) }

    /** Пуш не содержит текста: он лишь будит приложение, а сообщения и вызов приходят по обычному соединению и расшифровываются на устройстве. */
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["k"] != "wake") return
        val app = applicationContext as? BagApp ?: return
        app.scope.launch {
            // Only high-priority FCM can justify starting a background foreground
            // service on recent Android; Firebase may downgrade delivered priority.
            if (message.priority == RemoteMessage.PRIORITY_HIGH || app.repo.state.value.settings.keepAlive) {
                runCatching { ConnectionService.start(applicationContext) }
            }
            app.repo.connectIfReady()
            delay(6000)
            if (app.repo.connection.value != ConnState.ONLINE && !app.repo.appInForeground &&
                app.repo.state.value.profile != null && app.repo.state.value.settings.notifyMessages) {
                Notifier.wakePending(applicationContext)
            }
        }
    }
}
