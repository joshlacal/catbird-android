package blue.catbird.data.repository

import blue.catbird.domain.model.toDisplayCount
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.StarterPack
import blue.catbird.domain.model.StarterPackFeed
import blue.catbird.domain.model.StarterPackWithMembership
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyGraphDefsStarterPackView
import blue.catbird.petrel.generated.AppBskyGraphGetActorStarterPacksParameters
import blue.catbird.petrel.generated.AppBskyGraphGetStarterPackParameters
import blue.catbird.petrel.generated.AppBskyGraphGetStarterPacksWithMembershipParameters
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesCreate
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesDelete
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getActorStarterPacks
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.getStarterPack
import blue.catbird.petrel.generated.getStarterPacksWithMembership
import blue.catbird.petrel.generated.putRecord
import blue.catbird.util.Tid
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

interface StarterPackRepository {
    suspend fun getStarterPack(uri: String): Result<StarterPack>
    suspend fun getActorStarterPacks(did: String, cursor: String? = null): Result<Pair<List<StarterPack>, String?>>
    suspend fun getStarterPacksWithMembership(targetDid: String, cursor: String? = null): Result<Pair<List<StarterPackWithMembership>, String?>>
    suspend fun getAllListMembers(listUri: String): Result<List<ListMember>>
    suspend fun createStarterPack(
        name: String,
        description: String?,
        profileDids: List<String>,
        feedUris: List<String>,
    ): Result<String>
    suspend fun editStarterPack(
        pack: StarterPack,
        name: String,
        description: String?,
        profileDids: List<String>,
        feedUris: List<String>,
    ): Result<Unit>
    suspend fun deleteStarterPack(rkey: String, listUri: String?): Result<Unit>
    suspend fun followAll(dids: List<String>, viaUri: String, viaCid: String): Result<Map<String, String>>
}

@Singleton
class StarterPackRepositoryImpl @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
    private val listRepository: ListRepository,
) : StarterPackRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val currentDid: String
        get() = sessionManager.getSession()?.did
            ?: throw IllegalStateException("No active session")

    override suspend fun getStarterPack(uri: String): Result<StarterPack> = runCatching {
        val normalizedUri = if (uri.startsWith("at://")) {
            uri
        } else {
            // Did and rkey format or similar
            val parts = uri.removePrefix("/").split("/")
            if (parts.size >= 2) {
                "at://${parts[0]}/app.bsky.graph.starterpack/${parts[1]}"
            } else {
                uri
            }
        }

        val params = AppBskyGraphGetStarterPackParameters(
            starterPack = ATProtocolURI(normalizedUri),
        )
        val response = atProtoClient.app.bsky.graph.getStarterPack(params)
        val output = response.data
            ?: throw IllegalStateException("Failed to load starter pack (HTTP ${response.responseCode})")

        output.starterPack.toDomainStarterPack(json)
    }

    override suspend fun getActorStarterPacks(
        did: String,
        cursor: String?,
    ): Result<Pair<List<StarterPack>, String?>> = runCatching {
        val params = AppBskyGraphGetActorStarterPacksParameters(
            actor = ATIdentifier.parse(did),
            limit = 50,
            cursor = cursor,
        )
        val response = atProtoClient.app.bsky.graph.getActorStarterPacks(params)
        val output = response.data
            ?: throw IllegalStateException("Failed to get actor starter packs (HTTP ${response.responseCode})")

        val packs = output.starterPacks.map { it.toDomainStarterPack(json) }
        packs to output.cursor
    }

    override suspend fun getStarterPacksWithMembership(
        targetDid: String,
        cursor: String?,
    ): Result<Pair<List<StarterPackWithMembership>, String?>> = runCatching {
        val params = AppBskyGraphGetStarterPacksWithMembershipParameters(
            actor = ATIdentifier.parse(targetDid),
            limit = 50,
            cursor = cursor,
        )
        val response = atProtoClient.app.bsky.graph.getStarterPacksWithMembership(params)
        val output = response.data
            ?: throw IllegalStateException("Failed to get starter packs with membership (HTTP ${response.responseCode})")

        val mapped = output.starterPacksWithMembership.map { item ->
            StarterPackWithMembership(
                pack = item.starterPack.toDomainStarterPack(json),
                membershipItemUri = item.listItem?.uri?.value,
            )
        }
        mapped to output.cursor
    }

    override suspend fun getAllListMembers(listUri: String): Result<List<ListMember>> = runCatching {
        val accumulated = mutableListOf<ListMember>()
        var cursor: String? = null
        var pages = 0

        while (pages < 6) { // <= 6 pages x 50 = 300
            val res = listRepository.getList(listUri, cursor).getOrThrow()
            accumulated.addAll(res.members)
            cursor = res.cursor
            if (cursor == null || !res.hasMore) break
            pages++
        }

        accumulated
    }

    override suspend fun createStarterPack(
        name: String,
        description: String?,
        profileDids: List<String>,
        feedUris: List<String>,
    ): Result<String> = runCatching {
        val repo = ATIdentifier.parse(currentDid)

        // 1. Create backing list record with purpose #referencelist
        val listRecord = buildJsonObject {
            put("\$type", "app.bsky.graph.list")
            put("purpose", "app.bsky.graph.defs#referencelist")
            put("name", name)
            if (!description.isNullOrBlank()) put("description", description)
            put("createdAt", Instant.now().toString())
        }
        val listCreateResp = atProtoClient.com.atproto.repo.createRecord(
            ComAtprotoRepoCreateRecordInput(
                repo = repo,
                collection = NSID.parse("app.bsky.graph.list"),
                record = listRecord,
            )
        )
        val listOutput = listCreateResp.data
            ?: throw IllegalStateException("Failed to create backing list (HTTP ${listCreateResp.responseCode})")
        val listUri = listOutput.uri.value

        // 2. Bulk add list items chunked at 50
        val listItemCollection = NSID.parse("app.bsky.graph.listitem")
        val itemCreates = profileDids.map { did ->
            val itemRecord = buildJsonObject {
                put("\$type", "app.bsky.graph.listitem")
                put("subject", did)
                put("list", listUri)
                put("createdAt", Instant.now().toString())
            }
            ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                ComAtprotoRepoApplyWritesCreate(
                    collection = listItemCollection,
                    rkey = null,
                    value = itemRecord,
                )
            )
        }

        itemCreates.chunked(50).forEach { chunk ->
            atProtoClient.com.atproto.repo.applyWrites(
                ComAtprotoRepoApplyWritesInput(
                    repo = repo,
                    writes = chunk,
                )
            )
        }

        // 3. Create starter pack record
        val packRecord = buildJsonObject {
            put("\$type", "app.bsky.graph.starterpack")
            put("name", name)
            if (!description.isNullOrBlank()) put("description", description)
            put("list", listUri)
            put(
                "feeds",
                buildJsonArray {
                    feedUris.forEach { fUri ->
                        add(buildJsonObject { put("uri", fUri) })
                    }
                }
            )
            put("createdAt", Instant.now().toString())
        }

        val packCreateResp = atProtoClient.com.atproto.repo.createRecord(
            ComAtprotoRepoCreateRecordInput(
                repo = repo,
                collection = NSID.parse("app.bsky.graph.starterpack"),
                record = packRecord,
            )
        )
        val packOutput = packCreateResp.data
            ?: throw IllegalStateException("Failed to create starter pack record (HTTP ${packCreateResp.responseCode})")
        val packUri = packOutput.uri.value

        // 4. Poll until visible
        repeat(5) {
            val check = getStarterPack(packUri).getOrNull()
            if (check != null) return@runCatching packUri
            delay(1000)
        }

        packUri
    }

    override suspend fun editStarterPack(
        pack: StarterPack,
        name: String,
        description: String?,
        profileDids: List<String>,
        feedUris: List<String>,
    ): Result<Unit> = runCatching {
        val repo = ATIdentifier.parse(currentDid)
        val rkey = pack.uri.substringAfterLast("/")

        // 1. Sync backing list members if listUri != null
        val listUri = pack.listUri
        if (listUri != null) {
            val currentMembers = getAllListMembers(listUri).getOrDefault(emptyList())
            val currentDids = currentMembers.map { it.did }.toSet()
            val newDids = profileDids.toSet()

            val toAdd = newDids - currentDids
            val toRemoveMembers = currentMembers.filter { it.did !in newDids && it.did != pack.creator.did }

            val listItemCollection = NSID.parse("app.bsky.graph.listitem")
            val deleteWrites = toRemoveMembers.map { member ->
                val itemRkey = member.itemUri.substringAfterLast("/")
                ComAtprotoRepoApplyWritesInputWritesUnion.Delete(
                    ComAtprotoRepoApplyWritesDelete(
                        collection = listItemCollection,
                        rkey = itemRkey,
                    )
                )
            }
            deleteWrites.chunked(50).forEach { chunk ->
                atProtoClient.com.atproto.repo.applyWrites(
                    ComAtprotoRepoApplyWritesInput(repo = repo, writes = chunk)
                )
            }

            val createWrites = toAdd.map { did ->
                val itemRecord = buildJsonObject {
                    put("\$type", "app.bsky.graph.listitem")
                    put("subject", did)
                    put("list", listUri)
                    put("createdAt", Instant.now().toString())
                }
                ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                    ComAtprotoRepoApplyWritesCreate(
                        collection = listItemCollection,
                        rkey = null,
                        value = itemRecord,
                    )
                )
            }
            createWrites.chunked(50).forEach { chunk ->
                atProtoClient.com.atproto.repo.applyWrites(
                    ComAtprotoRepoApplyWritesInput(repo = repo, writes = chunk)
                )
            }
        }

        // 2. Fetch existing record to preserve createdAt
        val existingResp = atProtoClient.com.atproto.repo.getRecord(
            ComAtprotoRepoGetRecordParameters(
                repo = repo,
                collection = NSID.parse("app.bsky.graph.starterpack"),
                rkey = rkey,
            )
        )
        val existingRecord = existingResp.data?.value?.jsonObject

        val existingCreatedAt = existingRecord?.get("createdAt")?.jsonPrimitive?.contentOrNull
            ?: pack.createdAt
            ?: Instant.now().toString()

        val updatedRecord = buildJsonObject {
            put("\$type", "app.bsky.graph.starterpack")
            put("name", name)
            if (!description.isNullOrBlank()) put("description", description)
            if (pack.listUri != null) put("list", pack.listUri)
            put(
                "feeds",
                buildJsonArray {
                    feedUris.forEach { fUri ->
                        add(buildJsonObject { put("uri", fUri) })
                    }
                }
            )
            put("createdAt", existingCreatedAt)
            put("updatedAt", Instant.now().toString())
        }

        val putResp = atProtoClient.com.atproto.repo.putRecord(
            ComAtprotoRepoPutRecordInput(
                repo = repo,
                collection = NSID.parse("app.bsky.graph.starterpack"),
                rkey = rkey,
                record = updatedRecord,
            )
        )
        if (putResp.data == null) {
            throw IllegalStateException("Failed to update starter pack (HTTP ${putResp.responseCode})")
        }

        // Best effort poll for updated cid
        repeat(5) {
            val check = getStarterPack(pack.uri).getOrNull()
            if (check != null && check.cid != pack.cid) return@runCatching
            delay(1000)
        }
    }

    override suspend fun deleteStarterPack(rkey: String, listUri: String?): Result<Unit> = runCatching {
        val repo = ATIdentifier.parse(currentDid)

        // 1. Delete starterpack record
        atProtoClient.com.atproto.repo.deleteRecord(
            ComAtprotoRepoDeleteRecordInput(
                repo = repo,
                collection = NSID.parse("app.bsky.graph.starterpack"),
                rkey = rkey,
            )
        )

        // 2. Delete backing list if present
        if (listUri != null) {
            listRepository.deleteList(listUri)
        }

        // Best-effort poll until 404
        repeat(5) {
            val check = getStarterPack("at://$currentDid/app.bsky.graph.starterpack/$rkey").getOrNull()
            if (check == null) return@runCatching
            delay(1000)
        }
    }

    override suspend fun followAll(
        dids: List<String>,
        viaUri: String,
        viaCid: String,
    ): Result<Map<String, String>> = runCatching {
        val repo = ATIdentifier.parse(currentDid)
        val followCollection = NSID.parse("app.bsky.graph.follow")
        val results = mutableMapOf<String, String>()

        val writesWithDids = dids.map { did ->
            val rkey = Tid.next()
            val followUri = "at://$currentDid/app.bsky.graph.follow/$rkey"
            val record = buildJsonObject {
                put("\$type", "app.bsky.graph.follow")
                put("subject", did)
                put("createdAt", Instant.now().toString())
                put(
                    "via",
                    buildJsonObject {
                        put("uri", viaUri)
                        put("cid", viaCid)
                    }
                )
            }
            val write = ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                ComAtprotoRepoApplyWritesCreate(
                    collection = followCollection,
                    rkey = rkey,
                    value = record,
                )
            )
            Triple(did, followUri, write)
        }

        writesWithDids.chunked(50).forEach { chunk ->
            val resp = atProtoClient.com.atproto.repo.applyWrites(
                ComAtprotoRepoApplyWritesInput(
                    repo = repo,
                    writes = chunk.map { it.third },
                )
            )
            if (resp.responseCode in 200..299) {
                chunk.forEach { (did, followUri, _) ->
                    results[did] = followUri
                }
            } else {
                throw IllegalStateException("Failed to follow chunk (HTTP ${resp.responseCode}: ${resp.errorBody})")
            }
        }

        results
    }
}

internal fun AppBskyGraphDefsStarterPackView.toDomainStarterPack(
    json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
): StarterPack {
    val recordObj = record as? JsonObject
    val name = recordObj?.get("name")?.jsonPrimitive?.contentOrNull ?: uri.value
    val description = recordObj?.get("description")?.jsonPrimitive?.contentOrNull
    val descriptionFacets = recordObj?.get("descriptionFacets")
    val createdAt = recordObj?.get("createdAt")?.jsonPrimitive?.contentOrNull

    val mappedFeeds = feeds?.map { f ->
        StarterPackFeed(
            uri = f.uri.value,
            displayName = f.displayName,
            avatarUrl = f.avatar?.toString(),
            creatorHandle = f.creator.handle.value,
            likeCount = f.likeCount?.toDisplayCount() ?: 0,
        )
    } ?: emptyList()

    val sampleMembers = listItemsSample?.map { item ->
        item.toDomainMember()
    } ?: emptyList()

    return StarterPack(
        uri = uri.value,
        cid = cid.value,
        name = name,
        description = description,
        descriptionFacets = descriptionFacets,
        creator = ListCreator(
            did = creator.did.toString(),
            handle = creator.handle.value,
            displayName = creator.displayName,
            avatarUrl = creator.avatar?.toString(),
        ),
        listUri = list?.uri?.value,
        listItemCount = list?.listItemCount?.toDisplayCount() ?: listItemsSample?.size ?: 0,
        feeds = mappedFeeds,
        joinedAllTimeCount = joinedAllTimeCount?.toDisplayCount() ?: 0,
        sampleMembers = sampleMembers,
        createdAt = createdAt,
        indexedAt = indexedAt.value,
    )
}

internal fun blue.catbird.petrel.generated.AppBskyGraphDefsStarterPackViewBasic.toDomainStarterPack(
    json: kotlinx.serialization.json.Json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true },
): blue.catbird.domain.model.StarterPack {
    val recordObj = record as? kotlinx.serialization.json.JsonObject
    val name = recordObj?.get("name")?.jsonPrimitive?.contentOrNull ?: uri.value
    val description = recordObj?.get("description")?.jsonPrimitive?.contentOrNull
    val descriptionFacets = recordObj?.get("descriptionFacets")
    val createdAt = recordObj?.get("createdAt")?.jsonPrimitive?.contentOrNull

    return blue.catbird.domain.model.StarterPack(
        uri = uri.value,
        cid = cid.value,
        name = name,
        description = description,
        descriptionFacets = descriptionFacets,
        creator = blue.catbird.domain.model.ListCreator(
            did = creator.did.toString(),
            handle = creator.handle.value,
            displayName = creator.displayName,
            avatarUrl = creator.avatar?.toString(),
        ),
        listUri = null,
        listItemCount = listItemCount?.toDisplayCount() ?: 0,
        feeds = emptyList(),
        joinedAllTimeCount = joinedAllTimeCount?.toDisplayCount() ?: 0,
        sampleMembers = emptyList(),
        createdAt = createdAt,
        indexedAt = indexedAt.value,
    )
}
