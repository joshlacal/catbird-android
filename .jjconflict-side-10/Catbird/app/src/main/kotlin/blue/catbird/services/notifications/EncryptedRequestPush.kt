package blue.catbird.services.notifications

import java.security.MessageDigest
import java.util.UUID

/** Metadata is only a wake-up hint. Opening it still requires native request verification. */
internal data class EncryptedRequestPush(
    val requestId: String,
    val conversationId: String,
    val messageId: String,
    val eventId: String,
    val recipientAccount: String,
) {
    fun belongsTo(did: String?): Boolean = accountMatches(recipientAccount, did)

    companion object {
        const val TYPE = "mls_message_request"
        const val ACCOUNT_EXTRA = "encrypted_request_recipient_account"

        fun accountMatches(hash: String, did: String?): Boolean = did != null &&
            hash.matches(Regex("[0-9a-f]{64}")) && hash == MessageDigest.getInstance("SHA-256")
                .digest(did.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        fun parse(data: Map<String, String>): EncryptedRequestPush? {
            if (data["type"] != TYPE || data["protocol_version"] != "2") return null
            fun uuid(name: String): String? = data[name]?.takeIf { value ->
                runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
            }
            val account = data["recipient_account"]?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
            return EncryptedRequestPush(uuid("request_id") ?: return null,
                uuid("convo_id") ?: return null, uuid("message_id") ?: return null,
                uuid("event_id") ?: return null, account)
        }
    }
}
