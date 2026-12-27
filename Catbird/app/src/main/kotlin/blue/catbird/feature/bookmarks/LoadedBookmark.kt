package blue.catbird.feature.bookmarks

import blue.catbird.data.repository.parseRecordTags
import blue.catbird.data.repository.toAuthorModerationState
import blue.catbird.data.repository.toFeedPost
import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewRecordUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectPost
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.services.moderation.forContentList
import blue.catbird.services.moderation.moderationAltTexts
import blue.catbird.util.embed.EmbedPlayerParser
import blue.catbird.util.embed.parseAltFromGifDescription

// QuotePost omits viewer relations and labels. Retain just the inputs needed to
// recheck visibility when local moderation settings change, without refetching.
internal data class LoadedBookmark(
    val post: FeedPost,
    val quote: ModerationSubjectPost?,
) {
    fun searchFields(engine: ModerationEngine): List<String> {
        val visible = engine.forContentList(post) ?: return emptyList()
        val readableQuote = quote != null && !engine.moderatePost(quote).ui(ModerationContext.CONTENT_LIST).concealed
        return visible.bookmarkFields(readableQuote)
    }
}

internal fun AppBskyFeedDefsPostView.loadedBookmark(): LoadedBookmark? {
    val post = toFeedPost(includeAuthorModeration = true)?.copy(isBookmarked = true) ?: return null
    return LoadedBookmark(post, quoteSubject(post.embed.quote()))
}

private fun AppBskyFeedDefsPostView.quoteSubject(quote: QuotePost?): ModerationSubjectPost? {
    val record =
        when (val view = embed) {
            is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedRecordView -> view.value.record
            is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedRecordWithMediaView -> view.value.record.record
            else -> null
        }
    val source = (record as? AppBskyEmbedRecordViewRecordUnion.ViewRecord)?.value
    if (source == null || source.uri.collection != "app.bsky.feed.post" || quote == null) return null
    val author = source.author.toAuthorModerationState()
    return ModerationSubjectPost(
        uri = quote.uri,
        authorDid = quote.author.did,
        text = quote.text,
        tags = parseRecordTags(source.value) + quote.facets.mapNotNull { (it.feature as? FacetFeature.Hashtag)?.tag },
        altTexts = quote.embed.moderationAltTexts(),
        labels = source.labels.orEmpty().map { it.toDomainModel() },
        authorLabels = author.labels,
        authorViewer = author.toViewerRelation(),
    )
}

private val ModerationUi?.concealed: Boolean
    get() = this != null && (filter || blur)

private fun FeedEmbed?.quote(): QuotePost? =
    when (this) {
        is FeedEmbed.Record -> post
        is FeedEmbed.RecordWithMedia -> post
        else -> null
    }

internal fun FeedPost.bookmarkFields(readableQuote: Boolean): List<String> =
    buildList {
        if (authorBlockedForViewer || moderationListUi.concealed) return@buildList
        add(text)
        author.displayName?.let(::add)
        add("@${author.handle}")
        if (moderationMediaUi.concealed) return@buildList
        addAll(embed.moderationAltTexts())
        val media =
            when (val content = embed) {
                is FeedEmbed.RecordWithMedia -> content.media
                is FeedEmbed.LinkedRecord -> content.media
                else -> content
            }
        if (media is FeedEmbed.External) {
            addPreview(media.link)
        }
        if (readableQuote) {
            embed.quote()?.let {
                if (!it.isBlocked && !it.isDetached && !it.isNotFound) add(it.text)
            }
        }
    }

// Match the card's player-only and GIF presentations. Neither exposes a link preview.
private fun MutableList<String>.addPreview(link: ExternalLink) {
    val player = EmbedPlayerParser.parse(link.uri)
    if (player?.hideDetails == true) {
        if (player.isGif) add(parseAltFromGifDescription(link.description).alt)
    } else {
        add(link.title)
        add(link.description)
        add(link.uri)
    }
}

internal fun List<FeedPost>.matchingBookmarks(
    query: String,
    fields: Map<String, List<String>>,
): List<FeedPost> {
    val term = query.trim()
    if (term.isEmpty()) return this
    return filter { post ->
        fields[post.uri].orEmpty().any { it.contains(term, ignoreCase = true) }
    }
}
