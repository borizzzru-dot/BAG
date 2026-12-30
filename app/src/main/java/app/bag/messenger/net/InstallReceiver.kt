package app.bag.messenger.net

import app.bag.messenger.i18n.tr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import app.bag.messenger.BagApp

/** Installation permission and final confirmation are handled by Android, never bypassed. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION_RESULT) return
        val app = ctx.applicationContext as? BagApp ?: return
        val updater = app.updater
        val id = intent.getIntExtra(EXPECTED_SESSION, -1)
        if (!updater.ownsSession(id) || intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, id) != id) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm == null) updater.fail(tr("Android не предоставил окно установки"))
                else updater.receiveConfirmation(confirm, app.repo.appInForeground)
            }
            PackageInstaller.STATUS_SUCCESS -> updater.installed()
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.fail(tr("Установка отменена"))
            PackageInstaller.STATUS_FAILURE_BLOCKED -> updater.fail(tr("Android заблокировал установку. Не отключайте защиту и не продолжайте установку до проверки причины"))
            else -> updater.fail(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    companion object {
        const val ACTION_RESULT = "app.bag.messenger.UPDATE_RESULT"
        const val EXPECTED_SESSION = "expected_session"
    }
}
