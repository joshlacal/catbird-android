package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder

/** Outcome of `POST /xrpc/org.atgrp.requestJoin` against a group's resolved `group-host`. */
sealed interface WorkspaceJoinOutcome {
    val groupDid: String
    val hostOrigin: String
    val hostDid: String

    data class Joined(
        override val groupDid: String,
        override val hostOrigin: String,
        override val hostDid: String,
    ) : WorkspaceJoinOutcome

    data class ApprovalPending(
        override val groupDid: String,
        override val hostOrigin: String,
        override val hostDid: String,
    ) : WorkspaceJoinOutcome
}

/**
 * Resolves a workspace handle, DID, or `at://` URI and executes `POST /xrpc/org.atgrp.requestJoin`
 * using a PDS `ServiceJWT` (`aud = <hostDid>#atgrp`, `lxm = org.atgrp.requestJoin`).
 */
object MlsWorkspaceJoinHelper {
    const val REQUEST_JOIN_NSID: String = "org.atgrp.requestJoin"
    private const val PUBLIC_BSKY_API_ORIGIN: String = "https://public.api.bsky.app"
    private const val PLC_DIRECTORY_ORIGIN: String = "https://plc.directory"

    private val lenientJson =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    fun requestJoinWorkspaceOverTransport(
        transport: PlatformTransport,
        pdsEndpoint: String,
        rawTarget: String,
        inviteUri: String? = null,
        message: String? = null,
    ): WorkspaceJoinOutcome {
        val groupDid = resolveTargetToGroupDid(transport, pdsEndpoint, rawTarget)
        val hostTarget = resolveGroupHostFromDidDocument(transport, groupDid)
        val audience = "${MlsSdkManager.stripDidFragment(hostTarget.hostDid)}#atgrp"
        val serviceJwt =
            mintAtgrpServiceAuthToken(transport, pdsEndpoint, audience)
                ?: throw IllegalStateException("Couldn't authorize group join with your account server.")
        val bodyBytes =
            buildJsonObject {
                put("group", groupDid)
                inviteUri?.trim()?.takeIf { it.isNotEmpty() }?.let { put("invite", it) }
                message?.trim()?.takeIf { it.isNotEmpty() }?.let { put("message", it) }
            }.toString().toByteArray(Charsets.UTF_8)

        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "POST",
                    url = "${hostTarget.hostOrigin.trimEnd('/')}/xrpc/$REQUEST_JOIN_NSID",
                    headers =
                        listOf(
                            PlatformHttpHeader("Authorization", "Bearer $serviceJwt"),
                            PlatformHttpHeader("Content-Type", "application/json"),
                            PlatformHttpHeader("Accept", "application/json"),
                        ),
                    body = bodyBytes,
                ),
            )
        return parseJoinResponse(response, groupDid, hostTarget)
    }

    private fun parseJoinResponse(
        response: PlatformHttpResponse,
        groupDid: String,
        hostTarget: WorkspaceHostTarget,
    ): WorkspaceJoinOutcome {
        val rawBody = response.body.toString(Charsets.UTF_8)
        val parsed = runCatching { lenientJson.parseToJsonElement(rawBody).jsonObject }.getOrNull()
        val statusCode = response.status.toInt()
        val errorCode = parsed?.get("error")?.jsonPrimitive?.contentOrNull
        if (statusCode == 409 || errorCode.equals("AlreadyMember", ignoreCase = true)) {
            return WorkspaceJoinOutcome.Joined(groupDid, hostTarget.hostOrigin, hostTarget.hostDid)
        }
        if (statusCode !in 200..299) {
            val detail = parsed?.get("message")?.jsonPrimitive?.contentOrNull ?: rawBody.take(180)
            throw IllegalStateException("Couldn't join workspace (HTTP $statusCode): $detail")
        }
        val statusValue =
            parsed
                ?.get("status")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.lowercase()
        val isPending = statusValue == "pending" || statusValue == "approval" || statusValue == "requested"
        return if (isPending) {
            WorkspaceJoinOutcome.ApprovalPending(groupDid, hostTarget.hostOrigin, hostTarget.hostDid)
        } else {
            WorkspaceJoinOutcome.Joined(groupDid, hostTarget.hostOrigin, hostTarget.hostDid)
        }
    }

    private fun resolveTargetToGroupDid(
        transport: PlatformTransport,
        pdsEndpoint: String,
        rawTarget: String,
    ): String {
        val cleaned = rawTarget.trim().removePrefix("@")
        require(cleaned.isNotEmpty()) { "Enter a workspace handle or group DID." }
        val authority =
            if (cleaned.startsWith("at://", ignoreCase = true)) {
                cleaned.substring(5).substringBefore('/').trim()
            } else {
                cleaned
            }
        return if (authority.startsWith("did:", ignoreCase = true)) {
            MlsSdkManager.normalizeAccountDid(authority)
        } else {
            resolveHandleToDid(transport, pdsEndpoint, authority)
        }
    }

    private fun resolveHandleToDid(
        transport: PlatformTransport,
        pdsEndpoint: String,
        handle: String,
    ): String {
        val encoded = URLEncoder.encode(handle.lowercase(), Charsets.UTF_8.name())
        val baseUrl = pdsEndpoint.trim().trimEnd('/').ifBlank { PUBLIC_BSKY_API_ORIGIN }
        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "GET",
                    url = "$baseUrl/xrpc/com.atproto.identity.resolveHandle?handle=$encoded",
                    headers = listOf(PlatformHttpHeader("Accept", "application/json")),
                    body = null,
                ),
            )
        val did =
            response
                .takeIf { it.status.toInt() in 200..299 }
                ?.let { okResp ->
                    runCatching {
                        lenientJson
                            .parseToJsonElement(okResp.body.toString(Charsets.UTF_8))
                            .jsonObject["did"]
                            ?.jsonPrimitive
                            ?.contentOrNull
                    }.getOrNull()
                }?.takeIf { it.startsWith("did:") }
                ?: throw IllegalStateException("Couldn't resolve workspace handle @$handle.")
        return MlsSdkManager.normalizeAccountDid(did)
    }

    private fun resolveGroupHostFromDidDocument(
        transport: PlatformTransport,
        groupDid: String,
    ): WorkspaceHostTarget {
        val docUrl =
            if (groupDid.startsWith("did:web:")) {
                val host = groupDid.removePrefix("did:web:").replace(':', '/')
                "https://$host/.well-known/did.json"
            } else {
                "$PLC_DIRECTORY_ORIGIN/$groupDid"
            }
        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "GET",
                    url = docUrl,
                    headers = listOf(PlatformHttpHeader("Accept", "application/json")),
                    body = null,
                ),
            )
        if (response.status.toInt() !in 200..299) {
            throw IllegalStateException("Couldn't resolve workspace host for $groupDid.")
        }
        val root = lenientJson.parseToJsonElement(response.body.toString(Charsets.UTF_8)).jsonObject
        val services = root["service"]?.jsonArray.orEmpty()
        val endpoint =
            services
                .mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                .firstOrNull { svc ->
                    val id = svc["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    id == "#atgrp" || id.endsWith("#atgrp") || id == "#atproto_pds" || id.endsWith("#atproto_pds")
                }?.get("serviceEndpoint")
                ?.jsonPrimitive
                ?.contentOrNull
                ?: throw IllegalStateException("Workspace DID document has no Atmosphere Group host endpoint.")
        return MlsWorkspaceBridge.resolveGroupHostTarget(rawOrigin = endpoint)
    }

    private fun mintAtgrpServiceAuthToken(
        transport: PlatformTransport,
        pdsEndpoint: String,
        audience: String,
    ): String? {
        val normalizedPds = pdsEndpoint.trim().trimEnd('/')
        val encodedAud = URLEncoder.encode(audience, Charsets.UTF_8.name())
        val encodedLxm = URLEncoder.encode(REQUEST_JOIN_NSID, Charsets.UTF_8.name())
        val response =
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
        return response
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
}
