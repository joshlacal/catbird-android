package blue.catbird.feature.moderation.inbox

import androidx.compose.runtime.Immutable
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyActorGetProfileParameters
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion
import blue.catbird.petrel.generated.ToolsOzoneInboxGetReportReportViewSubjectUnion
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getProfile
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Immutable
internal sealed interface InboxContextTarget {
    data class Profile(
        val did: String,
    ) : InboxContextTarget

    data class Post(
        val uri: ATProtocolURI,
    ) : InboxContextTarget
}

@Immutable
internal data class InboxPreview(
    val target: InboxContextTarget,
    val handle: String,
    val displayName: String?,
    val text: String? = null,
)

private fun ATProtocolURI.previewTarget(): InboxContextTarget? =
    when {
        collection == "app.bsky.feed.post" -> InboxContextTarget.Post(this)
        authority.startsWith("did:") -> InboxContextTarget.Profile(authority)
        else -> null
    }

internal fun InboxDetail.contextTarget(): InboxContextTarget? =
    when (this) {
        is InboxDetail.Subject ->
            when (val ref = data.subject) {
                is ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion.RepoRef -> InboxContextTarget.Profile(ref.value.did.toString())
                is ToolsOzoneInboxDefsSubjectViewDetailSubjectUnion.StrongRef -> ref.value.uri.previewTarget()
                else -> null
            }
        is InboxDetail.Report ->
            when (val ref = data.report.subject) {
                is ToolsOzoneInboxGetReportReportViewSubjectUnion.RepoRef -> InboxContextTarget.Profile(ref.value.did.toString())
                is ToolsOzoneInboxGetReportReportViewSubjectUnion.MessageRef -> InboxContextTarget.Profile(ref.value.did.toString())
                is ToolsOzoneInboxGetReportReportViewSubjectUnion.StrongRef -> ref.value.uri.previewTarget()
                else -> null
            }
        is InboxDetail.Preferences -> null
    }

internal suspend fun ATProtoClient.fetchInboxPreview(target: InboxContextTarget): InboxPreview? =
    when (target) {
        is InboxContextTarget.Profile -> {
            val profile =
                app.bsky.actor
                    .getProfile(AppBskyActorGetProfileParameters(ATIdentifier.parse(target.did)))
                    .data
            profile?.takeIf { it.did.toString() == target.did }?.let { InboxPreview(target, it.handle.toString(), it.displayName) }
        }
        is InboxContextTarget.Post -> {
            val posts =
                app.bsky.feed
                    .getPosts(AppBskyFeedGetPostsParameters(listOf(target.uri)))
                    .data
                    ?.posts
            posts?.firstOrNull { it.uri == target.uri }?.let { post ->
                val text = ((post.record as? JsonObject)?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
                InboxPreview(target, post.author.handle.toString(), post.author.displayName, text)
            }
        }
    }
