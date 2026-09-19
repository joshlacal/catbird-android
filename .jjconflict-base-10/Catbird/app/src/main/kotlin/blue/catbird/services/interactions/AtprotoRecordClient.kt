package blue.catbird.services.interactions

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordOutput
import blue.catbird.petrel.network.ATProtoResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thin XRPC client for `com.atproto.repo` record writes.
 *
 * WORKAROUND for a petrel-kotlin core-types serialization bug: the generated
 * typed endpoints (`createRecord(ComAtprotoRepoCreateRecordInput)` /
 * `deleteRecord(ComAtprotoRepoDeleteRecordInput)`) serialize the `repo` field
 * through `ATIdentifierSerializer`, which encodes `value.toString()`. The
 * `toString()` override on the sealed base `ATIdentifier` is not `final`, so
 * its data-class subtypes (`DIDIdentifier` / `HandleIdentifier`) shadow it with
 * the compiler-generated data-class `toString()`, producing request bodies like
 * `"repo":"DIDIdentifier(did=did:plc:...)"` — which the PDS rejects with
 * HTTP 400 InvalidRequest at `$.repo`.
 *
 * Until the core type is fixed in the Petrel repo
 * (Petrel/kotlin/src/main/kotlin/blue/catbird/petrel/core/types/ATProtoTypes.kt,
 * make the base `toString()` a `final override`), this client hand-builds the
 * JSON bodies with `repo` as a plain string. Once Petrel is fixed, callers can
 * migrate back to the generated typed endpoints and this class can be removed.
 */
@Singleton
class AtprotoRecordClient @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val json: Json,
) {
    /**
     * Calls `com.atproto.repo.createRecord` with [repo] serialized as a plain
     * DID/handle string.
     */
    suspend fun createRecord(
        repo: String,
        collection: String,
        record: JsonElement,
    ): ATProtoResponse<ComAtprotoRepoCreateRecordOutput> {
        val body = buildJsonObject {
            put("repo", repo)
            put("collection", collection)
            put("record", record)
        }
        return atProtoClient.networkService.performRequest(
            method = "POST",
            endpoint = "com.atproto.repo.createRecord",
            headers = JSON_HEADERS,
            body = json.encodeToString(JsonObject.serializer(), body),
        )
    }

    /**
     * Calls `com.atproto.repo.deleteRecord` with [repo] serialized as a plain
     * DID/handle string.
     */
    suspend fun deleteRecord(
        repo: String,
        collection: String,
        rkey: String,
    ): ATProtoResponse<ComAtprotoRepoDeleteRecordOutput> {
        val body = buildJsonObject {
            put("repo", repo)
            put("collection", collection)
            put("rkey", rkey)
        }
        return atProtoClient.networkService.performRequest(
            method = "POST",
            endpoint = "com.atproto.repo.deleteRecord",
            headers = JSON_HEADERS,
            body = json.encodeToString(JsonObject.serializer(), body),
        )
    }

    /**
     * Calls `com.atproto.repo.putRecord` with [repo] serialized as a plain
     * DID/handle string.
     */
    suspend fun putRecord(
        repo: String,
        collection: String,
        rkey: String,
        record: JsonElement,
        swapRecord: String? = null,
    ): ATProtoResponse<ComAtprotoRepoPutRecordOutput> {
        val body = buildJsonObject {
            put("repo", repo)
            put("collection", collection)
            put("rkey", rkey)
            put("record", record)
            if (swapRecord != null) {
                put("swapRecord", swapRecord)
            }
        }
        return atProtoClient.networkService.performRequest(
            method = "POST",
            endpoint = "com.atproto.repo.putRecord",
            headers = JSON_HEADERS,
            body = json.encodeToString(JsonObject.serializer(), body),
        )
    }

    /**
     * Calls `com.atproto.repo.getRecord` with [repo] passed as a query parameter.
     */
    suspend fun getRecord(
        repo: String,
        collection: String,
        rkey: String,
    ): ATProtoResponse<ComAtprotoRepoGetRecordOutput> {
        return atProtoClient.networkService.performRequest(
            method = "GET",
            endpoint = "com.atproto.repo.getRecord",
            queryParams = mapOf(
                "repo" to repo,
                "collection" to collection,
                "rkey" to rkey,
            ),
            headers = mapOf("Accept" to "application/json"),
        )
    }
    private companion object {
        val JSON_HEADERS = mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
        )
    }
}
