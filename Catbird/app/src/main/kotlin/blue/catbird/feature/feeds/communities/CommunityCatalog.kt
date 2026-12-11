package blue.catbird.feature.feeds.communities

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import blue.catbird.R
import blue.catbird.data.auth.sendAs
import blue.catbird.data.repository.toFeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewDetailed
import blue.catbird.petrel.generated.AppBskyActorGetProfilesParameters
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.BlueCatbirdIntelDefsCommunitySummary
import blue.catbird.petrel.generated.BlueCatbirdIntelGetCommunityDefs
import blue.catbird.petrel.generated.BlueCatbirdIntelGetCommunityParameters
import blue.catbird.petrel.generated.BlueCatbirdIntelListCommunitiesDefs
import blue.catbird.petrel.generated.BlueCatbirdIntelListCommunitiesParameters
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.generated.getCommunity
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getProfiles
import blue.catbird.petrel.generated.listCommunities
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectProfile
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.services.moderation.ViewerRelation
import blue.catbird.services.moderation.toModerationSubject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

@Immutable
internal data class CommunitySummary(
    val id: Long,
    val title: String,
    val description: String,
    val scene: String,
)

@Immutable
internal data class CommunityLink(
    val key: String,
    val title: String,
    val subtitle: String,
)

internal data class CommunityPage(
    val entries: List<CommunitySummary>,
    val cursor: String?,
)

internal data class CommunityDetail(
    val summary: CommunitySummary,
    val members: List<CommunityLink>,
    val remainingMembers: List<DID>,
    val posts: List<CommunityLink>,
    val neighbors: List<CommunitySummary>,
)

internal class CatalogFailure(
    @StringRes val messageRes: Int,
) : Exception()

internal fun <T : Any> ATProtoResponse<T>.catalogData(): T {
    if (responseCode in 200..299 && data != null) return checkNotNull(data)
    throw CatalogFailure(
        when (responseCode) {
            401, 403 -> R.string.communities_denied
            404 -> R.string.communities_unavailable
            else -> R.string.communities_error
        },
    )
}

private fun BlueCatbirdIntelDefsCommunitySummary.summary() = CommunitySummary(communityId, title, description, sceneTitle)

private fun ModerationUi.safeToPreview() = !filter && !blur && !alert

private fun AppBskyActorDefsProfileViewDetailed.subject() =
    ModerationSubjectProfile(
        did = did.value,
        handle = handle.value,
        displayName = displayName,
        description = description,
        labels = labels.orEmpty(),
        viewer =
            viewer?.let {
                ViewerRelation(
                    muted = it.muted == true,
                    mutedByList = it.mutedByList != null,
                    blocking = it.blocking?.value ?: it.blockingByList?.uri?.value,
                    blockedBy = it.blockedBy == true,
                    following = it.following?.value,
                )
            },
    )

internal class CommunityCatalog
    @Inject
    constructor(
        private val client: ATProtoClient,
        private val moderation: ModerationEngine,
    ) {
        init {
            val service = "did:web:intel.catbird.blue#catbird_intel"
            client.setServiceDID(service, BlueCatbirdIntelListCommunitiesDefs.TYPE_IDENTIFIER)
            client.setServiceDID(service, BlueCatbirdIntelGetCommunityDefs.TYPE_IDENTIFIER)
        }

        suspend fun page(
            did: String,
            query: String,
            cursor: String?,
        ): CommunityPage =
            withContext(Dispatchers.IO) {
                client.sendAs(did) {
                    val output =
                        client.blue.catbird.intel
                            .listCommunities(
                                BlueCatbirdIntelListCommunitiesParameters(q = query.trim().ifEmpty { null }, limit = 24, cursor = cursor),
                            ).catalogData()
                    CommunityPage(output.communities.map { it.summary() }, output.cursor)
                }
            }

        suspend fun detail(
            did: String,
            id: Long,
        ): CommunityDetail =
            withContext(Dispatchers.IO) {
                client.sendAs(did) {
                    val result =
                        client.blue.catbird.intel
                            .getCommunity(BlueCatbirdIntelGetCommunityParameters(id))
                            .catalogData()
                    check(result.community.communityId == id)
                    val members = result.members.map { it.did }.distinct()
                    val postUris = result.samplePosts.map { it.post }.distinct()
                    CommunityDetail(
                        result.community.summary(),
                        hydrateMembers(members.take(BATCH_SIZE)),
                        members.drop(BATCH_SIZE),
                        hydratePosts(postUris),
                        result.neighborCommunities
                            .distinctBy { it.communityId }
                            .filter { it.communityId != id }
                            .map { it.summary() },
                    )
                }
            }

        suspend fun moreMembers(
            did: String,
            detail: CommunityDetail,
        ): CommunityDetail =
            withContext(Dispatchers.IO) {
                client.sendAs(did) {
                    detail.copy(
                        members = detail.members + hydrateMembers(detail.remainingMembers.take(BATCH_SIZE)),
                        remainingMembers = detail.remainingMembers.drop(BATCH_SIZE),
                    )
                }
            }

        private suspend fun hydratePosts(uris: List<ATProtocolURI>): List<CommunityLink> =
            uris.chunked(BATCH_SIZE).flatMap { batch ->
                val hydrated =
                    client.app.bsky.feed
                        .getPosts(
                            AppBskyFeedGetPostsParameters(batch),
                        ).catalogData()
                        .posts
                        .associateBy { it.uri }
                batch.mapNotNull { uri ->
                    val post = hydrated[uri]?.toFeedPost(includeAuthorModeration = true) ?: return@mapNotNull null
                    val decision = moderation.moderatePost(post.toModerationSubject()).ui(ModerationContext.CONTENT_LIST)
                    CommunityLink(post.uri, "@${post.author.handle}", post.text).takeIf { decision.safeToPreview() }
                }
            }

        private suspend fun hydrateMembers(dids: List<DID>): List<CommunityLink> {
            if (dids.isEmpty()) return emptyList()
            val profiles =
                client.app.bsky.actor
                    .getProfiles(
                        AppBskyActorGetProfilesParameters(dids.map { ATIdentifier.DIDIdentifier(it) }),
                    ).catalogData()
                    .profiles
                    .associateBy { it.did }
            return dids.mapNotNull { did ->
                val profile = profiles[did] ?: return@mapNotNull null
                val decision = moderation.moderateProfile(profile.subject())
                val handle = "@${profile.handle.value}"
                val title = profile.displayName.orEmpty().ifBlank { handle }
                CommunityLink(did.value, title, handle.takeUnless { it == title }.orEmpty()).takeIf {
                    decision.ui(ModerationContext.PROFILE_LIST).safeToPreview() &&
                        decision.ui(ModerationContext.DISPLAY_NAME).safeToPreview()
                }
            }
        }

        private companion object {
            const val BATCH_SIZE = 25
        }
    }
