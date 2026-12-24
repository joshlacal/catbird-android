package blue.catbird.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Active `@query` token detected immediately before the cursor in a text field.
 *
 * [startIndex] points to the `@` character; [endIndex] points to the cursor.
 */
data class MentionToken(
    val query: String,
    val startIndex: Int,
    val endIndex: Int,
)

/**
 * Unified mention autocomplete candidate shared across post composer, Bluesky DMs,
 * and strictly-local encrypted MLS chats.
 */
data class MentionSuggestion(
    val did: String,
    val handle: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val isLocalMember: Boolean = false,
)

/**
 * Reactive state for a mention autocomplete strip.
 */
data class MentionSuggestionsState(
    val token: MentionToken? = null,
    val suggestions: List<MentionSuggestion> = emptyList(),
    val isLoading: Boolean = false,
) {
    val isVisible: Boolean
        get() = token != null && (suggestions.isNotEmpty() || isLoading)
}

private val MENTION_OPENING_CHARS = setOf('(', '[', '{', '<', '"', '\'', '\u201C', '\u2018', '\u00AB')

/**
 * Detect an active `@query` mention token ending at [cursor].
 *
 * Triggers only when `@` is at index 0 or immediately preceded by whitespace or opening
 * punctuation (never mid-word or inside an email address such as `a@b.com`). The query runs
 * from `@` to [cursor] and cannot contain any whitespace.
 */
fun detectMentionToken(
    text: String,
    cursor: Int,
): MentionToken? {
    val lastAt = if (cursor in 1..text.length) text.lastIndexOf('@', cursor - 1) else -1
    val validBoundary = lastAt == 0 || (lastAt > 0 && isMentionBoundaryChar(text[lastAt - 1]))
    val query = if (validBoundary) text.substring(lastAt + 1, cursor) else null
    return if (query != null && query.none { it.isWhitespace() }) {
        MentionToken(query = query, startIndex = lastAt, endIndex = cursor)
    } else {
        null
    }
}

/**
 * Cursor-aware mention detection on a [TextFieldValue]. Returns null when the user holds a
 * non-collapsed selection range.
 */
fun detectMentionToken(value: TextFieldValue): MentionToken? =
    if (value.selection.collapsed) detectMentionToken(value.text, value.selection.end) else null

private fun isMentionBoundaryChar(ch: Char): Boolean =
    ch.isWhitespace() ||
        Character.getType(ch) == Character.START_PUNCTUATION.toInt() ||
        ch in MENTION_OPENING_CHARS

/**
 * Replace [token] in [value] with `@<handle> ` and place the cursor immediately after the
 * inserted space while preserving all text before [token.startIndex] and after [token.endIndex].
 */
fun applyMentionReplacement(
    value: TextFieldValue,
    token: MentionToken,
    handle: String,
): TextFieldValue {
    val cleanHandle = normalizeMentionHandle(handle)
    val inBounds = token.startIndex in 0..token.endIndex && token.endIndex <= value.text.length
    return if (cleanHandle == null || !inBounds) {
        value
    } else {
        val insertion = "@$cleanHandle "
        val newText =
            value.text.substring(0, token.startIndex) +
                insertion +
                value.text.substring(token.endIndex)
        TextFieldValue(text = newText, selection = TextRange(token.startIndex + insertion.length))
    }
}

/**
 * Normalize a handle for mention display/insertion, returning null when blank, whitespace-bearing,
 * ATProto's invalid-handle sentinel (`handle.invalid`), or an unresolved raw DID.
 */
fun normalizeMentionHandle(handle: String?): String? =
    handle
        ?.trim()
        ?.removePrefix("@")
        ?.trim()
        ?.takeIf { cleaned ->
            cleaned.isNotEmpty() &&
                !cleaned.equals("handle.invalid", ignoreCase = true) &&
                !cleaned.startsWith("did:", ignoreCase = true) &&
                cleaned.none { it.isWhitespace() }
        }

/** Canonical bare DID without `#fragment`, lowercased for deduplication and self checks. */
fun canonicalMentionDid(did: String): String = did.substringBefore('#').trim().lowercase()

/**
 * Filter and rank local conversation members against [query] strictly on-device.
 *
 * - Excludes [selfDid] (comparing bare DIDs without `#fragment`).
 * - Skips members with missing, blank, or raw-DID handles.
 * - Deduplicates multi-device entries sharing a canonical DID.
 * - On empty [query] (bare `@`), returns all eligible local members sorted deterministically.
 * - On non-empty [query], matches case-insensitively on handle and displayName, ranking
 *   prefix matches before substring matches.
 */
fun filterAndRankLocalMentions(
    members: List<MentionSuggestion>,
    query: String,
    selfDid: String?,
): List<MentionSuggestion> {
    val eligible = deduplicateLocalMembers(members, selfDid)
    val trimmedQuery = query.trim().lowercase()
    return if (trimmedQuery.isEmpty()) {
        eligible.sortedWith(
            compareBy<MentionSuggestion> { (it.displayName ?: it.handle).lowercase() }
                .thenBy { it.handle.lowercase() },
        )
    } else {
        eligible
            .mapNotNull { candidate ->
                matchRank(candidate, trimmedQuery)?.let { rank -> rank to candidate }
            }.sortedWith(
                compareBy<Pair<Int, MentionSuggestion>> { it.first }
                    .thenBy { it.second.handle.lowercase() },
            ).map { it.second }
    }
}

private fun deduplicateLocalMembers(
    members: List<MentionSuggestion>,
    selfDid: String?,
): List<MentionSuggestion> {
    val canonicalSelf = selfDid?.takeIf { it.isNotBlank() }?.let(::canonicalMentionDid)
    val deduped = LinkedHashMap<String, MentionSuggestion>()
    for (member in members) {
        val normalized = normalizeLocalCandidate(member, canonicalSelf)
        if (normalized != null) {
            val key = canonicalMentionDid(normalized.did)
            val existing = deduped[key]
            deduped[key] =
                if (existing == null) {
                    normalized
                } else {
                    existing.copy(
                        displayName = existing.displayName ?: normalized.displayName,
                        avatarUrl = existing.avatarUrl ?: normalized.avatarUrl,
                    )
                }
        }
    }
    return deduped.values.toList()
}

private fun normalizeLocalCandidate(
    member: MentionSuggestion,
    canonicalSelf: String?,
): MentionSuggestion? {
    val canonicalDid = canonicalMentionDid(member.did)
    val cleanHandle = normalizeMentionHandle(member.handle)
    val isSelf = canonicalSelf != null && canonicalDid == canonicalSelf
    return if (canonicalDid.isEmpty() || isSelf || cleanHandle == null) {
        null
    } else {
        member.copy(
            did = member.did.substringBefore('#').trim(),
            handle = cleanHandle,
            displayName = member.displayName?.trim()?.takeIf { it.isNotEmpty() },
            avatarUrl = member.avatarUrl?.trim()?.takeIf { it.isNotEmpty() },
            isLocalMember = true,
        )
    }
}

private fun matchRank(
    candidate: MentionSuggestion,
    lowerQuery: String,
): Int? {
    val handleLower = candidate.handle.lowercase()
    val displayLower = candidate.displayName?.lowercase()
    val displayWords = displayLower?.split(' ', '-', '_').orEmpty()
    return when {
        handleLower.startsWith(lowerQuery) -> 0
        displayLower != null && (displayLower.startsWith(lowerQuery) || displayWords.any { it.startsWith(lowerQuery) }) -> 1
        handleLower.contains(lowerQuery) -> 2
        displayLower != null && displayLower.contains(lowerQuery) -> 3
        else -> null
    }
}

/**
 * Merge local conversation members ahead of remote typeahead matches, deduplicated by canonical DID.
 */
fun mergeMentionSuggestions(
    local: List<MentionSuggestion>,
    remote: List<MentionSuggestion>,
): List<MentionSuggestion> {
    if (remote.isEmpty()) return local
    val seenDids = HashSet<String>(local.size + remote.size)
    val merged = ArrayList<MentionSuggestion>(local.size + remote.size)
    for (item in local) {
        val key = canonicalMentionDid(item.did)
        if (key.isNotEmpty() && seenDids.add(key)) {
            merged.add(item.copy(isLocalMember = true))
        }
    }
    for (item in remote) {
        val cleanHandle = normalizeMentionHandle(item.handle)
        val key = canonicalMentionDid(item.did)
        if (cleanHandle != null && key.isNotEmpty() && seenDids.add(key)) {
            merged.add(
                item.copy(
                    handle = cleanHandle,
                    displayName = item.displayName?.trim()?.takeIf { it.isNotEmpty() },
                    avatarUrl = item.avatarUrl?.trim()?.takeIf { it.isNotEmpty() },
                    isLocalMember = false,
                ),
            )
        }
    }
    return merged
}
