package blue.catbird.services.posting

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import timber.log.Timber
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles posting to Bluesky via the AT Protocol.
 * Manages image uploads, facet construction, and record creation.
 */
@Singleton
class PostingService @Inject constructor(
  private val atProtoClient: ATProtoClient,
  private val facetDetector: FacetDetector,
  private val sessionManager: SessionManager,
  private val json: Json,
  @ApplicationContext private val context: Context,
) {
  companion object {
    private const val COLLECTION_FEED_POST = "app.bsky.feed.post"
    private const val MAX_IMAGE_SIZE = 1_000_000 // 1MB limit for Bluesky images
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

    // Detect facets if not pre-computed
    val resolvedFacets = facets.ifEmpty {
      facetDetector.detectFacets(draft.text)
    }

    // Upload video if present, otherwise images
    val videoBlob = draft.video?.let { uploadVideo(it, onProgress) }
    val imageBlobs = if (draft.video == null) {
      draft.images.map { image -> uploadImage(image) }
    } else {
      emptyList()
    }

    // Build the post record
    val post = buildPostRecord(draft, resolvedFacets, imageBlobs, videoBlob)

    // Serialize to JsonElement with $type field
    val recordJson = json.encodeToJsonElement(post)
    val recordWithType = addTypeField(recordJson, "app.bsky.feed.post")

    // Create the record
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
        val threadgateWithType = addTypeField(threadgateJson, "app.bsky.feed.threadgate")
        
        atProtoClient.com.atproto.repo.createRecord(
          ComAtprotoRepoCreateRecordInput(
            repo = ATIdentifier.parse(did),
            collection = NSID.parse("app.bsky.feed.threadgate"),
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

  private fun buildPostRecord(
    draft: DraftPost,
    facets: List<RichTextFacet>,
    imageBlobs: List<Blob>,
    videoBlob: Blob? = null,
  ): AppBskyFeedPost {
    // Build reply ref
    val replyRef = draft.replyTo?.let { reply ->
      AppBskyFeedPostReplyRef(
        root = ComAtprotoRepoStrongRef(
          uri = blue.catbird.petrel.core.types.ATProtocolURI(reply.rootUri),
          cid = CID(reply.rootCid),
        ),
        parent = ComAtprotoRepoStrongRef(
          uri = blue.catbird.petrel.core.types.ATProtocolURI(reply.parentUri),
          cid = CID(reply.parentCid),
        ),
      )
    }

    // Build embed (images, video, quote, or record with media)
    val embed = buildEmbed(draft, imageBlobs, videoBlob)

    // Build facets for the AT Protocol format
    val atFacets = facets.map { facet ->
      AppBskyRichtextFacet(
        index = AppBskyRichtextFacetByteSlice(
          byteStart = facet.byteStart,
          byteEnd = facet.byteEnd,
        ),
        features = listOf(
          when (facet.feature) {
            is FacetFeature.Mention -> AppBskyRichtextFacetFeaturesUnion.Mention(
              AppBskyRichtextFacetMention(
                did = blue.catbird.petrel.core.types.DID.parse(facet.feature.did)
              )
            )
            is FacetFeature.Link -> AppBskyRichtextFacetFeaturesUnion.Link(
              AppBskyRichtextFacetLink(
                uri = blue.catbird.petrel.core.types.URI.parse(facet.feature.uri)
              )
            )
            is FacetFeature.Hashtag -> AppBskyRichtextFacetFeaturesUnion.Tag(
              AppBskyRichtextFacetTag(tag = facet.feature.tag)
            )
          }
        ),
      )
    }

    // Build labels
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
      langs = draft.languages.map { Language(it) }.ifEmpty { null },
      labels = labels,
      createdAt = ATProtocolDate(nowISO8601()),
    )
  }

  private fun buildEmbed(
    draft: DraftPost,
    imageBlobs: List<Blob>,
    videoBlob: Blob? = null,
  ): AppBskyFeedPostEmbedUnion? {
    val hasImages = imageBlobs.isNotEmpty()
    val hasVideo = videoBlob != null && draft.video != null
    val hasQuote = draft.quoteTo != null

    return when {
      hasVideo && hasQuote -> {
        // Record with video embed
        AppBskyFeedPostEmbedUnion.RecordWithMedia(
          AppBskyEmbedRecordWithMedia(
            record = AppBskyEmbedRecord(
              record = ComAtprotoRepoStrongRef(
                uri = blue.catbird.petrel.core.types.ATProtocolURI(draft.quoteTo!!.uri),
                cid = CID(draft.quoteTo!!.cid),
              )
            ),
            media = AppBskyEmbedRecordWithMediaMediaUnion.Video(
              buildVideoEmbed(draft.video!!, videoBlob)
            ),
          )
        )
      }
      hasVideo -> {
        AppBskyFeedPostEmbedUnion.Video(
          buildVideoEmbed(draft.video!!, videoBlob)
        )
      }
      hasImages && hasQuote -> {
        // Record with image embed
        AppBskyFeedPostEmbedUnion.RecordWithMedia(
          AppBskyEmbedRecordWithMedia(
            record = AppBskyEmbedRecord(
              record = ComAtprotoRepoStrongRef(
                uri = blue.catbird.petrel.core.types.ATProtocolURI(draft.quoteTo!!.uri),
                cid = CID(draft.quoteTo!!.cid),
              )
            ),
            media = AppBskyEmbedRecordWithMediaMediaUnion.Images(
              buildImageEmbed(draft, imageBlobs)
            ),
          )
        )
      }
      hasImages -> {
        AppBskyFeedPostEmbedUnion.Images(
          buildImageEmbed(draft, imageBlobs)
        )
      }
      hasQuote -> {
        AppBskyFeedPostEmbedUnion.Record(
          AppBskyEmbedRecord(
            record = ComAtprotoRepoStrongRef(
              uri = blue.catbird.petrel.core.types.ATProtocolURI(draft.quoteTo!!.uri),
              cid = CID(draft.quoteTo!!.cid),
            )
          )
        )
      }
      else -> null
    }
  }

  private fun buildVideoEmbed(
    video: PostVideo,
    blob: Blob,
  ): AppBskyEmbedVideo {
    val aspectRatio = if (video.width > 0 && video.height > 0) {
      AppBskyEmbedDefsAspectRatio(width = video.width, height = video.height)
    } else {
      null
    }
    return AppBskyEmbedVideo(
      video = blob,
      alt = video.altText.ifBlank { null },
      aspectRatio = aspectRatio,
    )
  }

  private fun buildImageEmbed(
    draft: DraftPost,
    imageBlobs: List<Blob>,
  ): AppBskyEmbedImages {
    val images = draft.images.zip(imageBlobs).map { (postImage, blob) ->
      AppBskyEmbedImagesImage(
        image = blob,
        alt = postImage.altText,
        aspectRatio = postImage.aspectRatio?.let {
          AppBskyEmbedDefsAspectRatio(width = it.width, height = it.height)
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
    // 1. Query upload limits
    val limitsResponse = atProtoClient.app.bsky.video.getUploadLimits()
    val limits = limitsResponse.data
    if (limits != null && !limits.canUpload) {
      throw Exception("Video upload not allowed: ${limits.message ?: limits.error ?: "Upload limit reached"}")
    }

    // 2. Read video bytes from URI
    val videoBytes = readVideoBytes(video.uri)
      ?: throw Exception("Failed to read video: ${video.uri}")

    if (videoBytes.size > DraftPost.MAX_VIDEO_SIZE_BYTES) {
      throw Exception("Video size exceeds 100MB limit (${videoBytes.size} bytes)")
    }

    onProgress?.invoke(0.1f)

    // 3. Upload video
    val uploadResponse = atProtoClient.app.bsky.video.uploadVideo(
      AppBskyVideoUploadVideoInput(data = videoBytes)
    )

    val uploadOutput = uploadResponse.data
      ?: throw Exception("Failed to upload video: HTTP ${uploadResponse.responseCode} ${uploadResponse.errorBody ?: ""}")

    var jobStatus = uploadOutput.jobStatus
    val jobId = jobStatus.jobId

    onProgress?.invoke(0.3f)

    // 4. Poll getJobStatus until completed or failed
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
      throw Exception("Video processing failed: ${jobStatus.error ?: jobStatus.message ?: "Unknown processing error"}")
    }

    if (jobStatus.state != "completed") {
      throw Exception("Video processing timed out for job $jobId")
    }

    onProgress?.invoke(1.0f)

    jobStatus.blob ?: throw Exception("Video processing completed but no blob returned")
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

    val response = atProtoClient.com.atproto.repo.uploadBlob(
      ComAtprotoRepoUploadBlobInput(data = imageBytes)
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
    // at://did:plc:xxx/app.bsky.feed.post/rkey → rkey
    return atUri.substringAfterLast("/")
  }

  private fun nowISO8601(): String {
    return DateTimeFormatter.ISO_INSTANT.format(Instant.now())
  }
}
