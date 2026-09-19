package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyGraphGetListBlocksParameters
import blue.catbird.petrel.generated.AppBskyGraphGetListMutesParameters
import blue.catbird.petrel.generated.AppBskyGraphMuteActorListInput
import blue.catbird.petrel.generated.AppBskyGraphUnmuteActorListInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getListBlocks
import blue.catbird.petrel.generated.getListMutes
import blue.catbird.petrel.generated.muteActorList
import blue.catbird.petrel.generated.unmuteActorList
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

interface ListSubscriptionRepository {
    suspend fun muteList(listUri: String): Result<Unit>
    suspend fun unmuteList(listUri: String): Result<Unit>
    suspend fun blockList(listUri: String): Result<String>
    suspend fun unblockList(blockedUri: String): Result<Unit>
    suspend fun getSubscribedModLists(): Result<List<AppList>>
}

@Singleton
class ListSubscriptionRepositoryImpl @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
    private val listRepository: ListRepository,
) : ListSubscriptionRepository {

    private val currentDid: String
        get() = sessionManager.getSession()?.did
            ?: throw IllegalStateException("No active session")

    override suspend fun muteList(listUri: String): Result<Unit> = runCatching {
        val input = AppBskyGraphMuteActorListInput(list = ATProtocolURI(listUri))
        val resp = atProtoClient.app.bsky.graph.muteActorList(input)
        if (resp.responseCode !in 200..299) {
            throw IllegalStateException("muteActorList failed (HTTP ${resp.responseCode})")
        }
        listRepository.awaitListVisible(listUri) { it.isMuted }
    }

    override suspend fun unmuteList(listUri: String): Result<Unit> = runCatching {
        val input = AppBskyGraphUnmuteActorListInput(list = ATProtocolURI(listUri))
        val resp = atProtoClient.app.bsky.graph.unmuteActorList(input)
        if (resp.responseCode !in 200..299) {
            throw IllegalStateException("unmuteActorList failed (HTTP ${resp.responseCode})")
        }
        listRepository.awaitListVisible(listUri) { !it.isMuted }
    }

    override suspend fun blockList(listUri: String): Result<String> = runCatching {
        val record = buildJsonObject {
            put("\$type", "app.bsky.graph.listblock")
            put("subject", listUri)
            put("createdAt", Instant.now().toString())
        }
        val input = ComAtprotoRepoCreateRecordInput(
            repo = ATIdentifier.parse(currentDid),
            collection = NSID.parse("app.bsky.graph.listblock"),
            record = record,
        )
        val resp = atProtoClient.com.atproto.repo.createRecord(input)
        val data = resp.data
            ?: throw IllegalStateException("blockList failed (HTTP ${resp.responseCode})")
        val createdUri = data.uri.value

        listRepository.awaitListVisible(listUri) { it.blockedUri != null }
        createdUri
    }

    override suspend fun unblockList(blockedUri: String): Result<Unit> = runCatching {
        val rkey = blockedUri.substringAfterLast("/")
        val input = ComAtprotoRepoDeleteRecordInput(
            repo = ATIdentifier.parse(currentDid),
            collection = NSID.parse("app.bsky.graph.listblock"),
            rkey = rkey,
        )
        val resp = atProtoClient.com.atproto.repo.deleteRecord(input)
        if (resp.responseCode !in 200..299) {
            throw IllegalStateException("unblockList failed (HTTP ${resp.responseCode})")
        }
    }

    override suspend fun getSubscribedModLists(): Result<List<AppList>> = runCatching {
        val results = mutableListOf<AppList>()

        // 1. Accumulate getListMutes
        var mutesCursor: String? = null
        var hasMoreMutes = true
        while (hasMoreMutes) {
            val resp = atProtoClient.app.bsky.graph.getListMutes(
                AppBskyGraphGetListMutesParameters(limit = 50, cursor = mutesCursor)
            )
            val data = resp.data ?: break
            results.addAll(data.lists.map { it.toAppList() })
            mutesCursor = data.cursor
            hasMoreMutes = mutesCursor != null && data.lists.isNotEmpty()
        }

        // 2. Accumulate getListBlocks
        var blocksCursor: String? = null
        var hasMoreBlocks = true
        while (hasMoreBlocks) {
            val resp = atProtoClient.app.bsky.graph.getListBlocks(
                AppBskyGraphGetListBlocksParameters(limit = 50, cursor = blocksCursor)
            )
            val data = resp.data ?: break
            results.addAll(data.lists.map { it.toAppList() })
            blocksCursor = data.cursor
            hasMoreBlocks = blocksCursor != null && data.lists.isNotEmpty()
        }

        results.distinctBy { it.uri }.filter { it.purpose == ListPurpose.MOD_LIST }
    }
}
