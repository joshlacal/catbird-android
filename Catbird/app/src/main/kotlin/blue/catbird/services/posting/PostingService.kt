package blue.catbird.services.posting

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.bluemoji.appendBluemojiFacets
import blue.catbird.data.bluemoji.stickerEmbed
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.composer.state.VideoCaptionRules
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyEmbedDefsAspectRatio
import blue.catbird.petrel.generated.AppBskyEmbedExternal
import blue.catbird.petrel.generated.AppBskyEmbedExternalExternal
import blue.catbird.petrel.generated.AppBskyEmbedGallery
import blue.catbird.petrel.generated.AppBskyEmbedGalleryImage
import blue.catbird.petrel.generated.AppBskyEmbedGalleryItemsUnion
import blue.catbird.petrel.generated.AppBskyEmbedImages
import blue.catbird.petrel.generated.AppBskyEmbedImagesImage
import blue.catbird.petrel.generated.AppBskyEmbedRecord
import blue.catbird.petrel.generated.AppBskyEmbedRecordWithMedia
import blue.catbird.petrel.generated.AppBskyEmbedRecordWithMediaMediaUnion
import blue.catbird.petrel.generated.AppBskyEmbedVideo
import blue.catbird.petrel.generated.AppBskyEmbedVideoCaption
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyFeedPostEmbedUnion
import blue.catbird.petrel.generated.AppBskyFeedPostLabelsUnion
import blue.catbird.petrel.generated.AppBskyFeedPostReplyRef
import blue.catbird.petrel.generated.AppBskyFeedPostgate
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.AppBskyFeedPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgate
import blue.catbird.petrel.generated.AppBskyFeedThreadgateAllowUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowerRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowingRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateListRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateMentionRule
import blue.catbird.petrel.generated.AppBskyRichtextFacet
import blue.catbird.petrel.generated.AppBskyRichtextFacetByteSlice
import blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion
import blue.catbird.petrel.generated.AppBskyRichtextFacetLink
import blue.catbird.petrel.generated.AppBskyRichtextFacetMention
import blue.catbird.petrel.generated.AppBskyRichtextFacetTag
import blue.catbird.petrel.generated.ComAtprotoLabelDefsSelfLabel
import blue.catbird.petrel.generated.ComAtprotoLabelDefsSelfLabels
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesCreate
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoStrongRef
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobInput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.uploadBlob
import blue.catbird.services.media.ImageCompressor
import blue.catbird.services.media.orientedDimensions
import blue.catbird.services.media.readExifOrientation
import blue.catbird.services.media.requiresOrientationTransform
import blue.catbird.util.Cid
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

enum class PublishStage { PROCESSING, UPLOADING_IMAGES, UPLOADING_THUMB, POSTING }

data class ThreadPublishRequest(
    val posts: List<DraftPost>,
    val replyTo: blue.catbird.domain.model.ReplyRef? = null,
    val threadgate: List<ThreadgateSetting> = listOf(ThreadgateSetting.Everybody),
    val quotesDisabled: Boolean = false,
    val languages: List<String> = emptyList(),
    val onStage: ((PublishStage) -> Unit)? = null,
)

/**
 * Only a selected, unchanged shortcode separates neighboring links and tags.
 * Reuse the writer's accepted ranges. One space per UTF-8 byte keeps all later
 * offsets valid in the original post, including after non-ASCII aliases.
 */
private fun DraftPost.textForAutomaticFacets(): String {
    if (bluemojiPlacements.isEmpty()) return text
    val bytes = text.encodeToByteArray()
    for (facet in appendBluemojiFacets(text, bluemojiPlacements, emptyList())) {
        bytes.fill(0x20, facet.index.byteStart.toInt(), facet.index.byteEnd.toInt())
    }
    return bytes.decodeToString()
}

/**
 * Handles posting to Bluesky via the AT Protocol.
 * Manages image uploads, facet construction, record creation, and thread publishing.
 */
@Singleton
class PostingService
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val facetDetector: FacetDetector,
        private val sessionManager: SessionManager,
        private val json: Json,
        private val httpClient: OkHttpClient,
        @ApplicationContext private val context: Context,
        private val captionUploader: VideoCaptionUploader = VideoCaptionUploader(atProtoClient),
        private val videoUploader: VideoServiceUploader = VideoServiceUploader(atProtoClient, json),
        private val imageCompressor: ImageCompressor = ImageCompressor(context, Dispatchers.Default, Dispatchers.IO),
    ) {
        private val networkSemaphore = Semaphore(MAX_CONCURRENT_NETWORK_REQUESTS)
        private val compressionSemaphore = Semaphore(MAX_CONCURRENT_IMAGE_COMPRESSIONS)
        private val remoteThumbnailFetcher by lazy { RemoteThumbnailFetcher(httpClient) }

        companion object {
            private const val COLLECTION_FEED_POST = "app.bsky.feed.post"
            private const val COLLECTION_THREADGATE = "app.bsky.feed.threadgate"
            private const val COLLECTION_POSTGATE = "app.bsky.feed.postgate"
            private const val MAX_IMAGE_SIZE = 1_000_000 // 1MB limit for Bluesky images
            private const val MAX_IMAGE_DIMENSION = 2048
            private const val STREAM_BUFFER_SIZE = 8192
            private val PNG_SIGNATURE =
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            internal const val MAX_CONCURRENT_NETWORK_REQUESTS = 4
            internal const val MAX_CONCURRENT_IMAGE_COMPRESSIONS = 2

            /**
             * One status poll per second. Only bounds a stuck job, so it stays generous (10 min) even
             * with the 3-minute cap; a shorter window would just time out slow-but-healthy jobs.
             */
            internal const val VIDEO_PROCESSING_MAX_POLLS = 600

            /** True when [bytes] carry a bitmap header with positive dimensions. */
            internal fun hasDecodableImageBounds(bytes: ByteArray): Boolean {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                return options.outWidth > 0 && options.outHeight > 0
            }
        }

        private data class PreparedPostMedia(
            val imageBlobs: List<Blob>,
            val videoBlob: Blob?,
            val captionsBlobs: List<Pair<String, Blob>>,
            val thumbBlob: Blob?,
        )

        /**
         * Create a post on Bluesky. Returns the AT URI of the created post.
         */
        suspend fun createPost(
            draft: DraftPost,
            facets: List<RichTextFacet> = emptyList(),
            onProgress: ((Float) -> Unit)? = null,
            rkey: String? = null,
        ): Result<String> = createPostInternal(draft, facets, onProgress, rkey).map { it.uri.toString() }

        /**
         * Returns the URI of the signed-in user's post at [rkey] if it already exists, null if the
         * PDS reports it absent. Throws on any other failure so the caller retries later.
         * Used by the outbox to detect a create whose ack was lost before re-sending.
         */
        suspend fun findExistingPostUri(rkey: String): String? {
            val did =
                sessionManager.getSession()?.did
                    ?: throw IllegalStateException("Not authenticated")
            val response =
                atProtoClient.com.atproto.repo.getRecord(
                    ComAtprotoRepoGetRecordParameters(
                        repo = ATIdentifier.parse(did),
                        collection = NSID.parse(COLLECTION_FEED_POST),
                        rkey = rkey,
                    ),
                )
            response.data?.let { return it.uri.toString() }
            if (response.responseCode == 400 || response.responseCode == 404) return null
            throw java.io.IOException("getRecord for outbox dedupe failed: HTTP ${response.responseCode}")
        }

        /**
         * Repairs a reply ref written by app versions that always stored `root = parent`.
         * Only meaningful when root == parent: looks the parent up once and, if the parent is
         * itself a reply, swaps in its `reply.root`. A lookup failure throws (callers retry);
         * a missing parent leaves the ref unchanged.
         */
        suspend fun healLegacyReplyRoot(ref: ReplyRef): ReplyRef {
            if (ref.rootUri != ref.parentUri) return ref
            val response =
                atProtoClient.app.bsky.feed.getPosts(
                    AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(ref.parentUri))),
                )
            if (response.responseCode !in 200..299) {
                throw java.io.IOException("Failed to resolve reply root: HTTP ${response.responseCode}")
            }
            val parent = response.data?.posts?.firstOrNull()
            val root = parent?.let { ReplyRootResolver.rootFromRecord(it.record) }
            return root?.let { (rootUri, rootCid) -> ref.copy(rootUri = rootUri, rootCid = rootCid) } ?: ref
        }

        internal suspend fun createPostInternal(
            draft: DraftPost,
            facets: List<RichTextFacet> = emptyList(),
            onProgress: ((Float) -> Unit)? = null,
            rkey: String? = null,
        ): Result<ComAtprotoRepoCreateRecordOutput> =
            runCatching {
                val session =
                    sessionManager.getSession()
                        ?: throw IllegalStateException("Not authenticated")
                val did = session.did

                val (resolvedFacets, media) =
                    coroutineScope {
                        val facetsDeferred =
                            async {
                                facets.ifEmpty { facetDetector.detectFacets(draft.textForAutomaticFacets()) }
                            }
                        val mediaDeferred =
                            async {
                                preparePostMedia(draft, onProgress)
                            }
                        facetsDeferred.await() to mediaDeferred.await()
                    }

                val post =
                    buildPostRecord(
                        draft = draft,
                        facets = resolvedFacets,
                        imageBlobs = media.imageBlobs,
                        videoBlob = media.videoBlob,
                        captionsBlobs = media.captionsBlobs,
                        thumbBlob = media.thumbBlob,
                    )

                val recordJson = json.encodeToJsonElement(post)
                val recordWithType = addTypeField(recordJson, COLLECTION_FEED_POST)

                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(did),
                            collection = NSID.parse(COLLECTION_FEED_POST),
                            rkey = rkey,
                            record = recordWithType,
                        ),
                    )

                val output =
                    response.data
                        ?: throw Exception("Failed to create post: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")

                val threadgate = draft.threadgate
                // Threadgates apply only to thread roots; never gate a reply.
                if (threadgate != null && draft.replyTo == null) {
                    try {
                        val postUri = output.uri
                        val rkey = extractRkey(postUri.toString())
                        val mappedRules =
                            threadgate.mapNotNull { rule ->
                                when (rule) {
                                    "mention" -> AppBskyFeedThreadgateAllowUnion.MentionRule(AppBskyFeedThreadgateMentionRule())
                                    "follower" -> AppBskyFeedThreadgateAllowUnion.FollowerRule(AppBskyFeedThreadgateFollowerRule())
                                    "following" -> AppBskyFeedThreadgateAllowUnion.FollowingRule(AppBskyFeedThreadgateFollowingRule())
                                    else -> null
                                }
                            }
                        val threadgateRecord =
                            AppBskyFeedThreadgate(
                                post = postUri,
                                allow = mappedRules,
                                createdAt = ATProtocolDate(nowISO8601()),
                            )
                        val threadgateJson = json.encodeToJsonElement(threadgateRecord)
                        val threadgateWithType = addTypeField(threadgateJson, COLLECTION_THREADGATE)

                        atProtoClient.com.atproto.repo.createRecord(
                            ComAtprotoRepoCreateRecordInput(
                                repo = ATIdentifier.parse(did),
                                collection = NSID.parse(COLLECTION_THREADGATE),
                                rkey = rkey,
                                record = threadgateWithType,
                            ),
                        )
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to create threadgate record for post ${output.uri}")
                    }
                }

                output
            }.onFailure { if (it is CancellationException) throw it }

        private suspend fun preparePostMedia(
            draft: DraftPost,
            onProgress: ((Float) -> Unit)? = null,
        ): PreparedPostMedia =
            coroutineScope {
                val videoDeferred =
                    draft.video?.let { vid ->
                        // Reuse the composer pipeline's upload of the transcoded file; upload only when
                        // none is available (legacy CID-only state, restored draft, outbox).
                        async { vid.preUploadedBlob ?: uploadVideo(vid, onProgress) }
                    }
                val captionsDeferred =
                    if (draft.video != null && draft.video.captions.isNotEmpty()) {
                        async { uploadCaptions(draft.video.captions) }
                    } else {
                        null
                    }
                val imagesDeferred =
                    if (draft.video == null && draft.gif == null && draft.images.isNotEmpty()) {
                        draft.images.map { image ->
                            async { uploadImage(image) }
                        }
                    } else {
                        emptyList()
                    }
                val thumbDeferred =
                    when {
                        draft.video == null && draft.images.isEmpty() && draft.gif != null && draft.gif.previewUrl.isNotBlank() -> {
                            async { uploadRemoteImage(draft.gif.previewUrl) }
                        }
                        draft.video == null && draft.images.isEmpty() && draft.gif == null && draft.externalLink?.thumbUrl != null -> {
                            async { uploadRemoteImage(draft.externalLink.thumbUrl) }
                        }
                        else -> null
                    }

                PreparedPostMedia(
                    imageBlobs = imagesDeferred.awaitAll(),
                    videoBlob = videoDeferred?.await(),
                    captionsBlobs = captionsDeferred?.await() ?: emptyList(),
                    thumbBlob = thumbDeferred?.await(),
                )
            }

        /**
         * Create a thread (multiple posts linked together).
         * Returns the URI of the first newly created post (not the conversation root when the
         * thread is a reply).
         */
        suspend fun createThread(posts: List<Pair<DraftPost, List<RichTextFacet>>>): Result<String> =
            runCatching {
                require(posts.isNotEmpty()) { "Thread must have at least one post" }

                val chain = ThreadReplyChain(posts.first().first.replyTo)

                for ((index, pair) in posts.withIndex()) {
                    val (draft, facets) = pair
                    val threadDraft = chain.draftFor(index, draft)
                    val response = createPostInternal(threadDraft, facets).getOrThrow()
                    chain.record(response.uri.toString(), response.cid.toString())
                }

                chain.firstPostUri ?: throw Exception("Failed to create thread")
            }

        /**
         * Tracks reply refs across a multi-post thread. Post 0 keeps its own `replyTo` (if any);
         * posts 1..N reply to the previous post and keep the conversation root, which is post 0's
         * `replyTo.root` when the thread is itself a reply, else post 0.
         */
        private class ThreadReplyChain(
            private val firstReplyTo: blue.catbird.domain.model.ReplyRef?,
        ) {
            var firstPostUri: String? = null
                private set
            private var rootUri: String? = firstReplyTo?.rootUri
            private var rootCid: String? = firstReplyTo?.rootCid
            private var parentUri: String? = null
            private var parentCid: String? = null

            fun draftFor(
                index: Int,
                draft: DraftPost,
            ): DraftPost {
                val pUri = parentUri
                val pCid = parentCid
                if (index == 0 || pUri == null || pCid == null) return draft
                return draft.copy(
                    replyTo =
                        blue.catbird.domain.model.ReplyRef(
                            parentUri = pUri,
                            parentCid = pCid,
                            rootUri = rootUri ?: pUri,
                            rootCid = rootCid ?: pCid,
                        ),
                )
            }

            fun record(
                uri: String,
                cid: String,
            ) {
                if (firstPostUri == null) {
                    firstPostUri = uri
                    if (rootUri == null || rootCid == null) {
                        rootUri = uri
                        rootCid = cid
                    }
                }
                parentUri = uri
                parentCid = cid
            }
        }

        /**
         * Publish a thread atomically via a single `com.atproto.repo.applyWrites`.
         *
         * Phase 1 prepares facets (batch-deduplicated across posts) and uploads all media
         * concurrently under bounded semaphores. Phase 2 assembles records sequentially in
         * memory to compute DAG-CBOR CIDs and chain reply refs before one atomic commit.
         */
        suspend fun createThreadAtomic(
            posts: List<Pair<DraftPost, List<RichTextFacet>>>,
            threadgateSettings: List<ThreadgateSetting>? = null,
            quotesDisabled: Boolean = false,
        ): Result<String> =
            createThreadAtomicInternal(
                posts = posts,
                threadgateSettings = threadgateSettings,
                quotesDisabled = quotesDisabled,
                onStage = null,
            )

        private suspend fun createThreadAtomicInternal(
            posts: List<Pair<DraftPost, List<RichTextFacet>>>,
            threadgateSettings: List<ThreadgateSetting>? = null,
            quotesDisabled: Boolean = false,
            onStage: ((PublishStage) -> Unit)? = null,
        ): Result<String> =
            runCatching {
                require(posts.isNotEmpty()) { "Thread must have at least one post" }
                val session =
                    sessionManager.getSession()
                        ?: throw IllegalStateException("Not authenticated")
                val did = session.did

                val hasAnyImages = posts.any { (draft, _) -> draft.video == null && draft.gif == null && draft.images.isNotEmpty() }
                if (hasAnyImages) {
                    onStage?.invoke(PublishStage.UPLOADING_IMAGES)
                }

                // Phase 1: Concurrent facet detection (deduplicated across the whole thread) & media uploads
                val (resolvedFacetsPerPost, preparedMediaPerPost) =
                    coroutineScope {
                        val indicesNeedingFacets = posts.indices.filter { posts[it].second.isEmpty() }
                        val facetsDeferred =
                            async {
                                if (indicesNeedingFacets.isEmpty()) {
                                    emptyMap<Int, List<RichTextFacet>>()
                                } else {
                                    val texts = indicesNeedingFacets.map { posts[it].first.textForAutomaticFacets() }
                                    val batch = facetDetector.detectFacetsBatch(texts)
                                    if (batch.size == indicesNeedingFacets.size) {
                                        indicesNeedingFacets.indices.associate { pos -> indicesNeedingFacets[pos] to batch[pos] }
                                    } else {
                                        // Compatibility fallback when a test mocks only detectFacets() on a relaxed mock
                                        indicesNeedingFacets
                                            .mapIndexed { pos, idx ->
                                                async { idx to facetDetector.detectFacets(texts[pos]) }
                                            }.awaitAll()
                                            .toMap()
                                    }
                                }
                            }

                        val mediaDeferred =
                            posts.map { (draft, _) ->
                                async { preparePostMedia(draft) }
                            }

                        facetsDeferred.await() to mediaDeferred.awaitAll()
                    }

                // Phase 2: Sequential in-memory record assembly, CID chaining, and TID minting
                val writes = mutableListOf<ComAtprotoRepoApplyWritesInputWritesUnion>()
                val chain = ThreadReplyChain(posts.first().first.replyTo)

                for ((index, pair) in posts.withIndex()) {
                    val (draft, providedFacets) = pair

                    val threadDraft = chain.draftFor(index, draft)

                    val resolvedFacets = providedFacets.ifEmpty { resolvedFacetsPerPost[index].orEmpty() }
                    val media = preparedMediaPerPost[index]

                    val post =
                        buildPostRecord(
                            draft = threadDraft,
                            facets = resolvedFacets,
                            imageBlobs = media.imageBlobs,
                            videoBlob = media.videoBlob,
                            captionsBlobs = media.captionsBlobs,
                            thumbBlob = media.thumbBlob,
                        )

                    val recordJson = json.encodeToJsonElement(post)
                    val cid = Cid.compute(recordJson)

                    val rkey =
                        blue.catbird.util.Tid
                            .next()
                    val uri = "at://$did/$COLLECTION_FEED_POST/$rkey"
                    chain.record(uri, cid)

                    val recordWithType = addTypeField(recordJson, COLLECTION_FEED_POST)
                    writes.add(
                        ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                            ComAtprotoRepoApplyWritesCreate(
                                collection = NSID.parse(COLLECTION_FEED_POST),
                                rkey = rkey,
                                value = recordWithType,
                            ),
                        ),
                    )

                    // Postgate record per post if quotes disabled
                    if (quotesDisabled) {
                        val postgateRecord =
                            AppBskyFeedPostgate(
                                post = ATProtocolURI(uri),
                                embeddingRules =
                                    listOf(
                                        AppBskyFeedPostgateEmbeddingRulesUnion.DisableRule(AppBskyFeedPostgateDisableRule()),
                                    ),
                                createdAt = ATProtocolDate(nowISO8601()),
                            )
                        val pgJson = addTypeField(json.encodeToJsonElement(postgateRecord), COLLECTION_POSTGATE)
                        writes.add(
                            ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                                ComAtprotoRepoApplyWritesCreate(
                                    collection = NSID.parse(COLLECTION_POSTGATE),
                                    rkey = rkey,
                                    value = pgJson,
                                ),
                            ),
                        )
                    }

                    // Threadgate on root post if non-default. A threadgate only applies to a thread
                    // root, so skip it when post 0 is itself a reply to someone else's conversation.
                    if (index == 0 && threadDraft.replyTo == null) {
                        val tgRules =
                            threadgateSettings ?: threadDraft.threadgate?.let { legacyRules ->
                                legacyRules.mapNotNull { rule ->
                                    when (rule) {
                                        "mention" -> ThreadgateSetting.Mention
                                        "follower" -> ThreadgateSetting.Followers
                                        "following" -> ThreadgateSetting.Following
                                        else -> null
                                    }
                                }
                            }

                        if (tgRules != null && !isDefaultThreadgate(tgRules)) {
                            val mappedAllow = mapThreadgateAllowRules(tgRules)
                            val threadgateRecord =
                                AppBskyFeedThreadgate(
                                    post = ATProtocolURI(uri),
                                    allow = mappedAllow,
                                    createdAt = ATProtocolDate(nowISO8601()),
                                )
                            val tgJson = addTypeField(json.encodeToJsonElement(threadgateRecord), COLLECTION_THREADGATE)
                            writes.add(
                                ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                                    ComAtprotoRepoApplyWritesCreate(
                                        collection = NSID.parse(COLLECTION_THREADGATE),
                                        rkey = rkey,
                                        value = tgJson,
                                    ),
                                ),
                            )
                        }
                    }
                }

                onStage?.invoke(PublishStage.POSTING)

                val response =
                    atProtoClient.com.atproto.repo.applyWrites(
                        ComAtprotoRepoApplyWritesInput(
                            repo = ATIdentifier.parse(did),
                            writes = writes,
                        ),
                    )
                if (response.responseCode !in 200..299 || response.data == null) {
                    throw Exception("Failed to apply thread writes: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")
                }

                chain.firstPostUri ?: throw Exception("Failed to create thread")
            }.onFailure { if (it is CancellationException) throw it }

        /**
         * Publishes a thread request using the full publishing pipeline.
         * Overlaps thread-wide mention resolution with concurrent media uploads in Phase 1.
         */
        suspend fun publishThread(request: ThreadPublishRequest): Result<List<String>> =
            runCatching {
                require(request.posts.isNotEmpty()) { "Thread must have at least one post" }

                request.onStage?.invoke(PublishStage.PROCESSING)

                val pairs =
                    request.posts.mapIndexed { index, post ->
                        val draft =
                            if (index == 0 && request.replyTo != null) {
                                post.copy(
                                    replyTo = request.replyTo,
                                    languages = request.languages.ifEmpty { post.languages },
                                )
                            } else {
                                post.copy(
                                    languages = request.languages.ifEmpty { post.languages },
                                )
                            }
                        Pair(draft, emptyList<RichTextFacet>())
                    }

                val firstPostUri =
                    createThreadAtomicInternal(
                        posts = pairs,
                        threadgateSettings = request.threadgate,
                        quotesDisabled = request.quotesDisabled,
                        onStage = request.onStage,
                    ).getOrThrow()

                listOf(firstPostUri)
            }.onFailure { if (it is CancellationException) throw it }

        /**
         * Delete a post by its AT URI.
         */
        suspend fun deletePost(uri: String): Result<Unit> =
            runCatching {
                val session =
                    sessionManager.getSession()
                        ?: throw IllegalStateException("Not authenticated")

                val rkey = extractRkey(uri)

                atProtoClient.com.atproto.repo.deleteRecord(
                    ComAtprotoRepoDeleteRecordInput(
                        repo = ATIdentifier.parse(session.did),
                        collection = NSID.parse(COLLECTION_FEED_POST),
                        rkey = rkey,
                    ),
                )
            }

        private fun isDefaultThreadgate(settings: List<ThreadgateSetting>): Boolean {
            return settings.size == 1 && settings.first() is ThreadgateSetting.Everybody
        }

        private fun mapThreadgateAllowRules(settings: List<ThreadgateSetting>): List<AppBskyFeedThreadgateAllowUnion>? {
            if (settings.any { it is ThreadgateSetting.Nobody }) {
                return emptyList()
            }
            if (settings.all { it is ThreadgateSetting.Everybody }) {
                return null
            }
            return settings.mapNotNull { setting ->
                when (setting) {
                    is ThreadgateSetting.Mention -> AppBskyFeedThreadgateAllowUnion.MentionRule(AppBskyFeedThreadgateMentionRule())
                    is ThreadgateSetting.Following -> AppBskyFeedThreadgateAllowUnion.FollowingRule(AppBskyFeedThreadgateFollowingRule())
                    is ThreadgateSetting.Followers -> AppBskyFeedThreadgateAllowUnion.FollowerRule(AppBskyFeedThreadgateFollowerRule())
                    is ThreadgateSetting.ListRule ->
                        AppBskyFeedThreadgateAllowUnion.ListRule(
                            AppBskyFeedThreadgateListRule(list = ATProtocolURI(setting.listUri)),
                        )
                    is ThreadgateSetting.Everybody, is ThreadgateSetting.Nobody -> null
                }
            }
        }

        private fun buildPostRecord(
            draft: DraftPost,
            facets: List<RichTextFacet>,
            imageBlobs: List<Blob>,
            videoBlob: Blob? = null,
            captionsBlobs: List<Pair<String, Blob>> = emptyList(),
            thumbBlob: Blob? = null,
        ): AppBskyFeedPost {
            val replyRef =
                draft.replyTo?.let { reply ->
                    AppBskyFeedPostReplyRef(
                        root =
                            ComAtprotoRepoStrongRef(
                                uri = ATProtocolURI(reply.rootUri),
                                cid = CID(reply.rootCid),
                            ),
                        parent =
                            ComAtprotoRepoStrongRef(
                                uri = ATProtocolURI(reply.parentUri),
                                cid = CID(reply.parentCid),
                            ),
                    )
                }

            val embed = buildEmbed(draft, imageBlobs, videoBlob, captionsBlobs, thumbBlob)

            val atFacets =
                facets.mapNotNull { facet ->
                    AppBskyRichtextFacet(
                        index =
                            AppBskyRichtextFacetByteSlice(
                                byteStart = facet.byteStart.toLong(),
                                byteEnd = facet.byteEnd.toLong(),
                            ),
                        features =
                            listOf(
                                when (facet.feature) {
                                    is FacetFeature.Bluemoji -> return@mapNotNull null
                                    is FacetFeature.Mention ->
                                        AppBskyRichtextFacetFeaturesUnion.Mention(
                                            AppBskyRichtextFacetMention(
                                                did =
                                                    blue.catbird.petrel.core.types.DID
                                                        .parse(facet.feature.did),
                                            ),
                                        )
                                    is FacetFeature.Link ->
                                        AppBskyRichtextFacetFeaturesUnion.Link(
                                            AppBskyRichtextFacetLink(uri = URI.parse(facet.feature.uri)),
                                        )
                                    is FacetFeature.Hashtag ->
                                        AppBskyRichtextFacetFeaturesUnion.Tag(
                                            AppBskyRichtextFacetTag(tag = facet.feature.tag),
                                        )
                                },
                            ),
                    )
                }

            val labels =
                if (draft.labels.isNotEmpty()) {
                    AppBskyFeedPostLabelsUnion.SelfLabels(
                        ComAtprotoLabelDefsSelfLabels(
                            values = draft.labels.map { ComAtprotoLabelDefsSelfLabel(`val` = it) },
                        ),
                    )
                } else {
                    null
                }

            val text = draft.text.ifBlank { draft.bluemojiSticker?.name ?: draft.text }
            return AppBskyFeedPost(
                text = text,
                facets = appendBluemojiFacets(text, draft.bluemojiPlacements, atFacets).ifEmpty { null },
                reply = replyRef,
                embed = embed,
                langs =
                    draft.languages
                        .take(3)
                        .map { Language(it) }
                        .ifEmpty { null },
                labels = labels,
                createdAt = ATProtocolDate(nowISO8601()),
            )
        }

        internal fun buildEmbed(
            draft: DraftPost,
            imageBlobs: List<Blob>,
            videoBlob: Blob? = null,
            captionsBlobs: List<Pair<String, Blob>> = emptyList(),
            thumbBlob: Blob? = null,
        ): AppBskyFeedPostEmbedUnion? {
            draft.bluemojiSticker?.let {
                require(
                    draft.images.isEmpty() &&
                        draft.video == null &&
                        draft.gif == null &&
                        draft.externalLink == null &&
                        draft.quoteTo == null,
                ) { "A Bluemoji sticker must be the only attachment." }
                return it.stickerEmbed()
            }
            val hasImages = imageBlobs.isNotEmpty()
            val hasVideo = videoBlob != null && draft.video != null
            val hasGif = draft.gif != null
            val hasExternal = draft.externalLink != null && !hasImages && !hasVideo && !hasGif
            val hasQuote = draft.quoteTo != null

            val quoteRecord =
                draft.quoteTo?.let { quote ->
                    AppBskyEmbedRecord(
                        record =
                            ComAtprotoRepoStrongRef(
                                uri = ATProtocolURI(quote.uri),
                                cid = CID(quote.cid),
                            ),
                    )
                }

            return when {
                hasVideo && hasQuote -> {
                    AppBskyFeedPostEmbedUnion.RecordWithMedia(
                        AppBskyEmbedRecordWithMedia(
                            record = quoteRecord!!,
                            media =
                                AppBskyEmbedRecordWithMediaMediaUnion.Video(
                                    buildVideoEmbed(draft.video!!, videoBlob!!, captionsBlobs),
                                ),
                        ),
                    )
                }
                hasVideo -> {
                    AppBskyFeedPostEmbedUnion.Video(
                        buildVideoEmbed(draft.video!!, videoBlob!!, captionsBlobs),
                    )
                }
                hasGif && hasQuote -> {
                    AppBskyFeedPostEmbedUnion.RecordWithMedia(
                        AppBskyEmbedRecordWithMedia(
                            record = quoteRecord!!,
                            media =
                                AppBskyEmbedRecordWithMediaMediaUnion.External(
                                    buildGifEmbed(draft.gif!!, thumbBlob),
                                ),
                        ),
                    )
                }
                hasGif -> {
                    AppBskyFeedPostEmbedUnion.External(
                        buildGifEmbed(draft.gif!!, thumbBlob),
                    )
                }
                hasImages && hasQuote -> {
                    val mediaUnion =
                        if (imageBlobs.size <= 4) {
                            AppBskyEmbedRecordWithMediaMediaUnion.Images(buildImageEmbed(draft, imageBlobs))
                        } else {
                            AppBskyEmbedRecordWithMediaMediaUnion.Gallery(buildGalleryEmbed(draft.images, imageBlobs))
                        }
                    AppBskyFeedPostEmbedUnion.RecordWithMedia(
                        AppBskyEmbedRecordWithMedia(
                            record = quoteRecord!!,
                            media = mediaUnion,
                        ),
                    )
                }
                hasImages -> {
                    if (imageBlobs.size <= 4) {
                        AppBskyFeedPostEmbedUnion.Images(buildImageEmbed(draft, imageBlobs))
                    } else {
                        AppBskyFeedPostEmbedUnion.Gallery(buildGalleryEmbed(draft.images, imageBlobs))
                    }
                }
                hasExternal && hasQuote -> {
                    AppBskyFeedPostEmbedUnion.RecordWithMedia(
                        AppBskyEmbedRecordWithMedia(
                            record = quoteRecord!!,
                            media =
                                AppBskyEmbedRecordWithMediaMediaUnion.External(
                                    buildExternalEmbed(draft.externalLink!!, thumbBlob),
                                ),
                        ),
                    )
                }
                hasQuote -> {
                    AppBskyFeedPostEmbedUnion.Record(quoteRecord!!)
                }
                hasExternal -> {
                    AppBskyFeedPostEmbedUnion.External(
                        buildExternalEmbed(draft.externalLink!!, thumbBlob),
                    )
                }
                else -> null
            }
        }

        internal fun buildExternalEmbed(
            link: ResolvedLink.External,
            thumbBlob: Blob? = null,
        ): AppBskyEmbedExternal {
            return AppBskyEmbedExternal(
                external =
                    AppBskyEmbedExternalExternal(
                        uri = URI.parse(link.uri),
                        title = link.title,
                        description = link.description,
                        thumb = thumbBlob,
                    ),
            )
        }

        internal fun buildGifEmbed(
            gif: ComposerGif,
            thumbBlob: Blob? = null,
        ): AppBskyEmbedExternal {
            val sep = if (gif.url.contains("?")) "&" else "?"
            val gifUri = "${gif.url}${sep}hh=${gif.height}&ww=${gif.width}"
            val title = gif.title.ifBlank { "Animated GIF" }
            val description = createGifDescription(title, gif.alt)

            return AppBskyEmbedExternal(
                external =
                    AppBskyEmbedExternalExternal(
                        uri = URI.parse(gifUri),
                        title = title,
                        description = description,
                        thumb = thumbBlob,
                    ),
            )
        }

        internal fun buildGalleryEmbed(
            images: List<PostImage>,
            blobs: List<Blob>,
        ): AppBskyEmbedGallery {
            val items =
                images.zip(blobs).map { (postImage, blob) ->
                    val ratio = postImage.aspectRatio
                    AppBskyEmbedGalleryItemsUnion.Image(
                        AppBskyEmbedGalleryImage(
                            image = blob,
                            alt = postImage.altText,
                            aspectRatio =
                                if (ratio != null) {
                                    AppBskyEmbedDefsAspectRatio(width = ratio.width.toLong(), height = ratio.height.toLong())
                                } else {
                                    AppBskyEmbedDefsAspectRatio(width = 1, height = 1)
                                },
                        ),
                    )
                }
            return AppBskyEmbedGallery(items = items)
        }

        internal fun createGifDescription(
            title: String,
            alt: String?,
        ): String {
            return when {
                !alt.isNullOrBlank() -> "ALT: $alt"
                title.isNotBlank() -> title
                else -> "Animated GIF"
            }
        }

        internal fun buildVideoEmbed(
            video: PostVideo,
            blob: Blob,
            captionsBlobs: List<Pair<String, Blob>> = emptyList(),
        ): AppBskyEmbedVideo {
            val aspectRatio =
                if (video.width > 0 && video.height > 0) {
                    AppBskyEmbedDefsAspectRatio(width = video.width.toLong(), height = video.height.toLong())
                } else {
                    null
                }
            val captions =
                captionsBlobs
                    .map { (lang, captionBlob) ->
                        AppBskyEmbedVideoCaption(
                            lang = Language(lang),
                            file = captionBlob,
                        )
                    }.ifEmpty { null }

            return AppBskyEmbedVideo(
                video = blob,
                alt = video.altText.ifBlank { null },
                aspectRatio = aspectRatio,
                captions = captions,
                presentation = if (video.isGif) "gif" else null,
            )
        }

        internal fun buildImageEmbed(
            draft: DraftPost,
            imageBlobs: List<Blob>,
        ): AppBskyEmbedImages {
            val images =
                draft.images.zip(imageBlobs).map { (postImage, blob) ->
                    AppBskyEmbedImagesImage(
                        image = blob,
                        alt = postImage.altText,
                        aspectRatio =
                            postImage.aspectRatio?.let {
                                AppBskyEmbedDefsAspectRatio(width = it.width.toLong(), height = it.height.toLong())
                            },
                    )
                }
            return AppBskyEmbedImages(images = images)
        }

        /**
         * Upload a video and poll its processing job until completion, returning the resulting Blob reference.
         */
        suspend fun uploadVideo(
            video: PostVideo,
            onProgress: ((Float) -> Unit)? = null,
        ): Blob = uploadVideo(video, VideoUploadTransportMode.MULTIPART, onProgress)

        /** [transportMode] exists only for an explicit rollback to the single POST; see [VideoUploadTransportMode]. */
        suspend fun uploadVideo(
            video: PostVideo,
            transportMode: VideoUploadTransportMode,
            onProgress: ((Float) -> Unit)?,
        ): Blob =
            withContext(Dispatchers.IO) {
                val limits = videoUploader.getUploadLimits()
                if (limits != null && !limits.canUpload) {
                    throw Exception("Video upload not allowed: ${limits.message ?: limits.error ?: "Upload limit reached"}")
                }

                // Streams from the file (or its durable outbox copy): never held in heap. Oversize
                // surfaces as VideoTooLargeException before any byte is sent.
                var jobStatus =
                    openVideoSource(video.uri).use { source ->
                        val remainingBytes = limits?.remainingDailyBytes
                        if (remainingBytes != null && source.length > remainingBytes) {
                            throw IllegalStateException(
                                "Video upload not allowed: this video is larger than your remaining daily upload allowance",
                            )
                        }
                        onProgress?.invoke(0f)
                        // Upload bytes map to 0..0.3; processing (below) maps to 0.3..1.0.
                        val onSent: (Float) -> Unit = { sent -> onProgress?.invoke(0.3f * sent) }
                        when (transportMode) {
                            VideoUploadTransportMode.MULTIPART ->
                                videoUploader.uploadMultipart(source, video.mimeType, video.durationMs.takeIf { it > 0 }, onSent)
                            VideoUploadTransportMode.LEGACY -> videoUploader.upload(source, video.mimeType, onSent)
                        }
                    }
                val jobId = jobStatus.jobId

                onProgress?.invoke(0.3f)

                var attempts = 0
                val maxAttempts = VIDEO_PROCESSING_MAX_POLLS
                while (jobStatus.state != "completed" && jobStatus.state != "failed" && attempts < maxAttempts) {
                    delay(1000)
                    attempts++

                    jobStatus = videoUploader.getJobStatus(jobId)
                    val jobProgress = jobStatus.progress ?: ((attempts.toFloat() / maxAttempts) * 100).toInt()
                    val calculatedProgress = 0.3f + 0.7f * (jobProgress.toFloat() / 100f).coerceIn(0f, 1f)
                    onProgress?.invoke(calculatedProgress)
                }

                if (jobStatus.state == "failed") {
                    throw IllegalStateException(
                        "Video processing failed: ${jobStatus.error ?: jobStatus.message ?: "Unknown processing error"} (jobId: $jobId)",
                    )
                }

                if (jobStatus.state != "completed") {
                    throw Exception("Video processing timed out for job $jobId")
                }

                onProgress?.invoke(1.0f)

                jobStatus.blob ?: throw Exception("Video processing completed but no blob returned")
            }

        /**
         * Uploads each caption track once (as `text/vtt`) and returns `(lang, blob)` pairs in input
         * order. Any failure fails the publish: posting the video without the captions the user
         * attached would silently drop them.
         */
        private suspend fun uploadCaptions(captions: List<VideoCaption>): List<Pair<String, Blob>> =
            withContext(Dispatchers.IO) {
                require(captions.size <= VideoCaptionRules.MAX_CAPTIONS) {
                    "A video can have at most ${VideoCaptionRules.MAX_CAPTIONS} caption tracks"
                }
                coroutineScope {
                    captions
                        .map { caption ->
                            async {
                                val bytes = readCaptionBytes(caption)
                                val blob = networkSemaphore.withPermit { captionUploader.upload(bytes) }
                                caption.lang to blob
                            }
                        }.awaitAll()
                }
            }

        private fun readCaptionBytes(caption: VideoCaption): ByteArray {
            val uri = caption.vttUri.toUri()
            val bytes =
                context.contentResolver.openInputStream(uri)?.use { input ->
                    VideoCaptionRules.readCapped(input)
                } ?: throw IllegalStateException("Failed to read ${caption.lang} captions")
            if (bytes.size > VideoCaptionRules.MAX_CAPTION_BYTES) {
                throw IllegalStateException("${caption.lang} captions exceed ${VideoCaptionRules.MAX_CAPTION_BYTES} bytes")
            }
            return bytes
        }

        private suspend fun uploadRemoteImage(imageUrl: String): Blob? =
            withContext(Dispatchers.IO) {
                try {
                    // Untrusted URL (cardyb / Tenor metadata): https + public-IP-only DNS on every
                    // hop, image content type, streaming byte cap. See RemoteThumbnailFetcher.
                    val rawBytes =
                        networkSemaphore.withPermit {
                            remoteThumbnailFetcher.fetch(imageUrl)
                        }
                    if (!hasDecodableImageBounds(rawBytes)) {
                        Timber.w("Remote thumbnail is not a decodable image; posting without thumb")
                        return@withContext null
                    }

                    val compressedBytes =
                        withContext(Dispatchers.Default) {
                            compressionSemaphore.withPermit {
                                compressImageBytes(rawBytes)
                            }
                        }
                    val uploadResp =
                        networkSemaphore.withPermit {
                            atProtoClient.com.atproto.repo.uploadBlob(
                                ComAtprotoRepoUploadBlobInput(data = compressedBytes),
                            )
                        }
                    uploadResp.data?.blob
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Rejected or failed remote thumbnail; posting without thumb")
                    null
                }
            }

        internal suspend fun compressImageBytes(rawBytes: ByteArray): ByteArray {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, options)
            val origWidth = options.outWidth
            val origHeight = options.outHeight
            val invalidBounds = origWidth <= 0 || origHeight <= 0
            val orientation = if (invalidBounds) 0 else readExifOrientation(rawBytes)
            val withinLimits =
                origWidth <= MAX_IMAGE_DIMENSION &&
                    origHeight <= MAX_IMAGE_DIMENSION &&
                    rawBytes.size <= MAX_IMAGE_SIZE

            return if (invalidBounds || (withinLimits && !requiresOrientationTransform(orientation))) {
                rawBytes
            } else {
                imageCompressor.compressByteArray(
                    rawBytes = rawBytes,
                    maxDimension = MAX_IMAGE_DIMENSION,
                    maxBytes = MAX_IMAGE_SIZE,
                )
            }
        }

        private suspend fun openVideoSource(uri: Uri): VideoUploadSource =
            withContext(Dispatchers.IO) {
                try {
                    VideoUploadSource.open(context.contentResolver, uri, context.cacheDir)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: VideoTooLargeException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to open video $uri")
                    throw IllegalStateException("Failed to read video: $uri", e)
                }
            }

        /**
         * Upload an image and return a Blob reference.
         */
        private suspend fun uploadImage(image: PostImage): Blob =
            withContext(Dispatchers.IO) {
                val compressed =
                    compressionSemaphore.withPermit {
                        prepareImageForUpload(image.uri)
                    }
                val response =
                    networkSemaphore.withPermit {
                        atProtoClient.com.atproto.repo.uploadBlob(
                            ComAtprotoRepoUploadBlobInput(data = compressed),
                        )
                    }

                response.data?.blob
                    ?: throw Exception("Failed to upload image: no blob in response")
            }

        private suspend fun prepareImageForUpload(uri: Uri): ByteArray =
            tryReadInLimitPng(uri)
                ?: imageCompressor
                    .compressImage(
                        uri = uri,
                        maxDimension = MAX_IMAGE_DIMENSION,
                        maxBytes = MAX_IMAGE_SIZE,
                    ).getOrThrow()
                    .bytes

        /**
         * Preserves valid, in-limit PNG images (retaining alpha transparency) without buffering
         * more than [MAX_IMAGE_SIZE] + 1 bytes. Returns null for non-PNGs, oversized PNGs, PNGs
         * requiring EXIF orientation transforms, or undecodable streams so [ImageCompressor]
         * handles compression or rejects malformed inputs.
         */
        private fun tryReadInLimitPng(uri: Uri): ByteArray? {
            val rawBytes =
                if (isInLimitPngHeader(uri)) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        readCappedBytes(input, MAX_IMAGE_SIZE)
                    }
                } else {
                    null
                }
            return rawBytes
                ?.takeUnless { requiresOrientationTransform(readExifOrientation(it)) }
                ?.let { bytes ->
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (decoded != null) {
                        decoded.recycle()
                        bytes
                    } else {
                        null
                    }
                }
        }

        private fun isInLimitPngHeader(uri: Uri): Boolean {
            val stream = context.contentResolver.openInputStream(uri) ?: return false
            return stream.use { raw ->
                val buffered = BufferedInputStream(raw)
                buffered.mark(PNG_SIGNATURE.size)
                if (!hasPngSignature(buffered)) return@use false
                buffered.reset()
                val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(buffered, null, boundsOptions)
                val isPngMime =
                    boundsOptions.outMimeType == null ||
                        boundsOptions.outMimeType.equals("image/png", ignoreCase = true)
                isPngMime &&
                    boundsOptions.outWidth in 1..MAX_IMAGE_DIMENSION &&
                    boundsOptions.outHeight in 1..MAX_IMAGE_DIMENSION
            }
        }

        private fun hasPngSignature(input: BufferedInputStream): Boolean {
            val header = ByteArray(PNG_SIGNATURE.size)
            var offset = 0
            while (offset < header.size) {
                val read = input.read(header, offset, header.size - offset)
                if (read == -1) return false
                offset += read
            }
            return header.contentEquals(PNG_SIGNATURE)
        }

        private fun readCappedBytes(
            input: InputStream,
            maxBytes: Int,
        ): ByteArray? {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(STREAM_BUFFER_SIZE)
            var total = 0
            while (true) {
                val toRead = minOf(buffer.size, maxBytes - total + 1)
                val read = input.read(buffer, 0, toRead)
                if (read == -1) break
                total += read
                if (total > maxBytes) return null
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }

        /**
         * Read image dimensions for aspect ratio.
         */
        suspend fun getImageAspectRatio(uri: Uri): blue.catbird.domain.model.AspectRatio? =
            withContext(Dispatchers.IO) {
                try {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                    if (options.outWidth > 0 && options.outHeight > 0) {
                        val orientation = readExifOrientation(context.contentResolver.openInputStream(uri))
                        val (width, height) = orientedDimensions(options.outWidth, options.outHeight, orientation)
                        blue.catbird.domain.model
                            .AspectRatio(width, height)
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Failed to read image dimensions from $uri")
                    null
                }
            }

        private fun addTypeField(
            element: JsonElement,
            type: String,
        ): JsonElement {
            if (element is JsonObject) {
                val mutable = element.toMutableMap()
                mutable["\$type"] = JsonPrimitive(type)
                return JsonObject(mutable)
            }
            return element
        }

        private fun extractRkey(atUri: String): String {
            return atUri.substringAfterLast("/")
        }

        private fun nowISO8601(): String {
            return DateTimeFormatter.ISO_INSTANT.format(Instant.now())
        }
    }
