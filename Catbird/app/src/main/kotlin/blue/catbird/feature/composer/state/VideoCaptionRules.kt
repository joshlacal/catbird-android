package blue.catbird.feature.composer.state

import blue.catbird.petrel.core.types.Language

/**
 * Validation for WebVTT caption tracks attached to a composer video.
 *
 * Limits come from lexicon `app.bsky.embed.video`: `captions` maxLength 20, each `caption.file`
 * a blob accepting `text/vtt` with maxSize 20000 bytes, `caption.lang` a BCP-47 language tag.
 * The draft lexicon (`app.bsky.draft.defs#draftEmbedCaption.content`) caps inline text at
 * 10000 characters; longer tracks are kept only in the device-local draft media store.
 */
object VideoCaptionRules {
    const val MAX_CAPTIONS = 20
    const val MAX_CAPTION_BYTES = 20_000
    const val MAX_DRAFT_CAPTION_CHARS = 10_000
    const val VTT_MIME_TYPE = "text/vtt"

    sealed interface Result {
        /** Accepted; [lang] is the trimmed tag to store. */
        data class Valid(
            val lang: String,
        ) : Result

        data class Invalid(
            val reason: Reason,
        ) : Result
    }

    enum class Reason(
        val message: String,
    ) {
        NOT_VTT("Only WebVTT (.vtt) caption files are supported."),
        TOO_LARGE("Caption files must be 20 KB or smaller."),
        EMPTY("The caption file is empty."),
        MISSING_HEADER("This file is not valid WebVTT: it must start with \"WEBVTT\"."),
        INVALID_LANGUAGE("Enter a valid language tag, such as en or pt-BR."),
        TOO_MANY("A video can have at most 20 caption tracks."),
        DUPLICATE_LANGUAGE("This video already has captions in that language. Remove them first."),
    }

    /** Reads at most [MAX_CAPTION_BYTES] + 1 bytes, so callers can detect oversize input cheaply. */
    fun readCapped(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var remaining = MAX_CAPTION_BYTES + 1
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    fun isVttFile(
        displayName: String?,
        mimeType: String?,
    ): Boolean =
        mimeType.equals(VTT_MIME_TYPE, ignoreCase = true) ||
            displayName?.endsWith(".vtt", ignoreCase = true) == true

    fun hasVttHeader(bytes: ByteArray): Boolean {
        // Optional UTF-8 BOM, then "WEBVTT" followed by end of input, a space, tab or line break.
        val start =
            if (bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()
            ) {
                3
            } else {
                0
            }
        val header = "WEBVTT".toByteArray(Charsets.US_ASCII)
        if (bytes.size < start + header.size) return false
        for (i in header.indices) {
            if (bytes[start + i] != header[i]) return false
        }
        val next = start + header.size
        if (next == bytes.size) return true
        val c = bytes[next].toInt().toChar()
        return c == ' ' || c == '\t' || c == '\n' || c == '\r'
    }

    fun validate(
        existing: List<VideoCaption>,
        lang: String,
        displayName: String?,
        mimeType: String?,
        bytes: ByteArray,
    ): Result {
        val tag = lang.trim()
        val reason =
            when {
                !isVttFile(displayName, mimeType) -> Reason.NOT_VTT
                bytes.size > MAX_CAPTION_BYTES -> Reason.TOO_LARGE
                bytes.isEmpty() -> Reason.EMPTY
                !hasVttHeader(bytes) -> Reason.MISSING_HEADER
                tag.isEmpty() || !Language.isValid(tag) -> Reason.INVALID_LANGUAGE
                existing.size >= MAX_CAPTIONS -> Reason.TOO_MANY
                existing.any { it.lang.equals(tag, ignoreCase = true) } -> Reason.DUPLICATE_LANGUAGE
                else -> null
            }
        return if (reason == null) Result.Valid(tag) else Result.Invalid(reason)
    }
}
