package blue.catbird.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.mapper.toDomain
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ListWithMembers
import blue.catbird.domain.model.ListWithMembership
import blue.catbird.domain.model.ListsPage
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyFeedGetListFeedParameters
import blue.catbird.petrel.generated.AppBskyGraphDefsListItemView
import blue.catbird.petrel.generated.AppBskyGraphDefsListView
import blue.catbird.petrel.generated.AppBskyGraphGetListParameters
import blue.catbird.petrel.generated.AppBskyGraphGetListsParameters
import blue.catbird.petrel.generated.AppBskyGraphGetListsWithMembershipParameters
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesCreate
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesDelete
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsParameters
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobInput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getList
import blue.catbird.petrel.generated.getListFeed
import blue.catbird.petrel.generated.getLists
import blue.catbird.petrel.generated.getListsWithMembership
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.listRecords
import blue.catbird.petrel.generated.putRecord
import blue.catbird.petrel.generated.uploadBlob
import blue.catbird.services.media.ImageCompressor
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Suppress("TooManyFunctions")
interface ListRepository {
    suspend fun getUserLists(
        actor: String,
        cursor: String? = null,
    ): Result<ListsPage>

    suspend fun getAllUserLists(actor: String): Result<List<AppList>>

    suspend fun getList(
        listUri: String,
        cursor: String? = null,
    ): Result<ListWithMembers>

    suspend fun getListFeed(
        listUri: String,
        cursor: String? = null,
    ): Result<FeedPage>

    suspend fun createList(
        name: String,
        purpose: ListPurpose,
        description: String? = null,
        avatar: ByteArray? = null,
    ): Result<String>

    suspend fun updateList(
        listUri: String,
        name: String? = null,
        description: String? = null,
        newAvatar: ByteArray? = null,
        clearAvatar: Boolean = false,
    ): Result<Unit>

    suspend fun deleteList(listUri: String): Result<Unit>

    suspend fun addMember(
        listUri: String,
        did: String,
    ): Result<String>

    suspend fun addMembersBatch(
        listUri: String,
        dids: List<String>,
    ): Result<Unit>

    suspend fun removeMember(itemUri: String): Result<Unit>

    suspend fun awaitListVisible(
        listUri: String,
        predicate: (AppList) -> Boolean,
    ): Boolean

    suspend fun getListsWithMembership(
        actorDid: String,
        cursor: String? = null,
    ): Result<Pair<List<ListWithMembership>, String?>>
}

@Singleton
class ListRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val sessionManager: SessionManager,
        private val imageCompressor: ImageCompressor? = null,
    ) : ListRepository {
        /**
         * Test hook for overriding avatar EXIF-strip/compression in pure JVM unit tests
         * where Android's [BitmapFactory] is unavailable.
         */
        internal var avatarCompressor: (suspend (ByteArray) -> ByteArray)? = null

        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            }

        private val currentDid: String
            get() =
                sessionManager.getSession()?.did
                    ?: throw IllegalStateException("No active session")

        override suspend fun getUserLists(
            actor: String,
            cursor: String?,
        ): Result<ListsPage> =
            runCatching {
                val params =
                    AppBskyGraphGetListsParameters(
                        actor = ATIdentifier.parse(actor),
                        limit = 50,
                        cursor = cursor,
                    )
                val response =
                    atProtoClient.app.bsky.graph
                        .getLists(params)
                val output =
                    response.data
                        ?: throw IllegalStateException("Empty lists response (HTTP ${response.responseCode})")

                ListsPage(
                    lists = output.lists.map { it.toAppList(json) },
                    cursor = output.cursor,
                    hasMore = output.cursor != null,
                )
            }

        override suspend fun getAllUserLists(actor: String): Result<List<AppList>> =
            runCatching {
                val accumulated = mutableListOf<AppList>()
                var currentCursor: String? = null
                var hasMore = true

                while (hasMore) {
                    val pageResult = getUserLists(actor, currentCursor).getOrThrow()
                    accumulated.addAll(pageResult.lists)
                    currentCursor = pageResult.cursor
                    hasMore = pageResult.hasMore && currentCursor != null
                }

                accumulated
            }

        override suspend fun getList(
            listUri: String,
            cursor: String?,
        ): Result<ListWithMembers> =
            runCatching {
                val params =
                    AppBskyGraphGetListParameters(
                        list = ATProtocolURI(listUri),
                        limit = 50,
                        cursor = cursor,
                    )
                val response =
                    atProtoClient.app.bsky.graph
                        .getList(params)
                val output =
                    response.data
                        ?: throw IllegalStateException("Empty list response (HTTP ${response.responseCode})")

                ListWithMembers(
                    list = output.list.toAppList(json),
                    members =
                        output.items.map { item ->
                            item.toDomainMember()
                        },
                    cursor = output.cursor,
                    hasMore = output.cursor != null,
                )
            }

        override suspend fun getListFeed(
            listUri: String,
            cursor: String?,
        ): Result<FeedPage> =
            runCatching {
                val params =
                    AppBskyFeedGetListFeedParameters(
                        list = ATProtocolURI(listUri),
                        limit = 50,
                        cursor = cursor,
                    )
                val response =
                    atProtoClient.app.bsky.feed
                        .getListFeed(params)
                val output =
                    response.data
                        ?: throw IllegalStateException("Empty feed response (HTTP ${response.responseCode})")

                FeedPage(
                    posts = mapFeedPage(output.feed),
                    cursor = output.cursor,
                    hasMore = output.cursor != null,
                )
            }

        override suspend fun createList(
            name: String,
            purpose: ListPurpose,
            description: String?,
            avatar: ByteArray?,
        ): Result<String> =
            runCatching {
                val avatarBlob = avatar?.let { uploadAvatarBlob(it) }

                val record =
                    buildJsonObject {
                        put("\$type", "app.bsky.graph.list")
                        put("purpose", purpose.apiValue)
                        put("name", name)
                        if (!description.isNullOrBlank()) put("description", description)
                        if (avatarBlob != null) put("avatar", avatarBlob)
                        put("createdAt", Instant.now().toString())
                    }

                val input =
                    ComAtprotoRepoCreateRecordInput(
                        repo = ATIdentifier.parse(currentDid),
                        collection = NSID.parse("app.bsky.graph.list"),
                        record = record,
                    )
                val response =
                    atProtoClient.com.atproto.repo
                        .createRecord(input)
                val output =
                    response.data
                        ?: throw IllegalStateException("Failed to create list (HTTP ${response.responseCode})")
                val createdUri = output.uri.value

                // Best effort poll
                awaitListVisible(createdUri) { true }

                createdUri
            }

        override suspend fun updateList(
            listUri: String,
            name: String?,
            description: String?,
            newAvatar: ByteArray?,
            clearAvatar: Boolean,
        ): Result<Unit> =
            runCatching {
                val rkey = listUri.substringAfterLast("/")
                val repo = ATIdentifier.parse(currentDid)
                val collection = NSID.parse("app.bsky.graph.list")

                // Fetch current record to preserve createdAt, purpose, facets, etc.
                val existingResp =
                    atProtoClient.com.atproto.repo.getRecord(
                        ComAtprotoRepoGetRecordParameters(
                            repo = repo,
                            collection = collection,
                            rkey = rkey,
                        ),
                    )
                val existingRecord =
                    existingResp.data?.value?.jsonObject
                        ?: throw IllegalStateException("Failed to fetch existing list record")

                val existingPurpose =
                    existingRecord["purpose"]?.jsonPrimitive?.contentOrNull
                        ?: ListPurpose.CURATE_LIST.apiValue
                val existingCreatedAt =
                    existingRecord["createdAt"]?.jsonPrimitive?.contentOrNull
                        ?: Instant.now().toString()
                val existingFacets = existingRecord["descriptionFacets"]
                val existingAvatar = existingRecord["avatar"]

                val updatedAvatar =
                    when {
                        clearAvatar -> null
                        newAvatar != null -> uploadAvatarBlob(newAvatar)
                        else -> existingAvatar
                    }

                val record =
                    buildJsonObject {
                        put("\$type", "app.bsky.graph.list")
                        put("purpose", existingPurpose)
                        put("name", name ?: existingRecord["name"]?.jsonPrimitive?.contentOrNull ?: "")
                        val desc = description ?: existingRecord["description"]?.jsonPrimitive?.contentOrNull
                        if (!desc.isNullOrBlank()) put("description", desc)
                        if (existingFacets != null && description == null) put("descriptionFacets", existingFacets)
                        if (updatedAvatar != null) put("avatar", updatedAvatar)
                        put("createdAt", existingCreatedAt)
                    }

                val input =
                    ComAtprotoRepoPutRecordInput(
                        repo = repo,
                        collection = collection,
                        rkey = rkey,
                        record = record,
                    )
                val response =
                    atProtoClient.com.atproto.repo
                        .putRecord(input)
                if (response.data == null) {
                    throw IllegalStateException("Failed to update list (HTTP ${response.responseCode})")
                }

                awaitListVisible(listUri) { true }
            }

        override suspend fun deleteList(listUri: String): Result<Unit> =
            runCatching {
                val listRkey = listUri.substringAfterLast("/")
                val repo = ATIdentifier.parse(currentDid)
                val listitemCollection = NSID.parse("app.bsky.graph.listitem")
                val listCollection = NSID.parse("app.bsky.graph.list")

                // 1. Enumerate all listitems and filter by target listUri
                val itemRkeysToDelete = mutableListOf<String>()
                var cursor: String? = null
                var pages = 0

                while (pages < 100) {
                    val listRecordsResp =
                        atProtoClient.com.atproto.repo.listRecords(
                            ComAtprotoRepoListRecordsParameters(
                                repo = repo,
                                collection = listitemCollection,
                                limit = 100,
                                cursor = cursor,
                            ),
                        )
                    val data = listRecordsResp.data ?: break
                    for (rec in data.records) {
                        val recordObj = rec.value as? JsonObject
                        val targetList = recordObj?.get("list")?.jsonPrimitive?.contentOrNull
                        if (targetList == listUri) {
                            itemRkeysToDelete.add(rec.uri.value.substringAfterLast("/"))
                        }
                    }
                    cursor = data.cursor
                    if (cursor == null || data.records.isEmpty()) break
                    pages++
                }

                // 2. Batch delete listitems and list record chunked at 10
                val allDeletes = mutableListOf<ComAtprotoRepoApplyWritesInputWritesUnion>()
                for (itemRkey in itemRkeysToDelete) {
                    allDeletes.add(
                        ComAtprotoRepoApplyWritesInputWritesUnion.Delete(
                            ComAtprotoRepoApplyWritesDelete(
                                collection = listitemCollection,
                                rkey = itemRkey,
                            ),
                        ),
                    )
                }
                allDeletes.add(
                    ComAtprotoRepoApplyWritesInputWritesUnion.Delete(
                        ComAtprotoRepoApplyWritesDelete(
                            collection = listCollection,
                            rkey = listRkey,
                        ),
                    ),
                )

                allDeletes.chunked(10).forEach { chunk ->
                    atProtoClient.com.atproto.repo.applyWrites(
                        ComAtprotoRepoApplyWritesInput(
                            repo = repo,
                            writes = chunk,
                        ),
                    )
                }
            }

        override suspend fun addMember(
            listUri: String,
            did: String,
        ): Result<String> =
            runCatching {
                val record =
                    buildJsonObject {
                        put("\$type", "app.bsky.graph.listitem")
                        put("subject", did)
                        put("list", listUri)
                        put("createdAt", Instant.now().toString())
                    }
                val input =
                    ComAtprotoRepoCreateRecordInput(
                        repo = ATIdentifier.parse(currentDid),
                        collection = NSID.parse("app.bsky.graph.listitem"),
                        record = record,
                    )
                val response =
                    atProtoClient.com.atproto.repo
                        .createRecord(input)
                val output =
                    response.data
                        ?: throw IllegalStateException("Failed to add member (HTTP ${response.responseCode})")
                output.uri.value
            }

        override suspend fun addMembersBatch(
            listUri: String,
            dids: List<String>,
        ): Result<Unit> =
            runCatching {
                val uniqueDids = dids.distinct()
                if (uniqueDids.isEmpty()) return@runCatching

                val repo = ATIdentifier.parse(currentDid)
                val listItemCollection = NSID.parse("app.bsky.graph.listitem")
                val createdAt = Instant.now().toString()
                val writes =
                    uniqueDids.map { did ->
                        val record =
                            buildJsonObject {
                                put("\$type", "app.bsky.graph.listitem")
                                put("subject", did)
                                put("list", listUri)
                                put("createdAt", createdAt)
                            }
                        ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                            ComAtprotoRepoApplyWritesCreate(
                                collection = listItemCollection,
                                rkey = null,
                                value = record,
                            ),
                        )
                    }

                writes.chunked(50).forEach { chunk ->
                    val resp =
                        atProtoClient.com.atproto.repo.applyWrites(
                            ComAtprotoRepoApplyWritesInput(
                                repo = repo,
                                writes = chunk,
                            ),
                        )
                    if (resp.responseCode !in 200..299) {
                        throw IllegalStateException(
                            "Failed to add list members chunk (HTTP ${resp.responseCode}: ${resp.errorBody})",
                        )
                    }
                }
            }

        override suspend fun removeMember(itemUri: String): Result<Unit> =
            runCatching {
                val rkey = itemUri.substringAfterLast("/")
                val input =
                    ComAtprotoRepoDeleteRecordInput(
                        repo = ATIdentifier.parse(currentDid),
                        collection = NSID.parse("app.bsky.graph.listitem"),
                        rkey = rkey,
                    )
                atProtoClient.com.atproto.repo
                    .deleteRecord(input)
            }

        override suspend fun awaitListVisible(
            listUri: String,
            predicate: (AppList) -> Boolean,
        ): Boolean {
            repeat(5) {
                val res = getList(listUri).getOrNull()
                if (res != null && predicate(res.list)) {
                    return true
                }
                delay(1000)
            }
            return false
        }

        override suspend fun getListsWithMembership(
            actorDid: String,
            cursor: String?,
        ): Result<Pair<List<ListWithMembership>, String?>> =
            runCatching {
                val params =
                    AppBskyGraphGetListsWithMembershipParameters(
                        actor = ATIdentifier.parse(actorDid),
                        limit = 50,
                        cursor = cursor,
                    )
                val response =
                    atProtoClient.app.bsky.graph
                        .getListsWithMembership(params)
                val output =
                    response.data
                        ?: throw IllegalStateException("Empty listsWithMembership response (HTTP ${response.responseCode})")

                val mapped =
                    output.listsWithMembership
                        .map { entry ->
                            ListWithMembership(
                                list = entry.list.toAppList(json),
                                membershipItemUri = entry.listItem?.uri?.value,
                            )
                        }.filter { it.list.purpose != ListPurpose.REFERENCE_LIST }

                mapped to output.cursor
            }

        private suspend fun uploadAvatarBlob(data: ByteArray): JsonElement {
            val sanitizedBytes = sanitizeAvatarBytes(data)
            val response =
                atProtoClient.com.atproto.repo.uploadBlob(
                    ComAtprotoRepoUploadBlobInput(data = sanitizedBytes),
                )
            val blob =
                response.data?.blob
                    ?: throw IllegalStateException("Failed to upload avatar blob (HTTP ${response.responseCode})")
            return json.encodeToJsonElement(blob)
        }

        private suspend fun sanitizeAvatarBytes(rawBytes: ByteArray): ByteArray =
            avatarCompressor?.invoke(rawBytes)
                ?: imageCompressor?.compressByteArray(rawBytes)
                ?: stripExifAndCompressAvatar(rawBytes)

        private fun stripExifAndCompressAvatar(
            rawBytes: ByteArray,
            maxDimension: Int = AVATAR_MAX_DIMENSION_PX,
            maxBytes: Int = AVATAR_MAX_BYTES,
        ): ByteArray {
            require(rawBytes.isNotEmpty()) { "Avatar image bytes cannot be empty" }
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOptions)
            require(boundsOptions.outWidth > 0 && boundsOptions.outHeight > 0) {
                "Avatar file could not be decoded as a valid image"
            }
            val decodeOptions =
                BitmapFactory.Options().apply {
                    inSampleSize = computeAvatarSampleSize(boundsOptions.outWidth, boundsOptions.outHeight, maxDimension)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            val decoded =
                checkNotNull(BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)) {
                    "Failed to decode avatar image bitmap"
                }
            val scaled = scaleAvatarBitmap(decoded, maxDimension)
            return try {
                encodeAvatarUnderLimit(scaled, maxBytes)
            } finally {
                scaled.recycle()
            }
        }

        private fun computeAvatarSampleSize(
            origWidth: Int,
            origHeight: Int,
            maxDimension: Int,
        ): Int {
            var inSampleSize = 1
            val halfWidth = origWidth / 2
            val halfHeight = origHeight / 2
            while (halfWidth / inSampleSize >= maxDimension && halfHeight / inSampleSize >= maxDimension) {
                inSampleSize *= 2
            }
            return inSampleSize
        }

        private fun scaleAvatarBitmap(
            decoded: Bitmap,
            maxDimension: Int,
        ): Bitmap {
            val scale = maxOf(decoded.width.toFloat() / maxDimension, decoded.height.toFloat() / maxDimension, 1f)
            val targetWidth = (decoded.width / scale).toInt().coerceAtLeast(1)
            val targetHeight = (decoded.height / scale).toInt().coerceAtLeast(1)
            return if (decoded.width != targetWidth || decoded.height != targetHeight) {
                decoded.scale(targetWidth, targetHeight).also {
                    if (it != decoded) decoded.recycle()
                }
            } else {
                decoded
            }
        }

        private fun encodeAvatarUnderLimit(
            scaled: Bitmap,
            maxBytes: Int,
        ): ByteArray {
            var quality = 85
            var output = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
            while (output.size() > maxBytes && quality > 20) {
                quality -= 10
                output = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
            }
            val finalBytes = output.toByteArray()
            check(finalBytes.size <= maxBytes) {
                "Avatar image exceeds maximum allowed size (${finalBytes.size} > $maxBytes)"
            }
            return finalBytes
        }

        companion object {
            private const val AVATAR_MAX_DIMENSION_PX = 512
            private const val AVATAR_MAX_BYTES = 900 * 1024
        }
    }

internal fun AppBskyGraphDefsListView.toAppList(json: Json = Json { ignoreUnknownKeys = true }): AppList {
    val labelsList = labels?.map { it.`val` } ?: emptyList()
    val facetsJson = descriptionFacets?.let { json.encodeToJsonElement(it) }

    return AppList(
        uri = uri.value,
        cid = cid.value,
        name = name,
        purpose = ListPurpose.fromApiValue(purpose.value),
        description = description,
        avatarUrl = avatar?.toString(),
        creator =
            ListCreator(
                did = creator.did.toString(),
                handle = creator.handle.value,
                displayName = creator.displayName,
                avatarUrl = creator.avatar?.toString(),
            ),
        memberCount = listItemCount?.toDisplayCount() ?: 0,
        indexedAt = indexedAt.value,
        descriptionFacets = facetsJson,
        createdAt = null,
        isMuted = viewer?.muted == true,
        blockedUri = viewer?.blocked?.value ?: viewer?.blocked?.toString(),
        labels = labelsList,
        creatorBlockedByViewer = creator.viewer?.blocking != null,
        creatorBlockingViewer = creator.viewer?.blockedBy == true,
    )
}

internal fun AppBskyGraphDefsListItemView.toDomainMember(): ListMember {
    val viewer = subject.viewer
    val isFollowing = viewer?.following != null
    val isBlocked = viewer?.blocking != null || viewer?.blockedBy == true
    val isMuted = viewer?.muted == true || viewer?.mutedByList != null

    return ListMember(
        did = subject.did.toString(),
        handle = subject.handle.value,
        displayName = subject.displayName,
        avatarUrl = subject.avatar?.toString(),
        itemUri = uri.value,
        isFollowing = isFollowing,
        isBlocked = isBlocked,
        isMuted = isMuted,
        followingUri = viewer?.following?.value,
        verification = subject.verification?.toDomain(),
    )
}
