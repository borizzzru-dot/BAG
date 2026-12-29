package app.bag.messenger

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.bag.messenger.call.CallHardwareAction
import app.bag.messenger.call.CallHardwareEvent
import app.bag.messenger.call.HardwareCallState
import app.bag.messenger.call.callHardwareAction
import app.bag.messenger.call.Phase
import app.bag.messenger.call.GPhase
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
        registerCallHardwareReceiver()
        // A cold FCM/Alarm process is not a visible activity. Respect the
        // background-off preference; foreground lifecycle and explicit sends
        // still connect immediately. Incoming call wakes have their own lease.
        if (repo.state.value.settings.keepAlive) repo.connectIfReady()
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
                            val wanted = repo.appInForeground || repo.state.value.settings.keepAlive ||
                                calls.session.value != null || groupCalls.session.value != null
                            if (wanted) repo.onNetworkAvailable(shouldReconnect)
                        }
                    }
                }
            })
        }
    }

    private fun hardwareCallState(): HardwareCallState {
        val single = calls.session.value
        val group = groupCalls.session.value
        return when {
            single?.incoming == true && single.phase == Phase.RINGING ||
                group?.incoming == true && group.phase == GPhase.RINGING -> HardwareCallState.INCOMING_RINGING
            single != null || group != null -> HardwareCallState.ONGOING
            else -> HardwareCallState.NONE
        }
    }

    /** Hardware volume-down in BAG silences incoming ringtone, never rejects the call. */
    fun silenceIncomingCall(): Boolean {
        if (callHardwareAction(hardwareCallState(), CallHardwareEvent.VOLUME_DOWN) != CallHardwareAction.SILENCE) return false
        return calls.silenceIncomingRingtone() || groupCalls.silenceIncomingRingtone()
    }

    private fun activeHardwareTarget(): Pair<String, String>? {
        if (hardwareCallState() != HardwareCallState.ONGOING) return null
        groupCalls.session.value?.let { return "group" to it.gid }
        return calls.sessionIdentity()?.let { "single" to it }
    }

    /** Android only reports screen interactivity, not raw power-button presses.
     * Verify a real keyguard lock instead of terminating on proximity or dimming.
     * No extra wake lock, privileged listener or permission is required. */
    private fun registerCallHardwareReceiver() {
        val power = getSystemService(PowerManager::class.java) ?: return
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return
        var pending: Job? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON -> pending?.cancel()
                    Intent.ACTION_SCREEN_OFF -> {
                        pending?.cancel()
                        if (power.isInteractive) return
                        if (callHardwareAction(hardwareCallState(), CallHardwareEvent.SCREEN_NONINTERACTIVE,
                                interactive = false) == CallHardwareAction.SILENCE) {
                            silenceIncomingCall()
                            return
                        }
                        val target = activeHardwareTarget() ?: return
                        // Keyguard may be reported slightly after SCREEN_OFF. Recheck
                        // only this authorised call; ignore new calls and screen-on.
                        pending = scope.launch {
                            for (pause in listOf(0L, 150L, 350L, 700L, 1400L, 2400L)) {
                                delay(pause)
                                if (power.isInteractive || activeHardwareTarget() != target) return@launch
                                val locked = keyguard.isKeyguardLocked || keyguard.isDeviceLocked
                                if (callHardwareAction(hardwareCallState(), CallHardwareEvent.SCREEN_NONINTERACTIVE,
                                        interactive = false, locked = locked) == CallHardwareAction.END) {
                                    if (target.first == "group") groupCalls.leave("Звонок завершён при блокировке телефона")
                                    else calls.hangUp("Звонок завершён при блокировке телефона")
                                    return@launch
                                }
                            }
                        }
                    }
                }
            }
        }
        // System-protected SCREEN_ON/OFF broadcasts only; lifetime is application process.
        ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}
