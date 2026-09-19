package blue.catbird.data.local.db.entity

import androidx.room.Entity

/** Immutable signed operation custody; protected by the account SQLCipher database. */
@Entity(tableName = "push_registration_intents", primaryKeys = ["ownerUserDID", "deviceID", "provider", "tokenGeneration"])
data class PushRegistrationIntentEntity(
    val ownerUserDID: String,
    val deviceID: String,
    val provider: String,
    val appID: String,
    val registrationID: String,
    val tokenGeneration: Long,
    val keyID: String,
    val authGeneration: Long,
    val tokenDigest: String,
    val enabled: Boolean,
    val bodyJSON: String,
    val requestJSON: String,
    val bindingDigest: String,
    val phase: String,
    val createdAtMs: Long,
)
