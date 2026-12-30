package blue.catbird.data.auth

import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.auth.gateway.GatewayException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runtime signal emitted when an active authenticated session expires (HTTP 401 or
 * [GatewayException.SessionExpired]) so the UI can present an in-app re-authentication
 * prompt without tearing down [blue.catbird.ui.AccountScopedShell] or discarding
 * unsaved drafts and queued outbox items.
 */
data class SessionExpiryEvent(
    val did: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isCompletingReauth: Boolean = false,
    val reauthErrorMessage: String? = null,
    val eventId: Long = 0L,
)

@Singleton
class SessionExpiryCoordinator
    @Inject
    constructor() {
        private val nextEventId = AtomicLong(0L)
        private val _sessionExpired = MutableStateFlow<SessionExpiryEvent?>(null)
        val sessionExpired: StateFlow<SessionExpiryEvent?> = _sessionExpired.asStateFlow()

        @Volatile
        internal var activeDidProvider: (() -> String?)? = null

        /**
         * Observes an HTTP status code from the shared Ktor client.
         *
         * Only HTTP 401 on an authenticated request for the active DID triggers a runtime
         * session-expiry prompt. HTTP 403 is explicitly ignored because it indicates content
         * restriction rather than an expired session.
         */
        fun observeHttpStatus(
            statusCode: Int,
            hasAuthorizationHeader: Boolean,
            requestDid: String? = null,
            activeDid: String? = activeDidProvider?.invoke(),
        ): Boolean =
            if (statusCode == HTTP_UNAUTHORIZED && hasAuthorizationHeader) {
                emitIfActiveDid(requestDid = requestDid, activeDid = activeDid, reason = "HTTP 401")
            } else {
                false
            }

        /**
         * Observes a thrown exception from an authenticated call and emits a session-expiry
         * prompt if the cause chain contains [GatewayException.SessionExpired] or an HTTP 401
         * [ResponseException]. HTTP 403 responses are explicitly ignored.
         */
        fun observeThrowable(
            throwable: Throwable?,
            requestDid: String? = null,
            activeDid: String? = activeDidProvider?.invoke(),
        ): Boolean =
            if (throwable != null && isRuntimeSessionExpiredThrowable(throwable)) {
                emitIfActiveDid(
                    requestDid = requestDid,
                    activeDid = activeDid,
                    reason = throwable::class.simpleName ?: "SessionExpired",
                )
            } else {
                false
            }

        /**
         * Explicitly opens the re-authentication prompt for the active DID (for example, when
         * the user taps "Sign in again" on an error card or failed outbox item).
         */
        fun requestReauthentication(activeDid: String? = activeDidProvider?.invoke()): Boolean =
            emitIfActiveDid(requestDid = activeDid, activeDid = activeDid, reason = "user-requested")

        /**
         * Marks an in-place re-authentication callback exchange as in progress for the active
         * session-expiry event (or only [expectedEvent] when supplied), clearing any stale error
         * message.
         */
        fun startReauthCompletion(expectedEvent: SessionExpiryEvent? = null) {
            updateScopedEvent(expectedEvent) { current ->
                current.copy(isCompletingReauth = true, reauthErrorMessage = null)
            }
        }

        /**
         * Clears the in-progress completion indicator for the active session-expiry event (or only
         * [expectedEvent] when supplied) without altering any recorded error message.
         */
        fun finishReauthCompletion(expectedEvent: SessionExpiryEvent? = null) {
            updateScopedEvent(expectedEvent) { current ->
                current.copy(isCompletingReauth = false)
            }
        }

        /**
         * Records a plain-language re-authentication failure message scoped to the active
         * session-expiry event (or only [expectedEvent] when supplied) and clears the in-progress
         * indicator.
         */
        fun recordReauthFailure(
            message: String,
            expectedEvent: SessionExpiryEvent? = null,
        ) {
            val normalized = message.trim().takeIf { it.isNotEmpty() } ?: return
            updateScopedEvent(expectedEvent) { current ->
                current.copy(
                    isCompletingReauth = false,
                    reauthErrorMessage = normalized,
                )
            }
        }

        /**
         * Clears any recorded re-authentication error message on the active session-expiry event
         * (or only [expectedEvent] when supplied).
         */
        fun clearReauthError(expectedEvent: SessionExpiryEvent? = null) {
            updateScopedEvent(expectedEvent) { current ->
                current.copy(reauthErrorMessage = null)
            }
        }

        private fun updateScopedEvent(
            expectedEvent: SessionExpiryEvent?,
            transform: (SessionExpiryEvent) -> SessionExpiryEvent,
        ) {
            _sessionExpired.update { current ->
                when {
                    current == null -> null
                    expectedEvent != null && !isSameEvent(current, expectedEvent) -> current
                    else -> transform(current)
                }
            }
        }

        fun dismiss() {
            _sessionExpired.value = null
        }

        fun clearForDid(did: String) {
            val current = _sessionExpired.value ?: return
            if (sameDid(current.did, did)) {
                _sessionExpired.value = null
            }
        }

        private fun emitIfActiveDid(
            requestDid: String?,
            activeDid: String?,
            reason: String,
        ): Boolean {
            val resolvedActiveDid = activeDid?.takeIf { it.isNotBlank() }
            val result =
                when {
                    resolvedActiveDid == null -> false
                    requestDid != null && !sameDid(requestDid, resolvedActiveDid) -> {
                        Timber.i(
                            "Ignored runtime session expiry (%s) for non-active DID: %s (active=%s)",
                            reason,
                            requestDid,
                            resolvedActiveDid,
                        )
                        false
                    }
                    _sessionExpired.value?.let { sameDid(it.did, resolvedActiveDid) } == true -> true
                    else -> {
                        Timber.w("Runtime session expiry detected (%s) for active DID %s", reason, resolvedActiveDid)
                        _sessionExpired.value =
                            SessionExpiryEvent(
                                did = resolvedActiveDid,
                                eventId = nextEventId.incrementAndGet(),
                            )
                        true
                    }
                }
            return result
        }

        private companion object {
            const val HTTP_UNAUTHORIZED = 401
        }
    }

private const val HTTP_UNAUTHORIZED_STATUS = 401
private const val MAX_CAUSE_DEPTH = 6

private fun isRuntimeSessionExpiredThrowable(root: Throwable): Boolean {
    val visited = ArrayList<Throwable>(MAX_CAUSE_DEPTH)
    var current: Throwable? = root
    var found: Boolean? = null
    while (current != null && found == null && visited.size < MAX_CAUSE_DEPTH) {
        if (current in visited) break
        visited.add(current)
        found =
            when (current) {
                is GatewayException.SessionExpired -> true
                is ResponseException -> current.response.status.value == HTTP_UNAUTHORIZED_STATUS
                else -> null
            }
        current = current.cause
    }
    return found == true
}

private fun isSameEvent(
    current: SessionExpiryEvent,
    expected: SessionExpiryEvent,
): Boolean =
    current.eventId == expected.eventId &&
        current.timestampMs == expected.timestampMs &&
        sameDid(current.did, expected.did)

private fun sameDid(
    a: String,
    b: String,
): Boolean = a == b || MlsSdkManager.canonicalDidEquals(a, b)
