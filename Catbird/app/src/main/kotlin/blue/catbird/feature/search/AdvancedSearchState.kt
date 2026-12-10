package blue.catbird.feature.search

import android.os.Parcelable
import blue.catbird.domain.search.SearchFilters
import blue.catbird.domain.search.SearchQueryParser
import kotlinx.parcelize.Parcelize

enum class RepliesFilter { ALL, NONE, ONLY }

enum class MediaFilter { ALL, MEDIA, VIDEO }

enum class FromFilter { ANYONE, FOLLOWING, ME }

enum class FilterField { AUTHORS, MENTIONS, DOMAINS, URLS, TAGS }

enum class FilterMode { INCLUDE, EXCLUDE }

@Parcelize
data class FilterRow(
    val id: Int,
    val field: FilterField,
    val mode: FilterMode,
    val value: String,
) : Parcelable

@Parcelize
data class AdvancedSearchState(
    val query: String = "",
    val exactPhrase: String = "",
    val negatedWords: String = "",
    val language: String? = null,
    val replies: RepliesFilter = RepliesFilter.ALL,
    val media: MediaFilter = MediaFilter.ALL,
    val from: FromFilter = FromFilter.ANYONE,
    val since: String? = null,
    val until: String? = null,
    val filterRows: List<FilterRow> = emptyList(),
) : Parcelable {
    /** Non-null while since/until are malformed or inverted; the sheet blocks Apply. */
    val dateRangeError: DateRangeError? get() = SearchDates.validate(since, until)

    companion object {
        fun parse(
            q: String,
            filters: SearchFilters,
        ): AdvancedSearchState {
            val augmented = SearchQueryParser.augment(q)
            val extracted = SearchQueryParser.extractParams(augmented)

            val tokens = SearchQueryParser.tokenize(extracted.q)
            val remainingTokens = mutableListOf<String>()
            val negatedTokens = mutableListOf<String>()
            var exactPhrase = ""

            for (token in tokens) {
                if (token.startsWith("\"") && token.endsWith("\"") && token.length > 2) {
                    if (exactPhrase.isEmpty()) {
                        exactPhrase = token.substring(1, token.length - 1)
                    } else {
                        remainingTokens.add(token)
                    }
                } else if (token.startsWith("-") && token.length > 1 && !token.startsWith("--")) {
                    negatedTokens.add(token.substring(1))
                } else {
                    remainingTokens.add(token)
                }
            }

            val rows = mutableListOf<FilterRow>()
            var rowId = 1

            // Authors
            val authors =
                buildList {
                    extracted.author?.let { add(it) }
                    filters.author
                        ?.split(" ")
                        ?.map { it.removePrefix("@").trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.let { addAll(it) }
                }.distinct()
            if (authors.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.AUTHORS, FilterMode.INCLUDE, authors.joinToString(" ")))
            }
            val excludeAuthors =
                filters.excludeAuthor
                    ?.split(" ")
                    ?.map {
                        it.removePrefix("@").trim()
                    }?.filter { it.isNotEmpty() }
                    ?.distinct()
                    .orEmpty()
            if (excludeAuthors.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.AUTHORS, FilterMode.EXCLUDE, excludeAuthors.joinToString(" ")))
            }

            // Mentions
            val mentions =
                buildList {
                    extracted.mentions?.let { add(it) }
                    filters.mentions
                        ?.split(" ")
                        ?.map { it.removePrefix("@").trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.let { addAll(it) }
                }.distinct()
            if (mentions.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.MENTIONS, FilterMode.INCLUDE, mentions.joinToString(" ")))
            }
            val excludeMentions =
                filters.excludeMentions
                    ?.split(" ")
                    ?.map {
                        it.removePrefix("@").trim()
                    }?.filter { it.isNotEmpty() }
                    ?.distinct()
                    .orEmpty()
            if (excludeMentions.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.MENTIONS, FilterMode.EXCLUDE, excludeMentions.joinToString(" ")))
            }

            // Domains
            val domains =
                (
                    listOfNotNull(
                        extracted.domain,
                    ) + (filters.domain?.split(" ")?.filter { it.isNotBlank() } ?: emptyList())
                ).distinct()
            if (domains.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.DOMAINS, FilterMode.INCLUDE, domains.joinToString(" ")))
            }
            val excludeDomains =
                filters.excludeDomain
                    ?.split(" ")
                    ?.filter { it.isNotBlank() }
                    ?.distinct()
                    .orEmpty()
            if (excludeDomains.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.DOMAINS, FilterMode.EXCLUDE, excludeDomains.joinToString(" ")))
            }

            // URLs
            val urls = (listOfNotNull(extracted.url) + (filters.url?.split(" ")?.filter { it.isNotBlank() } ?: emptyList())).distinct()
            if (urls.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.URLS, FilterMode.INCLUDE, urls.joinToString(" ")))
            }
            val excludeUrls =
                filters.excludeUrl
                    ?.split(" ")
                    ?.filter { it.isNotBlank() }
                    ?.distinct()
                    .orEmpty()
            if (excludeUrls.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.URLS, FilterMode.EXCLUDE, excludeUrls.joinToString(" ")))
            }

            // Tags
            val tags =
                (
                    extracted.tags +
                        (
                            filters.tag
                                ?.split(" ")
                                ?.map { it.removePrefix("#").trim() }
                                ?.filter { it.isNotEmpty() } ?: emptyList()
                        )
                ).distinct()
            if (tags.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.TAGS, FilterMode.INCLUDE, tags.joinToString(" ")))
            }
            val excludeTags =
                filters.excludeTag
                    ?.split(
                        " ",
                    )?.map { it.removePrefix("#").trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.distinct()
                    .orEmpty()
            if (excludeTags.isNotEmpty()) {
                rows.add(FilterRow(rowId++, FilterField.TAGS, FilterMode.EXCLUDE, excludeTags.joinToString(" ")))
            }

            val replies =
                when (filters.replies) {
                    "none" -> RepliesFilter.NONE
                    "only" -> RepliesFilter.ONLY
                    else -> RepliesFilter.ALL
                }

            val media =
                when {
                    filters.video -> MediaFilter.VIDEO
                    filters.media -> MediaFilter.MEDIA
                    else -> MediaFilter.ALL
                }

            val from =
                when {
                    filters.fromMe || q.contains("from:me", ignoreCase = true) -> FromFilter.ME
                    filters.following -> FromFilter.FOLLOWING
                    else -> FromFilter.ANYONE
                }

            return AdvancedSearchState(
                query = remainingTokens.joinToString(" ").trim(),
                exactPhrase = exactPhrase,
                negatedWords = negatedTokens.joinToString(" "),
                language = filters.lang ?: extracted.lang,
                replies = replies,
                media = media,
                from = from,
                since = filters.since ?: extracted.since,
                until = filters.until ?: extracted.until,
                filterRows = rows,
            )
        }
    }

    fun serialize(): Pair<String, SearchFilters> {
        val qTokens = mutableListOf<String>()
        if (query.isNotBlank()) {
            qTokens.add(query.trim())
        }
        if (exactPhrase.isNotBlank()) {
            qTokens.add("\"${exactPhrase.trim()}\"")
        }
        if (negatedWords.isNotBlank()) {
            negatedWords.split(" ").map { it.trim().removePrefix("-") }.filter { it.isNotEmpty() }.forEach {
                qTokens.add("-$it")
            }
        }

        var authorInc: String? = null
        var authorExc: String? = null
        var mentionsInc: String? = null
        var mentionsExc: String? = null
        var domainInc: String? = null
        var domainExc: String? = null
        var urlInc: String? = null
        var urlExc: String? = null
        var tagInc: String? = null
        var tagExc: String? = null

        for (row in filterRows) {
            val values =
                row.value
                    .split(" ")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            if (values.isEmpty()) continue
            when (row.field) {
                FilterField.AUTHORS -> {
                    val clean = values.map { it.removePrefix("@") }.joinToString(" ")
                    if (row.mode == FilterMode.INCLUDE) {
                        authorInc = listOfNotNull(authorInc, clean).joinToString(" ")
                    } else {
                        authorExc = listOfNotNull(authorExc, clean).joinToString(" ")
                    }
                }
                FilterField.MENTIONS -> {
                    val clean = values.map { it.removePrefix("@") }.joinToString(" ")
                    if (row.mode == FilterMode.INCLUDE) {
                        mentionsInc = listOfNotNull(mentionsInc, clean).joinToString(" ")
                    } else {
                        mentionsExc = listOfNotNull(mentionsExc, clean).joinToString(" ")
                    }
                }
                FilterField.DOMAINS -> {
                    val clean = values.joinToString(" ")
                    if (row.mode == FilterMode.INCLUDE) {
                        domainInc = listOfNotNull(domainInc, clean).joinToString(" ")
                    } else {
                        domainExc = listOfNotNull(domainExc, clean).joinToString(" ")
                    }
                }
                FilterField.URLS -> {
                    val clean = values.joinToString(" ")
                    if (row.mode == FilterMode.INCLUDE) {
                        urlInc = listOfNotNull(urlInc, clean).joinToString(" ")
                    } else {
                        urlExc = listOfNotNull(urlExc, clean).joinToString(" ")
                    }
                }
                FilterField.TAGS -> {
                    val clean = values.map { it.removePrefix("#") }.joinToString(" ")
                    if (row.mode == FilterMode.INCLUDE) {
                        tagInc = listOfNotNull(tagInc, clean).joinToString(" ")
                    } else {
                        tagExc = listOfNotNull(tagExc, clean).joinToString(" ")
                    }
                }
            }
        }

        val repliesStr =
            when (replies) {
                RepliesFilter.NONE -> "none"
                RepliesFilter.ONLY -> "only"
                RepliesFilter.ALL -> null
            }

        val hasMedia = media == MediaFilter.MEDIA
        val hasVideo = media == MediaFilter.VIDEO
        val following = from == FromFilter.FOLLOWING
        val fromMe = from == FromFilter.ME

        val filters =
            SearchFilters(
                author = authorInc?.takeIf { it.isNotBlank() },
                excludeAuthor = authorExc?.takeIf { it.isNotBlank() },
                mentions = mentionsInc?.takeIf { it.isNotBlank() },
                excludeMentions = mentionsExc?.takeIf { it.isNotBlank() },
                domain = domainInc?.takeIf { it.isNotBlank() },
                excludeDomain = domainExc?.takeIf { it.isNotBlank() },
                url = urlInc?.takeIf { it.isNotBlank() },
                excludeUrl = urlExc?.takeIf { it.isNotBlank() },
                tag = tagInc?.takeIf { it.isNotBlank() },
                excludeTag = tagExc?.takeIf { it.isNotBlank() },
                lang = language?.takeIf { it.isNotBlank() },
                since = since?.takeIf { SearchDates.parse(it) != null }?.trim(),
                until = until?.takeIf { SearchDates.parse(it) != null }?.trim(),
                replies = repliesStr,
                media = hasMedia,
                video = hasVideo,
                following = following,
                fromMe = fromMe,
            )

        return Pair(qTokens.joinToString(" ").trim(), filters)
    }
}
