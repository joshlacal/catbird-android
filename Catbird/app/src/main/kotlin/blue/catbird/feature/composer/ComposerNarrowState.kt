package blue.catbird.feature.composer

import androidx.compose.runtime.saveable.listSaver
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.services.posting.FacetDetector

internal sealed interface AltTextTarget {
    val postId: String
    val label: String

    data class Image(
        override val postId: String,
        val imageId: String,
    ) : AltTextTarget {
        override val label: String = "Describe this image"
    }

    data class Video(
        override val postId: String,
    ) : AltTextTarget {
        override val label: String = "Describe this video"
    }

    data class Gif(
        override val postId: String,
    ) : AltTextTarget {
        override val label: String = "Describe this GIF"
    }

    companion object {
        val Saver =
            listSaver<AltTextTarget?, String>(
                save = { target ->
                    when (target) {
                        null -> emptyList()
                        is Image -> listOf("image", target.postId, target.imageId)
                        is Video -> listOf("video", target.postId)
                        is Gif -> listOf("gif", target.postId)
                    }
                },
                restore = { list ->
                    when (list.firstOrNull()) {
                        "image" -> if (list.size >= 3) Image(list[1], list[2]) else null
                        "video" -> if (list.size >= 2) Video(list[1]) else null
                        "gif" -> if (list.size >= 2) Gif(list[1]) else null
                        else -> null
                    }
                },
            )
    }
}

internal data class ComposerTopBarState(
    val title: String,
    val postLabel: String,
    val canPost: Boolean,
    val isPosting: Boolean,
    val draftSaveStatus: DraftSaveStatus,
    val showDraftsButton: Boolean,
)

internal data class ComposerBannersState(
    val error: String?,
    val canPost: Boolean,
    val isPosting: Boolean,
    val canQueueOffline: Boolean,
    val isSavingDraft: Boolean,
    val isReplying: Boolean,
    val hasUnresolvedPhotos: Boolean,
    val hasContent: Boolean,
    val targetFetchFailed: Boolean,
    val targetFetchError: String?,
    val isLoadingTarget: Boolean,
    val autosaveDisabledForLimit: Boolean,
    val missingAltWarning: Boolean,
    val targetAuthorHandle: String?,
    val targetText: String?,
)

internal data class ComposerMentionState(
    val suggestions: List<TypeaheadProfile> = emptyList(),
    val queryActive: Boolean = false,
)

internal data class ComposerFooterState(
    val activePostMeta: ComposerPostDraft,
    val threadStateMeta: ComposerThreadState,
    val requireAltText: Boolean,
    val suggestedLanguage: LanguageSuggester.Suggestion?,
    val canPost: Boolean,
    val isPosting: Boolean,
    val postButtonText: String,
)

internal data class ComposerPostCardState(
    val post: ComposerPostDraft,
    val userAvatarUrl: String?,
    val userHandle: String?,
    val isActive: Boolean,
    val isThread: Boolean,
    val requireAltText: Boolean,
    val isPosting: Boolean,
    val publishQueued: Boolean,
    val resolvedLink: ResolvedLink.External?,
    val isLinkLoading: Boolean,
    val resolvedQuote: ComposerQuotePreview?,
    val isQuoteLoading: Boolean,
    val pendingCursorSelection: CursorSelectionRequest?,
)

internal data class ComposerOverlayTriggerState(
    val showDraftsSheet: Boolean = false,
    val showGifPicker: Boolean = false,
    val hasIncompleteDraft: Boolean = false,
)

internal data class ComposerVideoGuardState(
    val isPosting: Boolean = false,
    val videoPostIds: Set<String> = emptySet(),
)

internal fun ComposerUiState.activeShortenedCharCount(): Int = FacetDetector.shortenedGraphemeLength(activePost.text)

internal fun ComposerUiState.requiresCloseConfirmation(): Boolean {
    val hasContent = threadState.posts.any { !it.isEmpty }
    val hasBluemoji = threadState.posts.any { it.hasBluemoji }
    val unresolved = threadState.hasUnresolvedPhotos
    return hasContent && (threadState.isDirty || hasBluemoji || unresolved)
}

internal fun ComposerUiState.toTopBarState(): ComposerTopBarState =
    ComposerTopBarState(
        title =
            when {
                isReplying -> "Reply"
                isQuoting -> "Quote"
                threadState.isThread -> "Thread"
                else -> "New Post"
            },
        postLabel = composerPostButtonLabel(this),
        canPost = canPost,
        isPosting = isPosting,
        draftSaveStatus = draftSaveStatus,
        showDraftsButton = !isReplying && !threadState.hasUnresolvedPhotos,
    )

internal fun ComposerUiState.toBannersState(): ComposerBannersState =
    ComposerBannersState(
        error = error,
        canPost = canPost,
        isPosting = isPosting,
        canQueueOffline = canQueueOffline,
        isSavingDraft = isSavingDraft,
        isReplying = isReplying,
        hasUnresolvedPhotos = threadState.hasUnresolvedPhotos,
        hasContent = threadState.posts.any { !it.isEmpty },
        targetFetchFailed = targetFetchFailed,
        targetFetchError = targetFetchError,
        isLoadingTarget = isLoadingTarget,
        autosaveDisabledForLimit = autosaveDisabledForLimit,
        missingAltWarning = missingAltWarning,
        targetAuthorHandle = targetAuthorHandle,
        targetText = targetText,
    )

internal fun ComposerUiState.toMentionState(): ComposerMentionState =
    ComposerMentionState(
        suggestions = mentionSuggestions,
        queryActive = mentionQueryActive,
    )

internal fun ComposerUiState.toFooterState(): ComposerFooterState {
    val active = activePost
    val linkUrl = active.linkUrl
    val canonicalText =
        when {
            active.text.isBlank() -> ""
            linkUrl != null && !active.cardOnlyLink -> linkUrl
            else -> "x"
        }
    val activePostMeta = active.copy(text = canonicalText, bluemojiPlacements = emptyList())
    val threadStateMeta =
        ComposerThreadState(
            posts = listOf(activePostMeta),
            activePostIndex = 0,
            threadgate = threadState.threadgate,
            quotesDisabled = threadState.quotesDisabled,
            languages = threadState.languages,
            hasExplicitLanguages = threadState.hasExplicitLanguages,
        )
    return ComposerFooterState(
        activePostMeta = activePostMeta,
        threadStateMeta = threadStateMeta,
        requireAltText = requireAltText,
        suggestedLanguage = suggestedLanguage,
        canPost = canPost,
        isPosting = isPosting,
        postButtonText = composerPostButtonLabel(this),
    )
}

internal fun ComposerUiState.toPostCardState(postId: String): ComposerPostCardState? {
    val index = threadState.posts.indexOfFirst { it.id == postId }
    if (index == -1) return null
    val post = threadState.posts[index]
    return ComposerPostCardState(
        post = post,
        userAvatarUrl = userAvatarUrl,
        userHandle = userHandle,
        isActive = index == threadState.activePostIndex,
        isThread = threadState.isThread,
        requireAltText = requireAltText,
        isPosting = isPosting,
        publishQueued = publishQueued,
        resolvedLink = post.linkUrl?.let { resolvedLinks[it] },
        isLinkLoading = post.linkUrl != null && post.linkUrl in loadingPreviewUrls,
        resolvedQuote = post.quotePreview ?: post.quoteUri?.let { resolvedQuotes[it] },
        isQuoteLoading = post.quoteUri != null && post.quoteUri in loadingPreviewUrls,
        pendingCursorSelection = pendingCursorSelection?.takeIf { it.postId == post.id },
    )
}

internal fun ComposerUiState.toOverlayTriggerState(): ComposerOverlayTriggerState =
    ComposerOverlayTriggerState(
        showDraftsSheet = showDraftsSheet,
        showGifPicker = showGifPicker,
        hasIncompleteDraft = incompleteDraft != null,
    )

internal fun ComposerUiState.toVideoGuardState(): ComposerVideoGuardState =
    ComposerVideoGuardState(
        isPosting = isPosting,
        videoPostIds = threadState.posts.mapNotNullTo(mutableSetOf()) { if (it.video != null) it.id else null },
    )
