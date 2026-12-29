package app.bag.messenger

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import app.bag.messenger.net.ConnectionService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.bag.messenger.call.CallManager
import app.bag.messenger.call.GroupCallManager
import app.bag.messenger.data.BagRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class BagApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var repo: BagRepository
    lateinit var calls: CallManager
    lateinit var groupCalls: GroupCallManager
    lateinit var updater: app.bag.messenger.net.Updater

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        repo = BagRepository(this, scope)
        calls = CallManager(this, repo, scope)
        groupCalls = GroupCallManager(this, repo, scope, calls)
        updater = app.bag.messenger.net.Updater(this, scope)
        repo.connectIfReady()
        app.bag.messenger.push.Push.init(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                repo.appInForeground = true
                repo.onNetworkAvailable(false)
                calls.onForeground()
                groupCalls.onForeground()
            }
            override fun onStop(owner: LifecycleOwner) {
                repo.appInForeground = false
                // режим энергосбережения: без фонового соединения закрываем сокет, когда приложение свёрнуто
                if (!repo.state.value.settings.keepAlive && calls.session.value == null && groupCalls.session.value == null) repo.disconnect()
            }
        })

        // служба «BAG на связи» включается и выключается настройкой «Держать соединение в фоне»
        scope.launch {
            repo.state.map { it.settings.keepAlive && it.profile != null }.distinctUntilChanged().collect { on ->
                if (on) ConnectionService.start(this@BagApp) else ConnectionService.stop(this@BagApp)
            }
        }

        // быстрый возврат связи при смене сети (Wi‑Fi ↔ мобильная) и после потери интернета
        runCatching {
            val cm = getSystemService(ConnectivityManager::class.java)
            var last: Network? = null
            var pending: Job? = null
            var changedSinceRefresh = false
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val changed = last != null && last != network
                    last = network
                    // Default-network callbacks may come in a burst during
                    // Wi-Fi/cellular handover. Coalesce on the main scope.
                    scope.launch {
                        changedSinceRefresh = changedSinceRefresh || changed
                        pending?.cancel()
                        pending = scope.launch {
                            delay(1200L)
                            val shouldReconnect = changedSinceRefresh
                            changedSinceRefresh = false
                            val wanted = repo.appInForeground || repo.state.value.settings.keepAlive
                            if (wanted) repo.onNetworkAvailable(shouldReconnect)
                        }
                    }
                }
            })
        }
    }
}
