package blue.catbird.navigation

import android.content.Intent
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Per-process authentication token stamped onto internal notification intents
 * forwarded by non-exported [blue.catbird.services.notifications.NotificationTrampolineActivity].
 *
 * External callers targeting exported [blue.catbird.MainActivity] cannot guess
 * the 256-bit random token, so untrusted notification extras are ignored.
 */
object InternalNotificationIntentAuth {
    const val EXTRA_INTERNAL_AUTH_TOKEN = "blue.catbird.internal.NOTIFICATION_AUTH_TOKEN"

    private val processToken: String by lazy {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun attachToken(intent: Intent): Intent =
        intent.putExtra(EXTRA_INTERNAL_AUTH_TOKEN, processToken)

    fun isAuthenticated(intent: Intent?): Boolean {
        val supplied = intent?.getStringExtra(EXTRA_INTERNAL_AUTH_TOKEN)
            ?.takeIf { it.isNotEmpty() }
            ?: return false
        return MessageDigest.isEqual(
            supplied.toByteArray(Charsets.UTF_8),
            processToken.toByteArray(Charsets.UTF_8),
        )
    }
}
