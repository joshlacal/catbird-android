package blue.catbird.data.repository

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ISO_8601_UTC_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC)

private const val AT_URI_MIN_SEGMENTS = 3
private val HTTP_SUCCESS_RANGE = 200..299

internal data class ParsedAtRecordUri(
    val repo: String,
    val collection: String,
    val rkey: String,
)

internal fun ATProtoClient.requireCurrentUserDid(): String = getDid() ?: throw IllegalStateException("Not authenticated – no DID available")

internal fun nowIso8601Utc(): String = ISO_8601_UTC_FORMATTER.format(Instant.now())

internal fun parseAtRecordUriOrNull(recordUri: String): ParsedAtRecordUri? {
    val parts = recordUri.removePrefix("at://").split("/")
    if (parts.size < AT_URI_MIN_SEGMENTS) return null
    return ParsedAtRecordUri(
        repo = parts[0],
        collection = parts[1],
        rkey = parts[2],
    )
}

internal suspend fun ATProtoClient.createSubjectRecord(
    repo: String,
    collection: NSID,
    subjectUri: String,
    subjectCid: String,
    requireHttpSuccess: Boolean,
): String {
    val record =
        buildJsonObject {
            put("\$type", collection.value)
            putJsonObject("subject") {
                put("uri", subjectUri)
                put("cid", subjectCid)
            }
            put("createdAt", nowIso8601Utc())
        }
    val response =
        com.atproto.repo.createRecord(
            ComAtprotoRepoCreateRecordInput(
                repo = ATIdentifier.parse(repo),
                collection = collection,
                record = record,
            ),
        )
    if (requireHttpSuccess && response.responseCode !in HTTP_SUCCESS_RANGE) {
        throw IllegalStateException("createRecord failed with HTTP ${response.responseCode}")
    }
    return response.data?.uri?.value
        ?: throw IllegalStateException("No URI in createRecord response")
}

internal suspend fun ATProtoClient.deleteRepoRecord(
    repo: String,
    collection: String,
    rkey: String,
    requireHttpSuccess: Boolean,
) {
    val response =
        com.atproto.repo.deleteRecord(
            ComAtprotoRepoDeleteRecordInput(
                repo = ATIdentifier.parse(repo),
                collection = NSID.parse(collection),
                rkey = rkey,
            ),
        )
    if (requireHttpSuccess && response.responseCode !in HTTP_SUCCESS_RANGE) {
        throw IllegalStateException("deleteRecord failed with HTTP ${response.responseCode}")
    }
}

internal suspend fun ATProtoClient.deleteRecordByUri(
    recordUri: String,
    collection: String,
    requireHttpSuccess: Boolean,
) {
    val atUri = ATProtocolURI(recordUri)
    val rkey = atUri.value.substringAfterLast("/")
    val repo = atUri.value.removePrefix("at://").substringBefore("/")
    deleteRepoRecord(
        repo = repo,
        collection = collection,
        rkey = rkey,
        requireHttpSuccess = requireHttpSuccess,
    )
}
