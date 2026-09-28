package blue.catbird.services.moderation

import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PostModerationMapper @Inject constructor(
    private val engine: ModerationEngine
) {
    fun forPost(post: FeedPost): PostModeration {
        val subject = subjectOf(post)
        val decision = engine.moderatePost(subject)
        return PostModeration(
            decision = decision,
            list = decision.ui(ModerationContext.CONTENT_LIST),
            view = decision.ui(ModerationContext.CONTENT_VIEW),
            media = decision.ui(ModerationContext.CONTENT_MEDIA),
        )
    }

    fun forProfile(profile: ProfileDetailed): ProfileModeration {
        val subject = ModerationSubjectProfile(
            did = profile.did,
            handle = profile.handle,
            displayName = profile.displayName,
            description = profile.description,
            labels = emptyList(),
            viewer = ViewerRelation(
                muted = profile.viewer.muted,
                mutedByList = profile.viewer.mutedByList,
                blocking = profile.viewer.blocking,
                blockedBy = profile.viewer.blockedBy,
                following = profile.viewer.following
            )
        )
        val decision = engine.moderateProfile(subject)
        return ProfileModeration(
            decision = decision,
            screen = decision.ui(ModerationContext.PROFILE_VIEW),
            listRow = decision.ui(ModerationContext.PROFILE_LIST),
            avatar = decision.ui(ModerationContext.AVATAR),
            banner = decision.ui(ModerationContext.BANNER),
        )
    }

    fun forProfile(profile: ProfileView): ProfileModeration {
        val subject = ModerationSubjectProfile(
            did = profile.did,
            handle = profile.handle,
            displayName = profile.displayName,
            description = profile.description,
            labels = emptyList(),
            viewer = ViewerRelation(
                following = profile.followUri
            )
        )
        val decision = engine.moderateProfile(subject)
        return ProfileModeration(
            decision = decision,
            screen = decision.ui(ModerationContext.PROFILE_VIEW),
            listRow = decision.ui(ModerationContext.PROFILE_LIST),
            avatar = decision.ui(ModerationContext.AVATAR),
            banner = decision.ui(ModerationContext.BANNER),
        )
    }

    fun subjectOf(post: FeedPost): ModerationSubjectPost {
        val altTexts = mutableListOf<String>()
        var embedAuthorDid: String? = null

        when (val embed = post.embed) {
            is FeedEmbed.Images -> {
                for (img in embed.images) {
                    if (img.alt.isNotBlank()) altTexts.add(img.alt)
                }
            }
            is FeedEmbed.Video -> {
                embed.alt?.takeIf { it.isNotBlank() }?.let { altTexts.add(it) }
            }
            is FeedEmbed.Record -> {
                embedAuthorDid = embed.post.author.did
            }
            is FeedEmbed.RecordWithMedia -> {
                embedAuthorDid = embed.post.author.did
                if (embed.media is FeedEmbed.Images) {
                    for (img in embed.media.images) {
                        if (img.alt.isNotBlank()) altTexts.add(img.alt)
                    }
                } else if (embed.media is FeedEmbed.Video) {
                    embed.media.alt?.takeIf { it.isNotBlank() }?.let { altTexts.add(it) }
                }
            }
            else -> {}
        }

        return ModerationSubjectPost(
            uri = post.uri,
            authorDid = post.author.did,
            text = post.text,
            tags = emptyList(),
            altTexts = altTexts,
            labels = post.labels.map { it.toAtprotoLabel() },
            authorLabels = post.authorModeration.labels.map { it.toAtprotoLabel() },
            authorViewer = post.authorModeration.toViewerRelation(),
            embedAuthorDid = embedAuthorDid
        )
    }

    /**
     * M5: user-facing labels on the viewer's own post not already surfaced as chips.
     */
    fun extraOwnLabels(post: FeedPost, decision: ModerationDecision): List<LabelValue> {
        val viewUi = decision.ui(ModerationContext.CONTENT_VIEW)
        val primaryCauseLabel = (viewUi.primaryCause as? ModerationCause.Label)?.label

        return post.labels.filter { label ->
            !label.value.startsWith("!") &&
                label.value != "bot" &&
                label.value != primaryCauseLabel
        }
    }
}
