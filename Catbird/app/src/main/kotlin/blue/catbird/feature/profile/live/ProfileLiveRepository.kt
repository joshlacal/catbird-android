package blue.catbird.feature.profile.live

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.LinkResolver
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorStatus
import blue.catbird.petrel.generated.AppBskyActorStatusEmbedUnion
import blue.catbird.petrel.generated.AppBskyEmbedExternal
import blue.catbird.petrel.generated.AppBskyEmbedExternalExternal
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.putRecord
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.live.LiveStatusResolver
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import javax.inject.Inject

internal data class OwnLiveStatus(
    val cid: CID,
    val record: AppBskyActorStatus,
    val original: JsonObject,
) {
    val url get() =
        (record.embed as? AppBskyActorStatusEmbedUnion.External)
            ?.value
            ?.external
            ?.uri
            ?.value

    fun isActive(now: Instant): Boolean {
        val duration = record.durationMinutes ?: return true
        val elapsed = java.time.Duration.between(Instant.parse(record.createdAt.value), now)
        return elapsed.toMinutes() < duration
    }
}

internal class LiveStatusChanged : IllegalStateException("Your live status changed on another device. Reload it before editing.")

internal class ProfileLiveRepository
    @Inject
    constructor(
        private val client: ATProtoClient,
        private val accounts: AccountManager,
        private val json: Json,
        private val links: LinkResolver,
    ) {
        private val collection = NSID.parse(AppBskyActorStatus.TYPE_IDENTIFIER)

        private fun own(did: String): ATIdentifier {
            check(accounts.currentDid.value == did) { "Switch to this account to edit its live status." }
            return ATIdentifier.parse(did)
        }

        suspend fun load(did: String): OwnLiveStatus? {
            val response =
                client.com.atproto.repo
                    .getRecord(ComAtprotoRepoGetRecordParameters(own(did), collection, "self"))
            if (response.responseCode == 404 || response.errorCode() == "RecordNotFound") return null
            response.checkSuccess()
            val data = checkNotNull(response.data) { "The server returned an empty status response." }
            val cid = checkNotNull(data.cid) { "The server did not provide a record version." }
            val status = json.decodeFromJsonElement<AppBskyActorStatus>(data.value)
            check(status.status == LIVE) { "This account is using a different kind of status." }
            return OwnLiveStatus(cid, status, data.value.jsonObject)
        }

        suspend fun publish(
            did: String,
            previous: OwnLiveStatus?,
            url: String,
            minutes: Int,
        ) {
            own(did)
            require(minutes in durations) { "Choose a supported stream duration." }
            val host = requireNotNull(LiveStatusResolver.streamHost(url)) { "Enter an HTTPS link from a supported streaming service." }
            val now = Instant.now()
            val wasActive = previous?.isActive(now) == true
            val embed =
                if (previous?.url == url) {
                    requireNotNull(previous.record.embed)
                } else {
                    val preview = links.resolve(url).getOrNull() as? ResolvedLink.External
                    currentCoroutineContext().ensureActive()
                    AppBskyActorStatusEmbedUnion.External(
                        AppBskyEmbedExternal(
                            AppBskyEmbedExternalExternal(
                                uri = URI.parse(url),
                                title = preview?.title?.takeIf { it.isNotBlank() } ?: LiveStatusResolver.liveServiceName(host),
                                description = preview?.description.orEmpty(),
                            ),
                        ),
                    )
                }
            val created = if (wasActive) requireNotNull(previous).record.createdAt else ATProtocolDate(now.toString())
            val status = AppBskyActorStatus(status = LIVE, embed = embed, durationMinutes = minutes.toLong(), createdAt = created)
            val encoded = json.encodeToJsonElement(status).jsonObject
            // A duration-only edit preserves new fields inside the existing external embed.
            val updates = if (previous?.url == url) encoded - "embed" else encoded
            val record = JsonObject(previous?.original.orEmpty() + updates)
            val repo = own(did)
            if (previous == null) {
                client.com.atproto.repo
                    .createRecord(ComAtprotoRepoCreateRecordInput(repo, collection, "self", record = record))
                    .checkSuccess()
            } else {
                client.com.atproto.repo
                    .putRecord(
                        ComAtprotoRepoPutRecordInput(repo, collection, "self", record = record, swapRecord = previous.cid),
                    ).checkSuccess()
            }
        }

        suspend fun stop(
            did: String,
            previous: OwnLiveStatus,
        ) {
            client.com.atproto.repo
                .deleteRecord(
                    ComAtprotoRepoDeleteRecordInput(own(did), collection, "self", swapRecord = previous.cid),
                ).checkSuccess()
        }

        private fun ATProtoResponse<*>.errorCode(): String? =
            errorBody?.let {
                runCatching {
                    json
                        .parseToJsonElement(it)
                        .jsonObject["error"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                }.getOrNull()
            }

        private fun ATProtoResponse<*>.checkSuccess() {
            if (responseCode in 200..299) return
            if (errorCode() in setOf("InvalidSwap", "RecordAlreadyExists") || responseCode == 409) throw LiveStatusChanged()
            val message = if (responseCode == 0) "Couldn't reach the account server." else "The account server returned HTTP $responseCode."
            throw IllegalStateException(message)
        }

        companion object {
            const val LIVE = "app.bsky.actor.status#live"
            val durations = listOf(30, 60, 120, 240)
        }
    }
