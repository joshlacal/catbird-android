package blue.catbird.data.repository

import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.domain.model.FollowPage
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.*
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber
import java.util.Date
import blue.catbird.petrel.core.types.*

data class ActorSearchProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?
)

data class SelfProfileRecord(
    val cid: String?,
    val record: JsonObject?
)

interface ProfileRepository {
    fun getMember(did: String): Flow<MemberEntity?>
    suspend fun fetchProfiles(dids: List<String>)
    suspend fun updateMemberProfile(did: String)
    suspend fun searchProfiles(query: String, limit: Int = 20): List<ActorSearchProfile>

    suspend fun getProfile(actor: String): Result<ProfileDetailed>
    suspend fun getAuthorFeed(actor: String, filter: String?, cursor: String?): Result<FeedPage>
    suspend fun getActorLikes(actor: String, cursor: String?, isCurrentUser: Boolean): Result<FeedPage>
    suspend fun getFollowers(actor: String, cursor: String?): Result<FollowPage>
    suspend fun getFollowing(actor: String, cursor: String?): Result<FollowPage>
    suspend fun getKnownFollowers(actor: String, cursor: String?): Result<FollowPage>
    suspend fun followUser(did: String): Result<String>
    suspend fun unfollowUser(followUri: String): Result<Unit>
    suspend fun blockUser(did: String): Result<String>
    suspend fun unblockUser(blockUri: String): Result<Unit>
    suspend fun muteUser(did: String): Result<Unit>
    suspend fun unmuteUser(did: String): Result<Unit>
    suspend fun updateProfile(
        displayName: String?,
        description: String?,
        avatar: ByteArray?,
        banner: ByteArray?
    ): Result<Unit>
    suspend fun getSelfProfileRecord(): Result<SelfProfileRecord>
    suspend fun uploadBlob(data: ByteArray): Result<Blob>
    suspend fun updateProfileRecord(record: JsonObject, swapRecord: String?): Result<Unit>
}

@Singleton
class ProfileRepositoryImpl @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val memberDao: MemberDao
) : ProfileRepository {

    override fun getMember(did: String): Flow<MemberEntity?> {
        return kotlinx.coroutines.flow.flowOf(null)
    }

    // ── AT Protocol profile APIs ─────────────────────────────────────────

    override suspend fun getProfile(actor: String): Result<ProfileDetailed> = runCatching {
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.actor.getProfile",
            queryParams = mapOf("actor" to actor),
            headers = mapOf("Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("getProfile failed with HTTP ${response.responseCode}")
        }
        val json = response.data?.jsonObject
            ?: throw IllegalStateException("getProfile returned null body")
        json.toProfileDetailed()
    }

    override suspend fun getAuthorFeed(
        actor: String,
        filter: String?,
        cursor: String?
    ): Result<FeedPage> = runCatching {
        val params = buildMap {
            put("actor", actor)
            put("limit", "30")
            if (filter != null) put("filter", filter)
            if (cursor != null) put("cursor", cursor)
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.feed.getAuthorFeed",
            queryParams = params,
            headers = mapOf("Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("getAuthorFeed failed with HTTP ${response.responseCode}")
        }
        val json = response.data?.jsonObject
            ?: throw IllegalStateException("getAuthorFeed returned null body")
        val feedCursor = json.stringOrNull("cursor")
        val posts = json["feed"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject.toFeedPost() }
        FeedPage(posts = posts, cursor = feedCursor, hasMore = feedCursor != null)
    }

    override suspend fun getActorLikes(
        actor: String,
        cursor: String?,
        isCurrentUser: Boolean
    ): Result<FeedPage> = runCatching {
        if (isCurrentUser) {
            val response = atProtoClient.app.bsky.feed.getActorLikes(
                AppBskyFeedGetActorLikesParameters(
                    actor = blue.catbird.petrel.core.types.ATIdentifier.parse(actor),
                    limit = 25,
                    cursor = cursor,
                )
            )
            if (response.responseCode !in 200..299) {
                throw IllegalStateException("getActorLikes failed with HTTP ${response.responseCode}")
            }
            val data = response.data
                ?: throw IllegalStateException("getActorLikes returned null body")
            return@runCatching FeedPage(
                posts = data.feed.mapNotNull { it.toDomainModel() },
                cursor = data.cursor,
                hasMore = data.cursor != null,
            )
        }

        val pdsUrl = resolveActorPdsUrl(actor)
        val pdsClient = ATProtoClient(pdsUrl)
        val recordsResponse = pdsClient.com.atproto.repo.listRecords(
            ComAtprotoRepoListRecordsParameters(
                repo = blue.catbird.petrel.core.types.ATIdentifier.parse(actor),
                collection = blue.catbird.petrel.core.types.NSID.parse("app.bsky.feed.like"),
                limit = 25,
                cursor = cursor,
                reverse = true,
            )
        )
        if (recordsResponse.responseCode !in 200..299) {
            throw IllegalStateException("listRecords(app.bsky.feed.like) failed with HTTP ${recordsResponse.responseCode}")
        }
        val records = recordsResponse.data
            ?: throw IllegalStateException("listRecords returned null body")
        val likedUris = records.records
            .mapNotNull { it.value.jsonObject["subject"]?.jsonObject?.stringOrNull("uri") }
        if (likedUris.isEmpty()) {
            return@runCatching FeedPage(emptyList(), records.cursor, records.cursor != null)
        }

        val hydrated = linkedMapOf<String, FeedPost>()
        likedUris.chunked(25).forEach { chunk ->
            val postsResponse = atProtoClient.app.bsky.feed.getPosts(
                AppBskyFeedGetPostsParameters(
                    uris = chunk.map { blue.catbird.petrel.core.types.ATProtocolURI(it) }
                )
            )
            if (postsResponse.responseCode in 200..299) {
                postsResponse.data?.posts.orEmpty().forEach { post ->
                    post.toDomainFeedPost()?.let { hydrated[it.uri] = it }
                }
            }
        }

        FeedPage(
            posts = likedUris.mapNotNull { hydrated[it] },
            cursor = records.cursor,
            hasMore = records.cursor != null,
        )
    }

    override suspend fun getFollowers(actor: String, cursor: String?): Result<FollowPage> =
        runCatching {
            val params = buildMap {
                put("actor", actor)
                put("limit", "50")
                if (cursor != null) put("cursor", cursor)
            }
            val response = atProtoClient.networkService.performRequest<JsonElement>(
                method = "GET",
                endpoint = "app.bsky.graph.getFollowers",
                queryParams = params,
                headers = mapOf("Accept" to "application/json")
            )
            if (response.responseCode !in 200..299) {
                throw IllegalStateException("getFollowers failed with HTTP ${response.responseCode}")
            }
            val json = response.data?.jsonObject
                ?: throw IllegalStateException("getFollowers returned null body")
            val pageCursor = json.stringOrNull("cursor")
            val profiles = json["followers"]?.jsonArray.orEmpty()
                .mapNotNull { it.jsonObject.toProfileView() }
            FollowPage(profiles = profiles, cursor = pageCursor, hasMore = pageCursor != null)
        }

    override suspend fun getFollowing(actor: String, cursor: String?): Result<FollowPage> =
        runCatching {
            val params = buildMap {
                put("actor", actor)
                put("limit", "50")
                if (cursor != null) put("cursor", cursor)
            }
            val response = atProtoClient.networkService.performRequest<JsonElement>(
                method = "GET",
                endpoint = "app.bsky.graph.getFollows",
                queryParams = params,
                headers = mapOf("Accept" to "application/json")
            )
            if (response.responseCode !in 200..299) {
                throw IllegalStateException("getFollows failed with HTTP ${response.responseCode}")
            }
            val json = response.data?.jsonObject
                ?: throw IllegalStateException("getFollows returned null body")
            val pageCursor = json.stringOrNull("cursor")
            val profiles = json["follows"]?.jsonArray.orEmpty()
                .mapNotNull { it.jsonObject.toProfileView() }
            FollowPage(profiles = profiles, cursor = pageCursor, hasMore = pageCursor != null)
        }

    override suspend fun getKnownFollowers(actor: String, cursor: String?): Result<FollowPage> =
        runCatching {
            val params = buildMap {
                put("actor", actor)
                put("limit", "50")
                if (cursor != null) put("cursor", cursor)
            }
            val response = atProtoClient.networkService.performRequest<JsonElement>(
                method = "GET",
                endpoint = "app.bsky.graph.getKnownFollowers",
                queryParams = params,
                headers = mapOf("Accept" to "application/json")
            )
            if (response.responseCode !in 200..299) {
                throw IllegalStateException("getKnownFollowers failed with HTTP ${response.responseCode}")
            }
            val json = response.data?.jsonObject
                ?: throw IllegalStateException("getKnownFollowers returned null body")
            val pageCursor = json.stringOrNull("cursor")
            val profiles = json["followers"]?.jsonArray.orEmpty()
                .mapNotNull { it.jsonObject.toProfileView() }
            FollowPage(profiles = profiles, cursor = pageCursor, hasMore = pageCursor != null)
        }

    override suspend fun followUser(did: String): Result<String> = runCatching {
        val myDid = atProtoClient.networkService.getDid()
            ?: throw IllegalStateException("Not authenticated")
        val now = java.time.Instant.now().toString()
        val body = kotlinx.serialization.json.buildJsonObject {
            put("repo", kotlinx.serialization.json.JsonPrimitive(myDid))
            put("collection", kotlinx.serialization.json.JsonPrimitive("app.bsky.graph.follow"))
            put("record", kotlinx.serialization.json.buildJsonObject {
                put("\$type", kotlinx.serialization.json.JsonPrimitive("app.bsky.graph.follow"))
                put("subject", kotlinx.serialization.json.JsonPrimitive(did))
                put("createdAt", kotlinx.serialization.json.JsonPrimitive(now))
            })
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "com.atproto.repo.createRecord",
            body = body,
            headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("followUser failed with HTTP ${response.responseCode}")
        }
        response.data?.jsonObject?.stringOrNull("uri")
            ?: throw IllegalStateException("followUser returned no URI")
    }

    override suspend fun unfollowUser(followUri: String): Result<Unit> = runCatching {
        deleteRecord(followUri)
    }

    override suspend fun blockUser(did: String): Result<String> = runCatching {
        val myDid = atProtoClient.networkService.getDid()
            ?: throw IllegalStateException("Not authenticated")
        val now = java.time.Instant.now().toString()
        val body = kotlinx.serialization.json.buildJsonObject {
            put("repo", kotlinx.serialization.json.JsonPrimitive(myDid))
            put("collection", kotlinx.serialization.json.JsonPrimitive("app.bsky.graph.block"))
            put("record", kotlinx.serialization.json.buildJsonObject {
                put("\$type", kotlinx.serialization.json.JsonPrimitive("app.bsky.graph.block"))
                put("subject", kotlinx.serialization.json.JsonPrimitive(did))
                put("createdAt", kotlinx.serialization.json.JsonPrimitive(now))
            })
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "com.atproto.repo.createRecord",
            body = body,
            headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("blockUser failed with HTTP ${response.responseCode}")
        }
        response.data?.jsonObject?.stringOrNull("uri")
            ?: throw IllegalStateException("blockUser returned no URI")
    }

    override suspend fun unblockUser(blockUri: String): Result<Unit> = runCatching {
        deleteRecord(blockUri)
    }

    override suspend fun muteUser(did: String): Result<Unit> = runCatching {
        val body = kotlinx.serialization.json.buildJsonObject {
            put("actor", kotlinx.serialization.json.JsonPrimitive(did))
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "app.bsky.graph.muteActor",
            body = body,
            headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("muteUser failed with HTTP ${response.responseCode}")
        }
    }

    override suspend fun unmuteUser(did: String): Result<Unit> = runCatching {
        val body = kotlinx.serialization.json.buildJsonObject {
            put("actor", kotlinx.serialization.json.JsonPrimitive(did))
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "app.bsky.graph.unmuteActor",
            body = body,
            headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("unmuteUser failed with HTTP ${response.responseCode}")
        }
    }

    override suspend fun updateProfile(
        displayName: String?,
        description: String?,
        avatar: ByteArray?,
        banner: ByteArray?
    ): Result<Unit> = runCatching {
        val myDid = atProtoClient.networkService.getDid()
            ?: throw IllegalStateException("Not authenticated")

        // Upload blobs if provided
        val avatarRef = avatar?.let { uploadBlob(it, "image/jpeg") }
        val bannerRef = banner?.let { uploadBlob(it, "image/jpeg") }

        // First get the existing profile record to preserve fields we're not changing
        val existing = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.actor.getProfile",
            queryParams = mapOf("actor" to myDid),
            headers = mapOf("Accept" to "application/json")
        ).data?.jsonObject

        val body = kotlinx.serialization.json.buildJsonObject {
            put("repo", kotlinx.serialization.json.JsonPrimitive(myDid))
            put("collection", kotlinx.serialization.json.JsonPrimitive("app.bsky.actor.profile"))
            put("rkey", kotlinx.serialization.json.JsonPrimitive("self"))
            put("record", kotlinx.serialization.json.buildJsonObject {
                put("\$type", kotlinx.serialization.json.JsonPrimitive("app.bsky.actor.profile"))
                put("displayName", kotlinx.serialization.json.JsonPrimitive(
                    displayName ?: existing?.stringOrNull("displayName") ?: ""
                ))
                put("description", kotlinx.serialization.json.JsonPrimitive(
                    description ?: existing?.stringOrNull("description") ?: ""
                ))
                if (avatarRef != null) {
                    put("avatar", avatarRef)
                }
                if (bannerRef != null) {
                    put("banner", bannerRef)
                }
            })
        }

        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "com.atproto.repo.putRecord",
            body = body,
            headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("updateProfile failed with HTTP ${response.responseCode}")
        }
    }

    override suspend fun getSelfProfileRecord(): Result<SelfProfileRecord> = runCatching {
        val myDid = atProtoClient.networkService.getDid()
            ?: throw IllegalStateException("Not authenticated")
        val response = atProtoClient.com.atproto.repo.getRecord(
            ComAtprotoRepoGetRecordParameters(
                repo = ATIdentifier.parse(myDid),
                collection = NSID.parse("app.bsky.actor.profile"),
                rkey = "self"
            )
        )
        if (response.responseCode == 404 || response.responseCode == 400) {
            return@runCatching SelfProfileRecord(null, null)
        }
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("getSelfProfileRecord failed with HTTP ${response.responseCode}")
        }
        val output = response.data
            ?: throw IllegalStateException("getSelfProfileRecord returned null body")
        SelfProfileRecord(
            cid = output.cid?.value,
            record = output.value.jsonObject
        )
    }

    override suspend fun uploadBlob(data: ByteArray): Result<Blob> = runCatching {
        val response = atProtoClient.com.atproto.repo.uploadBlob(
            ComAtprotoRepoUploadBlobInput(data = data)
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("uploadBlob failed with HTTP ${response.responseCode}")
        }
        response.data?.blob ?: throw IllegalStateException("uploadBlob returned no blob in response")
    }

    override suspend fun updateProfileRecord(
        record: JsonObject,
        swapRecord: String?
    ): Result<Unit> = runCatching {
        val myDid = atProtoClient.networkService.getDid()
            ?: throw IllegalStateException("Not authenticated")
        val response = atProtoClient.com.atproto.repo.putRecord(
            ComAtprotoRepoPutRecordInput(
                repo = ATIdentifier.parse(myDid),
                collection = NSID.parse("app.bsky.actor.profile"),
                rkey = "self",
                record = record,
                swapRecord = swapRecord?.let { CID(it) }
            )
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("updateProfileRecord failed with HTTP ${response.responseCode}")
        }
    }

    // ── Legacy methods ───────────────────────────────────────────────────

    override suspend fun fetchProfiles(dids: List<String>) {
        if (dids.isEmpty()) return

        try {
            dids.chunked(25).forEach { chunk ->
                val response = atProtoClient.networkService.performRequest<JsonElement>(
                    method = "GET",
                    endpoint = "app.bsky.actor.getProfiles",
                    queryItems = chunk.map { "actors" to it },
                    headers = mapOf("Accept" to "application/json")
                )

                val profiles = response.data
                    ?.jsonObject
                    ?.get("profiles")
                    ?.jsonArray
                    .orEmpty()

                profiles.forEach { element ->
                    val profile = element.jsonObject
                    memberDao.updateProfileInfoByDid(
                        did = profile.stringOrNull("did") ?: return@forEach,
                        handle = profile.stringOrNull("handle"),
                        displayName = profile.stringOrNull("displayName"),
                        avatar = profile.stringOrNull("avatar"),
                        updatedAt = Date()
                    )
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to fetch profiles for DIDs: $dids")
        }
    }

    override suspend fun updateMemberProfile(did: String) {
        fetchProfiles(listOf(did))
    }

    override suspend fun searchProfiles(query: String, limit: Int): List<ActorSearchProfile> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return emptyList()

        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.actor.searchActorsTypeahead",
            queryParams = mapOf(
                "q" to trimmedQuery,
                "limit" to limit.coerceIn(1, 100).toString()
            ),
            headers = mapOf("Accept" to "application/json")
        )

        if (response.responseCode !in 200..299) {
            throw IllegalStateException("Search failed with HTTP ${response.responseCode}")
        }

        return response.data
            ?.jsonObject
            ?.get("actors")
            ?.jsonArray
            .orEmpty()
            .mapNotNull { element ->
                val actor = element.jsonObject
                val did = actor.stringOrNull("did") ?: return@mapNotNull null
                val handle = actor.stringOrNull("handle") ?: return@mapNotNull null
                ActorSearchProfile(
                    did = did,
                    handle = handle,
                    displayName = actor.stringOrNull("displayName"),
                    avatarUrl = actor.stringOrNull("avatar")
                )
            }
    }

    // ── Private helpers ──────────────────────────────────────────────────

    private suspend fun deleteRecord(recordUri: String) {
        // AT URI format: at://did:plc:xxx/collection/rkey
        val parts = recordUri.removePrefix("at://").split("/")
        if (parts.size < 3) throw IllegalArgumentException("Invalid record URI: $recordUri")
        val repo = parts[0]
        val collection = parts[1]
        val rkey = parts[2]

        val body = kotlinx.serialization.json.buildJsonObject {
            put("repo", kotlinx.serialization.json.JsonPrimitive(repo))
            put("collection", kotlinx.serialization.json.JsonPrimitive(collection))
            put("rkey", kotlinx.serialization.json.JsonPrimitive(rkey))
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "com.atproto.repo.deleteRecord",
            body = body,
            headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("deleteRecord failed with HTTP ${response.responseCode}")
        }
    }

    private suspend fun uploadBlob(
        data: ByteArray,
        mimeType: String
    ): kotlinx.serialization.json.JsonElement {
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "com.atproto.repo.uploadBlob",
            body = data,
            headers = mapOf("Content-Type" to mimeType, "Accept" to "application/json")
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("uploadBlob failed with HTTP ${response.responseCode}")
        }
        return response.data?.jsonObject?.get("blob")
            ?: throw IllegalStateException("uploadBlob returned no blob reference")
    }

    private suspend fun resolveActorPdsUrl(actorDid: String): String {
        val response = atProtoClient.com.atproto.identity.resolveDid(
            ComAtprotoIdentityResolveDidParameters(
                did = blue.catbird.petrel.core.types.DID.parse(actorDid)
            )
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("resolveDid failed with HTTP ${response.responseCode}")
        }
        val didDoc = response.data?.didDoc?.jsonObject
            ?: throw IllegalStateException("resolveDid returned null DID document")
        val service = didDoc["service"]?.jsonArray.orEmpty()
            .map { it.jsonObject }
            .firstOrNull { svc ->
                svc.stringOrNull("id") == "#atproto_pds" ||
                    svc.stringOrNull("type") == "AtprotoPersonalDataServer"
            }
        return service?.stringOrNull("serviceEndpoint")
            ?: throw IllegalStateException("DID document has no PDS service endpoint")
    }

    // ── JSON mapping helpers ─────────────────────────────────────────────

    private fun JsonObject.toProfileDetailed(): ProfileDetailed {
        val viewer = this["viewer"]?.jsonObject
        val labels = this["labels"]?.jsonArray?.mapNotNull {
            it.jsonObject.stringOrNull("val")
        }.orEmpty()

        return ProfileDetailed(
            did = stringOrNull("did") ?: "",
            handle = stringOrNull("handle") ?: "",
            displayName = stringOrNull("displayName"),
            description = stringOrNull("description"),
            avatarUrl = stringOrNull("avatar"),
            bannerUrl = stringOrNull("banner"),
            followersCount = intOrNull("followersCount") ?: 0,
            followsCount = intOrNull("followsCount") ?: 0,
            postsCount = intOrNull("postsCount") ?: 0,
            isFollowing = viewer?.stringOrNull("following") != null,
            isFollowedBy = viewer?.stringOrNull("followedBy") != null,
            followUri = viewer?.stringOrNull("following"),
            isBlocked = viewer?.stringOrNull("blocking") != null,
            blockUri = viewer?.stringOrNull("blocking"),
            isMuted = viewer?.get("muted")?.jsonPrimitive?.booleanOrNull == true,
            labels = labels,
            indexedAt = stringOrNull("indexedAt"),
        )
    }

    private fun JsonObject.toProfileView(): ProfileView {
        val viewer = this["viewer"]?.jsonObject
        return ProfileView(
            did = stringOrNull("did") ?: "",
            handle = stringOrNull("handle") ?: "",
            displayName = stringOrNull("displayName"),
            avatarUrl = stringOrNull("avatar"),
            description = stringOrNull("description"),
            isFollowing = viewer?.stringOrNull("following") != null,
            followUri = viewer?.stringOrNull("following"),
            isFollowedBy = viewer?.stringOrNull("followedBy") != null,
        )
    }

    private fun JsonObject.toFeedPost(): FeedPost? {
        val post = this["post"]?.jsonObject ?: return null
        val authorObj = post["author"]?.jsonObject ?: return null
        val record = post["record"]?.jsonObject
        val viewer = post["viewer"]?.jsonObject
        val reply = this["reply"]?.jsonObject

        val author = FeedAuthor(
            did = authorObj.stringOrNull("did") ?: "",
            handle = authorObj.stringOrNull("handle") ?: "",
            displayName = authorObj.stringOrNull("displayName"),
            avatarUrl = authorObj.stringOrNull("avatar"),
        )

        return FeedPost(
            uri = post.stringOrNull("uri") ?: return null,
            cid = post.stringOrNull("cid") ?: return null,
            author = author,
            text = record?.stringOrNull("text") ?: "",
            indexedAt = post.stringOrNull("indexedAt") ?: "",
            replyCount = post.intOrNull("replyCount") ?: 0,
            repostCount = post.intOrNull("repostCount") ?: 0,
            likeCount = post.intOrNull("likeCount") ?: 0,
            quoteCount = post.intOrNull("quoteCount") ?: 0,
            isLiked = viewer?.stringOrNull("like") != null,
            isReposted = viewer?.stringOrNull("repost") != null,
            isBookmarked = false,
            likeUri = viewer?.stringOrNull("like"),
            repostUri = viewer?.stringOrNull("repost"),
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = if (reply != null) {
                val parentAuthorObj = reply["parent"]?.jsonObject?.get("author")?.jsonObject
                val rootAuthorObj = reply["root"]?.jsonObject?.get("author")?.jsonObject
                FeedReplyRef(
                    parentAuthor = parentAuthorObj?.let {
                        FeedAuthor(
                            did = it.stringOrNull("did") ?: "",
                            handle = it.stringOrNull("handle") ?: "",
                            displayName = it.stringOrNull("displayName"),
                            avatarUrl = it.stringOrNull("avatar"),
                        )
                    },
                    rootAuthor = rootAuthorObj?.let {
                        FeedAuthor(
                            did = it.stringOrNull("did") ?: "",
                            handle = it.stringOrNull("handle") ?: "",
                            displayName = it.stringOrNull("displayName"),
                            avatarUrl = it.stringOrNull("avatar"),
                        )
                    },
                )
            } else null,
        )
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.intOrNull(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull

    private fun AppBskyFeedDefsPostView.toDomainFeedPost(): FeedPost? {
        return try {
            FeedPost(
                uri = uri.value,
                cid = cid.value,
                author = author.toDomainModel(),
                text = record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: "",
                indexedAt = indexedAt.value,
                replyCount = replyCount ?: 0,
                repostCount = repostCount ?: 0,
                likeCount = likeCount ?: 0,
                quoteCount = quoteCount ?: 0,
                isLiked = viewer?.like != null,
                isReposted = viewer?.repost != null,
                isBookmarked = viewer?.bookmarked == true,
                likeUri = viewer?.like?.value,
                repostUri = viewer?.repost?.value,
                embed = embed?.toDomainModel(),
                labels = labels?.map { it.`val` } ?: emptyList(),
                reason = null,
                reply = null,
            )
        } catch (e: Exception) {
            Timber.e(e, "Failed to map liked PostView")
            null
        }
    }
}
