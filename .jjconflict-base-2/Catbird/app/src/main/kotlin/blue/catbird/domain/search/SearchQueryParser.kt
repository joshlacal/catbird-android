package blue.catbird.domain.search

import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Parameters
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

data class ExtractedParams(
    val q: String,
    val author: String? = null,
    val mentions: String? = null,
    val domain: String? = null,
    val url: String? = null,
    val lang: String? = null,
    val since: String? = null,
    val until: String? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
private data class HistoryEntryJson(
    val q: String,
    val filters: SearchFilters,
)

object SearchQueryParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val dateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun augment(query: String): String {
        return query
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('”', '"')
            .replace('“', '"')
    }

    fun tokenize(raw: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var parenDepth = 0
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '"' -> {
                    inQuotes = !inQuotes
                    current.append(c)
                }
                c == '(' && !inQuotes -> {
                    parenDepth++
                    current.append(c)
                }
                c == ')' && !inQuotes && parenDepth > 0 -> {
                    parenDepth--
                    current.append(c)
                }
                c.isWhitespace() && !inQuotes && parenDepth == 0 -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> {
                    current.append(c)
                }
            }
            i++
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }

    fun extractFromMe(query: String): Pair<String, Boolean> {
        val tokens = tokenize(query)
        var hadFromMe = false
        val remaining = mutableListOf<String>()
        for (token in tokens) {
            if (token.equals("from:me", ignoreCase = true)) {
                hadFromMe = true
            } else {
                remaining.add(token)
            }
        }
        return Pair(remaining.joinToString(" ").trim(), hadFromMe)
    }

    fun appendFromMe(query: String, fromMe: Boolean): String {
        if (!fromMe) return query
        val tokens = tokenize(query)
        val alreadyHas = tokens.any { it.equals("from:me", ignoreCase = true) }
        return if (alreadyHas) {
            query
        } else if (query.isBlank()) {
            "from:me"
        } else {
            "${query.trim()} from:me"
        }
    }

    fun extractParams(query: String): ExtractedParams {
        val tokens = tokenize(query)
        var author: String? = null
        var mentions: String? = null
        var domain: String? = null
        var url: String? = null
        var lang: String? = null
        var since: String? = null
        var until: String? = null
        val tags = mutableListOf<String>()
        val remaining = mutableListOf<String>()

        for (token in tokens) {
            val lower = token.lowercase()
            when {
                lower == "from:me" || lower == "to:me" -> {
                    remaining.add(token)
                }
                lower.startsWith("from:") -> {
                    val rawVal = token.substring(5).removePrefix("@").trim()
                    if (rawVal.isNotEmpty() && author == null) {
                        author = rawVal
                    } else if (rawVal.isEmpty()) {
                        remaining.add(token)
                    }
                }
                lower.startsWith("mentions:") -> {
                    val rawVal = token.substring(9).removePrefix("@").trim()
                    if (rawVal.isNotEmpty() && mentions == null) {
                        mentions = rawVal
                    } else if (rawVal.isEmpty()) {
                        remaining.add(token)
                    }
                }
                lower.startsWith("to:") -> {
                    val rawVal = token.substring(3).removePrefix("@").trim()
                    if (rawVal.isNotEmpty() && mentions == null) {
                        mentions = rawVal
                    } else if (rawVal.isEmpty()) {
                        remaining.add(token)
                    }
                }
                lower.startsWith("domain:") -> {
                    val rawVal = token.substring(7).trim()
                    if (rawVal.isNotEmpty() && domain == null) {
                        domain = rawVal
                    } else if (rawVal.isEmpty()) {
                        remaining.add(token)
                    }
                }
                lower.startsWith("url:") -> {
                    val rawVal = token.substring(4).trim()
                    if (rawVal.isNotEmpty() && url == null) {
                        url = rawVal
                    } else if (rawVal.isEmpty()) {
                        remaining.add(token)
                    }
                }
                lower.startsWith("lang:") -> {
                    val rawVal = token.substring(5).trim()
                    if (rawVal.isNotEmpty() && lang == null) {
                        lang = rawVal
                    } else if (rawVal.isEmpty()) {
                        remaining.add(token)
                    }
                }
                lower.startsWith("since:") -> {
                    val rawVal = token.substring(6).trim()
                    if (dateRegex.matches(rawVal) && isValidDate(rawVal) && since == null) {
                        since = rawVal
                    } else {
                        remaining.add(token)
                    }
                }
                lower.startsWith("until:") -> {
                    val rawVal = token.substring(6).trim()
                    if (dateRegex.matches(rawVal) && isValidDate(rawVal) && until == null) {
                        until = rawVal
                    } else {
                        remaining.add(token)
                    }
                }
                lower.startsWith("tag:") -> {
                    val rawVal = token.substring(4).removePrefix("#").trim()
                    if (rawVal.isNotEmpty()) {
                        tags.add(rawVal)
                    } else {
                        remaining.add(token)
                    }
                }
                token.startsWith("#") && token.length > 1 -> {
                    tags.add(token.substring(1))
                }
                else -> {
                    remaining.add(token)
                }
            }
        }

        return ExtractedParams(
            q = remaining.joinToString(" ").trim(),
            author = author,
            mentions = mentions,
            domain = domain,
            url = url,
            lang = lang,
            since = since,
            until = until,
            tags = tags,
        )
    }

    private fun isValidDate(dateStr: String): Boolean {
        return try {
            LocalDate.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE)
            true
        } catch (_: DateTimeParseException) {
            false
        }
    }

    private fun formatIsoDate(dateStr: String): String? {
        val trimmed = dateStr.trim()
        if (trimmed.isEmpty()) return null
        if (dateRegex.matches(trimmed) && isValidDate(trimmed)) {
            return "${trimmed}T00:00:00Z"
        }
        if (trimmed.contains("T")) {
            return trimmed
        }
        return null
    }

    fun buildV2Parameters(
        query: String,
        filters: SearchFilters,
        sort: String,
        cursor: String?,
        limit: Int = 25,
    ): AppBskyFeedSearchPostsV2Parameters {
        val augmented = augment(query)
        val extracted = extractParams(augmented)

        val authorsList = buildList {
            extracted.author?.let { add(it) }
            filters.author?.split(" ")?.map { it.removePrefix("@").trim() }?.filter { it.isNotEmpty() }?.let { addAll(it) }
        }.distinct()

        val mentionsList = buildList {
            extracted.mentions?.let { add(it) }
            filters.mentions?.split(" ")?.map { it.removePrefix("@").trim() }?.filter { it.isNotEmpty() }?.let { addAll(it) }
        }.distinct()

        val domainsList = buildList {
            extracted.domain?.let { add(it) }
            filters.domain?.split(" ")?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { addAll(it) }
        }.distinct()

        val urlsList = buildList {
            extracted.url?.let { add(it) }
            filters.url?.split(" ")?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { addAll(it) }
        }.distinct()

        val hashtagsList = buildList {
            addAll(extracted.tags)
            filters.tag?.split(" ")?.map { it.removePrefix("#").trim() }?.filter { it.isNotEmpty() }?.let { addAll(it) }
        }.distinct()

        val excludeAuthorsList = filters.excludeAuthor?.split(" ")
            ?.map { it.removePrefix("@").trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()

        val excludeMentionsList = filters.excludeMentions?.split(" ")
            ?.map { it.removePrefix("@").trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()

        val excludeDomainsList = filters.excludeDomain?.split(" ")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()

        val excludeUrlsList = filters.excludeUrl?.split(" ")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()

        val excludeHashtagsList = filters.excludeTag?.split(" ")
            ?.map { it.removePrefix("#").trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()

        val sinceDate = (filters.since ?: extracted.since)?.let { formatIsoDate(it) }
        val untilDate = (filters.until ?: extracted.until)?.let { formatIsoDate(it) }

        val langCode = filters.lang ?: extracted.lang

        val finalQ = appendFromMe(extracted.q, filters.fromMe).trim().takeIf { it.isNotEmpty() }

        val mappedSort = if (sort.equals("latest", ignoreCase = true)) "recent" else sort

        return AppBskyFeedSearchPostsV2Parameters(
            cursor = cursor,
            limit = limit,
            query = finalQ,
            sort = mappedSort,
            authors = authorsList.map { ATIdentifier.parse(it) }.takeIf { it.isNotEmpty() },
            mentions = mentionsList.map { ATIdentifier.parse(it) }.takeIf { it.isNotEmpty() },
            domains = domainsList.takeIf { it.isNotEmpty() },
            urls = urlsList.map { URI.parse(it) }.takeIf { it.isNotEmpty() },
            hashtags = hashtagsList.takeIf { it.isNotEmpty() },
            excludeAuthors = excludeAuthorsList?.map { ATIdentifier.parse(it) }?.takeIf { it.isNotEmpty() },
            excludeMentions = excludeMentionsList?.map { ATIdentifier.parse(it) }?.takeIf { it.isNotEmpty() },
            excludeDomains = excludeDomainsList?.takeIf { it.isNotEmpty() },
            excludeUrls = excludeUrlsList?.map { URI.parse(it) }?.takeIf { it.isNotEmpty() },
            excludeHashtags = excludeHashtagsList?.takeIf { it.isNotEmpty() },
            since = sinceDate,
            until = untilDate,
            allTime = true,
            languages = langCode?.let { listOf(Language(it)) },
            hasMedia = filters.media.takeIf { it },
            hasVideo = filters.video.takeIf { it },
            following = filters.following.takeIf { it },
            excludeReplies = (filters.replies == "none").takeIf { it },
            repliesOnly = (filters.replies == "only").takeIf { it },
        )
    }

    fun serializeHistoryEntry(q: String, filters: SearchFilters): String {
        return if (filters.isEmpty()) {
            q
        } else {
            json.encodeToString(HistoryEntryJson(q = q, filters = filters))
        }
    }

    fun parseHistoryEntry(stored: String): Pair<String, SearchFilters> {
        val trimmed = stored.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            return try {
                val parsed = json.decodeFromString<HistoryEntryJson>(trimmed)
                Pair(parsed.q, parsed.filters)
            } catch (_: Exception) {
                Pair(stored, SearchFilters())
            }
        }
        return Pair(stored, SearchFilters())
    }
}
