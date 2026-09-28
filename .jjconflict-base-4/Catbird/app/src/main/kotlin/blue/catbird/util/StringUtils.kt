package blue.catbird.util

import java.util.Locale

/**
 * String utility functions for the Catbird app.
 *
 * Provides:
 * - DID (Decentralized Identifier) formatting and truncation
 * - Name/initials generation for avatars
 * - Text validation and sanitization
 * - Handle formatting for display
 */
object StringUtils {

    /**
     * Formats a DID (Decentralized Identifier) for display.
     *
     * Examples:
     * - Full: "did:plc:abcdef123456789"
     * - Truncated: "did:plc:abc...789"
     *
     * @param did The full DID string
     * @param truncate Whether to truncate the DID (default: false)
     * @param maxLength Maximum length before truncation (default: 24)
     * @return Formatted DID string
     */
    fun formatDID(did: String, truncate: Boolean = false, maxLength: Int = 24): String {
        if (!truncate || did.length <= maxLength) {
            return did
        }

        // Extract method (e.g., "plc" from "did:plc:...")
        val parts = did.split(":")
        if (parts.size < 3) {
            return did // Invalid DID, return as-is
        }

        val method = parts[1]
        val identifier = parts[2]

        // Show first 3 and last 3 characters of identifier
        if (identifier.length > 6) {
            val start = identifier.take(3)
            val end = identifier.takeLast(3)
            return "did:$method:$start...$end"
        }

        return did
    }

    /**
     * Extracts the identifier portion from a DID.
     *
     * Example: "did:plc:abcdef123456789" -> "abcdef123456789"
     *
     * @param did The full DID string
     * @return The identifier portion, or the original string if not a valid DID
     */
    fun extractDIDIdentifier(did: String): String {
        val parts = did.split(":")
        return if (parts.size >= 3) parts[2] else did
    }

    /**
     * Generates initials from a display name for avatar placeholders.
     *
     * Examples:
     * - "John Doe" -> "JD"
     * - "Alice" -> "A"
     * - "Bob van Smith" -> "BS"
     * - "" -> "?"
     * - "123" -> "1"
     *
     * @param name The display name
     * @param maxChars Maximum number of characters to return (default: 2)
     * @return Uppercase initials
     */
    fun generateInitials(name: String, maxChars: Int = 2): String {
        if (name.isBlank()) {
            return "?"
        }

        // Split on whitespace and filter out empty strings
        val words = name.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

        if (words.isEmpty()) {
            return "?"
        }

        // Take first character of first word and first character of last word (if different)
        return if (words.size == 1) {
            // Single word: take first character (or first two if available)
            words[0].take(maxChars).uppercase(Locale.getDefault())
        } else {
            // Multiple words: take first char of first and last word
            val first = words.first().first()
            val last = words.last().first()
            "$first$last".uppercase(Locale.getDefault())
        }
    }

    /**
     * Formats a handle for display, optionally adding @ prefix.
     *
     * Examples:
     * - "alice.bsky.social" -> "@alice.bsky.social"
     * - "@bob.example.com" -> "@bob.example.com"
     *
     * @param handle The handle string
     * @param includeAt Whether to include @ prefix (default: true)
     * @return Formatted handle
     */
    fun formatHandle(handle: String, includeAt: Boolean = true): String {
        val trimmed = handle.trim()
        val withoutAt = if (trimmed.startsWith("@")) trimmed.substring(1) else trimmed

        return if (includeAt) "@$withoutAt" else withoutAt
    }

    /**
     * Truncates text to a maximum length, adding ellipsis if needed.
     *
     * @param text The text to truncate
     * @param maxLength Maximum length (default: 100)
     * @param ellipsis Ellipsis string to append (default: "...")
     * @return Truncated text
     */
    fun truncate(text: String, maxLength: Int = 100, ellipsis: String = "..."): String {
        if (text.length <= maxLength) {
            return text
        }

        val truncateAt = maxLength - ellipsis.length
        if (truncateAt <= 0) {
            return ellipsis
        }

        return text.take(truncateAt) + ellipsis
    }

    /**
     * Validates if a string is a valid DID format.
     *
     * Basic validation: starts with "did:", has at least method and identifier.
     *
     * @param did The string to validate
     * @return true if valid DID format
     */
    fun isValidDID(did: String): Boolean {
        if (!did.startsWith("did:")) {
            return false
        }

        val parts = did.split(":")
        return parts.size >= 3 && parts[1].isNotBlank() && parts[2].isNotBlank()
    }

    /**
     * Validates if a string is a valid handle format.
     *
     * Basic validation: contains at least one dot, reasonable length.
     *
     * @param handle The string to validate
     * @return true if valid handle format
     */
    fun isValidHandle(handle: String): Boolean {
        val cleaned = handle.removePrefix("@")

        // Must contain at least one dot and be reasonable length
        if (!cleaned.contains(".") || cleaned.length < 3 || cleaned.length > 253) {
            return false
        }

        // Must not start or end with dot, dash, or underscore
        if (cleaned.startsWith(".") || cleaned.endsWith(".") ||
            cleaned.startsWith("-") || cleaned.endsWith("-") ||
            cleaned.startsWith("_") || cleaned.endsWith("_")
        ) {
            return false
        }

        return true
    }

    /**
     * Sanitizes text for display, removing potentially dangerous characters.
     *
     * @param text The text to sanitize
     * @return Sanitized text
     */
    fun sanitize(text: String): String {
        // Remove control characters except newline and tab
        return text.replace(Regex("[\\x00-\\x08\\x0B-\\x0C\\x0E-\\x1F\\x7F]"), "")
    }

    /**
     * Extracts mentions (@handle) from text.
     *
     * @param text The text to search
     * @return List of mentioned handles (without @ prefix)
     */
    fun extractMentions(text: String): List<String> {
        val mentionRegex = Regex("""@([\w.-]+(?:\.[\w.-]+)+)""")
        return mentionRegex.findAll(text)
            .map { it.groupValues[1] }
            .toList()
    }

    /**
     * Extracts hashtags from text.
     *
     * @param text The text to search
     * @return List of hashtags (without # prefix)
     */
    fun extractHashtags(text: String): List<String> {
        val hashtagRegex = Regex("""#(\w+)""")
        return hashtagRegex.findAll(text)
            .map { it.groupValues[1] }
            .toList()
    }

    /**
     * Extracts URLs from text.
     *
     * @param text The text to search
     * @return List of URLs
     */
    fun extractUrls(text: String): List<String> {
        val urlRegex = Regex(
            """https?://[^\s<>"{}|\\^`\[\]]+""",
            RegexOption.IGNORE_CASE
        )
        return urlRegex.findAll(text)
            .map { it.value }
            .toList()
    }

    /**
     * Formats a file size in bytes to human-readable format.
     *
     * Examples:
     * - 1024 -> "1.0 KB"
     * - 1536 -> "1.5 KB"
     * - 1048576 -> "1.0 MB"
     *
     * @param bytes The size in bytes
     * @return Formatted size string
     */
    fun formatFileSize(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var size = bytes.toDouble()
        var unitIndex = 0

        while (size >= 1024 && unitIndex < units.size - 1) {
            size /= 1024
            unitIndex++
        }

        return if (unitIndex == 0) {
            "${size.toInt()} ${units[unitIndex]}"
        } else {
            String.format(Locale.US, "%.1f %s", size, units[unitIndex])
        }
    }

    /**
     * Counts the number of words in a text.
     *
     * @param text The text to count
     * @return Number of words
     */
    fun wordCount(text: String): Int {
        return text.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .size
    }

    /**
     * Checks if text is empty or only contains whitespace.
     *
     * @param text The text to check
     * @return true if blank
     */
    fun isBlank(text: String?): Boolean {
        return text.isNullOrBlank()
    }

    /**
     * Capitalizes the first letter of a string.
     *
     * @param text The text to capitalize
     * @return Capitalized text
     */
    fun capitalize(text: String): String {
        if (text.isEmpty()) return text
        return text.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
    }
}

/**
 * Extension functions for String to access StringUtils functionality.
 */

fun String.toDIDFormat(truncate: Boolean = false): String =
    StringUtils.formatDID(this, truncate)

fun String.extractDIDIdentifier(): String =
    StringUtils.extractDIDIdentifier(this)

fun String.toInitials(maxChars: Int = 2): String =
    StringUtils.generateInitials(this, maxChars)

fun String.toHandleFormat(includeAt: Boolean = true): String =
    StringUtils.formatHandle(this, includeAt)

fun String.truncate(maxLength: Int = 100): String =
    StringUtils.truncate(this, maxLength)

fun String.isValidDID(): Boolean =
    StringUtils.isValidDID(this)

fun String.isValidHandle(): Boolean =
    StringUtils.isValidHandle(this)

fun String.sanitize(): String =
    StringUtils.sanitize(this)

fun String.extractMentions(): List<String> =
    StringUtils.extractMentions(this)

fun String.extractHashtags(): List<String> =
    StringUtils.extractHashtags(this)

fun String.extractUrls(): List<String> =
    StringUtils.extractUrls(this)

fun Long.toFileSize(): String =
    StringUtils.formatFileSize(this)

fun String.wordCount(): Int =
    StringUtils.wordCount(this)
fun ByteArray.toHexString(): String {
    return joinToString("") { "%02x".format(it) }
}
