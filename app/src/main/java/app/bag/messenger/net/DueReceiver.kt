package app.bag.messenger.net

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.bag.messenger.BagApp

/** Будит приложение, когда пришло время отложенного сообщения или напоминания (а также после перезагрузки телефона). */
class DueReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        runCatching { (context.applicationContext as BagApp).repo.processDue() }
    }
}
