package blue.catbird.services.moderation

import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.FeedPost

internal fun FeedPost.toModerationSubject() =
    ModerationSubjectPost(
        uri = uri,
        authorDid = author.did,
        text = text,
        tags = recordTags + facets.mapNotNull { (it.feature as? FacetFeature.Hashtag)?.tag },
        altTexts = contextAltTexts.ifEmpty { embed.moderationAltTexts() },
        labels = labels,
        authorLabels = authorModeration.labels,
        authorViewer = authorModeration.toViewerRelation(),
        isFollowingAuthor = author.following || authorModeration.followingUri != null,
    )

/** Filters hidden posts and attaches the content and media decisions consumed by list cards. */
internal fun ModerationEngine.forContentList(post: FeedPost): FeedPost? {
    val decision = moderatePost(post.toModerationSubject())
    if (decision.allCauses.isEmpty()) return post
    val listUi = decision.ui(ModerationContext.CONTENT_LIST)
    return if (listUi.filter) {
        null
    } else {
        post.copy(
            moderationListUi = listUi,
            moderationMediaUi = decision.ui(ModerationContext.CONTENT_MEDIA),
        )
    }
}

/** Only the post's own media belongs to its author, including media attached beside a quote. */
internal fun FeedEmbed?.moderationAltTexts(): List<String> =
    when (this) {
        is FeedEmbed.Images -> images.map(FeedImage::alt)
        is FeedEmbed.Video -> listOfNotNull(alt)
        is FeedEmbed.RecordWithMedia -> media.moderationAltTexts()
        is FeedEmbed.LinkedRecord -> media.moderationAltTexts()
        else -> emptyList()
    }
