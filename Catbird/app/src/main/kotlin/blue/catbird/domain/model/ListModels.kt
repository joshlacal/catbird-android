package blue.catbird.domain.model

import kotlinx.serialization.json.JsonElement

data class AppList(
    val uri: String,
    val cid: String,
    val name: String,
    val purpose: ListPurpose,
    val description: String?,
    val avatarUrl: String?,
    val creator: ListCreator,
    val memberCount: Int,
    val indexedAt: String,
    val descriptionFacets: JsonElement? = null,
    val createdAt: String? = null,
    val isMuted: Boolean = false,
    val blockedUri: String? = null,
    val labels: List<String> = emptyList(),
    val creatorBlockedByViewer: Boolean = false,
    val creatorBlockingViewer: Boolean = false,
)

data class ListCreator(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

enum class ListPurpose(val apiValue: String, val displayName: String) {
    CURATE_LIST("app.bsky.graph.defs#curatelist", "Curation"),
    MOD_LIST("app.bsky.graph.defs#modlist", "Moderation"),
    REFERENCE_LIST("app.bsky.graph.defs#referencelist", "Reference");

    companion object {
        fun fromApiValue(value: String): ListPurpose = when (value) {
            "app.bsky.graph.defs#curatelist", "curatelist", "CURATE_LIST" -> CURATE_LIST
            "app.bsky.graph.defs#modlist", "modlist", "MOD_LIST" -> MOD_LIST
            "app.bsky.graph.defs#referencelist", "referencelist", "REFERENCE_LIST" -> REFERENCE_LIST
            else -> when {
                value.contains("curatelist", ignoreCase = true) -> CURATE_LIST
                value.contains("modlist", ignoreCase = true) -> MOD_LIST
                value.contains("referencelist", ignoreCase = true) -> REFERENCE_LIST
                else -> REFERENCE_LIST
            }
        }
    }
}

data class ListMember(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
    val itemUri: String,
    val isFollowing: Boolean = false,
    val isBlocked: Boolean = false,
    val isMuted: Boolean = false,
    /** Viewer's follow record for this member; needed to unfollow. */
    val followingUri: String? = null,
    val verification: VerificationState? = null,
)

data class ListWithMembership(
    val list: AppList,
    val membershipItemUri: String?,
)

data class ListsPage(
    val lists: List<AppList>,
    val cursor: String?,
    val hasMore: Boolean,
)

data class ListWithMembers(
    val list: AppList,
    val members: List<ListMember>,
    val cursor: String?,
    val hasMore: Boolean,
)

data class FeedPage(
    val posts: List<FeedPost>,
    val cursor: String?,
    val hasMore: Boolean,
)

data class StarterPackView(
    val uri: String,
    val cid: String,
    val name: String,
    val creatorDid: String,
    val creatorHandle: String,
    val listItemCount: Int,
    val joinedWeekCount: Int,
    val avatarUrls: List<String?>,
)

data class StarterPackPage(
    val packs: List<StarterPackView>,
    val cursor: String?,
    val hasMore: Boolean,
)
