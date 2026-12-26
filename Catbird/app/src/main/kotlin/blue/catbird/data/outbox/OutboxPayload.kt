package blue.catbird.data.outbox

import androidx.core.net.toUri
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPlacement
import blue.catbird.domain.model.AspectRatio
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.QuoteRef
import blue.catbird.domain.model.ReplyRef
import kotlinx.serialization.Serializable

/**
 * Serializable payload for post creation or replies in the outbox.
 */
@Serializable
data class PostOutboxPayload(
    val text: String,
    val imageUris: List<String> = emptyList(),
    val imageAltTexts: List<String> = emptyList(),
    val videoUri: String? = null,
    val videoAltText: String = "",
    val replyParentUri: String? = null,
    val replyParentCid: String? = null,
    val replyRootUri: String? = null,
    val replyRootCid: String? = null,
    val quoteUri: String? = null,
    val quoteCid: String? = null,
    val languages: List<String> = emptyList(),
    val labels: List<String> = emptyList(),
    /**
     * True when the reply root was resolved from the parent record at compose time.
     * Absent (false) in payloads queued by older versions, which stored root = parent for
     * every reply; those are healed on send by `PostingService.healLegacyReplyRoot`.
     */
    val replyRootResolved: Boolean = false,
    /** Per-image aspect ratio (0 = unknown); empty in payloads queued by older versions. */
    val imageAspectWidths: List<Int> = emptyList(),
    val imageAspectHeights: List<Int> = emptyList(),
    /**
     * Client-chosen TID record key for the post. A retry reuses it, so a send whose ack was
     * lost is detected (record exists) instead of publishing a second post. Null in payloads
     * queued by older versions.
     */
    val recordRkey: String? = null,
    val bluemoji: Map<String, BluemojiItem> = emptyMap(),
    val bluemojiSticker: BluemojiItem? = null,
    val bluemojiPlacements: List<BluemojiPlacement> = emptyList(),
) {
    /** True when this is a reply whose root must be re-resolved before publishing. */
    val needsReplyRootHealing: Boolean
        get() = !replyRootResolved && replyParentUri != null && replyRootUri == replyParentUri

    fun toDraftPost(): DraftPost {
        val images =
            imageUris.mapIndexed { index, uriStr ->
                val w = imageAspectWidths.getOrElse(index) { 0 }
                val h = imageAspectHeights.getOrElse(index) { 0 }
                PostImage(
                    uri = uriStr.toUri(),
                    altText = imageAltTexts.getOrElse(index) { "" },
                    aspectRatio = if (w > 0 && h > 0) AspectRatio(width = w, height = h) else null,
                )
            }

        val video =
            videoUri?.let {
                PostVideo(
                    uri = it.toUri(),
                    durationMs = 0L,
                    width = 0,
                    height = 0,
                    altText = videoAltText,
                )
            }

        val replyRef =
            if (replyParentUri != null &&
                replyParentCid != null &&
                replyRootUri != null &&
                replyRootCid != null
            ) {
                ReplyRef(
                    parentUri = replyParentUri,
                    parentCid = replyParentCid,
                    rootUri = replyRootUri,
                    rootCid = replyRootCid,
                )
            } else {
                null
            }

        val quoteRef =
            if (quoteUri != null && quoteCid != null) {
                QuoteRef(
                    uri = quoteUri,
                    cid = quoteCid,
                )
            } else {
                null
            }

        return DraftPost(
            text = text,
            images = images,
            video = video,
            replyTo = replyRef,
            quoteTo = quoteRef,
            languages = languages,
            labels = labels,
            bluemoji = bluemoji,
            bluemojiSticker = bluemojiSticker,
            bluemojiPlacements = bluemojiPlacements,
        )
    }

    companion object {
        fun fromDraftPost(draft: DraftPost): PostOutboxPayload {
            return PostOutboxPayload(
                text = draft.text,
                imageUris = draft.images.map { it.uri.toString() },
                imageAltTexts = draft.images.map { it.altText },
                imageAspectWidths = draft.images.map { it.aspectRatio?.width ?: 0 },
                imageAspectHeights = draft.images.map { it.aspectRatio?.height ?: 0 },
                videoUri = draft.video?.uri?.toString(),
                videoAltText = draft.video?.altText ?: "",
                replyParentUri = draft.replyTo?.parentUri,
                replyParentCid = draft.replyTo?.parentCid,
                replyRootUri = draft.replyTo?.rootUri,
                replyRootCid = draft.replyTo?.rootCid,
                quoteUri = draft.quoteTo?.uri,
                quoteCid = draft.quoteTo?.cid,
                languages = draft.languages,
                labels = draft.labels,
                bluemoji = draft.bluemoji,
                bluemojiSticker = draft.bluemojiSticker,
                bluemojiPlacements = draft.bluemojiPlacements,
                replyRootResolved = draft.replyTo != null,
            )
        }
    }
}

/**
 * Serializable payload for likes, reposts, unlikes, and unreposts.
 */
@Serializable
data class InteractionOutboxPayload(
    val postUri: String,
    val postCid: String = "",
    val recordUri: String? = null,
)

/**
 * Serializable payload for sending MLS or Bluesky chat messages.
 */
@Serializable
data class MessageOutboxPayload(
    val conversationId: String,
    val text: String,
    val replyToId: String? = null,
)
