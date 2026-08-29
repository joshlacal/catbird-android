package blue.catbird.domain.search

import kotlinx.serialization.Serializable

@Serializable
data class SearchFilters(
    val author: String? = null,
    val mentions: String? = null,
    val domain: String? = null,
    val url: String? = null,
    val tag: String? = null,
    val excludeAuthor: String? = null,
    val excludeMentions: String? = null,
    val excludeDomain: String? = null,
    val excludeUrl: String? = null,
    val excludeTag: String? = null,
    val lang: String? = null,
    val since: String? = null,
    val until: String? = null,
    val replies: String? = null, // "none" | "only"
    val media: Boolean = false,
    val video: Boolean = false,
    val following: Boolean = false,
    val fromMe: Boolean = false,
) {
    val activeCount: Int
        get() {
            var count = 0
            if (!author.isNullOrBlank()) count++
            if (!mentions.isNullOrBlank()) count++
            if (!domain.isNullOrBlank()) count++
            if (!url.isNullOrBlank()) count++
            if (!tag.isNullOrBlank()) count++
            if (!excludeAuthor.isNullOrBlank()) count++
            if (!excludeMentions.isNullOrBlank()) count++
            if (!excludeDomain.isNullOrBlank()) count++
            if (!excludeUrl.isNullOrBlank()) count++
            if (!excludeTag.isNullOrBlank()) count++
            if (!lang.isNullOrBlank()) count++
            if (!since.isNullOrBlank()) count++
            if (!until.isNullOrBlank()) count++
            if (!replies.isNullOrBlank()) count++
            if (media) count++
            if (video) count++
            if (following) count++
            if (fromMe) count++
            return count
        }

    val hasPostOnlyFilters: Boolean
        get() = (activeCount - (if (!lang.isNullOrBlank()) 1 else 0)) > 0

    fun isEmpty(): Boolean = activeCount == 0
}
