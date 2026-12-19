package app.bag.messenger

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.bag.messenger.call.CallManager
import app.bag.messenger.data.BagRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class BagApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var repo: BagRepository
    lateinit var calls: CallManager
    lateinit var updater: app.bag.messenger.net.Updater

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        repo = BagRepository(this, scope)
        calls = CallManager(this, repo, scope)
        updater = app.bag.messenger.net.Updater(this, scope)
        repo.connectIfReady()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                repo.appInForeground = true
                repo.connectIfReady()
            }
            override fun onStop(owner: LifecycleOwner) { repo.appInForeground = false }
        })
    }
}
