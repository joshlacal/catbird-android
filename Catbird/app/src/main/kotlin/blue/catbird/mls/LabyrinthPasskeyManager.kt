package blue.catbird.mls

import android.content.Context
import android.credentials.CreateCredentialException
import android.credentials.CreateCredentialRequest
import android.credentials.CreateCredentialResponse
import android.credentials.CredentialManager
import android.credentials.CredentialOption
import android.credentials.GetCredentialException
import android.credentials.GetCredentialRequest
import android.credentials.GetCredentialResponse
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class PasskeyPrfUnsupportedException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

data class PasskeyPrfMaterial(
    val credentialId: ByteArray,
    val prfOutput32: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PasskeyPrfMaterial) return false
        return credentialId.contentEquals(other.credentialId) &&
            prfOutput32.contentEquals(other.prfOutput32)
    }

    override fun hashCode(): Int =
        31 * credentialId.contentHashCode() + prfOutput32.contentHashCode()
}

interface PasskeyPrfBridge {
    suspend fun registerPasskeyWithPrf(
        activityContext: Context,
        accountDid: String,
        displayName: String? = null,
    ): PasskeyPrfMaterial

    suspend fun authenticatePasskeyWithPrf(
        activityContext: Context,
        accountDid: String,
    ): PasskeyPrfMaterial
}

/**
 * Android CredentialManager WebAuthn Passkey `prf` extension helper for Labyrinth
 * encrypted history recovery (`passkeys.catbird.blue` relying party, deterministic 32-byte
 * `SHA-256("catbird.labyrinth.passkey-recovery.v1:<canonicalDid>")` salt matching iOS).
 */
object LabyrinthPasskeyManager : PasskeyPrfBridge {
    const val RP_ID = "passkeys.catbird.blue"
    const val RP_NAME = "Catbird"
    const val PRF_DOMAIN_PREFIX = "catbird.labyrinth.passkey-recovery.v1:"

    private const val TYPE_PUBLIC_KEY_CREDENTIAL = "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL"
    private const val BUNDLE_KEY_SUBTYPE = "androidx.credentials.BUNDLE_KEY_SUBTYPE"
    private const val SUBTYPE_CREATE_PUBLIC_KEY =
        "androidx.credentials.BUNDLE_VALUE_SUBTYPE_CREATE_PUBLIC_KEY_CREDENTIAL_REQUEST"
    private const val SUBTYPE_GET_PUBLIC_KEY =
        "androidx.credentials.BUNDLE_VALUE_SUBTYPE_GET_PUBLIC_KEY_CREDENTIAL_OPTION"
    private const val BUNDLE_KEY_REQUEST_JSON = "androidx.credentials.BUNDLE_KEY_REQUEST_JSON"
    private const val BUNDLE_KEY_CLIENT_DATA_HASH = "androidx.credentials.BUNDLE_KEY_CLIENT_DATA_HASH"
    private const val BUNDLE_KEY_IS_AUTO_SELECT_ALLOWED = "androidx.credentials.BUNDLE_KEY_IS_AUTO_SELECT_ALLOWED"
    private const val BUNDLE_KEY_PREFER_IMMEDIATELY_AVAILABLE =
        "androidx.credentials.BUNDLE_KEY_PREFER_IMMEDIATELY_AVAILABLE_CREDENTIALS"
    private const val BUNDLE_KEY_REGISTRATION_RESPONSE_JSON =
        "androidx.credentials.BUNDLE_KEY_REGISTRATION_RESPONSE_JSON"
    private const val BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON =
        "androidx.credentials.BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON"
    private const val BUNDLE_KEY_REQUEST_DISPLAY_INFO =
        "androidx.credentials.BUNDLE_KEY_REQUEST_DISPLAY_INFO"
    private const val BUNDLE_KEY_USER_ID = "androidx.credentials.BUNDLE_KEY_USER_ID"
    private const val BUNDLE_KEY_USER_DISPLAY_NAME = "androidx.credentials.BUNDLE_KEY_USER_DISPLAY_NAME"

    private val secureRandom = SecureRandom()
    private val webAuthnJson = Json { ignoreUnknownKeys = true }

    fun derivePrfSalt(accountDid: String): ByteArray {
        val canonicalDid = MlsSdkManager.normalizeAccountDid(accountDid)
        require(canonicalDid.isNotBlank()) { "Account DID is required to derive Passkey PRF salt" }
        return MessageDigest.getInstance("SHA-256")
            .digest("$PRF_DOMAIN_PREFIX$canonicalDid".toByteArray(Charsets.UTF_8))
    }

    fun buildCreatePublicKeyCredentialRequestJson(
        accountDid: String,
        displayName: String? = null,
        challenge: ByteArray = randomChallenge(),
    ): String {
        val canonicalDid = MlsSdkManager.normalizeAccountDid(accountDid)
        require(canonicalDid.isNotBlank()) { "Account DID must not be blank" }
        val userIdBytes = ByteArray(32).also(secureRandom::nextBytes)
        val saltB64Url = base64UrlEncode(derivePrfSalt(canonicalDid))
        val effectiveDisplayName = displayName?.trim()?.takeIf { it.isNotBlank() } ?: canonicalDid

        return buildJsonObject {
            put("challenge", base64UrlEncode(challenge))
            put(
                "rp",
                buildJsonObject {
                    put("id", RP_ID)
                    put("name", RP_NAME)
                },
            )
            put(
                "user",
                buildJsonObject {
                    put("id", base64UrlEncode(userIdBytes))
                    put("name", canonicalDid)
                    put("displayName", effectiveDisplayName)
                },
            )
            put(
                "pubKeyCredParams",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "public-key")
                            put("alg", -7) // ES256
                        }
                    )
                    add(
                        buildJsonObject {
                            put("type", "public-key")
                            put("alg", -257) // RS256
                        }
                    )
                },
            )
            put("timeout", 120_000)
            put("attestation", "none")
            put(
                "authenticatorSelection",
                buildJsonObject {
                    put("residentKey", "required")
                    put("requireResidentKey", true)
                    put("userVerification", "required")
                },
            )
            put(
                "extensions",
                buildJsonObject {
                    put(
                        "prf",
                        buildJsonObject {
                            put(
                                "eval",
                                buildJsonObject {
                                    put("first", saltB64Url)
                                },
                            )
                        },
                    )
                },
            )
        }.toString()
    }

    fun buildGetPublicKeyCredentialRequestJson(
        accountDid: String,
        challenge: ByteArray = randomChallenge(),
        credentialId: ByteArray? = null,
    ): String {
        val canonicalDid = MlsSdkManager.normalizeAccountDid(accountDid)
        require(canonicalDid.isNotBlank()) { "Account DID must not be blank" }
        val saltB64Url = base64UrlEncode(derivePrfSalt(canonicalDid))

        return buildJsonObject {
            put("challenge", base64UrlEncode(challenge))
            put("rpId", RP_ID)
            credentialId?.let { id ->
                put("allowCredentials", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "public-key")
                        put("id", base64UrlEncode(id))
                    })
                })
            }
            put("timeout", 120_000)
            put("userVerification", "required")
            put(
                "extensions",
                buildJsonObject {
                    put(
                        "prf",
                        buildJsonObject {
                            put(
                                "eval",
                                buildJsonObject {
                                    put("first", saltB64Url)
                                },
                            )
                        },
                    )
                },
            )
        }.toString()
    }

    fun parsePasskeyPrfResponseJson(responseJson: String): PasskeyPrfMaterial {
        val root: JsonObject = runCatching {
            webAuthnJson.parseToJsonElement(responseJson).jsonObject
        }.getOrElse { err ->
            throw IllegalArgumentException("Malformed WebAuthn Passkey response JSON", err)
        }

        val credentialId = credentialId(root)
        val authenticatorData = root["response"]?.jsonObject?.get("authenticatorData")
            ?.jsonPrimitive?.contentOrNull?.let(::base64UrlDecode)
        require(authenticatorData != null && authenticatorData.size >= 37) {
            "Passkey provider did not supply complete authenticator data."
        }
        val rpIdHash = MessageDigest.getInstance("SHA-256").digest(RP_ID.toByteArray(Charsets.UTF_8))
        require(MessageDigest.isEqual(rpIdHash, authenticatorData.copyOfRange(0, 32))) {
            "The passkey belongs to a different recovery domain."
        }
        val flags = authenticatorData[32].toInt()
        require(flags and 0x05 == 0x05) { "The authenticator did not verify the user." }
        if (flags and 0x08 == 0) {
            throw PasskeyPrfUnsupportedException("Choose a passkey that can be backed up across devices.")
        }

        val ext = root["clientExtensionResults"]?.jsonObject
        val prfObj = ext?.get("prf")?.jsonObject
            ?: throw PasskeyPrfUnsupportedException(
                "Your passkey provider did not return WebAuthn PRF output. Try Google Password Manager or use your 40-character recovery code."
            )

        val prfFirstStr = prfObj["results"]?.jsonObject
            ?.get("first")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
        if (prfFirstStr == null) {
            val enabled = prfObj["enabled"]?.jsonPrimitive?.booleanOrNull ?: false
            if (enabled) {
                throw PasskeyPrfUnsupportedException(
                    "Passkey created with PRF support; authenticate once more to evaluate your recovery secret."
                )
            }
            throw PasskeyPrfUnsupportedException(
                "Selected passkey authenticator does not support the WebAuthn PRF extension."
            )
        }

        val prfBytes = base64UrlDecode(prfFirstStr)
        if (prfBytes.size != 32) {
            throw IllegalArgumentException(
                "Passkey PRF secret must be 32 bytes, received ${prfBytes.size} bytes"
            )
        }
        return PasskeyPrfMaterial(
            credentialId = credentialId,
            prfOutput32 = prfBytes,
        )
    }

    override suspend fun registerPasskeyWithPrf(
        activityContext: Context,
        accountDid: String,
        displayName: String?,
    ): PasskeyPrfMaterial {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            throw PasskeyPrfUnsupportedException(
                "Passkey PRF backup requires Android 14 (API 34) or newer."
            )
        }
        val credentialManager = activityContext.getSystemService(CredentialManager::class.java)
            ?: throw PasskeyPrfUnsupportedException("Android CredentialManager is unavailable on this device.")

        val canonicalDid = MlsSdkManager.normalizeAccountDid(accountDid)
        val requestJson = buildCreatePublicKeyCredentialRequestJson(
            accountDid = canonicalDid,
            displayName = displayName,
        )

        val displayInfo = Bundle().apply {
            putCharSequence(BUNDLE_KEY_USER_ID, canonicalDid)
            putCharSequence(BUNDLE_KEY_USER_DISPLAY_NAME, displayName?.takeIf { it.isNotBlank() } ?: canonicalDid)
        }
        val credentialData = Bundle().apply {
            putString(BUNDLE_KEY_SUBTYPE, SUBTYPE_CREATE_PUBLIC_KEY)
            putString(BUNDLE_KEY_REQUEST_JSON, requestJson)
            putByteArray(BUNDLE_KEY_CLIENT_DATA_HASH, null)
            putBoolean(BUNDLE_KEY_IS_AUTO_SELECT_ALLOWED, false)
            putBundle(BUNDLE_KEY_REQUEST_DISPLAY_INFO, displayInfo)
        }
        val candidateQueryData = Bundle().apply {
            putString(BUNDLE_KEY_SUBTYPE, SUBTYPE_CREATE_PUBLIC_KEY)
            putString(BUNDLE_KEY_REQUEST_JSON, requestJson)
            putByteArray(BUNDLE_KEY_CLIENT_DATA_HASH, null)
            putBoolean(BUNDLE_KEY_IS_AUTO_SELECT_ALLOWED, false)
        }

        val request = CreateCredentialRequest.Builder(
            TYPE_PUBLIC_KEY_CREDENTIAL,
            credentialData,
            candidateQueryData,
        )
            .setAlwaysSendAppInfoToProvider(true)
            .build()

        val registrationJson = suspendCancellableCoroutine<String> { cont ->
            val cancellationSignal = CancellationSignal()
            cont.invokeOnCancellation { cancellationSignal.cancel() }
            credentialManager.createCredential(
                activityContext,
                request,
                cancellationSignal,
                activityContext.mainExecutor,
                object : OutcomeReceiver<CreateCredentialResponse, CreateCredentialException> {
                    override fun onResult(result: CreateCredentialResponse) {
                        val json = result.data.getString(BUNDLE_KEY_REGISTRATION_RESPONSE_JSON)
                        if (json.isNullOrBlank()) {
                            cont.resumeWithException(
                                IllegalStateException("CredentialManager returned an empty registration response")
                            )
                        } else {
                            cont.resume(json)
                        }
                    }

                    override fun onError(error: CreateCredentialException) {
                        cont.resumeWithException(error)
                    }
                },
            )
        }

        // A fresh assertion supplies both authenticator flags and the PRF result. Scope the
        // second ceremony to the credential just created so a different account cannot be picked.
        val id = credentialId(webAuthnJson.parseToJsonElement(registrationJson).jsonObject)
        return authenticateWithCredential(activityContext, canonicalDid, id)
    }

    override suspend fun authenticatePasskeyWithPrf(
        activityContext: Context,
        accountDid: String,
    ): PasskeyPrfMaterial = authenticateWithCredential(activityContext, accountDid, null)

    private suspend fun authenticateWithCredential(
        activityContext: Context,
        accountDid: String,
        expectedCredentialId: ByteArray?,
    ): PasskeyPrfMaterial {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            throw PasskeyPrfUnsupportedException(
                "Passkey PRF restore requires Android 14 (API 34) or newer."
            )
        }
        val credentialManager = activityContext.getSystemService(CredentialManager::class.java)
            ?: throw PasskeyPrfUnsupportedException("Android CredentialManager is unavailable on this device.")

        val canonicalDid = MlsSdkManager.normalizeAccountDid(accountDid)
        val requestJson = buildGetPublicKeyCredentialRequestJson(accountDid = canonicalDid, credentialId = expectedCredentialId)

        val retrievalData = Bundle().apply {
            putString(BUNDLE_KEY_SUBTYPE, SUBTYPE_GET_PUBLIC_KEY)
            putString(BUNDLE_KEY_REQUEST_JSON, requestJson)
            putByteArray(BUNDLE_KEY_CLIENT_DATA_HASH, null)
            putBoolean(BUNDLE_KEY_PREFER_IMMEDIATELY_AVAILABLE, false)
        }
        val candidateQueryData = Bundle().apply {
            putString(BUNDLE_KEY_SUBTYPE, SUBTYPE_GET_PUBLIC_KEY)
            putString(BUNDLE_KEY_REQUEST_JSON, requestJson)
            putByteArray(BUNDLE_KEY_CLIENT_DATA_HASH, null)
        }

        val option = CredentialOption.Builder(
            TYPE_PUBLIC_KEY_CREDENTIAL,
            retrievalData,
            candidateQueryData,
        ).build()

        val request = GetCredentialRequest.Builder(Bundle.EMPTY)
            .addCredentialOption(option)
            .build()

        val assertionJson = suspendCancellableCoroutine<String> { cont ->
            val cancellationSignal = CancellationSignal()
            cont.invokeOnCancellation { cancellationSignal.cancel() }
            credentialManager.getCredential(
                activityContext,
                request,
                cancellationSignal,
                activityContext.mainExecutor,
                object : OutcomeReceiver<GetCredentialResponse, GetCredentialException> {
                    override fun onResult(result: GetCredentialResponse) {
                        val json = result.credential.data.getString(BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON)
                        if (json.isNullOrBlank()) {
                            cont.resumeWithException(
                                IllegalStateException("CredentialManager returned an empty authentication response")
                            )
                        } else {
                            cont.resume(json)
                        }
                    }

                    override fun onError(error: GetCredentialException) {
                        cont.resumeWithException(error)
                    }
                },
            )
        }

        return parsePasskeyPrfResponseJson(assertionJson).also { result ->
            require(expectedCredentialId == null || result.credentialId.contentEquals(expectedCredentialId)) {
                "The provider returned a different passkey from the newly registered credential."
            }
        }
    }

    private fun credentialId(root: JsonObject): ByteArray {
        val rawIdStr = root["rawId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: root["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Passkey response did not include credential rawId")
        return base64UrlDecode(rawIdStr).also { require(it.isNotEmpty()) { "Empty passkey credential ID" } }
    }

    private fun randomChallenge(): ByteArray = ByteArray(32).also(secureRandom::nextBytes)

    internal fun base64UrlEncode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    internal fun base64UrlDecode(encoded: String): ByteArray {
        val cleaned = encoded.trim().trimEnd('=')
        return runCatching { Base64.getUrlDecoder().decode(cleaned) }
            .recoverCatching { Base64.getDecoder().decode(encoded.trim()) }
            .getOrElse { err ->
                throw IllegalArgumentException("Invalid Base64URL WebAuthn field", err)
            }
    }
}
