package blue.catbird.services.posting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.*
import blue.catbird.util.Cid
import blue.catbird.util.DagCbor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.ByteArrayOutputStream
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
 * Handles posting to Bluesky via the AT Protocol.
 * Manages image uploads, facet construction, record creation, and thread publishing.
 */
@Singleton
class PostingService @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val facetDetector: FacetDetector,
    private val sessionManager: SessionManager,
    private val json: Json,
    private val httpClient: OkHttpClient,
    @ApplicationContext private val context: Context,
) {
    companion object {
        private const val COLLECTION_FEED_POST = "app.bsky.feed.post"
        private const val COLLECTION_THREADGATE = "app.bsky.feed.threadgate"
        private const val COLLECTION_POSTGATE = "app.bsky.feed.postgate"
        private const val MAX_IMAGE_SIZE = 1_000_000 // 1MB limit for Bluesky images
        private const val MAX_IMAGE_DIMENSION = 2048
    }

    /**
     * Create a post on Bluesky. Returns the AT URI of the created post.
     */
    suspend fun createPost(
        draft: DraftPost,
        facets: List<RichTextFacet> = emptyList(),
        onProgress: ((Float) -> Unit)? = null,
    ): Result<String> = createPostInternal(draft, facets, onProgress).map { it.uri.toString() }

    internal suspend fun createPostInternal(
        draft: DraftPost,
        facets: List<RichTextFacet> = emptyList(),
        onProgress: ((Float) -> Unit)? = null,
    ): Result<ComAtprotoRepoCreateRecordOutput> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")
        val did = session.did

        val resolvedFacets = facets.ifEmpty {
            facetDetector.detectFacets(draft.text)
        }

        val videoBlob = draft.video?.let { uploadVideo(it, onProgress) }
        val captionsBlobs = if (draft.video != null && draft.video.captions.isNotEmpty()) {
            uploadCaptions(draft.video.captions)
        } else {
            emptyList()
        }

        val imageBlobs = if (draft.video == null && draft.gif == null) {
            draft.images.map { image -> uploadImage(image) }
        } else {
            emptyList()
        }

        val thumbBlob = when {
            draft.video == null && draft.images.isEmpty() && draft.gif != null && draft.gif.previewUrl.isNotBlank() -> {
                uploadRemoteImage(draft.gif.previewUrl)
            }
            draft.video == null && draft.images.isEmpty() && draft.gif == null && draft.externalLink?.thumbUrl != null -> {
                uploadRemoteImage(draft.externalLink.thumbUrl)
            }
            else -> null
        }

        val post = buildPostRecord(
            draft = draft,
            facets = resolvedFacets,
            imageBlobs = imageBlobs,
            videoBlob = videoBlob,
            captionsBlobs = captionsBlobs,
            thumbBlob = thumbBlob,
        )

        val recordJson = json.encodeToJsonElement(post)
        val recordWithType = addTypeField(recordJson, COLLECTION_FEED_POST)

        val response = atProtoClient.com.atproto.repo.createRecord(
            ComAtprotoRepoCreateRecordInput(
                repo = ATIdentifier.parse(did),
                collection = NSID.parse(COLLECTION_FEED_POST),
                record = recordWithType,
            )
        )

        val output = response.data
            ?: throw Exception("Failed to create post: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")

        val threadgate = draft.threadgate
        if (threadgate != null) {
            try {
                val postUri = output.uri
                val rkey = extractRkey(postUri.toString())
                val mappedRules = threadgate.mapNotNull { rule ->
                    when (rule) {
                        "mention" -> AppBskyFeedThreadgateAllowUnion.MentionRule(AppBskyFeedThreadgateMentionRule())
                        "follower" -> AppBskyFeedThreadgateAllowUnion.FollowerRule(AppBskyFeedThreadgateFollowerRule())
                        "following" -> AppBskyFeedThreadgateAllowUnion.FollowingRule(AppBskyFeedThreadgateFollowingRule())
                        else -> null
                    }
                }
                val threadgateRecord = AppBskyFeedThreadgate(
                    post = postUri,
                    allow = mappedRules,
                    createdAt = ATProtocolDate(nowISO8601())
                )
                val threadgateJson = json.encodeToJsonElement(threadgateRecord)
                val threadgateWithType = addTypeField(threadgateJson, COLLECTION_THREADGATE)

                atProtoClient.com.atproto.repo.createRecord(
                    ComAtprotoRepoCreateRecordInput(
                        repo = ATIdentifier.parse(did),
                        collection = NSID.parse(COLLECTION_THREADGATE),
                        rkey = rkey,
                        record = threadgateWithType,
                    )
                )
            } catch (e: Exception) {
                Timber.e(e, "Failed to create threadgate record for post ${output.uri}")
            }
        }

        output
    }

    /**
     * Create a thread (multiple posts linked together).
     * Returns the URI of the first (root) post.
     */
    suspend fun createThread(
        posts: List<Pair<DraftPost, List<RichTextFacet>>>,
    ): Result<String> = runCatching {
        require(posts.isNotEmpty()) { "Thread must have at least one post" }

        var rootUri: String? = null
        var rootCid: String? = null
        var parentUri: String? = null
        var parentCid: String? = null

        for ((index, pair) in posts.withIndex()) {
            val (draft, facets) = pair

            val threadDraft = if (index > 0 && parentUri != null && parentCid != null) {
                draft.copy(
                    replyTo = blue.catbird.domain.model.ReplyRef(
                        parentUri = parentUri!!,
                        parentCid = parentCid!!,
                        rootUri = rootUri ?: parentUri!!,
                        rootCid = rootCid ?: parentCid!!,
                    )
                )
            } else {
                draft
            }

            val response = createPostInternal(threadDraft, facets).getOrThrow()
            val uri = response.uri.toString()
            val cid = response.cid.toString()

            if (index == 0) {
                rootUri = uri
                rootCid = cid
            }
            parentUri = uri
            parentCid = cid
        }

        rootUri ?: throw Exception("Failed to create thread")
    }

    /**
     * Publish a thread atomically via a single `com.atproto.repo.applyWrites`.
     *
     * Reply refs for post N+1 use the locally computed DAG-CBOR CID of post N,
     * so the whole thread is created in one transaction.
     */
    suspend fun createThreadAtomic(
        posts: List<Pair<DraftPost, List<RichTextFacet>>>,
        threadgateSettings: List<ThreadgateSetting>? = null,
        quotesDisabled: Boolean = false,
    ): Result<String> = runCatching {
        require(posts.isNotEmpty()) { "Thread must have at least one post" }
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")
        val did = session.did

        val writes = mutableListOf<ComAtprotoRepoApplyWritesInputWritesUnion>()
        var rootUri: String? = null
        var rootCid: String? = null
        var parentUri: String? = null
        var parentCid: String? = null

        for ((index, pair) in posts.withIndex()) {
            val (draft, facets) = pair

            val threadDraft = if (index > 0 && parentUri != null && parentCid != null) {
                draft.copy(
                    replyTo = blue.catbird.domain.model.ReplyRef(
                        parentUri = parentUri!!,
                        parentCid = parentCid!!,
                        rootUri = rootUri ?: parentUri!!,
                        rootCid = rootCid ?: parentCid!!,
                    )
                )
            } else {
                draft
            }

            val resolvedFacets = facets.ifEmpty { facetDetector.detectFacets(threadDraft.text) }
            val videoBlob = threadDraft.video?.let { uploadVideo(it) }
            val captionsBlobs = if (threadDraft.video != null && threadDraft.video.captions.isNotEmpty()) {
                uploadCaptions(threadDraft.video.captions)
            } else {
                emptyList()
            }

            val imageBlobs = if (threadDraft.video == null && threadDraft.gif == null) {
                threadDraft.images.map { uploadImage(it) }
            } else {
                emptyList()
            }

            val thumbBlob = when {
                threadDraft.video == null && threadDraft.images.isEmpty() && threadDraft.gif != null && threadDraft.gif.previewUrl.isNotBlank() -> {
                    uploadRemoteImage(threadDraft.gif.previewUrl)
                }
                threadDraft.video == null && threadDraft.images.isEmpty() && threadDraft.gif == null && threadDraft.externalLink?.thumbUrl != null -> {
                    uploadRemoteImage(threadDraft.externalLink.thumbUrl)
                }
                else -> null
            }

            val post = buildPostRecord(
                draft = threadDraft,
                facets = resolvedFacets,
                imageBlobs = imageBlobs,
                videoBlob = videoBlob,
                captionsBlobs = captionsBlobs,
                thumbBlob = thumbBlob,
            )

            val recordJson = json.encodeToJsonElement(post)
            val cid = Cid.compute(recordJson)

            val rkey = blue.catbird.util.Tid.next()
            val uri = "at://$did/$COLLECTION_FEED_POST/$rkey"
            if (index == 0) {
                rootUri = uri
                rootCid = cid
            }
            parentUri = uri
            parentCid = cid

            val recordWithType = addTypeField(recordJson, COLLECTION_FEED_POST)
            writes.add(
                ComAtprotoRepoApplyWritesInputWritesUnion.Create(
                    ComAtprotoRepoApplyWritesCreate(
                        collection = NSID.parse(COLLECTION_FEED_POST),
                        rkey = rkey,
                        value = recordWithType,
                    )
                )
            )

            // Postgate record per post if quotes disabled
            if (quotesDisabled) {
                val postgateRecord = AppBskyFeedPostgate(
                    post = ATProtocolURI(uri),
                    embeddingRules = listOf(
                        AppBskyFeedPostgateEmbeddingRulesUnion.DisableRule(AppBskyFeedPostgateDisableRule())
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
                        )
                    )
                )
            }

            // Threadgate on root post if non-default
            if (index == 0) {
                val tgRules = threadgateSettings ?: threadDraft.threadgate?.let { legacyRules ->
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
                    val threadgateRecord = AppBskyFeedThreadgate(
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
                            )
                        )
                    )
                }
            }
        }

        val response = atProtoClient.com.atproto.repo.applyWrites(
            ComAtprotoRepoApplyWritesInput(
                repo = ATIdentifier.parse(did),
                writes = writes,
            )
        )
        if (response.responseCode !in 200..299 || response.data == null) {
            throw Exception("Failed to apply thread writes: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")
        }

        rootUri ?: throw Exception("Failed to create thread")
    }

    /**
     * Publishes a thread request using the full publishing pipeline.
     */
    suspend fun publishThread(request: ThreadPublishRequest): Result<List<String>> = runCatching {
        require(request.posts.isNotEmpty()) { "Thread must have at least one post" }

        request.onStage?.invoke(PublishStage.PROCESSING)

        val pairs = request.posts.mapIndexed { index, post ->
            val draft = if (index == 0 && request.replyTo != null) {
                post.copy(
                    replyTo = request.replyTo,
                    languages = request.languages.ifEmpty { post.languages },
                )
            } else {
                post.copy(
                    languages = request.languages.ifEmpty { post.languages },
                )
            }
            val facets = facetDetector.detectFacets(draft.text)
            Pair(draft, facets)
        }

        request.onStage?.invoke(PublishStage.POSTING)

        val rootUri = createThreadAtomic(
            posts = pairs,
            threadgateSettings = request.threadgate,
            quotesDisabled = request.quotesDisabled,
        ).getOrThrow()

        listOf(rootUri)
    }

    /**
     * Delete a post by its AT URI.
     */
    suspend fun deletePost(uri: String): Result<Unit> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val rkey = extractRkey(uri)

        atProtoClient.com.atproto.repo.deleteRecord(
            ComAtprotoRepoDeleteRecordInput(
                repo = ATIdentifier.parse(session.did),
                collection = NSID.parse(COLLECTION_FEED_POST),
                rkey = rkey,
            )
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
                is ThreadgateSetting.ListRule -> AppBskyFeedThreadgateAllowUnion.ListRule(
                    AppBskyFeedThreadgateListRule(list = ATProtocolURI(setting.listUri))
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
        val replyRef = draft.replyTo?.let { reply ->
            AppBskyFeedPostReplyRef(
                root = ComAtprotoRepoStrongRef(
                    uri = ATProtocolURI(reply.rootUri),
                    cid = CID(reply.rootCid),
                ),
                parent = ComAtprotoRepoStrongRef(
                    uri = ATProtocolURI(reply.parentUri),
                    cid = CID(reply.parentCid),
                ),
            )
        }

        val embed = buildEmbed(draft, imageBlobs, videoBlob, captionsBlobs, thumbBlob)

        val atFacets = facets.map { facet ->
            AppBskyRichtextFacet(
                index = AppBskyRichtextFacetByteSlice(
                    byteStart = facet.byteStart.toLong(),
                    byteEnd = facet.byteEnd.toLong(),
                ),
                features = listOf(
                    when (facet.feature) {
                        is FacetFeature.Mention -> AppBskyRichtextFacetFeaturesUnion.Mention(
                            AppBskyRichtextFacetMention(did = blue.catbird.petrel.core.types.DID.parse(facet.feature.did))
                        )
                        is FacetFeature.Link -> AppBskyRichtextFacetFeaturesUnion.Link(
                            AppBskyRichtextFacetLink(uri = URI.parse(facet.feature.uri))
                        )
                        is FacetFeature.Hashtag -> AppBskyRichtextFacetFeaturesUnion.Tag(
                            AppBskyRichtextFacetTag(tag = facet.feature.tag)
                        )
                    }
                ),
            )
        }

        val labels = if (draft.labels.isNotEmpty()) {
            AppBskyFeedPostLabelsUnion.SelfLabels(
                ComAtprotoLabelDefsSelfLabels(
                    values = draft.labels.map { ComAtprotoLabelDefsSelfLabel(`val` = it) }
                )
            )
        } else {
            null
        }

        return AppBskyFeedPost(
            text = draft.text,
            facets = atFacets.ifEmpty { null },
            reply = replyRef,
            embed = embed,
            langs = draft.languages.take(3).map { Language(it) }.ifEmpty { null },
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
        val hasImages = imageBlobs.isNotEmpty()
        val hasVideo = videoBlob != null && draft.video != null
        val hasGif = draft.gif != null
        val hasExternal = draft.externalLink != null && !hasImages && !hasVideo && !hasGif
        val hasQuote = draft.quoteTo != null

        val quoteRecord = draft.quoteTo?.let { quote ->
            AppBskyEmbedRecord(
                record = ComAtprotoRepoStrongRef(
                    uri = ATProtocolURI(quote.uri),
                    cid = CID(quote.cid),
                )
            )
        }

        return when {
            hasVideo && hasQuote -> {
                AppBskyFeedPostEmbedUnion.RecordWithMedia(
                    AppBskyEmbedRecordWithMedia(
                        record = quoteRecord!!,
                        media = AppBskyEmbedRecordWithMediaMediaUnion.Video(
                            buildVideoEmbed(draft.video!!, videoBlob!!, captionsBlobs)
                        ),
                    )
                )
            }
            hasVideo -> {
                AppBskyFeedPostEmbedUnion.Video(
                    buildVideoEmbed(draft.video!!, videoBlob!!, captionsBlobs)
                )
            }
            hasGif && hasQuote -> {
                AppBskyFeedPostEmbedUnion.RecordWithMedia(
                    AppBskyEmbedRecordWithMedia(
                        record = quoteRecord!!,
                        media = AppBskyEmbedRecordWithMediaMediaUnion.External(
                            buildGifEmbed(draft.gif!!, thumbBlob)
                        ),
                    )
                )
            }
            hasGif -> {
                AppBskyFeedPostEmbedUnion.External(
                    buildGifEmbed(draft.gif!!, thumbBlob)
                )
            }
            hasImages && hasQuote -> {
                val mediaUnion = if (imageBlobs.size <= 4) {
                    AppBskyEmbedRecordWithMediaMediaUnion.Images(buildImageEmbed(draft, imageBlobs))
                } else {
                    AppBskyEmbedRecordWithMediaMediaUnion.Gallery(buildGalleryEmbed(draft.images, imageBlobs))
                }
                AppBskyFeedPostEmbedUnion.RecordWithMedia(
                    AppBskyEmbedRecordWithMedia(
                        record = quoteRecord!!,
                        media = mediaUnion,
                    )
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
                        media = AppBskyEmbedRecordWithMediaMediaUnion.External(
                            buildExternalEmbed(draft.externalLink!!, thumbBlob)
                        ),
                    )
                )
            }
            hasQuote -> {
                AppBskyFeedPostEmbedUnion.Record(quoteRecord!!)
            }
            hasExternal -> {
                AppBskyFeedPostEmbedUnion.External(
                    buildExternalEmbed(draft.externalLink!!, thumbBlob)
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
            external = AppBskyEmbedExternalExternal(
                uri = URI.parse(link.uri),
                title = link.title,
                description = link.description,
                thumb = thumbBlob,
            )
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
            external = AppBskyEmbedExternalExternal(
                uri = URI.parse(gifUri),
                title = title,
                description = description,
                thumb = thumbBlob,
            )
        )
    }

    internal fun buildGalleryEmbed(
        images: List<PostImage>,
        blobs: List<Blob>,
    ): AppBskyEmbedGallery {
        val items = images.zip(blobs).map { (postImage, blob) ->
            val ratio = postImage.aspectRatio
            AppBskyEmbedGalleryItemsUnion.Image(
                AppBskyEmbedGalleryImage(
                    image = blob,
                    alt = postImage.altText,
                    aspectRatio = if (ratio != null) {
                        AppBskyEmbedDefsAspectRatio(width = ratio.width.toLong(), height = ratio.height.toLong())
                    } else {
                        AppBskyEmbedDefsAspectRatio(width = 1, height = 1)
                    },
                )
            )
        }
        return AppBskyEmbedGallery(items = items)
    }

    internal fun createGifDescription(title: String, alt: String?): String {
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
        val aspectRatio = if (video.width > 0 && video.height > 0) {
            AppBskyEmbedDefsAspectRatio(width = video.width.toLong(), height = video.height.toLong())
        } else {
            null
        }
        val captions = captionsBlobs.map { (lang, captionBlob) ->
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
        val images = draft.images.zip(imageBlobs).map { (postImage, blob) ->
            AppBskyEmbedImagesImage(
                image = blob,
                alt = postImage.altText,
                aspectRatio = postImage.aspectRatio?.let {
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
    ): Blob = withContext(Dispatchers.IO) {
        val limitsResponse = atProtoClient.app.bsky.video.getUploadLimits()
        val limits = limitsResponse.data
        if (limits != null && !limits.canUpload) {
            throw Exception("Video upload not allowed: ${limits.message ?: limits.error ?: "Upload limit reached"}")
        }

        val videoBytes = readVideoBytes(video.uri)
            ?: throw Exception("Failed to read video: ${video.uri}")

        if (videoBytes.size > DraftPost.MAX_VIDEO_SIZE_BYTES) {
            throw Exception("Video size exceeds 100MB limit (${videoBytes.size} bytes)")
        }

        onProgress?.invoke(0.1f)

        val uploadResponse = atProtoClient.app.bsky.video.uploadVideo(
            AppBskyVideoUploadVideoInput(data = videoBytes)
        )

        val uploadOutput = uploadResponse.data
            ?: throw Exception("Failed to upload video: HTTP ${uploadResponse.responseCode} ${uploadResponse.errorBody ?: ""}")

        var jobStatus = uploadOutput.jobStatus
        val jobId = jobStatus.jobId

        onProgress?.invoke(0.3f)

        var attempts = 0
        val maxAttempts = 60
        while (jobStatus.state != "completed" && jobStatus.state != "failed" && attempts < maxAttempts) {
            delay(1000)
            attempts++

            val statusResponse = atProtoClient.app.bsky.video.getJobStatus(
                AppBskyVideoGetJobStatusParameters(jobId = jobId)
            )

            val statusOutput = statusResponse.data
                ?: throw Exception("Failed to check video job status: HTTP ${statusResponse.responseCode}")

            jobStatus = statusOutput.jobStatus
            val jobProgress = jobStatus.progress ?: ((attempts.toFloat() / maxAttempts) * 100).toInt()
            val calculatedProgress = 0.3f + 0.7f * (jobProgress.toFloat() / 100f).coerceIn(0f, 1f)
            onProgress?.invoke(calculatedProgress)
        }

        if (jobStatus.state == "failed") {
            throw Exception("Video processing failed: ${jobStatus.error ?: jobStatus.message ?: "Unknown processing error"} (jobId: $jobId)")
        }

        if (jobStatus.state != "completed") {
            throw Exception("Video processing timed out for job $jobId")
        }

        onProgress?.invoke(1.0f)

        jobStatus.blob ?: throw Exception("Video processing completed but no blob returned")
    }

    private suspend fun uploadCaptions(captions: List<VideoCaption>): List<Pair<String, Blob>> = withContext(Dispatchers.IO) {
        captions.mapNotNull { caption ->
            try {
                val uri = Uri.parse(caption.vttUri)
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null) {
                    val resp = atProtoClient.com.atproto.repo.uploadBlob(
                        ComAtprotoRepoUploadBlobInput(data = bytes)
                    )
                    val blob = resp.data?.blob
                    if (blob != null) {
                        Pair(caption.lang, blob)
                    } else null
                } else null
            } catch (e: Exception) {
                Timber.e(e, "Failed to upload caption for ${caption.lang}")
                null
            }
        }
    }

    private suspend fun uploadRemoteImage(imageUrl: String): Blob? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(imageUrl).get().build()
            val resp = httpClient.newCall(req).execute()
            if (!resp.isSuccessful) return@withContext null
            val rawBytes = resp.body?.bytes() ?: return@withContext null

            // Resize if needed
            val compressedBytes = compressImageBytes(rawBytes)
            val uploadResp = atProtoClient.com.atproto.repo.uploadBlob(
                ComAtprotoRepoUploadBlobInput(data = compressedBytes)
            )
            uploadResp.data?.blob
        } catch (e: Exception) {
            Timber.w(e, "Failed to upload remote image $imageUrl")
            null
        }
    }

    private fun compressImageBytes(rawBytes: ByteArray): ByteArray {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, options)
        val origWidth = options.outWidth
        val origHeight = options.outHeight

        if (origWidth <= MAX_IMAGE_DIMENSION && origHeight <= MAX_IMAGE_DIMENSION && rawBytes.size <= MAX_IMAGE_SIZE) {
            return rawBytes
        }

        val scale = maxOf(origWidth.toFloat() / MAX_IMAGE_DIMENSION, origHeight.toFloat() / MAX_IMAGE_DIMENSION, 1f)
        val targetWidth = (origWidth / scale).toInt().coerceAtLeast(1)
        val targetHeight = (origHeight / scale).toInt().coerceAtLeast(1)

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = scale.toInt().coerceAtLeast(1)
        }
        val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions) ?: return rawBytes
        val scaled = if (bitmap.width != targetWidth || bitmap.height != targetHeight) {
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        } else {
            bitmap
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray()
    }

    private suspend fun readVideoBytes(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            Timber.e(e, "Failed to read video bytes from $uri")
            null
        }
    }

    /**
     * Upload an image and return a Blob reference.
     */
    private suspend fun uploadImage(image: PostImage): Blob = withContext(Dispatchers.IO) {
        val imageBytes = readImageBytes(image.uri)
            ?: throw Exception("Failed to read image: ${image.uri}")

        val compressed = compressImageBytes(imageBytes)
        val response = atProtoClient.com.atproto.repo.uploadBlob(
            ComAtprotoRepoUploadBlobInput(data = compressed)
        )

        response.data?.blob
            ?: throw Exception("Failed to upload image: no blob in response")
    }

    private suspend fun readImageBytes(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            Timber.e(e, "Failed to read image bytes from $uri")
            null
        }
    }

    /**
     * Read image dimensions for aspect ratio.
     */
    suspend fun getImageAspectRatio(uri: Uri): blue.catbird.domain.model.AspectRatio? = withContext(Dispatchers.IO) {
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
            if (options.outWidth > 0 && options.outHeight > 0) {
                blue.catbird.domain.model.AspectRatio(options.outWidth, options.outHeight)
            } else {
                null
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to read image dimensions from $uri")
            null
        }
    }

    private fun addTypeField(element: JsonElement, type: String): JsonElement {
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
