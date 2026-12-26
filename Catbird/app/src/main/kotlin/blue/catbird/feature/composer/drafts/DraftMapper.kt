package blue.catbird.feature.composer.drafts

import android.net.Uri
import androidx.core.net.toUri
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.composer.state.VideoCaptionRules
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedCaption
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedExternal
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedGallery
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedImage
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedLocalRef
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedRecord
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedVideo
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPost
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPostLabelsUnion
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftThreadgateAllowUnion
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowerRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowingRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateListRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateMentionRule
import blue.catbird.petrel.generated.ComAtprotoLabelDefsSelfLabel
import blue.catbird.petrel.generated.ComAtprotoLabelDefsSelfLabels
import blue.catbird.petrel.generated.ComAtprotoRepoStrongRef
import java.io.File
import java.net.URLDecoder
import java.util.UUID

object DraftMapper {
    /**
     * Assigns a DraftMediaStore key to every image and video that has none, keeping existing
     * keys. Written back into composer state before each save so repeated autosaves reuse the
     * same keys (DraftRepository skips the copy when the key already exists) instead of
     * writing a fresh copy of every file on every autosave.
     */
    fun withStableLocalRefs(state: ComposerThreadState): ComposerThreadState {
        var changed = false
        val posts =
            state.posts.map { post ->
                val images =
                    post.images.map { img ->
                        if (img.localRefPath == null) {
                            changed = true
                            img.copy(localRefPath = "image:${UUID.randomUUID()}")
                        } else {
                            img
                        }
                    }
                val videoRef =
                    if (post.video != null && post.videoLocalRefPath == null) {
                        changed = true
                        "video:${UUID.randomUUID()}"
                    } else {
                        post.videoLocalRefPath
                    }
                post.copy(images = images, videoLocalRefPath = videoRef)
            }
        return if (changed) state.copy(posts = posts) else state
    }

    /** Every DraftMediaStore key referenced by [state] (images, videos and caption tracks). */
    fun localRefs(state: ComposerThreadState): Set<String> =
        state.posts
            .flatMap { post ->
                val videoRef = post.videoLocalRefPath
                val captionRefs =
                    if (videoRef != null) {
                        post.video
                            ?.captions
                            .orEmpty()
                            .map { captionRefPath(videoRef, it.lang) }
                    } else {
                        emptyList()
                    }
                post.images.mapNotNull { it.localRefPath } + listOfNotNull(videoRef) + captionRefs
            }.toSet()

    private const val CAPTION_REF_MARKER = ":caption:"

    /**
     * DraftMediaStore key for a caption track. The draft lexicon's caption has only `lang` and
     * `content`, so the key is derived from the video key plus the language (unique per video).
     * Unlike image/video keys it is not content-stable, so saves always rewrite it.
     */
    fun captionRefPath(
        videoRefPath: String,
        lang: String,
    ): String = "$videoRefPath$CAPTION_REF_MARKER$lang"

    fun isCaptionRefPath(refPath: String): Boolean = refPath.contains(CAPTION_REF_MARKER)

    /**
     * Inline draft text for a caption (`draftEmbedCaption.content`, maxLength 10000). Longer
     * tracks are stored as "" and restored from the device-local media copy only.
     */
    internal fun captionDraftContent(vttUri: String): String {
        val text =
            runCatching {
                val uri = vttUri.toUri()
                val path = uri.path
                if (uri.scheme != "file" || path == null) return@runCatching null
                val file = File(path)
                if (!file.isFile || file.length() > VideoCaptionRules.MAX_CAPTION_BYTES) return@runCatching null
                file.readText()
            }.getOrNull() ?: return ""
        return if (text.length <= VideoCaptionRules.MAX_DRAFT_CAPTION_CHARS) text else ""
    }

    // app.bsky.draft has no field for custom facets or stickers. Preserve a readable
    // fallback without treating typed aliases as selections when the draft is reopened.
    internal fun serverText(post: ComposerPostDraft): String {
        val sticker = post.bluemojiSticker ?: return post.text
        return when {
            post.text.isBlank() -> sticker.name
            sticker.name in post.text -> post.text
            else -> "${post.text.trimEnd()} ${sticker.name}"
        }
    }

    fun toServerDraft(
        state: ComposerThreadState,
        deviceId: String,
        deviceName: String,
    ): Pair<AppBskyDraftDefsDraft, Map<String, Uri>> {
        val mediaMap = mutableMapOf<String, Uri>()

        val draftPosts =
            state.posts.map { post ->
                val labels =
                    if (post.labels.isNotEmpty()) {
                        AppBskyDraftDefsDraftPostLabelsUnion.SelfLabels(
                            ComAtprotoLabelDefsSelfLabels(
                                values = post.labels.map { ComAtprotoLabelDefsSelfLabel(`val` = it) },
                            ),
                        )
                    } else {
                        null
                    }

                // Images -> embedGallery
                val embedGallery =
                    if (post.images.isNotEmpty()) {
                        val items =
                            post.images.map { img ->
                                val refPath = img.localRefPath ?: "image:${UUID.randomUUID()}"
                                mediaMap[refPath] = img.uri.toUri()
                                AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion.DraftEmbedImage(
                                    AppBskyDraftDefsDraftEmbedImage(
                                        localRef = AppBskyDraftDefsDraftEmbedLocalRef(path = refPath),
                                        alt = img.altText.ifBlank { null },
                                    ),
                                )
                            }
                        AppBskyDraftDefsDraftEmbedGallery(items = items)
                    } else {
                        null
                    }

                // Video -> embedVideos
                val embedVideos =
                    if (post.video != null) {
                        val refPath = post.videoLocalRefPath ?: "video:${UUID.randomUUID()}"
                        mediaMap[refPath] = post.video.uri.toUri()
                        listOf(
                            AppBskyDraftDefsDraftEmbedVideo(
                                localRef = AppBskyDraftDefsDraftEmbedLocalRef(path = refPath),
                                alt = post.video.altText.ifBlank { null },
                                captions =
                                    post.video.captions
                                        .take(VideoCaptionRules.MAX_CAPTIONS)
                                        .map { caption ->
                                            mediaMap[captionRefPath(refPath, caption.lang)] = caption.vttUri.toUri()
                                            AppBskyDraftDefsDraftEmbedCaption(
                                                lang = Language(caption.lang),
                                                content = captionDraftContent(caption.vttUri),
                                            )
                                        }.ifEmpty { null },
                            ),
                        )
                    } else {
                        null
                    }

                // GIF or external link -> embedExternals
                val embedExternals =
                    when {
                        post.gif != null -> {
                            val sep = if (post.gif.url.contains("?")) "&" else "?"
                            val altParam =
                                if (post.gif.alt.isNotBlank()) {
                                    "&alt=${java.net.URLEncoder.encode(
                                        post.gif.alt,
                                        "UTF-8",
                                    )}"
                                } else {
                                    ""
                                }
                            val gifUri = "${post.gif.url}${sep}hh=${post.gif.height}&ww=${post.gif.width}$altParam"
                            listOf(AppBskyDraftDefsDraftEmbedExternal(uri = URI.parse(gifUri)))
                        }
                        post.linkUrl != null -> {
                            listOf(AppBskyDraftDefsDraftEmbedExternal(uri = URI.parse(post.linkUrl)))
                        }
                        else -> null
                    }

                // Quoted post -> embedRecords
                val embedRecords =
                    post.quotePreview?.let { preview ->
                        if (preview.uri.startsWith("at://") && preview.cid.isNotBlank()) {
                            listOf(
                                AppBskyDraftDefsDraftEmbedRecord(
                                    record =
                                        ComAtprotoRepoStrongRef(
                                            uri = ATProtocolURI(preview.uri),
                                            cid = CID(preview.cid),
                                        ),
                                ),
                            )
                        } else {
                            null
                        }
                    }

                AppBskyDraftDefsDraftPost(
                    text = serverText(post),
                    labels = labels,
                    embedGallery = embedGallery,
                    embedVideos = embedVideos,
                    embedExternals = embedExternals,
                    embedRecords = embedRecords,
                )
            }

        val threadgateAllow = mapDraftThreadgateAllow(state.threadgate)
        val postgateRules =
            if (state.quotesDisabled) {
                listOf(
                    AppBskyDraftDefsDraftPostgateEmbeddingRulesUnion.DisableRule(
                        AppBskyFeedPostgateDisableRule(),
                    ),
                )
            } else {
                null
            }

        val draft =
            AppBskyDraftDefsDraft(
                deviceId = deviceId,
                deviceName = deviceName,
                posts = draftPosts,
                langs =
                    state.languages
                        .take(3)
                        .map { Language(it) }
                        .ifEmpty { null },
                threadgateAllow = threadgateAllow,
                postgateEmbeddingRules = postgateRules,
            )

        return Pair(draft, mediaMap)
    }

    fun fromServerDraft(
        draft: AppBskyDraftDefsDraft,
        loadedMedia: Map<String, File>,
    ): ComposerThreadState {
        val posts =
            draft.posts
                .map { draftPost ->
                    val labels =
                        when (val l = draftPost.labels) {
                            is AppBskyDraftDefsDraftPostLabelsUnion.SelfLabels -> l.value.values.map { it.`val` }
                            else -> emptyList()
                        }

                    // Restore images (from embedGallery or legacy embedImages)
                    val images = mutableListOf<ComposerImageRef>()
                    draftPost.embedGallery?.items?.forEach { item ->
                        when (item) {
                            is AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion.DraftEmbedImage -> {
                                val refPath = item.value.localRef.path
                                val file = loadedMedia[refPath]
                                if (file != null) {
                                    images.add(
                                        ComposerImageRef(
                                            id = UUID.randomUUID().toString(),
                                            uri = Uri.fromFile(file).toString(),
                                            altText = item.value.alt ?: "",
                                            localRefPath = refPath,
                                        ),
                                    )
                                }
                            }
                            is AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion.Unexpected -> {}
                        }
                    }
                    val embedImgs = draftPost.embedImages
                    if (images.isEmpty() && embedImgs != null) {
                        embedImgs.forEach { img ->
                            val refPath = img.localRef.path
                            val file = loadedMedia[refPath]
                            if (file != null) {
                                images.add(
                                    ComposerImageRef(
                                        id = UUID.randomUUID().toString(),
                                        uri = Uri.fromFile(file).toString(),
                                        altText = img.alt ?: "",
                                        localRefPath = refPath,
                                    ),
                                )
                            }
                        }
                    }

                    // Restore video
                    var videoState: ComposerVideoState? = null
                    var videoRefPath: String? = null
                    draftPost.embedVideos?.firstOrNull()?.let { vid ->
                        val refPath = vid.localRef.path
                        val file = loadedMedia[refPath]
                        if (file != null) {
                            videoRefPath = refPath
                            // Caption files were copied into the media store at save time (or materialized
                            // from inline content by DraftRepository); tracks without a local file are dropped.
                            val captions =
                                vid.captions.orEmpty().mapNotNull { cap ->
                                    val lang = cap.lang.toString()
                                    loadedMedia[captionRefPath(refPath, lang)]?.let { captionFile ->
                                        VideoCaption(lang = lang, vttUri = Uri.fromFile(captionFile).toString())
                                    }
                                }
                            videoState =
                                ComposerVideoState.Idle(
                                    uri = Uri.fromFile(file).toString(),
                                    altText = vid.alt ?: "",
                                    captions = captions,
                                )
                        }
                    }

                    // Restore GIF or Link
                    var gif: ComposerGif? = null
                    var linkUrl: String? = null
                    draftPost.embedExternals?.firstOrNull()?.let { ext ->
                        val uriStr = ext.uri.toString()
                        if (isGifUri(uriStr)) {
                            gif = parseGifUri(uriStr)
                        } else {
                            linkUrl = uriStr
                        }
                    }

                    // Restore Quote record
                    val restoredQuoteRecord = draftPost.embedRecords?.firstOrNull()?.record
                    val quoteUri = restoredQuoteRecord?.uri?.toString()
                    val quotePreview =
                        restoredQuoteRecord?.let { rec ->
                            ComposerQuotePreview(
                                uri = rec.uri.toString(),
                                cid = rec.cid.toString(),
                            )
                        }

                    ComposerPostDraft(
                        id = UUID.randomUUID().toString(),
                        text = draftPost.text,
                        labels = labels,
                        images = images,
                        video = videoState,
                        videoLocalRefPath = videoRefPath,
                        gif = gif,
                        linkUrl = linkUrl,
                        quoteUri = quoteUri,
                        quotePreview = quotePreview,
                    )
                }.ifEmpty { listOf(ComposerPostDraft()) }

        val threadgate = mapServerThreadgateAllow(draft.threadgateAllow)
        val quotesDisabled =
            draft.postgateEmbeddingRules?.any {
                it is AppBskyDraftDefsDraftPostgateEmbeddingRulesUnion.DisableRule
            } == true

        val languages =
            draft.langs?.map { it.toString() }?.ifEmpty {
                listOf(
                    java.util.Locale
                        .getDefault()
                        .language
                        .ifBlank { "en" },
                )
            } ?: listOf(
                java.util.Locale
                    .getDefault()
                    .language
                    .ifBlank { "en" },
            )

        return ComposerThreadState(
            posts = posts,
            activePostIndex = 0,
            threadgate = threadgate,
            quotesDisabled = quotesDisabled,
            languages = languages,
            isDirty = false,
        )
    }

    private fun isGifUri(uri: String): Boolean {
        return (uri.contains("tenor.com") || uri.contains("giphy.com") || uri.contains("klipy") || uri.contains("gifs.bsky.app")) &&
            (uri.contains("hh=") || uri.contains("ww="))
    }

    private fun parseGifUri(uri: String): ComposerGif {
        val parsedUri = uri.toUri()
        val height = parsedUri.getQueryParameter("hh")?.toIntOrNull() ?: 0
        val width = parsedUri.getQueryParameter("ww")?.toIntOrNull() ?: 0
        val alt =
            parsedUri.getQueryParameter("alt")?.let {
                try {
                    URLDecoder.decode(it, "UTF-8")
                } catch (_: Exception) {
                    it
                }
            } ?: ""

        val cleanUrl = uri.substringBefore("?")

        return ComposerGif(
            url = cleanUrl,
            width = width,
            height = height,
            title = "",
            previewUrl = cleanUrl,
            alt = alt,
        )
    }

    private fun mapDraftThreadgateAllow(settings: List<ThreadgateSetting>): List<AppBskyDraftDefsDraftThreadgateAllowUnion>? {
        if (settings.any { it is ThreadgateSetting.Nobody }) return emptyList()
        if (settings.all { it is ThreadgateSetting.Everybody }) return null
        return settings.mapNotNull { setting ->
            when (setting) {
                is ThreadgateSetting.Mention -> AppBskyDraftDefsDraftThreadgateAllowUnion.MentionRule(AppBskyFeedThreadgateMentionRule())
                is ThreadgateSetting.Following ->
                    AppBskyDraftDefsDraftThreadgateAllowUnion.FollowingRule(
                        AppBskyFeedThreadgateFollowingRule(),
                    )
                is ThreadgateSetting.Followers ->
                    AppBskyDraftDefsDraftThreadgateAllowUnion.FollowerRule(
                        AppBskyFeedThreadgateFollowerRule(),
                    )
                is ThreadgateSetting.ListRule ->
                    AppBskyDraftDefsDraftThreadgateAllowUnion.ListRule(
                        AppBskyFeedThreadgateListRule(list = ATProtocolURI(setting.listUri)),
                    )
                is ThreadgateSetting.Everybody, is ThreadgateSetting.Nobody -> null
            }
        }
    }

    private fun mapServerThreadgateAllow(rules: List<AppBskyDraftDefsDraftThreadgateAllowUnion>?): List<ThreadgateSetting> {
        if (rules == null) return listOf(ThreadgateSetting.Everybody)
        if (rules.isEmpty()) return listOf(ThreadgateSetting.Nobody)
        return rules
            .mapNotNull { rule ->
                when (rule) {
                    is AppBskyDraftDefsDraftThreadgateAllowUnion.MentionRule -> ThreadgateSetting.Mention
                    is AppBskyDraftDefsDraftThreadgateAllowUnion.FollowingRule -> ThreadgateSetting.Following
                    is AppBskyDraftDefsDraftThreadgateAllowUnion.FollowerRule -> ThreadgateSetting.Followers
                    is AppBskyDraftDefsDraftThreadgateAllowUnion.ListRule -> ThreadgateSetting.ListRule(rule.value.list.toString())
                    is AppBskyDraftDefsDraftThreadgateAllowUnion.Unexpected -> null
                }
            }.ifEmpty { listOf(ThreadgateSetting.Everybody) }
    }
}
