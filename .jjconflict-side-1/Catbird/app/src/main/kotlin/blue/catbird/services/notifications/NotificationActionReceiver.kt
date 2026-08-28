package blue.catbird.services.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * BroadcastReceiver entry point for notification actions.
 * Delegates execution to [NotificationActionHandler].
 */
@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var actionHandler: NotificationActionHandler

    override fun onReceive(context: Context, intent: Intent?) {
        val pendingResult = try {
            goAsync()
        } catch (_: Exception) {
            null
        }

        actionHandler.handleAction(context, intent) {
            pendingResult?.finish()
        }
    }
}
