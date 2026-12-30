package blue.catbird.feature.chat

import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.mls.ParsedMlsPayload
import blue.catbird.mls.parseMlsPayload

private data class CachedPayloadEntry(
    val rawText: String,
    val parsed: ParsedMlsPayload,
)

internal class MlsPayloadParseCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val parser: (String) -> ParsedMlsPayload = ::parseMlsPayload,
) {
    private val lock = Any()
    private var invalidationVersion: Long = 0L
    private var closed: Boolean = false
    private val entries =
        object : LinkedHashMap<String, CachedPayloadEntry>(
            (maxEntries / 2).coerceAtLeast(16),
            0.75f,
            true,
        ) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPayloadEntry>?): Boolean = size > maxEntries
        }

    fun getOrParse(
        messageId: String,
        rawText: String,
    ): ParsedMlsPayload {
        val startVersion: Long
        synchronized(lock) {
            if (!closed) {
                val existing = entries[messageId]
                if (existing != null) {
                    if (existing.rawText == rawText) {
                        return existing.parsed
                    }
                    entries.remove(messageId)
                    invalidationVersion++
                }
            }
            startVersion = invalidationVersion
        }
        val parsed = parser(rawText)
        return synchronized(lock) {
            if (!closed && invalidationVersion == startVersion) {
                val current = entries[messageId]
                if (current != null) {
                    if (current.rawText == rawText) current.parsed else parsed
                } else {
                    entries[messageId] = CachedPayloadEntry(rawText, parsed)
                    parsed
                }
            } else {
                parsed
            }
        }
    }

    fun remove(messageId: String) {
        synchronized(lock) {
            invalidationVersion++
            entries.remove(messageId)
        }
    }

    fun retainOnly(activeMessageIds: Set<String>) {
        synchronized(lock) {
            invalidationVersion++
            entries.keys.retainAll(activeMessageIds)
        }
    }

    fun clear() {
        synchronized(lock) {
            invalidationVersion++
            entries.clear()
        }
    }

    fun close() {
        synchronized(lock) {
            closed = true
            invalidationVersion++
            entries.clear()
        }
    }

    internal fun size(): Int = synchronized(lock) { entries.size }

    internal fun containsMessage(messageId: String): Boolean = synchronized(lock) { messageId in entries }

    internal fun cachedRawText(messageId: String): String? = synchronized(lock) { entries[messageId]?.rawText }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 1000
    }
}

internal fun MessageEntity.resolveDeliveryStatus(isOwnMessage: Boolean): MessageDeliveryStatus {
    val isRetryableFailure =
        processingState == "failed" ||
            processingState == "failed_retryable" ||
            error != null
    return when {
        processingState == "failed_terminal" -> MessageDeliveryStatus.FAILED_TERMINAL
        isRetryableFailure -> MessageDeliveryStatus.FAILED_RETRYABLE
        !isDelivered && isOwnMessage -> MessageDeliveryStatus.PENDING
        else -> MessageDeliveryStatus.DELIVERED
    }
}
