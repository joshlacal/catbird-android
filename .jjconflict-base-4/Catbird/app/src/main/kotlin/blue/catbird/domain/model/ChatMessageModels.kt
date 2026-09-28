package blue.catbird.domain.model

/**
 * Message delivery status representing the lifecycle of an outgoing or incoming chat message
 * across both MLS end-to-end encrypted messaging and Bluesky direct messaging.
 */
enum class MessageDeliveryStatus {
    /**
     * Message has been confirmed and delivered by the delivery service / server.
     */
    DELIVERED,

    /**
     * Message is currently in-flight or queued in the local outbox.
     */
    PENDING,

    /**
     * Message failed to send due to a recoverable issue (e.g. network disconnection, timeout).
     * Eligible for automatic or manual retry.
     */
    FAILED_RETRYABLE,

    /**
     * Message failed due to a terminal error (e.g. permission denied, validation failure).
     */
    FAILED_TERMINAL;

    val isFailed: Boolean
        get() = this == FAILED_RETRYABLE || this == FAILED_TERMINAL

    val isPending: Boolean
        get() = this == PENDING

    val isDelivered: Boolean
        get() = this == DELIVERED
}
