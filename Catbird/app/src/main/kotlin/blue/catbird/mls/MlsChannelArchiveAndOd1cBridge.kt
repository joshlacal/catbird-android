package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/**
 * Pure Kotlin helpers & constants for Wave 3 Partridge v2 Channel Archives
 * (`historyVisibility`, Archive Indexer defaults, and per-era scrollback).
 */
object MlsChannelArchiveBridge {
    const val DEFAULT_ARCHIVE_INDEXER_DID: String = "did:web:archive.catbird.blue"
    const val DEFAULT_ARCHIVE_INDEXER_ENDPOINT: String = "https://archive.catbird.blue"
    const val CHANNEL_SCROLLBACK_PAGE_LIMIT: UInt = 50u
    const val DEFAULT_ROLLING_HISTORY_DAYS: UInt = 30u
    const val MIN_ROLLING_HISTORY_DAYS: UInt = 1u
    const val MAX_ROLLING_HISTORY_DAYS: UInt = 3650u
    val ROLLING_HISTORY_DAYS_PRESETS: List<UInt> = listOf(7u, 14u, 30u, 90u)

    /** Maps a Wave 3 [ChannelHistoryVisibilityDto] onto the Space record's `(historyPolicy, rollingDays)`. */
    fun toChannelHistoryPolicyPair(visibility: ChannelHistoryVisibilityDto): Pair<ChannelHistoryPolicy, UInt?> =
        when (visibility) {
            ChannelHistoryVisibilityDto.Shared -> ChannelHistoryPolicy.SHARED to null
            is ChannelHistoryVisibilityDto.RollingDays ->
                ChannelHistoryPolicy.SHARED to clampRollingDays(visibility.rollingDays)
            ChannelHistoryVisibilityDto.FromJoin -> ChannelHistoryPolicy.FROM_JOIN to null
        }

    /** Projects `(historyPolicy, rollingDays)` onto a Wave 3 [ChannelHistoryVisibilityDto]. */
    fun fromChannelHistoryPolicy(
        policy: ChannelHistoryPolicy,
        rollingDays: UInt?,
    ): ChannelHistoryVisibilityDto =
        when (policy) {
            ChannelHistoryPolicy.FROM_JOIN -> ChannelHistoryVisibilityDto.FromJoin
            ChannelHistoryPolicy.SHARED -> {
                val days = rollingDays?.takeIf { it > 0u }
                if (days != null) {
                    ChannelHistoryVisibilityDto.RollingDays(clampRollingDays(days))
                } else {
                    ChannelHistoryVisibilityDto.Shared
                }
            }
        }

    fun fromChannelRecord(channel: ChannelRecordDto): ChannelHistoryVisibilityDto =
        fromChannelHistoryPolicy(channel.historyPolicy, channel.rollingDays)

    fun clampRollingDays(rawDays: UInt): UInt = rawDays.coerceIn(MIN_ROLLING_HISTORY_DAYS, MAX_ROLLING_HISTORY_DAYS)

    /**
     * Resolves an HTTPS Archive Indexer endpoint from a `did:web:<host>` DID when no explicit
     * override is supplied, rejecting non-public or malformed hostnames.
     */
    fun resolveArchiveIndexerEndpoint(archiveIndexerDid: String?): String? {
        val canonical =
            archiveIndexerDid
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(MlsSdkManager::normalizeAccountDid)
                ?.takeIf { it.startsWith("did:web:") }
        val rawHost = canonical?.removePrefix("did:web:")?.substringBefore(':')?.replace("%3a", ":")
        val hostOnly = rawHost?.substringBefore(':')
        return if (rawHost != null && hostOnly != null && AndroidPlatformTransport.isValidPublicDomainHostname(hostOnly)) {
            "https://$rawHost"
        } else {
            null
        }
    }
}

/**
 * Typed classification of Wave 4 `OD-1C` channel authorization and PDS capability errors.
 */
enum class Od1cErrorKind {
    SPACES_UNSUPPORTED_BY_PDS,
    CHANNEL_AUTHORIZATION_REQUIRED,
    DELEGATION_TOKEN_REJECTED,
    CHANNEL_ACCESS_DENIED,
    PUBLIC_READ_SPACE_FORBIDDEN,
    CHANNEL_AUTH_RATE_LIMITED,
}

data class Od1cErrorInfo(
    val kind: Od1cErrorKind,
    val channelSpaceUri: String? = null,
    val pdsEndpoint: String? = null,
    val retryAfterSeconds: ULong? = null,
    val reason: String = "",
    val userMessage: String,
)

/**
 * Pure Kotlin helpers, constants, and typed error mappers for Wave 4 `OD-1C` Server-Side
 * Delegation-Token Enforcement (`Spec §4.1`, `§5.2–§5.5`, `§10`, `§11 Phase 4`).
 *
 * Pure helpers mirror `catbird-mls/src/workspaces/od1c.rs` identically so JVM unit tests remain
 * deterministic without requiring native JNI libraries.
 */
@Suppress("TooManyFunctions")
object MlsOd1cBridge {
    const val WORKSPACE_HOST_STALE_ALLOW_HEADER: String = "x-catbird-workspace-host-stale-allow"
    const val WORKSPACE_HOST_STALE_ALLOW_FIELD: String = "workspaceHostStaleAllow"
    const val OD1C_NO_DEDUP_HEADER: String = "x-catbird-no-dedup"
    const val OD1C_PROACTIVE_LEASE_TTL_MS: Long = 270_000L
    const val OD1C_STALE_ALLOW_GRACE_MS: Long = 900_000L
    const val OD1C_REFRESH_SLOT_LEASE_MS: Long = 15_000L

    private const val WORKSPACE_CHANNELS_SPACE_TYPE = "blue.catbird.chat.channels"
    private const val MIN_REFRESH_SLOT_TTL_MS = 1_000L
    private const val MAX_CAUSE_DEPTH = 8

    const val CHANNEL_AUTH_OUTAGE_BANNER_DEFAULT_MESSAGE: String =
        "Workspace host is temporarily unreachable. Messages continue sending during a 15-minute " +
            "grace window; new channel joins are paused until the host recovers."

    const val SPACES_UNSUPPORTED_BY_PDS_MESSAGE: String =
        "Your Personal Data Server does not support ATProto Spaces delegation tokens " +
            "(com.atproto.space.getDelegationToken), which are required for verified Atmosphere " +
            "Group workspace channels."

    private const val CHANNEL_AUTH_REQUIRED_MESSAGE: String =
        "Channel authorization needs a fresh delegation token. Please retry."

    private const val DELEGATION_TOKEN_REJECTED_MESSAGE: String =
        "Your workspace delegation token was rejected. Try again or refresh your session."

    private const val CHANNEL_ACCESS_DENIED_MESSAGE: String =
        "You don't currently have permission to access this workspace channel."

    private const val PUBLIC_READ_SPACE_FORBIDDEN_MESSAGE: String =
        "This channel's Space is publicly readable and cannot be bound under verified OD-1C " +
            "channel authorization. Use a private Space instead."

    private val lenientJson = Json { ignoreUnknownKeys = true }
    private val retryAfterRegex = Regex("""retry[_-]?after[^0-9]*(\d+)""", RegexOption.IGNORE_CASE)

    /** Canonical delegation token audience `"{groupDid}#atproto_pds"` (`atproto` 0.9.0). */
    fun delegationTokenAudiencePure(groupDid: String): String {
        val bare = MlsSdkManager.normalizeAccountDid(groupDid)
        require(bare.startsWith("did:") && bare.count { it == ':' } >= 2) {
            "Invalid groupDid `$groupDid`"
        }
        return "$bare#atproto_pds"
    }

    /** Extracts the canonical `<groupDid>` authority from `at:space/<groupDid>/blue.catbird.chat.channels/<skey>`. */
    fun channelSpaceGroupDidPure(channelSpaceUri: String): String {
        val trimmed = channelSpaceUri.trim()
        require('#' !in trimmed) { "channelSpaceUri must not contain a fragment" }
        require(trimmed.startsWith("at:space/")) { "Invalid channelSpaceUri `$channelSpaceUri`" }
        val remainder = trimmed.removePrefix("at:space/")
        val parts = remainder.split('/')
        require(parts.size == 3) { "Invalid channelSpaceUri `$channelSpaceUri`" }
        val groupDid = MlsSdkManager.normalizeAccountDid(parts[0])
        val spaceType = parts[1]
        val skey = parts[2]
        require(groupDid.startsWith("did:") && groupDid.count { it == ':' } >= 2) {
            "Invalid groupDid in channelSpaceUri `$channelSpaceUri`"
        }
        require(spaceType == WORKSPACE_CHANNELS_SPACE_TYPE) {
            "channelSpaceUri space type `$spaceType` must be `$WORKSPACE_CHANNELS_SPACE_TYPE`"
        }
        require(skey.isNotEmpty()) { "channelSpaceUri space key must not be empty" }
        return groupDid
    }

    /**
     * Returns `true` ONLY when a legacy third-party PDS indicates it does not implement
     * `com.atproto.space.getDelegationToken` (HTTP 404 or XRPC error `MethodNotFound` /
     * `XRPCNotSupported`).
     *
     * Strictly returns `false` on HTTP `400 InvalidRequest` (which modern `bsky.social` PDSes
     * return when Spaces IS supported), `401`, `403`, `429`, and `5xx`.
     */
    fun isLegacyPdsSpacesUnsupportedPure(
        status: UShort,
        body: ByteArray,
    ): Boolean {
        if (status.toInt() == 404) return true
        val parsedCode =
            runCatching {
                lenientJson
                    .parseToJsonElement(body.toString(Charsets.UTF_8))
                    .jsonObject["error"]
                    ?.jsonPrimitive
                    ?.contentOrNull
            }.getOrNull()
        return parsedCode != null &&
            (
                parsedCode.equals("MethodNotFound", ignoreCase = true) ||
                    parsedCode.equals("XRPCNotSupported", ignoreCase = true)
            )
    }

    /** Pure projection of [ChannelDelegationLeaseRecord] onto [ChannelAuthOutageState] matching Rust `od1c.rs`. */
    fun computeChannelAuthOutageStatePure(
        lease: ChannelDelegationLeaseRecord?,
        nowMs: Long,
    ): ChannelAuthOutageState {
        val row =
            lease ?: return ChannelAuthOutageState(
                active = false,
                groupDid = null,
                channelSpaceUri = null,
                staleGraceExpiresAt = null,
                retryAfterSeconds = null,
                message = null,
            )
        val activeRetryAfter: ULong? =
            row.retryAfterUntilMs
                ?.takeIf { it > nowMs }
                ?.let { until ->
                    val remainingMs = (until - nowMs).coerceAtLeast(0L)
                    (((remainingMs + 999L) / 1_000L).coerceAtLeast(1L)).toULong()
                }
        val staleGraceValid =
            row.staleAllowActive &&
                (row.staleGraceExpiresAtMs == null || (row.staleGraceExpiresAtMs ?: 0L) > nowMs)
        return when {
            staleGraceValid ->
                ChannelAuthOutageState(
                    active = true,
                    groupDid = row.groupDid,
                    channelSpaceUri = row.channelSpaceUri,
                    staleGraceExpiresAt = row.staleGraceExpiresAtMs,
                    retryAfterSeconds = activeRetryAfter,
                    message = row.outageMessage ?: CHANNEL_AUTH_OUTAGE_BANNER_DEFAULT_MESSAGE,
                )
            activeRetryAfter != null ->
                ChannelAuthOutageState(
                    active = false,
                    groupDid = row.groupDid,
                    channelSpaceUri = row.channelSpaceUri,
                    staleGraceExpiresAt = null,
                    retryAfterSeconds = activeRetryAfter,
                    message = null,
                )
            else ->
                ChannelAuthOutageState(
                    active = false,
                    groupDid = row.groupDid,
                    channelSpaceUri = row.channelSpaceUri,
                    staleGraceExpiresAt = null,
                    retryAfterSeconds = null,
                    message = null,
                )
        }
    }

    /** Pure multi-process cold-cache refresh-slot evaluation matching Rust `od1c.rs`. */
    fun evaluateDelegationRefreshSlotPure(
        existing: ChannelDelegationLeaseRecord?,
        holderId: String,
        nowMs: Long,
        slotTtlMs: Long,
    ): DelegationRefreshSlotAcquisition {
        val clampedTtl = slotTtlMs.coerceAtLeast(MIN_REFRESH_SLOT_TTL_MS)
        val retryUntil = existing?.retryAfterUntilMs?.takeIf { it > nowMs }
        return when {
            existing != null && existing.leaseExpiresAtMs > nowMs ->
                DelegationRefreshSlotAcquisition(
                    acquired = false,
                    holderId = existing.refreshHolderId ?: holderId,
                    slotExpiresAtMs = 0L,
                    existingLeaseValid = true,
                    leaseExpiresAtMs = existing.leaseExpiresAtMs,
                    retryAfterMs = null,
                )
            existing != null && retryUntil != null ->
                DelegationRefreshSlotAcquisition(
                    acquired = false,
                    holderId = existing.refreshHolderId ?: holderId,
                    slotExpiresAtMs = 0L,
                    existingLeaseValid = false,
                    leaseExpiresAtMs = null,
                    retryAfterMs = (retryUntil - nowMs).coerceAtLeast(0L),
                )
            existing != null && hasContendingRefreshSlot(existing, holderId, nowMs) ->
                DelegationRefreshSlotAcquisition(
                    acquired = false,
                    holderId = existing.refreshHolderId ?: holderId,
                    slotExpiresAtMs = existing.refreshSlotExpiresAtMs ?: 0L,
                    existingLeaseValid = false,
                    leaseExpiresAtMs = null,
                    retryAfterMs = null,
                )
            else ->
                DelegationRefreshSlotAcquisition(
                    acquired = true,
                    holderId = holderId,
                    slotExpiresAtMs = saturatingAdd(nowMs, clampedTtl),
                    existingLeaseValid = false,
                    leaseExpiresAtMs = null,
                    retryAfterMs = null,
                )
        }
    }

    private fun hasContendingRefreshSlot(
        existing: ChannelDelegationLeaseRecord,
        holderId: String,
        nowMs: Long,
    ): Boolean {
        val activeHolder = existing.refreshHolderId
        val activeExp = existing.refreshSlotExpiresAtMs
        return activeHolder != null && activeHolder != holderId && activeExp != null && activeExp > nowMs
    }

    /**
     * Strips static `inviteSecret` (and legacy invite-link IDs) from a [ChannelRecordDto]
     * whenever global OD-1C enforcement is active (`Task W4-2`).
     */
    fun stripStaticInviteSecretFromRecord(
        channel: ChannelRecordDto,
        od1cEnabled: Boolean,
    ): ChannelRecordDto =
        if (od1cEnabled && (channel.inviteSecret != null || channel.inviteLinkId != null)) {
            channel.copy(inviteLinkId = null, inviteSecret = null)
        } else {
            channel
        }

    /** Returns `true` when channel join must use the Wave 4 linkless OD-1C delegation flow. */
    fun shouldUseOd1cJoinFlow(
        channel: ChannelRecordDto,
        od1cEnforcementEnabled: Boolean,
    ): Boolean =
        od1cEnforcementEnabled ||
            channel.inviteSecret.isNullOrBlank() ||
            channel.inviteLinkId.isNullOrBlank()

    /** Builds the server-side [WorkspaceBinding] for admin `setWorkspaceBinding` on [channel]. */
    fun buildWorkspaceBindingForChannel(
        groupDid: String,
        channel: ChannelRecordDto,
    ): WorkspaceBinding =
        WorkspaceBinding(
            groupDid = MlsSdkManager.normalizeAccountDid(groupDid),
            channelSpaceUri = channel.spaceUri,
            channelRkey = channel.rkey,
            channelMode = channel.channelMode.ifBlank { MlsWorkspaceBridge.CHANNEL_MODE_MLS },
            historyPolicy = channel.historyPolicy,
            postPolicy = channel.postPolicy,
            predecessorConversationId = null,
        )

    /**
     * Classifies any Wave 4 OD-1C exception (`MlsFfiException.*` or flat `MlsException.*`)
     * into a structured [Od1cErrorInfo] with plain-language user messaging.
     *
     * Strictly NEVER misclassifies generic HTTP 400 / `InvalidRequest` as `SpacesUnsupportedByPds`.
     */
    fun classifyOd1cError(error: Throwable?): Od1cErrorInfo? {
        var current = error
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            classifySingleCause(current)?.let { return it }
            current = current.cause
            depth += 1
        }
        return null
    }

    fun userMessageForOd1cError(error: Throwable?): String? = classifyOd1cError(error)?.userMessage

    fun isSpacesUnsupportedByPdsError(error: Throwable?): Boolean =
        classifyOd1cError(error)?.kind == Od1cErrorKind.SPACES_UNSUPPORTED_BY_PDS

    fun formatRateLimitedMessage(retryAfterSeconds: ULong?): String {
        val secs = retryAfterSeconds?.takeIf { it > 0uL }
        return if (secs != null) {
            "Channel authorization is temporarily rate-limited. Please wait ${secs}s and try again."
        } else {
            "Channel authorization is temporarily rate-limited. Please wait a moment and try again."
        }
    }

    private fun classifySingleCause(cause: Throwable): Od1cErrorInfo? =
        when (cause) {
            is MlsFfiException -> classifyFfiCause(cause)
            is MlsException -> classifyFlatCause(cause)
            else -> null
        }

    private fun classifyFfiCause(cause: MlsFfiException): Od1cErrorInfo? =
        when (cause) {
            is MlsFfiException.SpacesUnsupportedByPds ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.SPACES_UNSUPPORTED_BY_PDS,
                    pdsEndpoint = cause.pdsEndpoint,
                    reason = cause.reason,
                    userMessage = SPACES_UNSUPPORTED_BY_PDS_MESSAGE,
                )
            is MlsFfiException.ChannelAuthorizationRequired ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.CHANNEL_AUTHORIZATION_REQUIRED,
                    channelSpaceUri = cause.channelSpaceUri,
                    reason = cause.reason,
                    userMessage = CHANNEL_AUTH_REQUIRED_MESSAGE,
                )
            is MlsFfiException.DelegationTokenRejected ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.DELEGATION_TOKEN_REJECTED,
                    channelSpaceUri = cause.channelSpaceUri,
                    reason = cause.reason,
                    userMessage = DELEGATION_TOKEN_REJECTED_MESSAGE,
                )
            is MlsFfiException.ChannelAccessDenied ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.CHANNEL_ACCESS_DENIED,
                    channelSpaceUri = cause.channelSpaceUri,
                    reason = cause.reason,
                    userMessage = CHANNEL_ACCESS_DENIED_MESSAGE,
                )
            is MlsFfiException.PublicReadSpaceForbidden ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.PUBLIC_READ_SPACE_FORBIDDEN,
                    channelSpaceUri = cause.channelSpaceUri,
                    reason = cause.reason,
                    userMessage = PUBLIC_READ_SPACE_FORBIDDEN_MESSAGE,
                )
            is MlsFfiException.ChannelAuthRateLimited ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.CHANNEL_AUTH_RATE_LIMITED,
                    channelSpaceUri = cause.channelSpaceUri,
                    retryAfterSeconds = cause.retryAfterSeconds,
                    reason = cause.reason,
                    userMessage = formatRateLimitedMessage(cause.retryAfterSeconds),
                )
            else -> null
        }

    private fun classifyFlatCause(cause: MlsException): Od1cErrorInfo? =
        when (cause) {
            is MlsException.SpacesUnsupportedByPds ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.SPACES_UNSUPPORTED_BY_PDS,
                    reason = cause.message.orEmpty(),
                    userMessage = SPACES_UNSUPPORTED_BY_PDS_MESSAGE,
                )
            is MlsException.ChannelAuthorizationRequired ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.CHANNEL_AUTHORIZATION_REQUIRED,
                    reason = cause.message.orEmpty(),
                    userMessage = CHANNEL_AUTH_REQUIRED_MESSAGE,
                )
            is MlsException.DelegationTokenRejected ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.DELEGATION_TOKEN_REJECTED,
                    reason = cause.message.orEmpty(),
                    userMessage = DELEGATION_TOKEN_REJECTED_MESSAGE,
                )
            is MlsException.ChannelAccessDenied ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.CHANNEL_ACCESS_DENIED,
                    reason = cause.message.orEmpty(),
                    userMessage = CHANNEL_ACCESS_DENIED_MESSAGE,
                )
            is MlsException.PublicReadSpaceForbidden ->
                Od1cErrorInfo(
                    kind = Od1cErrorKind.PUBLIC_READ_SPACE_FORBIDDEN,
                    reason = cause.message.orEmpty(),
                    userMessage = PUBLIC_READ_SPACE_FORBIDDEN_MESSAGE,
                )
            is MlsException.ChannelAuthRateLimited -> {
                val secs = extractRetryAfterSeconds(cause.message)
                Od1cErrorInfo(
                    kind = Od1cErrorKind.CHANNEL_AUTH_RATE_LIMITED,
                    retryAfterSeconds = secs,
                    reason = cause.message.orEmpty(),
                    userMessage = formatRateLimitedMessage(secs),
                )
            }
            else -> null
        }

    private fun extractRetryAfterSeconds(message: String?): ULong? {
        if (message.isNullOrBlank()) return null
        return retryAfterRegex
            .find(message)
            ?.groupValues
            ?.getOrNull(1)
            ?.toULongOrNull()
    }

    private fun saturatingAdd(
        a: Long,
        b: Long,
    ): Long {
        val sum = a + b
        return if (((a xor sum) and (b xor sum)) < 0L) {
            if (b >= 0L) Long.MAX_VALUE else Long.MIN_VALUE
        } else {
            sum
        }
    }

    /** Formats a user-facing host label for a PDS endpoint URL without credentials or trailing slash. */
    fun formatPdsEndpointLabel(endpoint: String?): String =
        endpoint
            ?.trim()
            ?.removePrefix("https://")
            ?.removePrefix("http://")
            ?.substringBefore('/')
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() }
            ?: "your PDS"
}

/**
 * Injectable facade over the 6 Wave 3 + Wave 4 top-level UniFFI functions in `catbird_mls.kt`
 * so production delegates directly to Rust while JVM unit tests can substitute deterministic
 * test doubles without requiring host native `.so` libraries.
 */
object MlsWave34UniFfiHelpers {
    internal var verifyPartridgeV2GoldenVectorsOverride: ((String) -> PartridgeV2GoldenVectorReport)? = null
    internal var delegationTokenAudienceOverride: ((String) -> String)? = null
    internal var channelSpaceGroupDidOverride: ((String) -> String)? = null
    internal var isLegacyPdsSpacesUnsupportedOverride: ((UShort, ByteArray) -> Boolean)? = null
    internal var computeChannelAuthOutageStateOverride: ((ChannelDelegationLeaseRecord?, Long) -> ChannelAuthOutageState)? = null
    internal var evaluateDelegationRefreshSlotOverride:
        ((ChannelDelegationLeaseRecord?, String, Long, Long) -> DelegationRefreshSlotAcquisition)? = null

    fun verifyPartridgeV2GoldenVectors(vectorsJson: String): PartridgeV2GoldenVectorReport =
        verifyPartridgeV2GoldenVectorsOverride?.invoke(vectorsJson)
            ?: blue.catbird.mls.verifyPartridgeV2GoldenVectors(vectorsJson)

    fun delegationTokenAudience(groupDid: String): String =
        delegationTokenAudienceOverride?.invoke(groupDid)
            ?: blue.catbird.mls.delegationTokenAudience(groupDid)

    fun channelSpaceGroupDid(channelSpaceUri: String): String =
        channelSpaceGroupDidOverride?.invoke(channelSpaceUri)
            ?: blue.catbird.mls.channelSpaceGroupDid(channelSpaceUri)

    fun isLegacyPdsSpacesUnsupported(
        status: UShort,
        body: ByteArray,
    ): Boolean =
        isLegacyPdsSpacesUnsupportedOverride?.invoke(status, body)
            ?: blue.catbird.mls.isLegacyPdsSpacesUnsupported(status, body)

    fun computeChannelAuthOutageState(
        lease: ChannelDelegationLeaseRecord?,
        nowMs: Long,
    ): ChannelAuthOutageState =
        computeChannelAuthOutageStateOverride?.invoke(lease, nowMs)
            ?: blue.catbird.mls.computeChannelAuthOutageState(lease, nowMs)

    fun evaluateDelegationRefreshSlot(
        existing: ChannelDelegationLeaseRecord?,
        holderId: String,
        nowMs: Long,
        slotTtlMs: Long,
    ): DelegationRefreshSlotAcquisition =
        evaluateDelegationRefreshSlotOverride?.invoke(existing, holderId, nowMs, slotTtlMs)
            ?: blue.catbird.mls.evaluateDelegationRefreshSlot(existing, holderId, nowMs, slotTtlMs)

    internal fun resetTestOverrides() {
        verifyPartridgeV2GoldenVectorsOverride = null
        delegationTokenAudienceOverride = null
        channelSpaceGroupDidOverride = null
        isLegacyPdsSpacesUnsupportedOverride = null
        computeChannelAuthOutageStateOverride = null
        evaluateDelegationRefreshSlotOverride = null
    }
}
