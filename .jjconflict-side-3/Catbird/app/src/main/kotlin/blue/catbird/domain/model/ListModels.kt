package blue.catbird.domain.model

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
    fun fromApiValue(value: String): ListPurpose = when {
      value.contains("curatelist", ignoreCase = true) -> CURATE_LIST
      value.contains("modlist", ignoreCase = true) -> MOD_LIST
      value.contains("referencelist", ignoreCase = true) -> REFERENCE_LIST
      else -> REFERENCE_LIST
    }
  }
}

data class ListMember(
  val did: String,
  val handle: String,
  val displayName: String?,
  val avatarUrl: String?,
  val itemUri: String,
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
