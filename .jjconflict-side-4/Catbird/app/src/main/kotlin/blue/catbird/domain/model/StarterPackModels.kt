package blue.catbird.domain.model

import kotlinx.serialization.json.JsonElement

data class StarterPack(
    val uri: String,
    val cid: String,
    val name: String,
    val description: String?,
    val descriptionFacets: JsonElement?,
    val creator: ListCreator,
    val listUri: String?,
    val listItemCount: Int,
    val feeds: List<StarterPackFeed>,
    val joinedAllTimeCount: Int,
    val sampleMembers: List<ListMember>,
    val createdAt: String?,
    val indexedAt: String,
)

data class StarterPackFeed(
    val uri: String,
    val displayName: String,
    val avatarUrl: String?,
    val creatorHandle: String,
    val likeCount: Int,
)

data class StarterPackWithMembership(
    val pack: StarterPack,
    val membershipItemUri: String?,
)
