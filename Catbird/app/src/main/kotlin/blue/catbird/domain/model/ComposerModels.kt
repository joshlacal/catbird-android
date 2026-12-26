package blue.catbird.domain.model

import android.net.Uri
import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPlacement

/**
 * Draft post being composed. Represents the full state of a post
 * before submission to the Bluesky AT Protocol.
 */
data class DraftPost(
    val text: String = "",
    val images: List<PostImage> = emptyList(),
    val video: PostVideo? = null,
    val gif: blue.catbird.feature.composer.state.ComposerGif? = null,
    val externalLink: blue.catbird.data.repository.ResolvedLink.External? = null,
    val replyTo: ReplyRef? = null,
    val quoteTo: QuoteRef? = null,
    val languages: List<String> = emptyList(),
    val labels: List<String> = emptyList(),
    val threadgate: List<String>? = null,
    val bluemojiSticker: BluemojiItem? = null,
    val bluemojiPlacements: List<BluemojiPlacement> = emptyList(),
) {
    val isEmpty: Boolean
        get() =
            text.isBlank() &&
                images.isEmpty() &&
                video == null &&
                gif == null &&
                externalLink == null &&
                quoteTo == null &&
                bluemojiSticker == null
    val hasImages: Boolean
        get() = images.isNotEmpty()

    val hasVideo: Boolean
        get() = video != null

    val canAddImage: Boolean
        get() = images.size < MAX_IMAGES && video == null && gif == null && bluemojiSticker == null

    val canAddVideo: Boolean
        get() = images.isEmpty() && video == null && gif == null && bluemojiSticker == null

    companion object {
        const val MAX_IMAGES = 10
        const val MAX_TEXT_GRAPHEMES = 300

    /*
     * Single source for the client-side video limits (composer intake, transcoder, upload).
     * Matches upstream: 10 minutes / 300 MB (social-app/src/lib/constants.ts:197-203; ISO MB,
     * 1 MB = 1,000,000 bytes, as the video service counts). PostingService.uploadVideo streams
     * the file to the video service (VideoServiceUploader), so the size no longer bounds heap.
     * The service's own app.bsky.video.getUploadLimits answer is still checked per upload.
     */
        const val MAX_VIDEO_DURATION_MS = 10 * 60 * 1000L
        const val MAX_VIDEO_SIZE_MB = 300
        const val MAX_VIDEO_SIZE_BYTES = MAX_VIDEO_SIZE_MB * 1000 * 1000L

        /** User-facing copy for the limits above, e.g. "10 minutes". */
        val maxVideoDurationLabel: String get() = "${MAX_VIDEO_DURATION_MS / 60_000L} minutes"
    }
}

/**
 * Video picked from gallery, pending upload.
 */
data class PostVideo(
    val uri: Uri,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val altText: String = "",
    val thumbnailUri: Uri? = null,
    val sizeBytes: Long = 0L,
    val mimeType: String = "video/mp4",
    val captions: List<blue.catbird.feature.composer.state.VideoCaption> = emptyList(),
    /** Blob already uploaded by the composer pipeline; when set, publish reuses it instead of re-uploading. */
    val preUploadedBlob: blue.catbird.petrel.core.types.Blob? = null,
) {
    val hasAltText: Boolean get() = altText.isNotBlank()
    val isGif: Boolean get() = mimeType == "image/gif"
}

/**
 * Image picked from gallery, pending upload.
 */
data class PostImage(
    val uri: Uri,
    val altText: String = "",
    val aspectRatio: AspectRatio? = null,
    val mimeType: String = "image/jpeg",
) {
    val hasAltText: Boolean get() = altText.isNotBlank()
}

data class AspectRatio(
    val width: Int,
    val height: Int,
)

/**
 * Rich-text facet with byte-offset indices (UTF-8).
 */
data class RichTextFacet(
    val byteStart: Int,
    val byteEnd: Int,
    val feature: FacetFeature,
)

sealed class FacetFeature {
    data class Bluemoji(
        val claim: BluemojiClaim,
    ) : FacetFeature()

    data class Mention(
        val did: String,
    ) : FacetFeature()

    data class Link(
        val uri: String,
    ) : FacetFeature()

    data class Hashtag(
        val tag: String,
    ) : FacetFeature()
}

/**
 * Reference to a post being replied to.
 */
data class ReplyRef(
    val parentUri: String,
    val parentCid: String,
    val rootUri: String,
    val rootCid: String,
    val parentAuthorHandle: String = "",
    val parentAuthorDisplayName: String? = null,
    val parentText: String = "",
)

/**
 * Reference to a post being quoted.
 */
data class QuoteRef(
    val uri: String,
    val cid: String,
    val authorHandle: String = "",
    val authorDisplayName: String? = null,
    val text: String = "",
)

/**
 * A single post in a thread being composed.
 */
data class ComposerThreadPost(
    val id: String,
    val draft: DraftPost = DraftPost(),
    val facets: List<RichTextFacet> = emptyList(),
)
