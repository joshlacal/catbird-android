package blue.catbird.data.repository

import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.mapper.toDomain
import blue.catbird.data.mapper.toProfileView
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FollowPage
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.SearchResults
import blue.catbird.domain.model.StarterPackPage
import blue.catbird.domain.model.StarterPackView
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyActorGetProfileParameters
import blue.catbird.petrel.generated.AppBskyActorGetProfilesParameters
import blue.catbird.petrel.generated.AppBskyActorSearchActorsTypeaheadParameters
import blue.catbird.petrel.generated.AppBskyFeedGetActorFeedsParameters
import blue.catbird.petrel.generated.AppBskyFeedGetActorLikesParameters
import blue.catbird.petrel.generated.AppBskyFeedGetAuthorFeedParameters
import blue.catbird.petrel.generated.AppBskyGraphGetActorStarterPacksParameters
import blue.catbird.petrel.generated.AppBskyGraphGetFollowersParameters
import blue.catbird.petrel.generated.AppBskyGraphGetFollowsParameters
import blue.catbird.petrel.generated.AppBskyGraphGetKnownFollowersParameters
import blue.catbird.petrel.generated.AppBskyGraphGetSuggestedFollowsByActorParameters
import blue.catbird.petrel.generated.AppBskyGraphMuteActorInput
import blue.catbird.petrel.generated.AppBskyGraphUnmuteActorInput
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getActorFeeds
import blue.catbird.petrel.generated.getActorLikes
import blue.catbird.petrel.generated.getActorStarterPacks
import blue.catbird.petrel.generated.getAuthorFeed
import blue.catbird.petrel.generated.getFollowers
import blue.catbird.petrel.generated.getFollows
import blue.catbird.petrel.generated.getKnownFollowers
import blue.catbird.petrel.generated.getProfile
import blue.catbird.petrel.generated.getProfiles
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.getSuggestedFollowsByActor
import blue.catbird.petrel.generated.muteActor
import blue.catbird.petrel.generated.putRecord
import blue.catbird.petrel.generated.resolveHandle
import blue.catbird.petrel.generated.searchActorsTypeahead
import blue.catbird.petrel.generated.unmuteActor
import blue.catbird.petrel.generated.uploadBlob
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

data class ActorSearchProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

data class SelfProfileRecord(
    val cid: String?,
    val record: JsonObject?,
)

interface ProfileRepository {
    fun getMember(did: String): Flow<MemberEntity?>

    suspend fun fetchProfiles(dids: List<String>)

    suspend fun fetchProfilesForOwner(
        ownerUserDID: String,
        dids: List<String>,
    )

    suspend fun updateMemberProfile(did: String)

    suspend fun searchProfiles(
        query: String,
        limit: Int = 20,
    ): List<ActorSearchProfile>

    suspend fun resolveHandle(handle: String): Result<String>

    suspend fun getProfile(actor: String): Result<ProfileDetailed>

    suspend fun getAuthorFeed(
        actor: String,
        filter: String?,
        cursor: String?,
        includePins: Boolean = false,
    ): Result<FeedPage>

    suspend fun getActorLikes(
        actor: String,
        cursor: String?,
        isCurrentUser: Boolean,
    ): Result<FeedPage>

    suspend fun getFollowers(
        actor: String,
        cursor: String?,
    ): Result<FollowPage>

    suspend fun getFollowing(
        actor: String,
        cursor: String?,
    ): Result<FollowPage>

    suspend fun getKnownFollowers(
        actor: String,
        cursor: String?,
    ): Result<FollowPage>

    suspend fun followUser(did: String): Result<String>

    suspend fun unfollowUser(followUri: String): Result<Unit>

    suspend fun blockUser(did: String): Result<String>

    suspend fun unblockUser(blockUri: String): Result<Unit>

    suspend fun muteUser(
        did: String,
        onlyReposts: Boolean = false,
    ): Result<Unit>

    suspend fun unmuteUser(did: String): Result<Unit>

    suspend fun setPinnedPost(
        uri: String?,
        cid: String?,
    ): Result<Unit>

    suspend fun setPinnedPost(
        postUri: String,
        postCid: String,
        pin: Boolean,
    ): Result<Unit> = setPinnedPost(if (pin) postUri else null, if (pin) postCid else null)

    suspend fun getActorFeeds(
        actor: String,
        cursor: String?,
    ): Result<SearchResults<FeedGenerator>>

    suspend fun getActorStarterPacks(
        actor: String,
        cursor: String?,
    ): Result<StarterPackPage>

    suspend fun getSuggestedFollows(actor: String): Result<List<ProfileView>>

    suspend fun updateProfile(
        displayName: String?,
        description: String?,
        avatar: ByteArray?,
        banner: ByteArray?,
    ): Result<Unit>

    suspend fun getSelfProfileRecord(): Result<SelfProfileRecord>

    suspend fun uploadBlob(data: ByteArray): Result<Blob>

    suspend fun updateProfileRecord(
        record: JsonObject,
        swapRecord: String?,
    ): Result<Unit>

    suspend fun setSelfLabel(
        did: String,
        value: String,
        enabled: Boolean,
    ): Result<Unit>

    suspend fun setLoggedOutVisibility(
        did: String,
        hidden: Boolean,
    ): Result<Unit>
}

@Singleton
class ProfileRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val followProgressGuideRepository: FollowProgressGuideRepository? = null,
    ) : ProfileRepository {
        private val cachedMembers = kotlinx.coroutines.flow.MutableStateFlow<Map<String, MemberEntity>>(emptyMap())

        override fun getMember(did: String): Flow<MemberEntity?> {
            val canonicalDid = MlsSdkManager.stripDidFragment(did)
            return kotlinx.coroutines.flow.flow {
                cachedMembers.collect { emit(it[did] ?: it[canonicalDid]) }
            }
        }

        override suspend fun resolveHandle(handle: String): Result<String> =
            runCatching {
                if (handle.startsWith("did:")) return@runCatching MlsSdkManager.stripDidFragment(handle)
                val response =
                    atProtoClient.com.atproto.identity.resolveHandle(
                        ComAtprotoIdentityResolveHandleParameters(handle = Handle(handle)),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("resolveHandle failed with HTTP ${response.responseCode}")
                }
                response.data?.did?.toString() ?: throw IllegalStateException("resolveHandle returned no DID")
            }

        /** Same handle/DID normalization for every actor-taking endpoint (trimmed handle, DID w/o fragment). */
        private fun normalizeActor(actor: String): String =
            if (actor.startsWith("did:", ignoreCase = true)) MlsSdkManager.stripDidFragment(actor) else actor.trim()

        override suspend fun getProfile(actor: String): Result<ProfileDetailed> =
            runCatching {
                val requestedActor = normalizeActor(actor)
                val requestDid = atProtoClient.networkService.getDid()?.let(MlsSdkManager::stripDidFragment)
                val response =
                    atProtoClient.app.bsky.actor.getProfile(
                        AppBskyActorGetProfileParameters(actor = ATIdentifier.parse(requestedActor)),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getProfile failed with HTTP ${response.responseCode}")
                }
                val profile = response.data?.toDomain() ?: throw IllegalStateException("getProfile returned null body")
                val matchesRequestedAccount =
                    !requestedActor.startsWith("did:", ignoreCase = true) ||
                        MlsSdkManager.canonicalDidEquals(requestedActor, profile.did)
                if (matchesRequestedAccount &&
                    !requestDid.isNullOrBlank() &&
                    MlsSdkManager.canonicalDidEquals(requestDid, profile.did)
                ) {
                    followProgressGuideRepository?.syncFollowCount(requestDid, profile.followsCount)
                }
                profile
            }

        override suspend fun getAuthorFeed(
            actor: String,
            filter: String?,
            cursor: String?,
            includePins: Boolean,
        ): Result<FeedPage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getAuthorFeed(
                        AppBskyFeedGetAuthorFeedParameters(
                            actor = ATIdentifier.parse(normalizeActor(actor)),
                            limit = 30,
                            cursor = cursor,
                            filter = filter,
                            includePins = includePins.takeIf { it },
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getAuthorFeed failed with HTTP ${response.responseCode}")
                }
                val data =
                    response.data
                        ?: throw IllegalStateException("getAuthorFeed returned null body")
                FeedPage(
                    posts = mapFeedPage(data.feed),
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun getActorLikes(
            actor: String,
            cursor: String?,
            isCurrentUser: Boolean,
        ): Result<FeedPage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getActorLikes(
                        AppBskyFeedGetActorLikesParameters(
                            actor = ATIdentifier.parse(actor),
                            limit = 25,
                            cursor = cursor,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getActorLikes failed with HTTP ${response.responseCode}")
                }
                val data =
                    response.data
                        ?: throw IllegalStateException("getActorLikes returned null body")
                FeedPage(
                    posts = mapFeedPage(data.feed),
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun getFollowers(
            actor: String,
            cursor: String?,
        ): Result<FollowPage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.getFollowers(
                        AppBskyGraphGetFollowersParameters(
                            actor = ATIdentifier.parse(actor),
                            limit = 50,
                            cursor = cursor,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getFollowers failed with HTTP ${response.responseCode}")
                }
                val data =
                    response.data
                        ?: throw IllegalStateException("getFollowers returned null body")
                FollowPage(
                    profiles = data.followers.map { it.toProfileView() },
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun getFollowing(
            actor: String,
            cursor: String?,
        ): Result<FollowPage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.getFollows(
                        AppBskyGraphGetFollowsParameters(
                            actor = ATIdentifier.parse(actor),
                            limit = 50,
                            cursor = cursor,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getFollows failed with HTTP ${response.responseCode}")
                }
                val data =
                    response.data
                        ?: throw IllegalStateException("getFollows returned null body")
                FollowPage(
                    profiles = data.follows.map { it.toProfileView() },
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun getKnownFollowers(
            actor: String,
            cursor: String?,
        ): Result<FollowPage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.getKnownFollowers(
                        AppBskyGraphGetKnownFollowersParameters(
                            actor = ATIdentifier.parse(actor),
                            limit = 50,
                            cursor = cursor,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getKnownFollowers failed with HTTP ${response.responseCode}")
                }
                val data =
                    response.data
                        ?: throw IllegalStateException("getKnownFollowers returned null body")
                FollowPage(
                    profiles = data.followers.map { it.toProfileView() },
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun followUser(did: String): Result<String> =
            runCatching {
                val myDid =
                    atProtoClient.networkService.getDid()
                        ?: throw IllegalStateException("Not authenticated")
                val now =
                    java.time.Instant
                        .now()
                        .toString()
                val record =
                    buildJsonObject {
                        put("\$type", JsonPrimitive("app.bsky.graph.follow"))
                        put("subject", JsonPrimitive(did))
                        put("createdAt", JsonPrimitive(now))
                    }
                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse("app.bsky.graph.follow"),
                            record = record,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("followUser failed with HTTP ${response.responseCode}")
                }
                val uri =
                    response.data?.uri?.value
                        ?: throw IllegalStateException("followUser returned no URI")
                followProgressGuideRepository?.recordFollow(myDid)
                uri
            }

        override suspend fun unfollowUser(followUri: String): Result<Unit> =
            runCatching {
                val recordOwnerDid =
                    followUri
                        .removePrefix("at://")
                        .split("/")
                        .firstOrNull()
                        ?.takeIf { it.startsWith("did:", ignoreCase = true) }
                        ?.let(MlsSdkManager::stripDidFragment)
                        ?: atProtoClient.networkService.getDid()?.let(MlsSdkManager::stripDidFragment)
                deleteRecord(followUri)
                if (!recordOwnerDid.isNullOrBlank()) {
                    followProgressGuideRepository?.recordUnfollow(recordOwnerDid)
                }
            }

        override suspend fun blockUser(did: String): Result<String> =
            runCatching {
                val myDid =
                    atProtoClient.networkService.getDid()
                        ?: throw IllegalStateException("Not authenticated")
                val now =
                    java.time.Instant
                        .now()
                        .toString()
                val record =
                    buildJsonObject {
                        put("\$type", JsonPrimitive("app.bsky.graph.block"))
                        put("subject", JsonPrimitive(did))
                        put("createdAt", JsonPrimitive(now))
                    }
                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse("app.bsky.graph.block"),
                            record = record,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("blockUser failed with HTTP ${response.responseCode}")
                }
                response.data?.uri?.value
                    ?: throw IllegalStateException("blockUser returned no URI")
            }

        override suspend fun unblockUser(blockUri: String): Result<Unit> =
            runCatching {
                deleteRecord(blockUri)
            }

        override suspend fun muteUser(
            did: String,
            onlyReposts: Boolean,
        ): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.muteActor(
                        AppBskyGraphMuteActorInput(
                            actor = ATIdentifier.parse(did),
                            onlyReposts = onlyReposts.takeIf { it },
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("muteUser failed with HTTP ${response.responseCode}")
                }
            }

        override suspend fun unmuteUser(did: String): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.unmuteActor(
                        AppBskyGraphUnmuteActorInput(
                            actor = ATIdentifier.parse(did),
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("unmuteUser failed with HTTP ${response.responseCode}")
                }
            }

        override suspend fun setPinnedPost(
            uri: String?,
            cid: String?,
        ): Result<Unit> =
            runCatching {
                val selfRecord = getSelfProfileRecord().getOrThrow()
                val base = selfRecord.record?.toMutableMap() ?: mutableMapOf()
                if (uri != null && cid != null) {
                    base["pinnedPost"] =
                        buildJsonObject {
                            put("uri", JsonPrimitive(uri))
                            put("cid", JsonPrimitive(cid))
                        }
                } else {
                    base.remove("pinnedPost")
                }
                updateProfileRecord(JsonObject(base), swapRecord = selfRecord.cid).getOrThrow()
            }

        override suspend fun getActorFeeds(
            actor: String,
            cursor: String?,
        ): Result<SearchResults<FeedGenerator>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getActorFeeds(
                        AppBskyFeedGetActorFeedsParameters(
                            actor = ATIdentifier.parse(actor),
                            limit = 50,
                            cursor = cursor,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getActorFeeds failed with HTTP ${response.responseCode}")
                }
                val data = response.data ?: throw IllegalStateException("getActorFeeds returned null body")
                val items =
                    data.feeds.map { gen ->
                        FeedGenerator(
                            uri = gen.uri.value,
                            cid = gen.cid.value,
                            did = gen.did.toString(),
                            creator = gen.creator.toProfileView(),
                            displayName = gen.displayName,
                            description = gen.description,
                            avatarUrl = gen.avatar?.toString(),
                            likeCount = gen.likeCount?.toDisplayCount() ?: 0,
                            isOnline = gen.acceptsInteractions ?: true,
                            isValid = true,
                        )
                    }
                SearchResults(
                    items = items,
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun getActorStarterPacks(
            actor: String,
            cursor: String?,
        ): Result<StarterPackPage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.getActorStarterPacks(
                        AppBskyGraphGetActorStarterPacksParameters(
                            actor = ATIdentifier.parse(actor),
                            limit = 50,
                            cursor = cursor,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getActorStarterPacks failed with HTTP ${response.responseCode}")
                }
                val data =
                    response.data
                        ?: throw IllegalStateException("getActorStarterPacks returned null body")
                val packs =
                    data.starterPacks.map { sp ->
                        val recordObj = sp.record as? JsonObject
                        val name = recordObj?.get("name")?.jsonPrimitive?.contentOrNull ?: sp.uri.value
                        StarterPackView(
                            uri = sp.uri.value,
                            cid = sp.cid.value,
                            name = name,
                            creatorDid = sp.creator.did.toString(),
                            creatorHandle = sp.creator.handle.toString(),
                            listItemCount = sp.listItemCount?.toDisplayCount() ?: 0,
                            joinedWeekCount = sp.joinedWeekCount?.toDisplayCount() ?: 0,
                            avatarUrls = emptyList(),
                        )
                    }
                StarterPackPage(
                    packs = packs,
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun getSuggestedFollows(actor: String): Result<List<ProfileView>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.getSuggestedFollowsByActor(
                        AppBskyGraphGetSuggestedFollowsByActorParameters(
                            actor = ATIdentifier.parse(actor),
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getSuggestedFollowsByActor failed with HTTP ${response.responseCode}")
                }
                val data =
                    response.data
                        ?: throw IllegalStateException("getSuggestedFollowsByActor returned null body")
                data.suggestions
                    .map { it.toProfileView() }
                    .filter { !it.isFollowing }
            }

        override suspend fun updateProfile(
            displayName: String?,
            description: String?,
            avatar: ByteArray?,
            banner: ByteArray?,
        ): Result<Unit> =
            runCatching {
                val myDid =
                    atProtoClient.networkService.getDid()
                        ?: throw IllegalStateException("Not authenticated")

                val avatarBlob = avatar?.let { uploadBlob(it).getOrThrow() }
                val bannerBlob = banner?.let { uploadBlob(it).getOrThrow() }

                val existing = getSelfProfileRecord().getOrNull()
                val existingRecord = existing?.record

                val body =
                    buildJsonObject {
                        put("\$type", JsonPrimitive("app.bsky.actor.profile"))
                        put(
                            "displayName",
                            JsonPrimitive(
                                displayName ?: existingRecord?.get("displayName")?.jsonPrimitive?.contentOrNull ?: "",
                            ),
                        )
                        put(
                            "description",
                            JsonPrimitive(
                                description ?: existingRecord?.get("description")?.jsonPrimitive?.contentOrNull ?: "",
                            ),
                        )
                        if (avatarBlob != null) {
                            put("avatar", avatarBlob.toJsonElement())
                        } else if (existingRecord?.containsKey("avatar") == true) {
                            existingRecord["avatar"]?.let { put("avatar", it) }
                        }
                        if (bannerBlob != null) {
                            put("banner", bannerBlob.toJsonElement())
                        } else if (existingRecord?.containsKey("banner") == true) {
                            existingRecord["banner"]?.let { put("banner", it) }
                        }
                        // Preserve unknown fields like pinnedPost
                        existingRecord?.forEach { (key, value) ->
                            if (key !in setOf("\$type", "displayName", "description", "avatar", "banner")) {
                                put(key, value)
                            }
                        }
                    }

                updateProfileRecord(body, swapRecord = existing?.cid).getOrThrow()
            }

        override suspend fun getSelfProfileRecord(): Result<SelfProfileRecord> =
            runCatching {
                val myDid =
                    atProtoClient.networkService.getDid()
                        ?: throw IllegalStateException("Not authenticated")
                val response =
                    atProtoClient.com.atproto.repo.getRecord(
                        ComAtprotoRepoGetRecordParameters(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse("app.bsky.actor.profile"),
                            rkey = "self",
                        ),
                    )
                if (response.responseCode == 404 || response.responseCode == 400) {
                    return@runCatching SelfProfileRecord(null, null)
                }
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getSelfProfileRecord failed with HTTP ${response.responseCode}")
                }
                val output =
                    response.data
                        ?: throw IllegalStateException("getSelfProfileRecord returned null body")
                SelfProfileRecord(
                    cid = output.cid?.value,
                    record = output.value.jsonObject,
                )
            }

        override suspend fun uploadBlob(data: ByteArray): Result<Blob> =
            runCatching {
                val response =
                    atProtoClient.com.atproto.repo.uploadBlob(
                        ComAtprotoRepoUploadBlobInput(data = data),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("uploadBlob failed with HTTP ${response.responseCode}")
                }
                response.data?.blob ?: throw IllegalStateException("uploadBlob returned no blob in response")
            }

        override suspend fun updateProfileRecord(
            record: JsonObject,
            swapRecord: String?,
        ): Result<Unit> =
            runCatching {
                val myDid =
                    atProtoClient.networkService.getDid()
                        ?: throw IllegalStateException("Not authenticated")
                val response =
                    atProtoClient.com.atproto.repo.putRecord(
                        ComAtprotoRepoPutRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse("app.bsky.actor.profile"),
                            rkey = "self",
                            record = record,
                            swapRecord = swapRecord?.let { CID(it) },
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("updateProfileRecord failed with HTTP ${response.responseCode}")
                }
            }

        override suspend fun setSelfLabel(
            did: String,
            value: String,
            enabled: Boolean,
        ): Result<Unit> =
            runCatching {
                val selfRecord = getSelfProfileRecord().getOrThrow()
                val currentObj =
                    selfRecord.record ?: buildJsonObject {
                        put("\$type", "app.bsky.actor.profile")
                    }
                val currentLabelsObj = currentObj["labels"] as? JsonObject
                val currentValuesArray =
                    (currentLabelsObj?.get("values") as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? JsonObject)?.get("val")?.jsonPrimitive?.contentOrNull }
                        .orEmpty()
                        .toMutableList()

                if (enabled) {
                    if (value !in currentValuesArray) {
                        currentValuesArray.add(value)
                    }
                } else {
                    currentValuesArray.remove(value)
                }

                val updatedMap = currentObj.toMutableMap()
                if (currentValuesArray.isEmpty()) {
                    updatedMap.remove("labels")
                } else {
                    val labelElements =
                        currentValuesArray.map { v ->
                            buildJsonObject { put("val", v) }
                        }
                    val newLabelsObj =
                        buildJsonObject {
                            put("\$type", "com.atproto.label.defs#selfLabels")
                            put("values", kotlinx.serialization.json.JsonArray(labelElements))
                        }
                    updatedMap["labels"] = newLabelsObj
                }

                updateProfileRecord(JsonObject(updatedMap), swapRecord = selfRecord.cid).getOrThrow()
            }

        override suspend fun setLoggedOutVisibility(
            did: String,
            hidden: Boolean,
        ): Result<Unit> = setSelfLabel(did, "!no-unauthenticated", hidden)

        // ── Legacy methods ───────────────────────────────────────────────────

        override suspend fun fetchProfiles(dids: List<String>) {
            if (dids.isEmpty()) return

            val ownerUserDID = atProtoClient.networkService.getDid()
            if (ownerUserDID.isNullOrBlank()) {
                Timber.e("Cannot hydrate MLS profiles without authenticated owner")
                return
            }
            fetchProfilesForOwner(ownerUserDID, dids)
        }

        override suspend fun fetchProfilesForOwner(
            ownerUserDID: String,
            dids: List<String>,
        ) {
            val normalizedOwner = MlsSdkManager.stripDidFragment(ownerUserDID)
            val normalizedDids =
                dids
                    .map { MlsSdkManager.stripDidFragment(it) }
                    .filter { it.isNotBlank() }
                    .distinct()
            if (normalizedDids.isEmpty()) return
            val authenticatedOwner = atProtoClient.networkService.getDid()?.let { MlsSdkManager.stripDidFragment(it) }
            if (normalizedOwner.isBlank() || authenticatedOwner != normalizedOwner) {
                throw IllegalStateException("MLS profile owner does not match authenticated network tenant")
            }

            try {
                normalizedDids.chunked(25).forEach { chunk ->
                    val response =
                        atProtoClient.app.bsky.actor.getProfiles(
                            AppBskyActorGetProfilesParameters(
                                actors = chunk.map { ATIdentifier.parse(it) },
                            ),
                        )
                    if (response.responseCode in 200..299) {
                        val now = Date()
                        val updated = cachedMembers.value.toMutableMap()
                        response.data?.profiles.orEmpty().forEach { profile ->
                            val didStr = profile.did.toString()
                            updated[didStr] =
                                MemberEntity(
                                    memberID = didStr,
                                    conversationID = "",
                                    currentUserDID = ownerUserDID,
                                    did = didStr,
                                    handle = profile.handle.toString(),
                                    displayName = profile.displayName,
                                    avatar = profile.avatar?.toString(),
                                    leafIndex = 0,
                                    addedAt = now,
                                    updatedAt = now,
                                )
                        }
                        cachedMembers.value = updated
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch profiles for DIDs: $dids")
            }
        }

        override suspend fun updateMemberProfile(did: String) {
            fetchProfiles(listOf(did))
        }

        override suspend fun searchProfiles(
            query: String,
            limit: Int,
        ): List<ActorSearchProfile> {
            val trimmedQuery = query.trim()
            if (trimmedQuery.isEmpty()) return emptyList()

            val response =
                atProtoClient.app.bsky.actor.searchActorsTypeahead(
                    AppBskyActorSearchActorsTypeaheadParameters(
                        q = trimmedQuery,
                        limit = limit.coerceIn(1, 100),
                    ),
                )

            if (response.responseCode !in 200..299) {
                return emptyList()
            }

            return response.data?.actors.orEmpty().map { actor ->
                ActorSearchProfile(
                    did = actor.did.toString(),
                    handle = actor.handle.toString(),
                    displayName = actor.displayName,
                    avatarUrl = actor.avatar?.toString(),
                )
            }
        }

        // ── Private helpers ──────────────────────────────────────────────────

        private suspend fun deleteRecord(recordUri: String) {
            val parts = recordUri.removePrefix("at://").split("/")
            if (parts.size < 3) throw IllegalArgumentException("Invalid record URI: $recordUri")
            val repo = parts[0]
            val collection = parts[1]
            val rkey = parts[2]

            val response =
                atProtoClient.com.atproto.repo.deleteRecord(
                    ComAtprotoRepoDeleteRecordInput(
                        repo = ATIdentifier.parse(repo),
                        collection = NSID.parse(collection),
                        rkey = rkey,
                    ),
                )
            if (response.responseCode !in 200..299) {
                throw IllegalStateException("deleteRecord failed with HTTP ${response.responseCode}")
            }
        }

        private fun Blob.toJsonElement(): JsonElement =
            buildJsonObject {
                put("\$type", JsonPrimitive("blob"))
                put(
                    "ref",
                    buildJsonObject {
                        put("\$link", JsonPrimitive(ref.toString()))
                    },
                )
                put("mimeType", JsonPrimitive(mimeType))
                put("size", JsonPrimitive(size))
            }
    }
