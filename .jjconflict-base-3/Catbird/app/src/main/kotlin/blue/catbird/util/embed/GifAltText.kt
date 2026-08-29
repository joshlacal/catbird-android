package blue.catbird.util.embed

data class ParsedGifAlt(val alt: String, val isPreferred: Boolean)

fun parseAltFromGifDescription(description: String): ParsedGifAlt {
    val trimmed = description.trim()
    return when {
        trimmed.startsWith("Alt: ") -> ParsedGifAlt(trimmed.removePrefix("Alt: ").trim(), isPreferred = true)
        trimmed.startsWith("ALT: ") -> ParsedGifAlt(trimmed.removePrefix("ALT: ").trim(), isPreferred = false)
        else -> ParsedGifAlt(trimmed, isPreferred = false)
    }
}
