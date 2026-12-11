package blue.catbird.domain.search

enum class SearchTab { TOP, LATEST, PEOPLE, FEEDS, STARTER_PACKS }

data class SavedSearch(
    val name: String,
    val query: String,
    val filters: SearchFilters,
    val tab: SearchTab,
    val createdAt: Long,
)
