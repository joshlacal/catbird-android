package blue.catbird.feature.thread

import blue.catbird.data.repository.toFeedPost
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.PostModeration
import blue.catbird.services.moderation.toModerationSubject

/** A malformed post keeps its place in the conversation as an unavailable item. */
internal fun ModerationEngine.moderateThreadItems(
    items: List<ThreadItemV2>,
    decisions: MutableMap<String, PostModeration>,
): List<ThreadItemV2> =
    items.map { item ->
        val view = item.post ?: return@map item
        val post =
            view.toFeedPost(includeAuthorModeration = true, logErrors = false)
                ?: return@map item.copy(post = null, isNotFound = true)
        val decision = moderatePost(post.toModerationSubject())
        if (decision.allCauses.isNotEmpty()) {
            decisions[item.uri] =
                PostModeration(
                    decision = decision,
                    list = decision.ui(ModerationContext.CONTENT_LIST),
                    view = decision.ui(ModerationContext.CONTENT_VIEW),
                    media = decision.ui(ModerationContext.CONTENT_MEDIA),
                )
        }
        item
    }
