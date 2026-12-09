package blue.catbird.services.notifications

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import blue.catbird.MainActivity
import blue.catbird.navigation.InternalNotificationIntentAuth

/**
 * Non-exported trampoline activity that receives Catbird's own notification
 * [android.app.PendingIntent] launches across process boundaries and forwards
 * only allowlisted extras to [MainActivity] stamped with an unforgeable
 * per-process token.
 *
 * Because Android's ActivityManager enforces `android:exported="false"` at the
 * OS boundary even after process death, third-party apps cannot launch this
 * activity or forge internal notification extras against exported [MainActivity].
 */
class NotificationTrampolineActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val forwardIntent = buildForwardIntent(this, intent)
        startActivity(forwardIntent)
        finish()
    }

    companion object {
        internal fun buildForwardIntent(context: Context, source: Intent?): Intent {
            val forward = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (source == null) {
                return forward
            }

            var hasNotificationExtra = false
            source.getStringExtra("notification_route")?.takeIf { it.isNotBlank() }?.let { route ->
                forward.putExtra("notification_route", route)
                hasNotificationExtra = true
            }
            source.getStringExtra("notification_recipient_did")?.takeIf { it.isNotBlank() }?.let { did ->
                forward.putExtra("notification_recipient_did", did)
            }
            val conversationId = source.getStringExtra(NotificationHelper.EXTRA_CONVERSATION_ID)
                ?: source.getStringExtra("convo_id")
            if (!conversationId.isNullOrBlank()) {
                forward.putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, conversationId)
                val isBsky = source.getBooleanExtra(NotificationHelper.EXTRA_IS_BSKY, false) ||
                    source.getBooleanExtra("isBsky", false)
                forward.putExtra(NotificationHelper.EXTRA_IS_BSKY, isBsky)
                hasNotificationExtra = true
            }

            if (hasNotificationExtra) {
                InternalNotificationIntentAuth.attachToken(forward)
            }
            return forward
        }
    }
}
