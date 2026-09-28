package blue.catbird.mls

import android.content.Context
import androidx.room.withTransaction
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.PushRegistrationIntentEntity
import blue.catbird.di.DatabaseProvider
import blue.catbird.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal class PushRegistrationHttpException(val status: Int) : IllegalStateException("Push registration HTTP $status")

@Singleton
class MLSPushRegistrationRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accounts: AccountManager,
    private val sessions: SessionManager,
    private val credentials: MLSCredentialStore,
    private val databases: DatabaseProvider,
    private val platform: MLSPlatformLayer,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
    private val clock: PushRegistrationClock = PushRegistrationClock(),
) {
    private val mutations = Mutex()

    private fun requireOwner(owner: String) {
        check(accounts.currentDid.value == owner && sessions.getSession()?.did == owner) { "Push registration account changed" }
    }

    /** A changed desired binding gets a higher generation. Unknown old intents stay retained until its acknowledgement. */
    suspend fun sync(owner: String, token: String?, enabled: Boolean = true): Unit = withContext(dispatcher) {
        mutations.withLock {
            requireOwner(owner)
            val device = requireNotNull(credentials.getDeviceUuid(owner))
            val key = requireNotNull(credentials.getSigningPublicKey(owner))
            val keyID = deriveCleanChatKeyId(key)
            val authGeneration = credentials.deviceAuthGeneration(owner)
            val binding = requireNotNull(credentials.getDeviceAuthBinding(owner))
            check(binding.deviceId == device && authGeneration > 0) { "Push registration requires current device authority" }
            val provider = "fcm"
            val tokenBytes = if (enabled) {
                requireNotNull(token).also { require(it.isNotBlank() && it.toByteArray().size <= 512) }.toByteArray(Charsets.UTF_8)
            } else byteArrayOf()
            val tokenDigest = PushRegistrationTranscript.digest(tokenBytes)
            val tokenDigestHex = PushRegistrationTranscript.hex(tokenDigest)
            val appID = context.packageName
            val db = databases.getDatabase(owner)
            val dao = db.pushRegistrationDao()
            val intent = db.withTransaction {
                requireOwner(owner)
                val prior = dao.latest(owner, device, provider)
                val now = clock.now()
                if (prior != null && prior.appID == appID && prior.keyID == keyID && prior.authGeneration == authGeneration &&
                    prior.tokenDigest == tokenDigestHex && prior.enabled == enabled &&
                    (prior.phase == "acknowledged" || !pushRegistrationNeedsFreshAttempt(prior, now))) {
                    prior
                } else {
                    val generation = (prior?.tokenGeneration ?: 0L) + 1
                    require(generation in 1..PushRegistrationTranscript.MAX_GENERATION)
                    val registrationID = prior?.registrationID ?: UUID.randomUUID().toString()
                    val body = buildJsonObject {
                        put("protocolVersion", "2"); put("signatureDomain", PushRegistrationTranscript.DOMAIN)
                        put("authorityDid", PushRegistrationTranscript.AUTHORITY); put("actorDid", owner)
                        put("actorDeviceId", device); put("keyId", keyID); put("authGeneration", authGeneration)
                        put("registrationId", registrationID); put("provider", provider); put("appId", appID)
                        put("tokenGeneration", generation); put("tokenSha256", PushRegistrationTranscript.byteObject(tokenDigest))
                        put("enabled", enabled); put("signedAt", DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(now))
                    }
                    val transcript = PushRegistrationTranscript.bytes(body)
                    val signer = requireNotNull(platform.signCleanChatTranscript(owner, transcript, keyID)) {
                        "Push registration signer is unavailable"
                    }
                    check(signer.deviceId == device && signer.authGeneration == authGeneration && signer.publicKey.contentEquals(key) && signer.signature.size == 64)
                    val request = buildJsonObject {
                        if (enabled) put("token", requireNotNull(token))
                        put("registration", buildJsonObject {
                            put("body", body); put("signature", PushRegistrationTranscript.byteObject(signer.signature))
                        })
                    }
                    requireOwner(owner)
                    check(credentials.deviceAuthGeneration(owner) == authGeneration && credentials.getSigningPublicKey(owner)?.contentEquals(key) == true)
                    PushRegistrationIntentEntity(owner, device, provider, appID, registrationID, generation, keyID,
                        authGeneration, tokenDigestHex, enabled, body.toString(), request.toString(),
                        PushRegistrationTranscript.hex(PushRegistrationTranscript.digest(transcript)), "unknown", now.toEpochMilli()).also { dao.insert(it) }
                }
            }
            if (intent.phase == "acknowledged") return@withLock
            requireOwner(owner)
            val response = runInterruptible {
                platform.submitPreparedRequest("POST", "blue.catbird.chat.updatePushToken",
                    intent.requestJSON.toByteArray(Charsets.UTF_8), null)
            }
            requireOwner(owner)
            if (response.status.toInt() !in 200..299) throw PushRegistrationHttpException(response.status.toInt())
            validatePushRegistrationAcknowledgement(intent, key, response.body)
            check(credentials.getDeviceUuid(owner) == device && credentials.deviceAuthGeneration(owner) == authGeneration &&
                credentials.getSigningPublicKey(owner)?.contentEquals(key) == true) { "Push registration authority changed" }
            db.withTransaction {
                requireOwner(owner)
                check(dao.acknowledge(owner, device, provider, intent.tokenGeneration, intent.bindingDigest) == 1)
                dao.supersedeBefore(owner, device, provider, intent.tokenGeneration)
            }
        }
    }
}

internal fun validatePushRegistrationAcknowledgement(intent: PushRegistrationIntentEntity, publicKey: ByteArray, bytes: ByteArray) {
    val response = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    val binding = response.getValue("pushBinding").jsonObject
    val body = Json.parseToJsonElement(intent.bodyJSON).jsonObject
    check(binding.getValue("body") == body) { "Push registration acknowledgement body mismatch" }
    val expectedDigest = PushRegistrationTranscript.digest(PushRegistrationTranscript.bytes(body))
    check(PushRegistrationTranscript.hex(expectedDigest) == intent.bindingDigest &&
        PushRegistrationTranscript.decodeBytes(binding.getValue("bindingDigest")).contentEquals(expectedDigest)) {
        "Push registration acknowledgement digest mismatch"
    }
    val device = response.getValue("device").jsonObject
    check(device.getValue("deviceId").jsonPrimitive.content == intent.deviceID &&
        device.getValue("keyId").jsonPrimitive.content == intent.keyID &&
        device.getValue("authGeneration").jsonPrimitive.long == intent.authGeneration &&
        device.getValue("status").jsonPrimitive.content == "active" &&
        PushRegistrationTranscript.decodeBytes(device.getValue("signaturePublicKey")).contentEquals(publicKey)) {
        "Push registration acknowledgement device mismatch"
    }
}

/** Retry scheduling leaves 60s inside the server's 300s freshness window.
 * It is never evidence that an old write did not commit; only the higher acknowledgement fences it. */
internal fun pushRegistrationNeedsFreshAttempt(intent: PushRegistrationIntentEntity, now: Instant): Boolean {
    val signedAt = Instant.parse(Json.parseToJsonElement(intent.bodyJSON).jsonObject.getValue("signedAt").jsonPrimitive.content)
    return signedAt.isBefore(now.minusSeconds(240)) || signedAt.isAfter(now.plusSeconds(240))
}

/** Injectable wall clock keeps retry timing deterministic without changing platform time. */
class PushRegistrationClock @Inject constructor() {
    fun now(): Instant = Instant.now()
}
