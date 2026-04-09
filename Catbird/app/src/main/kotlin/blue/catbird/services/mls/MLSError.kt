package blue.catbird.services.mls

/**
 * MLS Error Hierarchy
 *
 * Mirrors iOS MLSError types with Kotlin sealed classes for type-safe error handling.
 * Covers all error scenarios from OpenMLS operations, network failures, and state management.
 */
sealed class MLSError : Exception() {
    /**
     * Generic operation failure
     */
    object OperationFailed : MLSError() {
        override val message: String = "MLS operation failed"
    }

    /**
     * Ratchet state desynchronization detected
     * Occurs when message ordering is lost or epochs are skipped
     */
    data class RatchetStateDesync(override val message: String) : MLSError()

    /**
     * MLS group configuration error
     */
    object ConfigurationError : MLSError() {
        override val message: String = "Invalid MLS group configuration"
    }

    /**
     * Message decryption failed
     * Could be caused by wrong key, corrupted ciphertext, or state desync
     */
    data class DecryptionFailed(override val message: String) : MLSError()

    /**
     * Invalid key package received or failed validation
     */
    data class InvalidKeyPackage(override val message: String) : MLSError()

    /**
     * Network or API error when communicating with MLS server
     */
    data class NetworkError(override val message: String, override val cause: Throwable? = null) : MLSError()

    /**
     * Storage/persistence error
     */
    data class StorageError(override val message: String, override val cause: Throwable? = null) : MLSError()

    /**
     * Group not found in local storage
     */
    data class GroupNotFound(val groupId: String) : MLSError() {
        override val message: String = "MLS group not found: $groupId"
    }

    /**
     * Member not found in group
     */
    data class MemberNotFound(val memberId: String) : MLSError() {
        override val message: String = "Member not found in group: $memberId"
    }

    /**
     * Invalid input parameters
     */
    data class InvalidInput(override val message: String) : MLSError()

    /**
     * Unauthorized operation
     */
    data class Unauthorized(override val message: String) : MLSError()

    /**
     * Storage initialization failed — no silent fallback to :memory:
     */
    data class StorageInitFailed(
        override val message: String,
        override val cause: Throwable? = null
    ) : MLSError()
}

/**
 * MLS Conversation-specific errors
 *
 * Separate sealed class for conversation-level errors to distinguish from
 * low-level MLS cryptographic errors.
 */
sealed class MLSConversationError : Exception() {
    /**
     * Conversation not found in database
     */
    data class ConversationNotFound(val conversationId: String) : MLSConversationError() {
        override val message: String = "Conversation not found: $conversationId"
    }

    /**
     * Failed to sync conversation state with server
     */
    data class SyncFailed(override val message: String, override val cause: Throwable? = null) : MLSConversationError()

    /**
     * Failed to create new conversation
     */
    data class CreationFailed(override val message: String, override val cause: Throwable? = null) : MLSConversationError()

    /**
     * Member operation failed (add/remove/update)
     */
    data class MemberOperationFailed(override val message: String, override val cause: Throwable? = null) : MLSConversationError()

    /**
     * Message send failed
     */
    data class MessageSendFailed(override val message: String, override val cause: Throwable? = null) : MLSConversationError()

    /**
     * Message receive/decrypt failed
     */
    data class MessageReceiveFailed(override val message: String, override val cause: Throwable? = null) : MLSConversationError()

    /**
     * Invalid conversation state
     */
    data class InvalidState(override val message: String) : MLSConversationError()

    /**
     * Conversation key package refresh failed
     */
    data class KeyPackageRefreshFailed(override val message: String, override val cause: Throwable? = null) : MLSConversationError()
}

/**
 * MLS API error types
 *
 * Sealed class hierarchy for type-safe error handling from MLS API operations.
 */
sealed class MLSAPIError : Exception() {
    object NoAuthentication : MLSAPIError() {
        override val message: String = "Authentication required for MLS API requests"
    }

    data class AccountMismatch(val authenticated: String, val expected: String) : MLSAPIError() {
        override val message: String = "Account mismatch: authenticated as $authenticated but expected $expected"
    }

    data class InvalidResponse(override val message: String = "Invalid response") : MLSAPIError()

    data class HttpError(val statusCode: Int, override val message: String) : MLSAPIError()

    data class WelcomePending(
        override val message: String = "Welcome is not yet available for this conversation"
    ) : MLSAPIError()

    data class DecodingError(override val cause: Throwable) : MLSAPIError() {
        override val message: String = "Failed to decode MLS API response: ${cause.message}"
    }

    object MessageTooLarge : MLSAPIError() {
        override val message: String = "Message ciphertext exceeds maximum size of 10MB"
    }

    object ServerUnavailable : MLSAPIError() {
        override val message: String = "MLS server is unavailable or not responding"
    }

    object MethodNotImplemented : MLSAPIError() {
        override val message: String = "Method not implemented by server (requires server update)"
    }

    object InvalidBatchSize : MLSAPIError() {
        override val message: String = "Batch size exceeds maximum of 100 key packages"
    }

    object UnknownError : MLSAPIError() {
        override val message: String = "Unknown MLS API error occurred"
    }

    data class KeyPackageNotFound(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "Referenced key package was not available on the server"
    }

    data class InvalidCipherSuite(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "The MLS cipher suite is not supported by the server"
    }

    data class TooManyMembers(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "Adding these members would exceed the maximum allowed"
    }

    data class MutualBlockDetected(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "Members cannot be added due to Bluesky block relationships"
    }

    data class ConversationNotFound(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "Conversation not found on server"
    }

    data class NotConversationMember(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "Caller is not a member of this conversation"
    }

    data class MemberAlreadyExists(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "One or more members are already part of the conversation"
    }

    data class MemberBlocked(val detail: String?) : MLSAPIError() {
        override val message: String = detail ?: "Cannot add user who is blocked or has blocked an existing member"
    }

    data class RateLimited(val retryAfterSeconds: Int? = null) : MLSAPIError() {
        override val message: String = if (retryAfterSeconds != null) {
            "Rate limited. Retry after $retryAfterSeconds seconds."
        } else {
            "Rate limited. Please try again later."
        }
    }

    data class TreeStateDiverged(
        val serverEpoch: Long,
        val serverConfirmationTag: ByteArray? = null
    ) : MLSAPIError() {
        override val message: String = "Tree state diverged at epoch $serverEpoch"
    }

    data class EpochMismatch(
        val serverEpoch: Long,
        val clientEpoch: Long? = null
    ) : MLSAPIError() {
        override val message: String = "Epoch mismatch: server at $serverEpoch" +
            (clientEpoch?.let { ", client at $it" } ?: "")
    }

    val isRetryable: Boolean
        get() = when (this) {
            is ServerUnavailable -> true
            is WelcomePending -> true
            is RateLimited -> true
            is HttpError -> statusCode >= 500
            else -> false
        }
}


/**
 * Detect remote data errors — malformed GroupInfo, deserialization failures from server data.
 *
 * These errors indicate the server-side data is corrupt or incompatible and should NOT be
 * retried (retrying will produce the same failure). The caller should mark the conversation
 * as unrecoverable and report the failure.
 */
fun isRemoteDataError(error: Throwable): Boolean {
    val message = error.message?.lowercase() ?: return false
    return listOf("invalidvectorlength", "endofstream", "truncated", "malformed", "deseriali")
        .any { message.contains(it) }
}

/**
 * Extension function to convert UniFFI MlsError to MLSError
 */
fun blue.catbird.mls.MlsException.toMLSError(): MLSError {
    return when (this) {
        is blue.catbird.mls.MlsException.DecryptionFailed -> MLSError.DecryptionFailed(this.message ?: "Decryption failed")
        is blue.catbird.mls.MlsException.OpenMlsException -> MLSError.OperationFailed
        is blue.catbird.mls.MlsException.InvalidInput -> MLSError.InvalidInput(this.message ?: "Invalid input")
        else -> MLSError.OperationFailed
    }
}
