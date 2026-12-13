package blue.catbird.feature.circles.data

import blue.catbird.mls.CircleOwnerStateDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant

internal object CircleRawSplice {
    private val json = Json { ignoreUnknownKeys = true }

    private val ALLOWED_ENVELOPE_KEYS =
        setOf(
            "\$type",
            "circleId",
            "keyVersion",
            "createdAt",
            "reply",
            "ciphertext",
            "sig",
            "authorEpochHead",
            "attachments",
        )

    fun buildCreateSpaceBody(
        spaceType: String,
        skey: String,
    ): String =
        buildJsonObject {
            put("spaceType", spaceType)
            put("skey", skey)
            put(
                "policy",
                buildJsonObject {
                    put("\$type", "com.atproto.memberspace.policy")
                    put("allowedApps", buildJsonArray { add(JsonPrimitive(CIRCLE_CLIENT_ID)) })
                },
            )
        }.toString()

    fun buildPutMetadataBody(
        space: String,
        ownerDid: String,
        circleId: String,
        name: String,
        description: String?,
        createdAt: String,
        encrypted: Boolean,
    ): String =
        buildJsonObject {
            put("space", space)
            put("repo", ownerDid)
            put("collection", CIRCLE_METADATA)
            put("rkey", "self")
            put("validate", false)
            put(
                "record",
                buildJsonObject {
                    put("\$type", CIRCLE_METADATA)
                    put("circleId", circleId)
                    put("name", name)
                    if (!description.isNullOrBlank()) {
                        put("description", description.trim())
                    }
                    put("createdAt", createdAt)
                    if (encrypted) {
                        put("historyForNewMembers", true)
                        put(
                            "encryption",
                            buildJsonObject {
                                put("scheme", "circle-v1")
                            },
                        )
                    }
                },
            )
        }.toString()

    /**
     * Splices FFI-produced [rawRecordJson] byte-for-byte into `com.atproto.space.putRecord`
     * so no serializer injects `$type` fields into nested epoch structures.
     */
    fun buildRawPutRecordBody(
        space: String,
        repo: String,
        collection: String,
        rkey: String,
        rawRecordJson: String,
    ): String {
        CircleRawJson.parse(rawRecordJson.encodeToByteArray())
        val prefix =
            buildJsonObject {
                put("space", space)
                put("repo", repo)
                put("collection", collection)
                put("rkey", rkey)
                put("validate", false)
            }.toString()
                .dropLast(1)
        return "$prefix,\"record\":$rawRecordJson}"
    }

    /**
     * Splices FFI-produced [rawRecordJson] byte-for-byte into `com.atproto.space.applyWrites`
     * `#create` with `validate: false`.
     */
    fun buildRawApplyCreateBody(
        space: String,
        repo: String,
        collection: String,
        rkey: String,
        rawRecordJson: String,
    ): String {
        CircleRawJson.parse(rawRecordJson.encodeToByteArray())
        val createPrefix =
            buildJsonObject {
                put("\$type", "$SPACE_APPLY_WRITES#create")
                put("collection", collection)
                put("rkey", rkey)
            }.toString()
                .dropLast(1)
        val createJson = "$createPrefix,\"value\":$rawRecordJson}"
        val outerPrefix =
            buildJsonObject {
                put("space", space)
                put("repo", repo)
                put("validate", false)
            }.toString()
                .dropLast(1)
        return "$outerPrefix,\"writes\":[$createJson]}"
    }

    fun buildPlaintextApplyCreateBody(
        space: String,
        repo: String,
        rkey: String,
        text: String,
        createdAt: String,
        replyObj: JsonObject?,
    ): String =
        buildJsonObject {
            put("space", space)
            put("repo", repo)
            put("validate", true)
            put(
                "writes",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("\$type", "$SPACE_APPLY_WRITES#create")
                            put("collection", PUBLIC_POST)
                            put("rkey", rkey)
                            put(
                                "value",
                                buildInnerBskyPost(text = text, createdAt = createdAt, replyObj = replyObj),
                            )
                        },
                    )
                },
            )
        }.toString()

    fun buildReplyJson(
        parentUri: String?,
        parentCid: String?,
        rootUri: String?,
        rootCid: String?,
    ): JsonObject? {
        val valid =
            !parentUri.isNullOrBlank() &&
                !parentCid.isNullOrBlank() &&
                !rootUri.isNullOrBlank() &&
                !rootCid.isNullOrBlank()
        return if (!valid) {
            null
        } else {
            buildJsonObject {
                put(
                    "parent",
                    buildJsonObject {
                        put("uri", parentUri!!)
                        put("cid", parentCid!!)
                    },
                )
                put(
                    "root",
                    buildJsonObject {
                        put("uri", rootUri!!)
                        put("cid", rootCid!!)
                    },
                )
            }
        }
    }

    fun buildSealedPostPayloadJson(
        text: String,
        createdAt: String,
        replyObj: JsonObject?,
    ): String =
        buildJsonObject {
            put("post", buildInnerBskyPost(text = text, createdAt = createdAt, replyObj = replyObj))
            put("media", buildJsonArray {})
            put("created_at", createdAt)
        }.toString()

    fun verifySealedPostEnvelope(
        recordJson: String,
        expectedCreatedAt: String,
        expectedVersion: ULong,
    ) {
        val parsed = json.parseToJsonElement(recordJson) as? JsonObject ?: error("Malformed sealed Circle post.")
        val typeOk = (parsed["\$type"] as? JsonPrimitive)?.content == ENCRYPTED_POST
        val createdOk = (parsed["createdAt"] as? JsonPrimitive)?.content == expectedCreatedAt
        val versionOk = (parsed["keyVersion"] as? JsonPrimitive)?.longOrNull?.toULong() == expectedVersion
        val keysOk = ALLOWED_ENVELOPE_KEYS.containsAll(parsed.keys)
        check(typeOk && createdOk && versionOk && keysOk) {
            "Sealed Circle post envelope failed safety verification."
        }
    }

    fun buildOwnerStateUpdate(
        circleId: String,
        spaceUri: String,
        keyVersion: ULong,
        existing: CircleOwnerStateDto?,
        addedDids: List<String> = emptyList(),
        pendingRemovalDid: String? = null,
    ): CircleOwnerStateDto {
        val joinedObj =
            existing
                ?.joinedAtVersionJson
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val joinedMap = LinkedHashMap<String, Long>()
        joinedObj?.forEach { (k, v) -> (v as? JsonPrimitive)?.longOrNull?.let { joinedMap[k] = it } }
        for (did in addedDids) {
            if (did !in joinedMap) joinedMap[did] = keyVersion.toLong()
        }
        val pendingObj =
            existing
                ?.pendingOpsJson
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val pendingMap = LinkedHashMap<String, String>()
        pendingObj?.forEach { (k, v) -> (v as? JsonPrimitive)?.content?.let { pendingMap[k] = it } }
        if (pendingRemovalDid != null) {
            pendingMap["__acl__:$pendingRemovalDid"] = "aclRemovePending:rotated"
        }
        val joinedJson =
            buildJsonObject {
                joinedMap.forEach { (k, v) -> put(k, v) }
            }.toString()
        val pendingJson =
            buildJsonObject {
                pendingMap.forEach { (k, v) -> put(k, v) }
            }.toString()
        return CircleOwnerStateDto(
            circleId = circleId,
            spaceUri = spaceUri,
            currentKeyVersion = keyVersion,
            joinedAtVersionJson = joinedJson,
            pendingOpsJson = pendingJson,
            updatedAt = Instant.now().toString(),
            recordCid = existing?.recordCid,
        )
    }

    private fun buildInnerBskyPost(
        text: String,
        createdAt: String,
        replyObj: JsonObject?,
    ): JsonObject =
        buildJsonObject {
            put("\$type", PUBLIC_POST)
            put("text", text)
            put("createdAt", createdAt)
            if (replyObj != null) {
                put("reply", replyObj)
            }
        }
}
