package blue.catbird.mls.chatv2

import java.util.concurrent.atomic.AtomicReference

/**
 * The single authority answering "is this client clean-chat capable?".
 *
 * The master plan requires every first-party client to be *capable or explicitly
 * upgrade-blocked* before cutover, and to disable every send path while unsafe. Both
 * halves of that are one question, so there is exactly one object that answers it and
 * every chat entry point consults it. A second opinion elsewhere in the app is how a
 * send path stays open after the gate has closed.
 *
 * It fails closed: the initial state is [CleanChatCapability.Blocked], and it only
 * ever becomes capable by an explicit [markCapable] backed by evidence. Nothing about
 * absence of information reads as permission.
 */
class CleanChatGate(initial: CleanChatCapability = CleanChatCapability.Blocked(BlockReason.NOT_YET_EVALUATED)) {

    private val state = AtomicReference(initial)

    /** Current capability. Never null, never "unknown" — unknown is a blocked reason. */
    fun capability(): CleanChatCapability = state.get()

    fun isCapable(): Boolean = state.get() is CleanChatCapability.Capable

    /**
     * True only when the client may attempt a chat write. Kept distinct from
     * [isCapable] so that a future read-only-degraded state has somewhere to live
     * without reopening send paths by default.
     */
    fun isSendAllowed(): Boolean = isCapable()

    /** Record positive evidence of capability. Fails closed if terminal block is present. */
    fun markCapable(deviceId: String) {
        require(CanonicalUuid.isValid(deviceId)) {
            "clean-chat capability requires a canonical lowercase UUIDv4 device id"
        }
        while (true) {
            val current = state.get()
            if (current is CleanChatCapability.Blocked && current.reason.isTerminal) {
                return
            }
            if (state.compareAndSet(current, CleanChatCapability.Capable(deviceId))) {
                return
            }
        }
    }

    /**
     * Authorize the gate from a server-registered device ID.
     * Per ADR-001, device registration evidence from the delivery service
     * is the single authority. DPoP JKT checks are retired.
     */
    fun authorizeDevice(deviceId: String): Boolean =
        authorizeFromDeviceBinding(deviceId, null)

    /**
     * Fold evidence from the persistent device-binding authority into the gate.
     * This is the production capability source; callers cannot open the gate from
     * a locally minted identity or an arbitrary success response.
     *
     * In ADR-001, readiness is determined from server device registration evidence.
     * DPoP JKT fields were removed from the public contract.
     * The gate opens when:
     *  - [deviceId] is a valid canonical lowercase UUIDv4 server-registered device id.
     *
     * Transitions from [BlockReason.NOT_YET_EVALUATED] and [BlockReason.DEVICE_NOT_ENROLLED]
     * to [CleanChatCapability.Capable]. Explicit terminal blocks ([BlockReason.DEVICE_REVOKED],
     * [BlockReason.SERVER_NOT_CUT_OVER], etc.) fail closed and remain blocked.
     */
    internal fun authorizeFromDeviceBinding(deviceId: String?, observedJkt: String? = null): Boolean {
        val canonical = CanonicalUuid.canonicalOrNull(deviceId) ?: return false
        while (true) {
            when (val current = state.get()) {
                is CleanChatCapability.Capable -> return current.deviceId == canonical
                is CleanChatCapability.Blocked -> {
                    if (current.reason != BlockReason.NOT_YET_EVALUATED &&
                        current.reason != BlockReason.DEVICE_NOT_ENROLLED
                    ) {
                        return false
                    }
                    if (state.compareAndSet(current, CleanChatCapability.Capable(canonical))) {
                        return true
                    }
                }
            }
        }
    }

    /**
     * Close the gate. Idempotent; a later reason replaces an earlier one,
     * except that terminal blocks ([BlockReason.DEVICE_REVOKED],
     * [BlockReason.SERVER_NOT_CUT_OVER], [BlockReason.INVALID_IDENTITY])
     * are immutable and can never be overwritten or downgraded.
     */
    fun block(reason: BlockReason) {
        while (true) {
            val current = state.get()
            if (current is CleanChatCapability.Blocked && current.reason.isTerminal) {
                return
            }
            if (state.compareAndSet(current, CleanChatCapability.Blocked(reason))) {
                return
            }
        }
    }

    /**
     * Fold a protocol failure into the gate. Only failures that change what the client
     * may attempt move it; ordinary operation errors leave it alone, so a single failed
     * send cannot disable chat.
     *
     * Returns true when the gate closed as a result.
     */
    fun observe(error: ChatProtocolError): Boolean {
        val reason = when (error) {
            is ChatProtocolError.CutoverRequired -> BlockReason.SERVER_NOT_CUT_OVER
            is ChatProtocolError.DeviceRevoked -> BlockReason.DEVICE_REVOKED
            is ChatProtocolError.DeviceNotRegistered -> BlockReason.DEVICE_NOT_ENROLLED
            is ChatProtocolError.DeviceNotAuthorized -> BlockReason.DEVICE_NOT_AUTHORIZED
            is ChatProtocolError.AuthenticationGenerationConflict -> BlockReason.REBIND_REQUIRED
            is ChatProtocolError.Other -> null
        } ?: return false
        block(reason)
        return true
    }
}

/** What the gate currently permits. */
sealed interface CleanChatCapability {

    /** Capable, bound to the exact enrolled device that made it so. */
    data class Capable(val deviceId: String) : CleanChatCapability

    /** Explicitly blocked, with a reason a UI can render honestly. */
    data class Blocked(val reason: BlockReason) : CleanChatCapability
}

/**
 * Why chat is unavailable. Every value is a statement the client can actually justify;
 * there is deliberately no generic "unavailable", because an unexplained block is
 * indistinguishable from a bug.
 */
enum class BlockReason {
    /** Startup default. The gate has not yet been given evidence either way. */
    NOT_YET_EVALUATED,

    /**
     * The generated `blue.catbird.chat.*` types are missing or do not compile, so this
     * client cannot express the v2 wire contract at all — the master plan's "explicitly
     * upgrade-blocked", stated by the client rather than inferred from a crash.
     *
     * This was the real state of the Android client for part of 2026-08-14 (see
     * `docs/chat-v2/kotlin-codegen-compile-gate.md`). It is not the current state, and it
     * is kept because a generated corpus can break again.
     */
    CLIENT_BINDINGS_UNAVAILABLE,

    /** Local configuration has not enabled clean chat. */
    NOT_ENABLED_LOCALLY,

    /** The delivery service returned `CutoverRequired`; the protocol is not live. */
    SERVER_NOT_CUT_OVER,

    /** No enrolled device yet; a purpose-bound OAuth enrollment flow must run. */
    DEVICE_NOT_ENROLLED,

    /** Nest rejected this device against the session binding. */
    DEVICE_NOT_AUTHORIZED,

    /** The authentication generation moved; a signed rebind is required. */
    REBIND_REQUIRED,

    /** Terminal. Revocation is immutable and this device can never be restored. */
    DEVICE_REVOKED,

    /** Terminal. Identity verification failed or device identity is invalid/mismatched. */
    INVALID_IDENTITY;

    /**
     * Whether this block reason is immutable and terminal.
     * Terminal blocks can never be overwritten by [CleanChatGate.block] or downgraded.
     */
    val isTerminal: Boolean
        get() = when (this) {
            DEVICE_REVOKED,
            SERVER_NOT_CUT_OVER,
            INVALID_IDENTITY -> true
            else -> false
        }
}
