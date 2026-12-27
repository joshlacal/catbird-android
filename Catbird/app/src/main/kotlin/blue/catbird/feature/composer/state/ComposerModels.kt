package blue.catbird.feature.composer.state

import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPlacement
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class ComposerImageRef(
    val id: String,
    val uri: String,
    val altText: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val localRefPath: String? = null,
    // Only retained by SavedStateHandle. Unresolved slots cannot enter a draft or post.
    val importSource: String? = null,
    // Jobs do not survive process death. Restore unfinished slots as retryable.
    @kotlinx.serialization.Transient val importing: Boolean = false,
)

@Serializable
data class ComposerGif(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val title: String = "",
    val previewUrl: String = "",
    val alt: String = "",
    val mp4Slug: String? = null,
    val webmSlug: String? = null,
)

@Serializable
data class VideoCaption(
    val lang: String,
    val vttUri: String,
)

@Serializable
sealed interface ComposerVideoState {
    val uri: String
    val altText: String
    val captions: List<VideoCaption>
    val thumbnailUri: String?
    val durationMs: Long
    val width: Int
    val height: Int

    @Serializable
    data class Idle(
        override val uri: String,
        override val altText: String = "",
        override val captions: List<VideoCaption> = emptyList(),
        override val thumbnailUri: String? = null,
        override val durationMs: Long = 0L,
        override val width: Int = 0,
        override val height: Int = 0,
    ) : ComposerVideoState

    @Serializable
    data class Transcoding(
        override val uri: String,
        val progress: Float,
        override val altText: String = "",
        override val captions: List<VideoCaption> = emptyList(),
        override val thumbnailUri: String? = null,
        override val durationMs: Long = 0L,
        override val width: Int = 0,
        override val height: Int = 0,
    ) : ComposerVideoState

    @Serializable
    data class Uploading(
        override val uri: String,
        val progress: Float,
        override val altText: String = "",
        override val captions: List<VideoCaption> = emptyList(),
        override val thumbnailUri: String? = null,
        override val durationMs: Long = 0L,
        override val width: Int = 0,
        override val height: Int = 0,
    ) : ComposerVideoState

    @Serializable
    data class Processing(
        override val uri: String,
        val jobId: String,
        val progress: Float,
        override val altText: String = "",
        override val captions: List<VideoCaption> = emptyList(),
        override val thumbnailUri: String? = null,
        override val durationMs: Long = 0L,
        override val width: Int = 0,
        override val height: Int = 0,
    ) : ComposerVideoState

    @Serializable
    data class Done(
        override val uri: String,
        val jobId: String,
        val blobJson: String,
        override val width: Int = 0,
        override val height: Int = 0,
        override val altText: String = "",
        override val captions: List<VideoCaption> = emptyList(),
        override val thumbnailUri: String? = null,
        override val durationMs: Long = 0L,
    ) : ComposerVideoState

    @Serializable
    data class Error(
        override val uri: String,
        val message: String,
        val jobId: String? = null,
        override val altText: String = "",
        override val captions: List<VideoCaption> = emptyList(),
        override val thumbnailUri: String? = null,
        override val durationMs: Long = 0L,
        override val width: Int = 0,
        override val height: Int = 0,
    ) : ComposerVideoState
}

@Serializable
data class ComposerQuotePreview(
    val uri: String,
    val cid: String = "",
    val authorHandle: String = "",
    val authorDisplayName: String? = null,
    val authorAvatarUrl: String? = null,
    val text: String = "",
)

@Serializable
data class ComposerPostDraft(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "",
    val labels: List<String> = emptyList(),
    val images: List<ComposerImageRef> = emptyList(),
    val video: ComposerVideoState? = null,
    /**
     * Stable DraftMediaStore key for [video], assigned on first draft save and reused by every
     * later autosave so the file is copied once. Cleared when the video is replaced or removed.
     */
    val videoLocalRefPath: String? = null,
    val gif: ComposerGif? = null,
    val linkUrl: String? = null,
    val dismissedLinkUrls: Set<String> = emptySet(),
    val quoteUri: String? = null,
    val quotePreview: ComposerQuotePreview? = null,
    val bluemojiPlacements: List<BluemojiPlacement> = emptyList(),
    val bluemojiSticker: BluemojiItem? = null,
) {
    val isEmpty: Boolean
        get() =
            text.isBlank() &&
                images.isEmpty() &&
                video == null &&
                gif == null &&
                linkUrl == null &&
                quoteUri == null &&
                quotePreview == null &&
                bluemojiSticker == null

    val hasMedia: Boolean
        get() = images.isNotEmpty() || video != null || gif != null || bluemojiSticker != null

    val hasBluemoji: Boolean
        get() = bluemojiSticker != null || bluemojiPlacements.isNotEmpty()

    // app.bsky.draft has no custom facets or stickers. Preserve a readable fallback
    // without treating typed aliases as selections when the draft is reopened.
    val serverDraftText: String
        get() {
            val sticker = bluemojiSticker ?: return text
            return when {
                text.isBlank() -> sticker.name
                sticker.name in text -> text
                else -> "${text.trimEnd()} ${sticker.name}"
            }
        }

    val canAddSticker: Boolean
        get() = !hasMediaOrLink && quoteUri == null && quotePreview == null

    val hasMediaOrLink: Boolean
        get() = hasMedia || linkUrl != null
}

@Serializable
sealed interface ThreadgateSetting {
    @Serializable data object Everybody : ThreadgateSetting

    @Serializable data object Nobody : ThreadgateSetting

    @Serializable data object Mention : ThreadgateSetting

    @Serializable data object Following : ThreadgateSetting

    @Serializable data object Followers : ThreadgateSetting

    @Serializable data class ListRule(
        val listUri: String,
    ) : ThreadgateSetting
}

@Serializable
data class ComposerThreadState(
    val posts: List<ComposerPostDraft> = listOf(ComposerPostDraft()),
    val activePostIndex: Int = 0,
    val threadgate: List<ThreadgateSetting> = listOf(ThreadgateSetting.Everybody),
    val quotesDisabled: Boolean = false,
    // A later device language change must not retag a restored composition.
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val languages: List<String> =
        listOf(
            java.util.Locale
                .getDefault()
                .language
                .ifBlank { "en" },
        ),
    // An intentionally empty selection must survive restoration. Older empty states inherited the default.
    val hasExplicitLanguages: Boolean = false,
    val draftId: String? = null,
    val isDirty: Boolean = false,
) {
    val activePost: ComposerPostDraft
        get() = posts.getOrElse(activePostIndex) { posts.firstOrNull() ?: ComposerPostDraft() }

    val hasUnresolvedPhotos: Boolean
        get() = posts.any { post -> post.images.any { it.importSource != null } }

    val isThread: Boolean
        get() = posts.size > 1
}

sealed interface ComposerAction {
    data object AddPost : ComposerAction

    data class RemovePost(
        val postId: String,
    ) : ComposerAction

    data class FocusPost(
        val postId: String,
    ) : ComposerAction

    data class UpdateText(
        val postId: String,
        val text: String,
        val cursor: Int? = null,
    ) : ComposerAction

    data class InsertBluemoji(
        val draft: ComposerPostDraft,
    ) : ComposerAction

    data class RemoveBluemoji(
        val postId: String,
        val placement: BluemojiPlacement,
    ) : ComposerAction

    data class SetSticker(
        val postId: String,
        val item: BluemojiItem?,
    ) : ComposerAction

    data class AddImages(
        val postId: String,
        val images: List<ComposerImageRef>,
    ) : ComposerAction

    data class UpdateImport(
        val postId: String,
        val attempt: ComposerImageRef,
        val result: ComposerImageRef,
    ) : ComposerAction

    data class RemoveImage(
        val postId: String,
        val imageId: String,
    ) : ComposerAction

    data class MoveImage(
        val postId: String,
        val imageId: String,
        val offset: Int,
    ) : ComposerAction

    data class SetAlt(
        val postId: String,
        val imageId: String,
        val altText: String,
    ) : ComposerAction

    data class SetImageCrop(
        val postId: String,
        val imageId: String,
        val newUri: String,
        val width: Int,
        val height: Int,
    ) : ComposerAction

    data class SetVideo(
        val postId: String,
        val video: ComposerVideoState,
    ) : ComposerAction

    data class SetVideoState(
        val postId: String,
        val videoState: ComposerVideoState,
    ) : ComposerAction

    data class UpdateVideoMetadata(
        val postId: String,
        val uri: String,
        val thumbnailUri: String?,
        val durationMs: Long,
        val width: Int,
        val height: Int,
    ) : ComposerAction

    data class RemoveVideo(
        val postId: String,
    ) : ComposerAction

    data class SetVideoAlt(
        val postId: String,
        val altText: String,
    ) : ComposerAction

    data class SetVideoCaptions(
        val postId: String,
        val captions: List<VideoCaption>,
    ) : ComposerAction

    data class SetGif(
        val postId: String,
        val gif: ComposerGif,
    ) : ComposerAction

    data class SetGifAlt(
        val postId: String,
        val altText: String,
    ) : ComposerAction

    data class RemoveGif(
        val postId: String,
    ) : ComposerAction

    data class AttachLink(
        val postId: String,
        val url: String,
    ) : ComposerAction

    data class DismissLink(
        val postId: String,
        val url: String,
    ) : ComposerAction

    data class SetQuote(
        val postId: String,
        val uri: String,
        val preview: ComposerQuotePreview? = null,
    ) : ComposerAction

    data class UpdateQuotePreview(
        val postId: String,
        val preview: ComposerQuotePreview,
    ) : ComposerAction

    data class RemoveQuote(
        val postId: String,
    ) : ComposerAction

    data class SetLabels(
        val postId: String,
        val labels: List<String>,
    ) : ComposerAction

    data class SetThreadgate(
        val threadgate: List<ThreadgateSetting>,
    ) : ComposerAction

    data class SetQuotesDisabled(
        val quotesDisabled: Boolean,
    ) : ComposerAction

    data class SetLanguages(
        val languages: List<String>,
    ) : ComposerAction

    data class RestoreFromDraft(
        val state: ComposerThreadState,
    ) : ComposerAction

    data class MarkSaved(
        val draftId: String,
    ) : ComposerAction

    data object Clear : ComposerAction
}
