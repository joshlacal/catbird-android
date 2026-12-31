package blue.catbird.mls

import blue.catbird.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder
import java.util.Locale

/**
 * Shared constants, Option 5A admission JWT transport helper, `@group via @member`
 * identity routing guard, and clean injectable gateway interface for Atmosphere Groups
 * Workspaces & MLS `#channels` (`Spec §4.1`, `§4.2`, `§5`, `§9.2`, `§9.3`).
 */
object MlsWorkspaceBridge {
    const val DEFAULT_GROUP_HOST_ORIGIN: String = "https://groups.catbird.blue"
    const val DEFAULT_GROUP_HOST_DID: String = "did:web:groups.catbird.blue"
    const val DEFAULT_NEST_GATEWAY_ORIGIN: String = BuildConfig.CATBIRD_GATEWAY_URL
    const val DEFAULT_NEST_GATEWAY_DID: String = "did:web:api.catbird.blue"
    const val REQUEST_WORKSPACE_ADMISSION_NSID: String = "blue.catbird.chat.requestWorkspaceAdmission"
    const val DEFAULT_CHANNELS_SKEY: String = "default"
    const val CHANNEL_MODE_MLS: String = "mls"
    const val CHANNEL_DEFAULT_MENTIONS_MEMBER_THRESHOLD: Int = 50
    const val CHANNEL_CONTENT_FREE_WAKE_LEAF_THRESHOLD: Int = 100
    const val CHANNEL_DORMANT_LEAF_INACTIVE_DAYS: Int = 60
    const val CHANNEL_D1_BACKLOG_BATCH_SIZE: UInt = 5u
    const val CHANNEL_ROSTER_PAGE_LIMIT: UInt = 50u
    const val MAX_ROSTER_SNAPSHOT_RESTARTS: Int = 5
    const val MAX_DORMANT_LEAF_CLEANUP_BATCH: UInt = 64u

    /**
     * Incremental OAuth scopes requested only when the user opts into Workspaces (`Spec §9.3`, `ctl #2`).
     * Default Bluesky sign-in scopes stay completely untouched.
     */
    val WORKSPACE_OAUTH_SCOPES: List<String> =
        listOf(
            "include:org.atgrp.authParticipate",
            "space:blue.catbird.chat.workspace?authority=*&skey=self&action=read",
            "space:blue.catbird.chat.channels?authority=*&action=read",
            "space:blue.catbird.partridge.mailbox?action=create&action=delete&action=read&action=update" +
                "&collection=blue.catbird.partridge.channelKeyring",
        )

    private val lenientJson =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    /**
     * Pure Kotlin equivalent of Rust `resolve_mls_actor_identity` (`Spec §9.2`).
     *
     * Keeps JVM unit tests deterministic without requiring host JNA while matching
     * the Rust UniFFI contract byte-for-byte:
     * - When `approvingMemberDid` is null/blank, returns [MlsSessionRouting.PersonalAccount].
     * - When `approvingMemberDid` is non-blank, returns [MlsSessionRouting.RouteToApprovingMember]
     *   and rejects self-referential `sessionDid == approvingMemberDid`.
     */
    fun resolveSessionRouting(
        sessionDid: String,
        approvingMemberDid: String?,
    ): MlsSessionRouting {
        val canonicalSession = MlsSdkManager.normalizeAccountDid(sessionDid)
        require(canonicalSession.startsWith("did:")) {
            "Invalid session DID for MLS routing"
        }
        val canonicalMember =
            approvingMemberDid
                ?.let(MlsSdkManager::normalizeAccountDid)
                ?.takeIf { it.isNotBlank() }
                ?: return MlsSessionRouting.PersonalAccount(actorDid = canonicalSession)

        require(canonicalMember.startsWith("did:")) {
            "Invalid approving member DID for group session"
        }
        require(canonicalMember != canonicalSession) {
            "Group session DID and approving member DID must differ"
        }
        return MlsSessionRouting.RouteToApprovingMember(
            groupDid = canonicalSession,
            memberDid = canonicalMember,
        )
    }

    /**
     * Hard guard (`Spec §3.2`, `§9.2`): refuses MLS device enrollment or leaf operations
     * whenever the active session is `"Acting as @group via @member"` (`approvingMemberDid != null`).
     *
     * @throws GroupSessionEnrollmentForbiddenException if `approvingMemberDid != null`.
     */
    fun requirePersonalMlsActorDid(
        sessionDid: String,
        approvingMemberDid: String?,
    ): String =
        when (val routing = resolveSessionRouting(sessionDid, approvingMemberDid)) {
            is MlsSessionRouting.PersonalAccount -> routing.actorDid
            is MlsSessionRouting.RouteToApprovingMember ->
                throw GroupSessionEnrollmentForbiddenException(
                    groupDid = routing.groupDid,
                    approvingMemberDid = routing.memberDid,
                )
        }

    /**
     * Validates and normalizes a custom BYO `group-host` origin URL and optional DID.
     * When [optionalHostDid] is blank, derives `did:web:<host>` from the validated HTTPS URL.
     */
    fun resolveGroupHostTarget(
        rawOrigin: String,
        optionalHostDid: String? = null,
    ): WorkspaceHostTarget {
        val trimmed = rawOrigin.trim().trimEnd('/')
        val withScheme =
            if (trimmed.startsWith("https://", ignoreCase = true)) {
                trimmed
            } else if (!trimmed.contains("://")) {
                "https://$trimmed"
            } else {
                throw IllegalArgumentException("Workspace host must use HTTPS")
            }
        val parsed =
            withScheme.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Enter a valid HTTPS workspace host URL")
        require(parsed.isHttps) { "Workspace host must use HTTPS" }
        require(parsed.username.isEmpty() && parsed.password.isEmpty()) {
            "Workspace host URL must not contain credentials"
        }
        require(AndroidPlatformTransport.isValidPublicDomainHostname(parsed.host)) {
            "Workspace host must use a valid public domain"
        }
        val normalizedOrigin =
            buildString {
                append("https://")
                append(parsed.host.lowercase(Locale.ROOT))
                if (parsed.port != 443) {
                    append(':')
                    append(parsed.port)
                }
            }
        val explicitDid = optionalHostDid?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedDid =
            if (explicitDid != null) {
                require(explicitDid.startsWith("did:")) { "Host DID must start with did:" }
                MlsSdkManager.normalizeAccountDid(explicitDid)
            } else {
                "did:web:${parsed.host.lowercase(Locale.ROOT)}"
            }
        return WorkspaceHostTarget(
            hostOrigin = normalizedOrigin,
            hostDid = resolvedDid,
        )
    }

    /** Returns `true` when [hostOrigin]/[hostDid] targets Catbird's Option 5A host (`groups.catbird.blue`). */
    fun isCatbirdManagedGroupHost(
        hostOrigin: String,
        hostDid: String,
    ): Boolean {
        val normalizedOrigin = hostOrigin.trim().trimEnd('/').lowercase(Locale.ROOT)
        val normalizedDid = MlsSdkManager.normalizeAccountDid(hostDid)
        return normalizedOrigin == DEFAULT_GROUP_HOST_ORIGIN || normalizedDid == DEFAULT_GROUP_HOST_DID
    }

    /**
     * Requests a short-lived Option 5A founder admission JWT from Nest
     * (`POST /xrpc/blue.catbird.chat.requestWorkspaceAdmission`).
     *
     * Supports dual auth:
     * - Nest gateway session Bearer token when `pdsEndpoint` is the Nest gateway origin
     * - Standard PDS `ServiceJWT` (`aud = did:web:api.catbird.blue`, `lxm = blue.catbird.chat.requestWorkspaceAdmission`)
     *   when signed in against a non-Nest PDS.
     */
    fun requestWorkspaceAdmissionOverTransport(
        transport: PlatformTransport,
        pdsEndpoint: String,
        groupHostDid: String? = DEFAULT_GROUP_HOST_DID,
        nestGatewayEndpoint: String = DEFAULT_NEST_GATEWAY_ORIGIN,
        nestGatewayDid: String = DEFAULT_NEST_GATEWAY_DID,
    ): WorkspaceAdmissionResponse {
        val normalizedNest = nestGatewayEndpoint.trim().trimEnd('/')
        val normalizedPds = pdsEndpoint.trim().trimEnd('/')
        val normalizedGroupHostDid =
            groupHostDid
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(MlsSdkManager::normalizeAccountDid)
        val bodyBytes =
            buildJsonObject {
                if (normalizedGroupHostDid != null) {
                    put("groupHostDid", normalizedGroupHostDid)
                }
            }.toString().toByteArray(Charsets.UTF_8)

        val headers =
            mutableListOf(
                PlatformHttpHeader("Content-Type", "application/json"),
                PlatformHttpHeader("Accept", "application/json"),
            )
        if (normalizedPds.isNotBlank() && !normalizedPds.equals(normalizedNest, ignoreCase = true)) {
            val serviceJwt =
                mintAdmissionServiceAuthToken(
                    transport = transport,
                    normalizedPds = normalizedPds,
                    nestGatewayDid = nestGatewayDid,
                )
            if (serviceJwt != null) {
                headers += PlatformHttpHeader("Authorization", "Bearer $serviceJwt")
            }
        }

        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "POST",
                    url = "$normalizedNest/xrpc/$REQUEST_WORKSPACE_ADMISSION_NSID",
                    headers = headers,
                    body = bodyBytes,
                ),
            )
        return parseAdmissionResponse(response, normalizedGroupHostDid)
    }

    private fun parseAdmissionResponse(
        response: PlatformHttpResponse,
        normalizedGroupHostDid: String?,
    ): WorkspaceAdmissionResponse {
        val rawBody = response.body.toString(Charsets.UTF_8)
        if (response.status.toInt() !in 200..299) {
            throw parseAdmissionError(response.status, rawBody)
        }
        val root =
            runCatching { lenientJson.parseToJsonElement(rawBody).jsonObject }.getOrNull()
        val token =
            root
                ?.get("token")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.takeIf { it.isNotBlank() }
        if (root == null || token == null) {
            val message =
                if (root == null) {
                    "Received an invalid admission response from Catbird."
                } else {
                    "Workspace admission token was missing."
                }
            throw WorkspaceAdmissionException(errorCode = "InvalidResponse", userMessage = message)
        }
        return WorkspaceAdmissionResponse(
            token = token,
            expiresAt = root["expiresAt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            groupHostDid = root["groupHostDid"]?.jsonPrimitive?.contentOrNull ?: normalizedGroupHostDid.orEmpty(),
            issuerDid = root["issuerDid"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            remainingQuota = root["remainingQuota"]?.jsonPrimitive?.intOrNull,
        )
    }

    private fun parseAdmissionError(
        status: UShort,
        rawBody: String,
    ): WorkspaceAdmissionException {
        val parsedErr = runCatching { lenientJson.parseToJsonElement(rawBody).jsonObject }.getOrNull()
        val errorCode = parsedErr?.get("error")?.jsonPrimitive?.contentOrNull ?: "HTTP_$status"
        val errorMessage = parsedErr?.get("message")?.jsonPrimitive?.contentOrNull
        return WorkspaceAdmissionException(
            errorCode = errorCode,
            userMessage = mapAdmissionErrorMessage(errorCode, errorMessage),
        )
    }

    private fun mintAdmissionServiceAuthToken(
        transport: PlatformTransport,
        normalizedPds: String,
        nestGatewayDid: String,
    ): String? {
        val audience = if ('#' in nestGatewayDid) nestGatewayDid else "$nestGatewayDid#atproto_gateway"
        val encodedAud = URLEncoder.encode(audience, Charsets.UTF_8.name())
        val encodedLxm = URLEncoder.encode(REQUEST_WORKSPACE_ADMISSION_NSID, Charsets.UTF_8.name())
        val resp =
            runCatching {
                transport.executeHttp(
                    PlatformHttpRequest(
                        method = "GET",
                        url = "$normalizedPds/xrpc/com.atproto.server.getServiceAuth?aud=$encodedAud&lxm=$encodedLxm",
                        headers = listOf(PlatformHttpHeader("Accept", "application/json")),
                        body = null,
                    ),
                )
            }.getOrNull()
        return resp
            ?.takeIf { it.status.toInt() in 200..299 }
            ?.let { okResp ->
                runCatching {
                    lenientJson
                        .parseToJsonElement(okResp.body.toString(Charsets.UTF_8))
                        .jsonObject["token"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                }.getOrNull()
            }?.takeIf { it.isNotBlank() }
    }

    private fun mapAdmissionErrorMessage(
        errorCode: String,
        rawMessage: String?,
    ): String =
        when (errorCode) {
            "AccountTooNew" ->
                "Your account is too new to create a workspace on groups.catbird.blue yet. You can use a custom group host instead."
            "WorkspaceQuotaExceeded" ->
                "You have reached your workspace creation limit on groups.catbird.blue."
            "UnsupportedGroupHost" ->
                "This workspace host is not configured for Catbird automatic admission."
            "AdmissionUnavailable" ->
                "Automatic workspace creation is temporarily unavailable. Try again shortly or use a custom host."
            "RateLimited" ->
                "Too many workspace requests. Please wait a moment and try again."
            "AccountSessionExpired", "NotAuthorized" ->
                "Your session needs to be refreshed before creating a workspace."
            else -> rawMessage?.takeIf { it.isNotBlank() } ?: "Could not request workspace admission ($errorCode)."
        }

    /** Formats a clean workspace handle slug under `.groups.catbird.blue` from a display name. */
    fun suggestWorkspaceHandle(
        displayName: String,
        hostOrigin: String = DEFAULT_GROUP_HOST_ORIGIN,
    ): String {
        val slug =
            displayName
                .trim()
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9-]+"), "-")
                .replace(Regex("-+"), "-")
                .trim('-')
                .take(32)
        val suffix =
            hostOrigin
                .trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore(':')
                .lowercase(Locale.ROOT)
                .ifBlank { "groups.catbird.blue" }
        return if (slug.isEmpty()) "" else "$slug.$suffix"
    }
}

/**
 * Pure Kotlin helpers for Wave 2 Scalable MLS Channels (`Spec §6.4–§6.5`):
 * default notification mode (`> 50` members -> `Mentions`), `7A` background wake gating,
 * and `409 SnapshotChanged` pagination restart classification.
 */
object MlsChannelScalingBridge {
    /**
     * Default per-channel push notification mode (`Spec §6.5`, `OQ-7`):
     * channels with `> 50` members default to [ChannelNotificationMode.MENTIONS];
     * smaller channels (`<= 50`) default to [ChannelNotificationMode.ALL].
     */
    fun defaultChannelNotificationMode(memberCount: Int): ChannelNotificationMode =
        if (memberCount > MlsWorkspaceBridge.CHANNEL_DEFAULT_MENTIONS_MEMBER_THRESHOLD) {
            ChannelNotificationMode.MENTIONS
        } else {
            ChannelNotificationMode.ALL
        }

    /** Under `7A` (zero server mention hints), only [ChannelNotificationMode.ALL] allows background application wakes. */
    fun allowsBackgroundApplicationWake(mode: ChannelNotificationMode): Boolean = mode == ChannelNotificationMode.ALL

    /**
     * Returns `true` when [error] represents a `409 SnapshotChanged` response from
     * `blue.catbird.chat.getConversationRoster` requiring cursor pagination restart from page 1.
     */
    fun isSnapshotChangedError(error: Throwable?): Boolean {
        var current = error
        var depth = 0
        while (current != null && depth < 8) {
            if (isSnapshotChangedCause(current)) return true
            current = current.cause
            depth += 1
        }
        return false
    }

    private fun isSnapshotChangedCause(error: Throwable): Boolean {
        val msg = error.message.orEmpty()
        val is409Transport = error is MlsFfiException.Transport && error.status == 409u.toUShort()
        val is409InvalidState = error is MlsException.InvalidState && msg.contains("409")
        return is409Transport || is409InvalidState || msg.contains("SnapshotChanged", ignoreCase = true)
    }
}

data class WorkspaceHostTarget(
    val hostOrigin: String,
    val hostDid: String,
)

data class WorkspaceAdmissionResponse(
    val token: String,
    val expiresAt: String,
    val groupHostDid: String,
    val issuerDid: String,
    val remainingQuota: Int? = null,
)

class WorkspaceAdmissionException(
    val errorCode: String,
    val userMessage: String,
) : RuntimeException(userMessage)

class GroupSessionEnrollmentForbiddenException(
    val groupDid: String,
    val approvingMemberDid: String,
) : SecurityException(
        "Group session $groupDid cannot enroll in MLS; route encrypted chat operations to approving member $approvingMemberDid",
    )
