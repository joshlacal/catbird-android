package blue.catbird.feature.chat

import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.mls.ParsedMlsPayload
import blue.catbird.mls.parseMlsPayload

internal data class PayloadCacheKey(
    val messageId: String,
    val rawText: String,
)

internal class MlsPayloadParseCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val parser: (String) -> ParsedMlsPayload = ::parseMlsPayload,
) {
    private val lock = Any()
    private val entries =
        object : LinkedHashMap<PayloadCacheKey, ParsedMlsPayload>(
            (maxEntries / 2).coerceAtLeast(16),
            0.75f,
            true,
        ) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PayloadCacheKey, ParsedMlsPayload>?): Boolean = size > maxEntries
        }

    fun getOrParse(
        messageId: String,
        rawText: String,
    ): ParsedMlsPayload {
        val key = PayloadCacheKey(messageId, rawText)
        synchronized(lock) {
            entries[key]?.let { return it }
        }
        val parsed = parser(rawText)
        synchronized(lock) {
            return entries.putIfAbsent(key, parsed) ?: parsed
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    internal fun size(): Int = synchronized(lock) { entries.size }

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
