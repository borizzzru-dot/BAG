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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import android.os.SystemClock
import android.util.Log
import app.bag.messenger.net.ConnState
import app.bag.messenger.Notifier

/** Токен FCM хранится локально и уходит серверу в приветствии (hello) и отдельным сообщением при смене. */
object Push {
    private const val PREF = "bag_push"
    internal val wakePolicy = WakePolicy()
    // Main-scope only; duplicate/late call wakes never extend this lease.
    private var temporaryCallLease: Job? = null

    internal fun retainTemporaryCall(app: BagApp) {
        if (temporaryCallLease?.isActive == true) return
        temporaryCallLease = app.scope.launch {
            delay(WakePolicy.TEMPORARY_CALL_MS)
            // The dedicated CallService keeps microphone/camera alive. Keep
            // signaling intact during an actual call, even if keepAlive is off.
            do {
                combine(app.calls.session, app.groupCalls.session) { a, b -> a != null || b != null }
                    .first { !it }
                // Let call-end/reject signaling drain before returning to the
                // user's explicit background-off preference. A new call can
                // begin during this grace period; never end its connection.
                delay(1500)
            } while (app.calls.session.value != null || app.groupCalls.session.value != null)
            when (endCallWakeLease(app.repo.state.value.settings.keepAlive, app.repo.appInForeground,
                app.calls.session.value != null || app.groupCalls.session.value != null)) {
                CallWakeLeaseEnd.DISCONNECT_AND_STOP -> { app.repo.disconnect(); ConnectionService.stop(app) }
                CallWakeLeaseEnd.STOP_SERVICE -> ConnectionService.stop(app)
                CallWakeLeaseEnd.WAIT_FOR_CALL, CallWakeLeaseEnd.PERSIST -> Unit
            }
        }
    }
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
        val call = message.data["t"] == "call"
        fun callActive() = app.calls.session.value != null || app.groupCalls.session.value != null
        val snapshot = app.repo.state.value
        val plan = Push.wakePolicy.plan(
            SystemClock.elapsedRealtime(), call,
            WakeConnection.valueOf(app.repo.connection.value.name),
            app.repo.appInForeground, callActive(), snapshot.settings.keepAlive, snapshot.profile != null,
        )
        // The trace contains no message body, account/device IDs or FCM token.
        Log.i("BagWake", "kind=${if (call) "call" else "msg"} accepted=${plan.accepted} action=${plan.action} state=${app.repo.connection.value}")
        if (!plan.accepted) return
        // A delivered high priority notification grants only a short OS-managed
        // opportunity to start the service. Do it before returning the callback.
        if (plan.startBackgroundService && message.priority == RemoteMessage.PRIORITY_HIGH) {
            runCatching { ConnectionService.start(applicationContext, callWake = call) }
        }
        app.scope.launch {
            val keepAlive = app.repo.state.value.settings.keepAlive
            if (!keepAlive && !app.repo.appInForeground && !call && !callActive()) return@launch
            if (call && !keepAlive && (plan.temporaryCall || !app.repo.appInForeground)) Push.retainTemporaryCall(app)
            if (app.repo.connection.value == ConnState.OFFLINE) {
                app.repo.onNetworkAvailable(false)
            } else if (plan.action == WakeAction.RECONNECT &&
                app.repo.connection.value == ConnState.ONLINE &&
                !app.repo.appInForeground && !callActive()) {
                app.repo.reconnectFromWake(call)
            }
            delay(6000)
            if (app.repo.connection.value != ConnState.ONLINE && !app.repo.appInForeground &&
                app.repo.state.value.profile != null && app.repo.state.value.settings.notifyMessages &&
                (app.repo.state.value.settings.keepAlive || call || callActive())) {
                Notifier.wakePending(applicationContext)
            }
        }
    }
}
