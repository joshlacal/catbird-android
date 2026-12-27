package blue.catbird.data.mapper

import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.KnownFollowersPreview
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.LiveExternal
import blue.catbird.domain.model.LiveStatus
import blue.catbird.domain.model.ProfileAssociated
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.domain.model.VerificationState
import blue.catbird.domain.model.VerificationView
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.generated.AppBskyActorDefsProfileAssociated
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewDetailed
import blue.catbird.petrel.generated.AppBskyActorDefsStatusView
import blue.catbird.petrel.generated.AppBskyActorDefsStatusViewEmbedUnion
import blue.catbird.petrel.generated.AppBskyActorDefsVerificationState
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import java.time.Instant
import blue.catbird.petrel.generated.AppBskyEmbedExternalView as StandaloneExternalView

fun AppBskyActorDefsProfileViewDetailed.toDomain(): ProfileDetailed =
    ProfileDetailed(
        did = did.toString(),
        handle = handle.toString(),
        displayName = displayName,
        description = description,
        avatarUrl = avatar?.toString(),
        bannerUrl = banner?.toString(),
        followersCount = followersCount?.toDisplayCount() ?: 0,
        followsCount = followsCount?.toDisplayCount() ?: 0,
        postsCount = postsCount?.toDisplayCount() ?: 0,
        createdAt = createdAt?.toString(),
        viewer = viewer?.toDomain() ?: ProfileViewerState.EMPTY,
        associated = associated?.toDomain() ?: ProfileAssociated.EMPTY,
        knownFollowersPreview =
            viewer?.knownFollowers?.let { kf ->
                KnownFollowersPreview(
                    count = kf.count?.toDisplayCount() ?: 0,
                    followers = kf.followers.map { it.toProfileView() },
                )
            },
        pinnedPostUri = pinnedPost?.uri?.value,
        pinnedPostCid = pinnedPost?.cid?.value,
        verification = verification?.toDomain(),
        labels = labels.toLabelStrings(),
        labelValues = labels.toDomainLabels(),
        indexedAt = indexedAt?.toString(),
        status = status?.toDomainLiveStatus(),
    )

fun AppBskyActorDefsVerificationState.toDomain(): VerificationState =
    VerificationState(
        verifications =
            verifications?.map { ver ->
                VerificationView(
                    issuerDid = ver.issuer.toString(),
                    issuerHandle = ver.issuerHandle?.toString(),
                    uri = ver.uri.value,
                    isValid = ver.isValid ?: true,
                    createdAt = ver.createdAt.toString(),
                )
            } ?: emptyList(),
        verifiedStatus = verifiedStatus ?: "none",
        trustedVerifierStatus = trustedVerifierStatus ?: "none",
    )

fun AppBskyActorDefsViewerState.toDomain(): ProfileViewerState =
    ProfileViewerState(
        following = following?.value,
        followedBy = followedBy?.value,
        muted = muted == true,
        mutedByList = mutedByList != null,
        mutedOnlyReposts = false,
        blocking = blocking?.value,
        blockedBy = blockedBy == true,
        blockingByList = blockingByList != null,
        activitySubscription =
            activitySubscription?.let {
                ActivitySubscription(post = it.post, reply = it.reply)
            },
    )

fun AppBskyActorDefsProfileAssociated.toDomain(): ProfileAssociated =
    ProfileAssociated(
        listsCount = lists?.toDisplayCount() ?: 0,
        feedgensCount = feedgens?.toDisplayCount() ?: 0,
        starterPacksCount = starterPacks?.toDisplayCount() ?: 0,
        isLabeler = labeler == true,
        chatAllowIncoming = chat?.allowIncoming,
        allowSubscriptions = activitySubscription?.allowSubscriptions,
    )

fun AppBskyActorDefsProfileView.toProfileView(): ProfileView =
    ProfileView(
        did = did.toString(),
        handle = handle.toString(),
        displayName = displayName,
        avatarUrl = avatar?.toString(),
        description = description,
        isFollowing = viewer?.following != null,
        followUri = viewer?.following?.value,
        isFollowedBy = viewer?.followedBy != null,
        followedBy = viewer?.followedBy?.value,
        labels = labels.toLabelStrings(),
        labelValues = labels.toDomainLabels(),
        status = status?.toDomainLiveStatus(),
        activitySubscription =
            viewer?.activitySubscription?.let {
                ActivitySubscription(post = it.post, reply = it.reply)
            },
        verification = verification?.toDomain(),
    )

fun AppBskyActorDefsProfileViewDetailed.toProfileView(): ProfileView =
    ProfileView(
        did = did.toString(),
        handle = handle.toString(),
        displayName = displayName,
        avatarUrl = avatar?.toString(),
        description = description,
        isFollowing = viewer?.following != null,
        followUri = viewer?.following?.value,
        isFollowedBy = viewer?.followedBy != null,
        followedBy = viewer?.followedBy?.value,
        labels = labels.toLabelStrings(),
        labelValues = labels.toDomainLabels(),
        status = status?.toDomainLiveStatus(),
        verification = verification?.toDomain(),
    )

fun AppBskyActorDefsProfileViewBasic.toProfileView(): ProfileView =
    ProfileView(
        did = did.toString(),
        handle = handle.toString(),
        displayName = displayName,
        avatarUrl = avatar?.toString(),
        description = null,
        isFollowing = viewer?.following != null,
        followUri = viewer?.following?.value,
        isFollowedBy = viewer?.followedBy != null,
        followedBy = viewer?.followedBy?.value,
        labels = labels.toLabelStrings(),
        labelValues = labels.toDomainLabels(),
        status = status?.toDomainLiveStatus(),
        verification = verification?.toDomain(),
    )

private fun List<ComAtprotoLabelDefsLabel>?.toLabelStrings(): List<String> = orEmpty().map { it.`val` }

private fun List<ComAtprotoLabelDefsLabel>?.toDomainLabels(): List<LabelValue> = orEmpty().map { it.toDomainModel() }

fun AppBskyActorDefsStatusView.toDomainLiveStatus(): LiveStatus? {
    if (status != "app.bsky.actor.status#live") return null
    val ext =
        when (val embedValue = embed) {
            is AppBskyActorDefsStatusViewEmbedUnion.View -> {
                val ev = embedValue.value as? StandaloneExternalView
                ev?.let {
                    LiveExternal(
                        uri = it.external.uri.toString(),
                        title = it.external.title,
                        description = it.external.description,
                        thumbUrl = it.external.thumb?.toString(),
                    )
                }
            }
            else -> null
        }
    val parsedExpiresAt =
        expiresAt?.let {
            runCatching { Instant.parse(it.toString()) }.getOrNull()
        }
    return LiveStatus(
        uri = uri?.value,
        cid = cid?.value,
        expiresAt = parsedExpiresAt,
        isDisabled = isDisabled == true,
        external = ext,
    )
}
