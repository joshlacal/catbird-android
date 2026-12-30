package blue.catbird.data.repository

import blue.catbird.domain.model.VerificationState
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.createRecord
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

enum class VerificationRole { DEFAULT, VERIFIER }

data class BadgeState(
    val role: VerificationRole,
    val isVerified: Boolean,
    val showBadge: Boolean,
)

fun badgeState(
    v: VerificationState?,
    hideBadges: Boolean,
): BadgeState {
    val trustedStatus = v?.trustedVerifierStatus ?: "none"
    val verifiedStatus = v?.verifiedStatus ?: "none"
    val role = if (trustedStatus in setOf("valid", "invalid")) VerificationRole.VERIFIER else VerificationRole.DEFAULT
    val isVerified = verifiedStatus == "valid" || trustedStatus == "valid"
    val showBadge = isVerified && !hideBadges
    return BadgeState(role = role, isVerified = isVerified, showBadge = showBadge)
}

interface VerificationRepository {
    suspend fun verify(
        subjectDid: String,
        handle: String,
        displayName: String,
    ): Result<String>

    suspend fun removeVerifications(uris: List<String>): Result<Unit>
}

@Singleton
class VerificationRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val profileRepository: ProfileRepository,
    ) : VerificationRepository {
        override suspend fun verify(
            subjectDid: String,
            handle: String,
            displayName: String,
        ): Result<String> =
            runCatching {
                val myDid =
                    atProtoClient.networkService.getDid()
                        ?: throw IllegalStateException("Not authenticated")
                val now = Instant.now().toString()
                val record =
                    buildJsonObject {
                        put("\$type", JsonPrimitive("app.bsky.graph.verification"))
                        put("subject", JsonPrimitive(subjectDid))
                        put("handle", JsonPrimitive(handle))
                        put("displayName", JsonPrimitive(displayName))
                        put("createdAt", JsonPrimitive(now))
                    }

                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse("app.bsky.graph.verification"),
                            record = record,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("createRecord(app.bsky.graph.verification) failed with HTTP ${response.responseCode}")
                }
                val uri =
                    response.data?.uri?.value
                        ?: throw IllegalStateException("verify returned no record URI")

                // Poll profile up to 5 times (1s apart) to wait until committed
                repeat(5) {
                    val p = profileRepository.getProfile(subjectDid).getOrNull()
                    if (p?.verification?.verifications?.any { it.uri == uri } == true) {
                        return@runCatching uri
                    }
                    delay(1000)
                }

                uri
            }

        override suspend fun removeVerifications(uris: List<String>): Result<Unit> =
            runCatching {
                atProtoClient.networkService.getDid()
                    ?: throw IllegalStateException("Not authenticated")

                for (uri in uris) {
                    val parsed = parseAtRecordUriOrNull(uri) ?: continue
                    atProtoClient.deleteRepoRecord(
                        repo = parsed.repo,
                        collection = parsed.collection,
                        rkey = parsed.rkey,
                        requireHttpSuccess = true,
                    )
                }
            }
    }
