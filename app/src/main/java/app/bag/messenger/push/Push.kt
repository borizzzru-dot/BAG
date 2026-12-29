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
import android.os.SystemClock
import android.util.Log
import app.bag.messenger.net.ConnState
import app.bag.messenger.Notifier

/** Токен FCM хранится локально и уходит серверу в приветствии (hello) и отдельным сообщением при смене. */
object Push {
    private const val PREF = "bag_push"
    internal val messageWakeGate = MessageWakeGate()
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
        if (t.isNullOrBlank()) return
        if (t != token(ctx)) save(ctx, t)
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
        val callWake = message.data["t"] == "call"
        fun callActive() = app.calls.session.value != null || app.groupCalls.session.value != null
        val foregroundAtArrival = app.repo.appInForeground
        val activeAtArrival = callActive()
        val plan = Push.messageWakeGate.disposition(SystemClock.elapsedRealtime(), callWake, foregroundAtArrival, activeAtArrival,
            message.priority == RemoteMessage.PRIORITY_HIGH)
        // No tokens, account/device IDs, message contents or recipient data in this trace.
        Log.i("BagWake", "kind=${if (callWake) "call" else "msg"} admitted=${plan.runRecovery} high=${plan.startForegroundService} state=${app.repo.connection.value}")
        // A delivered high priority notification grants only a short OS-managed
        // opportunity to start the service. Do it before returning the callback.
        if (plan.startForegroundService) {
            runCatching { ConnectionService.start(applicationContext) }
        }
        // Keep the service-start exemption even if a NORMAL wake was admitted
        // first. startForegroundService is idempotent; connectIfReady never
        // restarts an existing transport or bypasses its reconnect/backoff.
        if (!plan.runRecovery) return
        app.scope.launch {
            // A push can arrive precisely because the server's apparently live
            // socket did not deliver. Re-open it when in the background, except
            // during an existing call when reconnecting could interrupt it.
            if (app.repo.connection.value == ConnState.ONLINE &&
                canForceOnlineWakeRestart(!foregroundAtArrival && !activeAtArrival, app.repo.appInForeground, callActive())) {
                val restarted = app.repo.reconnectFromWake(callWake)
                Log.i("BagWake", "onlineRestart=$restarted kind=${if (callWake) "call" else "msg"}")
            } else app.repo.onNetworkAvailable(false)
            delay(6000)
            if (app.repo.connection.value != ConnState.ONLINE && !app.repo.appInForeground &&
                app.repo.state.value.profile != null && app.repo.state.value.settings.notifyMessages) {
                Notifier.wakePending(applicationContext)
            }
        }
    }
}
