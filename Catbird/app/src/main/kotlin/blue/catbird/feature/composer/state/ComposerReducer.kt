package blue.catbird.feature.composer.state

import blue.catbird.domain.model.postLanguageTags
import java.util.UUID

private val BSKY_POST_URL_REGEX =
    Regex(
        "^https?://(?:staging\\.)?bsky\\.app/profile/([^/]+)/post/([^/?#]+)",
        RegexOption.IGNORE_CASE,
    )

private val AT_POST_URI_REGEX =
    Regex(
        "^at://([^/]+)/app\\.bsky\\.feed\\.post/([^/?#]+)$",
        RegexOption.IGNORE_CASE,
    )

fun isBskyPostUrl(url: String): Boolean = BSKY_POST_URL_REGEX.containsMatchIn(url) || AT_POST_URI_REGEX.matches(url.trim())

const val MAX_GALLERY_IMAGES = 10
const val MAX_POST_LANGUAGES = blue.catbird.domain.model.MAX_POST_LANGUAGES

fun composerReduce(
    state: ComposerThreadState,
    action: ComposerAction,
): ComposerThreadState {
    return when (action) {
        is ComposerAction.AddPost -> {
            val newPost = ComposerPostDraft(id = UUID.randomUUID().toString())
            val insertIndex = (state.activePostIndex + 1).coerceIn(0, state.posts.size)
            val newPosts =
                state.posts.toMutableList().apply {
                    add(insertIndex, newPost)
                }
            state.copy(
                posts = newPosts,
                activePostIndex = insertIndex,
                isDirty = true,
            )
        }

        is ComposerAction.RemovePost -> {
            if (state.posts.size <= 1) return state
            val removeIndex = state.posts.indexOfFirst { it.id == action.postId }
            if (removeIndex == -1) return state
            val newPosts = state.posts.filterNot { it.id == action.postId }
            val newActiveIndex =
                if (removeIndex <= state.activePostIndex) {
                    maxOf(0, state.activePostIndex - 1)
                } else {
                    state.activePostIndex.coerceIn(0, newPosts.size - 1)
                }
            state.copy(
                posts = newPosts,
                activePostIndex = newActiveIndex,
                isDirty = true,
            )
        }

        is ComposerAction.FocusPost -> {
            val index = state.posts.indexOfFirst { it.id == action.postId }
            if (index != -1 && index != state.activePostIndex) {
                state.copy(activePostIndex = index)
            } else {
                state
            }
        }

        is ComposerAction.UpdateText -> {
            state
                .updatePost(action.postId) { post ->
                    post.editText(action.text, action.cursor)
                }.copy(isDirty = true)
        }

        is ComposerAction.InsertBluemoji -> {
            state
                .updatePost(action.draft.id) { action.draft }
                .copy(isDirty = true)
        }

        is ComposerAction.RemoveBluemoji -> {
            state
                .updatePost(action.postId) { post ->
                    post.removeBluemojiPlacement(action.placement).draft
                }.copy(isDirty = true)
        }

        is ComposerAction.SetSticker -> {
            state
                .updatePost(action.postId) { post ->
                    val item = action.item
                    when {
                        item == null ->
                            post.copy(
                                bluemojiSticker = null,
                                labels = if (post.bluemojiSticker != null) emptyList() else post.labels,
                            )
                        item.stickerUrl != null && post.canAddSticker -> post.copy(bluemojiSticker = item)
                        else -> post
                    }
                }.copy(isDirty = true)
        }

        is ComposerAction.AddImages -> {
            if (state.posts.any { it.id == action.postId && it.bluemojiSticker != null }) return state
            state
                .updatePost(action.postId) { post ->
                    val availableSlots = (MAX_GALLERY_IMAGES - post.images.size).coerceAtLeast(0)
                    val imagesToAdd = action.images.take(availableSlots)
                    post.copy(
                        images = post.images + imagesToAdd,
                        video = null,
                        gif = null,
                    )
                }.copy(isDirty = true)
        }

        is ComposerAction.UpdateImport -> {
            // The exact slot is the attempt token. A retry, removal or restored copy invalidates it.
            val post = state.posts.firstOrNull { it.id == action.postId } ?: return state
            if (post.images.none { it === action.attempt }) return state
            state
                .updatePost(action.postId) {
                    it.copy(images = it.images.map { image -> if (image === action.attempt) action.result else image })
                }.copy(isDirty = true)
        }

        is ComposerAction.RemoveImage -> {
            state
                .updatePost(action.postId) { post ->
                    val remainingImages = post.images.filterNot { it.id == action.imageId }
                    val newLabels =
                        if (remainingImages.isEmpty() && post.video == null && post.gif == null && post.linkUrl == null) {
                            emptyList()
                        } else {
                            post.labels
                        }
                    post.copy(images = remainingImages, labels = newLabels)
                }.copy(isDirty = true)
        }

        is ComposerAction.MoveImage -> state.moveImage(action)

        is ComposerAction.SetAlt -> {
            state
                .updatePost(action.postId) { post ->
                    val updatedImages =
                        post.images.map { img ->
                            if (img.id == action.imageId) img.copy(altText = action.altText) else img
                        }
                    post.copy(images = updatedImages)
                }.copy(isDirty = true)
        }

        is ComposerAction.SetImageCrop -> {
            state
                .updatePost(action.postId) { post ->
                    val updatedImages =
                        post.images.map { img ->
                            if (img.id == action.imageId) {
                                // New bytes: drop the draft media key so the next save stores the crop.
                                img.copy(uri = action.newUri, width = action.width, height = action.height, localRefPath = null)
                            } else {
                                img
                            }
                        }
                    post.copy(images = updatedImages)
                }.copy(isDirty = true)
        }

        is ComposerAction.SetVideo -> {
            val post = state.posts.firstOrNull { it.id == action.postId } ?: return state
            if (post.bluemojiSticker != null || post.images.any { it.importSource != null }) return state
            state
                .updatePost(action.postId) { post ->
                    post.copy(
                        video = action.video,
                        videoLocalRefPath = null,
                        images = emptyList(),
                        gif = null,
                    )
                }.copy(isDirty = true)
        }

        is ComposerAction.SetVideoState -> {
            state.updatePost(action.postId) { post ->
                val existing = post.video
                val mergedAlt = action.videoState.altText.ifBlank { existing?.altText ?: "" }
                val mergedCaptions = action.videoState.captions.ifEmpty { existing?.captions ?: emptyList() }
                val mergedThumb = action.videoState.thumbnailUri?.takeIf { it.isNotBlank() } ?: existing?.thumbnailUri
                val mergedDuration = action.videoState.durationMs.takeIf { it > 0L } ?: existing?.durationMs ?: 0L
                val mergedWidth = action.videoState.width.takeIf { it > 0 } ?: existing?.width ?: 0
                val mergedHeight = action.videoState.height.takeIf { it > 0 } ?: existing?.height ?: 0
                val mergedVideo =
                    action.videoState.withMetadata(
                        altText = mergedAlt,
                        captions = mergedCaptions,
                        thumbnailUri = mergedThumb,
                        durationMs = mergedDuration,
                        width = mergedWidth,
                        height = mergedHeight,
                    )
                post.copy(video = mergedVideo)
            }
        }

        is ComposerAction.UpdateVideoMetadata -> {
            state.updatePost(action.postId) { post ->
                val current = post.video ?: return@updatePost post
                if (current.uri != action.uri) return@updatePost post
                val mergedThumb = action.thumbnailUri?.takeIf { it.isNotBlank() } ?: current.thumbnailUri
                val mergedDuration = action.durationMs.takeIf { it > 0L } ?: current.durationMs
                val mergedWidth = action.width.takeIf { it > 0 } ?: current.width
                val mergedHeight = action.height.takeIf { it > 0 } ?: current.height
                post.copy(
                    video =
                        current.withMetadata(
                            altText = current.altText,
                            captions = current.captions,
                            thumbnailUri = mergedThumb,
                            durationMs = mergedDuration,
                            width = mergedWidth,
                            height = mergedHeight,
                        ),
                )
            }
        }

        is ComposerAction.RemoveVideo -> {
            state
                .updatePost(action.postId) { post ->
                    val newLabels =
                        if (post.images.isEmpty() && post.gif == null && post.linkUrl == null) {
                            emptyList()
                        } else {
                            post.labels
                        }
                    post.copy(video = null, videoLocalRefPath = null, labels = newLabels)
                }.copy(isDirty = true)
        }

        is ComposerAction.SetVideoAlt -> {
            state
                .updatePost(action.postId) { post ->
                    val currentVideo = post.video ?: return@updatePost post
                    val updated =
                        when (currentVideo) {
                            is ComposerVideoState.Idle -> currentVideo.copy(altText = action.altText)
                            is ComposerVideoState.Transcoding -> currentVideo.copy(altText = action.altText)
                            is ComposerVideoState.Uploading -> currentVideo.copy(altText = action.altText)
                            is ComposerVideoState.Processing -> currentVideo.copy(altText = action.altText)
                            is ComposerVideoState.Done -> currentVideo.copy(altText = action.altText)
                            is ComposerVideoState.Error -> currentVideo.copy(altText = action.altText)
                        }
                    post.copy(video = updated)
                }.copy(isDirty = true)
        }

        is ComposerAction.SetVideoCaptions -> {
            state
                .updatePost(action.postId) { post ->
                    val currentVideo = post.video ?: return@updatePost post
                    val updated =
                        when (currentVideo) {
                            is ComposerVideoState.Idle -> currentVideo.copy(captions = action.captions)
                            is ComposerVideoState.Transcoding -> currentVideo.copy(captions = action.captions)
                            is ComposerVideoState.Uploading -> currentVideo.copy(captions = action.captions)
                            is ComposerVideoState.Processing -> currentVideo.copy(captions = action.captions)
                            is ComposerVideoState.Done -> currentVideo.copy(captions = action.captions)
                            is ComposerVideoState.Error -> currentVideo.copy(captions = action.captions)
                        }
                    post.copy(video = updated)
                }.copy(isDirty = true)
        }

        is ComposerAction.SetGif -> {
            val post = state.posts.firstOrNull { it.id == action.postId } ?: return state
            if (post.bluemojiSticker != null || post.images.any { it.importSource != null }) return state
            state
                .updatePost(action.postId) { post ->
                    post.copy(
                        gif = action.gif,
                        images = emptyList(),
                        video = null,
                    )
                }.copy(isDirty = true)
        }

        is ComposerAction.SetGifAlt -> {
            state
                .updatePost(action.postId) { post ->
                    val currentGif = post.gif ?: return@updatePost post
                    post.copy(gif = currentGif.copy(alt = action.altText))
                }.copy(isDirty = true)
        }

        is ComposerAction.RemoveGif -> {
            state
                .updatePost(action.postId) { post ->
                    val newLabels =
                        if (post.images.isEmpty() && post.video == null && post.linkUrl == null) {
                            emptyList()
                        } else {
                            post.labels
                        }
                    post.copy(gif = null, labels = newLabels)
                }.copy(isDirty = true)
        }

        is ComposerAction.AttachLink -> {
            if (state.posts.any { it.id == action.postId && it.bluemojiSticker != null }) return state
            state
                .updatePost(action.postId) { post ->
                    if (isBskyPostUrl(action.url)) {
                        if (post.quoteUri == null) {
                            post.copy(quoteUri = action.url)
                        } else if (post.linkUrl == null) {
                            post.copy(linkUrl = action.url)
                        } else {
                            post
                        }
                    } else {
                        if (post.linkUrl == null) {
                            post.copy(linkUrl = action.url)
                        } else {
                            post
                        }
                    }
                }.copy(isDirty = true)
        }

        is ComposerAction.DismissLink -> {
            state
                .updatePost(action.postId) { post ->
                    val newDismissed = post.dismissedLinkUrls + action.url
                    val newLinkUrl = if (post.linkUrl == action.url) null else post.linkUrl
                    val newLabels =
                        if (newLinkUrl == null && !post.hasMedia) {
                            emptyList()
                        } else {
                            post.labels
                        }
                    post.copy(
                        linkUrl = newLinkUrl,
                        dismissedLinkUrls = newDismissed,
                        labels = newLabels,
                    )
                }.copy(isDirty = true)
        }

        is ComposerAction.SetQuote -> {
            if (state.posts.any { it.id == action.postId && it.bluemojiSticker != null }) return state
            state
                .updatePost(action.postId) { post ->
                    post.copy(
                        quoteUri = action.uri,
                        quotePreview = action.preview,
                    )
                }.copy(isDirty = true)
        }

        is ComposerAction.UpdateQuotePreview -> {
            state.updatePost(action.postId) { post ->
                if (post.quoteUri == null) {
                    post
                } else {
                    post.copy(quotePreview = action.preview)
                }
            }
        }

        is ComposerAction.RemoveQuote -> {
            state
                .updatePost(action.postId) { post ->
                    post.copy(quoteUri = null, quotePreview = null)
                }.copy(isDirty = true)
        }

        is ComposerAction.SetLabels -> {
            state
                .updatePost(action.postId) { post ->
                    post.copy(labels = action.labels)
                }.copy(isDirty = true)
        }

        is ComposerAction.SetThreadgate -> {
            state.copy(threadgate = action.threadgate, isDirty = true)
        }

        is ComposerAction.SetQuotesDisabled -> {
            state.copy(quotesDisabled = action.quotesDisabled, isDirty = true)
        }

        is ComposerAction.SetLanguages -> {
            val tags = postLanguageTags(action.languages)
            state.copy(languages = tags, hasExplicitLanguages = true, isDirty = state.isDirty || tags != state.languages)
        }

        is ComposerAction.RestoreFromDraft -> {
            action.state.copy(isDirty = false)
        }

        is ComposerAction.MarkSaved -> {
            state.copy(draftId = action.draftId, isDirty = false)
        }

        is ComposerAction.Clear -> {
            ComposerThreadState()
        }
    }
}

private fun ComposerVideoState.withMetadata(
    altText: String,
    captions: List<VideoCaption>,
    thumbnailUri: String?,
    durationMs: Long,
    width: Int,
    height: Int,
): ComposerVideoState =
    when (this) {
        is ComposerVideoState.Idle ->
            copy(
                altText = altText,
                captions = captions,
                thumbnailUri = thumbnailUri,
                durationMs = durationMs,
                width = width,
                height = height,
            )
        is ComposerVideoState.Transcoding ->
            copy(
                altText = altText,
                captions = captions,
                thumbnailUri = thumbnailUri,
                durationMs = durationMs,
                width = width,
                height = height,
            )
        is ComposerVideoState.Uploading ->
            copy(
                altText = altText,
                captions = captions,
                thumbnailUri = thumbnailUri,
                durationMs = durationMs,
                width = width,
                height = height,
            )
        is ComposerVideoState.Processing ->
            copy(
                altText = altText,
                captions = captions,
                thumbnailUri = thumbnailUri,
                durationMs = durationMs,
                width = width,
                height = height,
            )
        is ComposerVideoState.Done ->
            copy(
                altText = altText,
                captions = captions,
                thumbnailUri = thumbnailUri,
                durationMs = durationMs,
                width = width,
                height = height,
            )
        is ComposerVideoState.Error ->
            copy(
                altText = altText,
                captions = captions,
                thumbnailUri = thumbnailUri,
                durationMs = durationMs,
                width = width,
                height = height,
            )
    }

private inline fun ComposerThreadState.updatePost(
    postId: String,
    transform: (ComposerPostDraft) -> ComposerPostDraft,
): ComposerThreadState {
    val newPosts =
        posts.map { post ->
            if (post.id == postId) transform(post) else post
        }
    return copy(posts = newPosts)
}

// Incomplete imports reserve their original positions until retry or removal.
internal val ComposerPostDraft.canMovePhotos: Boolean
    get() = images.size > 1 && images.all { it.importSource == null && it.uri.isNotBlank() }

private fun ComposerThreadState.moveImage(action: ComposerAction.MoveImage): ComposerThreadState {
    val post = posts.firstOrNull { it.id == action.postId && it.canMovePhotos } ?: return this
    val from = post.images.indexOfFirst { it.id == action.imageId }
    val to = from + action.offset
    val adjacent = action.offset == -1 || action.offset == 1
    return if (adjacent && from >= 0 && to in post.images.indices) {
        val reordered = post.images.toMutableList().apply { add(to, removeAt(from)) }
        updatePost(post.id) { it.copy(images = reordered) }.copy(isDirty = true)
    } else {
        this
    }
}
