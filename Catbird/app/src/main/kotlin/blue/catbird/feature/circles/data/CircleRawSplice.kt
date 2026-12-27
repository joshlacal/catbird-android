package blue.catbird.feature.circles.data

import blue.catbird.mls.CircleOwnerStateDto
import blue.catbird.mls.MlsSdkManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
        embedObj: JsonObject? = null,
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
                                buildInnerBskyPost(
                                    text = text,
                                    createdAt = createdAt,
                                    replyObj = replyObj,
                                    embedObj = embedObj,
                                ),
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
        mediaEntries: List<JsonObject> = emptyList(),
    ): String =
        buildJsonObject {
            put("post", buildInnerBskyPost(text = text, createdAt = createdAt, replyObj = replyObj))
            put("media", buildJsonArray { mediaEntries.forEach { add(it) } })
            put("created_at", createdAt)
        }.toString()

    fun verifySealedPostEnvelope(
        recordJson: String,
        expectedCreatedAt: String,
        expectedVersion: ULong,
        expectedAttachmentCount: Int = 0,
    ) {
        val parsed = json.parseToJsonElement(recordJson) as? JsonObject ?: error("Malformed sealed Circle post.")
        val typeOk = (parsed["\$type"] as? JsonPrimitive)?.content == ENCRYPTED_POST
        val createdOk = (parsed["createdAt"] as? JsonPrimitive)?.content == expectedCreatedAt
        val versionOk = (parsed["keyVersion"] as? JsonPrimitive)?.longOrNull?.toULong() == expectedVersion
        val keysOk = ALLOWED_ENVELOPE_KEYS.containsAll(parsed.keys)
        val attachmentCount = (parsed["attachments"] as? JsonArray)?.size ?: 0
        val attachmentsOk = attachmentCount == expectedAttachmentCount
        check(typeOk && createdOk && versionOk && keysOk && attachmentsOk) {
            "Sealed Circle post envelope failed safety verification."
        }
    }

    fun parsePendingRemovalDids(existing: CircleOwnerStateDto?): Set<String> {
        val pendingObj =
            existing
                ?.pendingOpsJson
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                ?: return emptySet()
        return pendingObj.keys
            .filter { it.startsWith(ACL_TOMBSTONE_PREFIX) }
            .map { MlsSdkManager.stripDidFragment(it.removePrefix(ACL_TOMBSTONE_PREFIX)) }
            .filter { it.isNotBlank() }
            .toSet()
    }

    fun buildOwnerStateUpdate(
        circleId: String,
        spaceUri: String,
        keyVersion: ULong,
        existing: CircleOwnerStateDto?,
        addedDids: List<String> = emptyList(),
        pendingRemovalDid: String? = null,
        pendingRemovalRotated: Boolean = true,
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
            val canonicalRemoval = MlsSdkManager.stripDidFragment(pendingRemovalDid)
            joinedMap.keys.removeAll { MlsSdkManager.canonicalDidEquals(it, canonicalRemoval) }
            pendingMap["$ACL_TOMBSTONE_PREFIX$canonicalRemoval"] =
                if (pendingRemovalRotated) "aclRemovePending:rotated" else "aclRemovePending"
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
            currentKeyVersion = maxOf(existing?.currentKeyVersion ?: 0uL, keyVersion),
            joinedAtVersionJson = joinedJson,
            pendingOpsJson = pendingJson,
            updatedAt = Instant.now().toString(),
            recordCid = existing?.recordCid,
        )
    }

    private const val ACL_TOMBSTONE_PREFIX = "__acl__:"

    private fun buildInnerBskyPost(
        text: String,
        createdAt: String,
        replyObj: JsonObject?,
        embedObj: JsonObject? = null,
    ): JsonObject =
        buildJsonObject {
            put("\$type", PUBLIC_POST)
            put("text", text)
            put("createdAt", createdAt)
            if (replyObj != null) {
                put("reply", replyObj)
            }
            if (embedObj != null) {
                put("embed", embedObj)
            }
        }
}

internal fun buildEncryptedMediaEntry(
    cid: String,
    key: ByteArray,
    iv: ByteArray,
    sha256: String,
    mimeType: String,
    alt: String?,
    width: Int?,
    height: Int?,
): JsonObject =
    buildJsonObject {
        put("cid", cid)
        put("key", buildJsonArray { key.forEach { b -> add(JsonPrimitive(b.toInt() and 0xFF)) } })
        put("iv", buildJsonArray { iv.forEach { b -> add(JsonPrimitive(b.toInt() and 0xFF)) } })
        put("sha256", sha256)
        put("mime_type", mimeType)
        if (!alt.isNullOrBlank()) put("alt", alt)
        if (width != null && width > 0) put("width", width)
        if (height != null && height > 0) put("height", height)
    }

internal fun buildPlaintextImageEmbed(images: List<Triple<JsonObject, PreparedCircleImage, String>>): JsonObject? {
    if (images.isEmpty()) return null
    return buildJsonObject {
        put("\$type", "app.bsky.embed.images")
        put(
            "images",
            buildJsonArray {
                images.forEach { (blobObj, image, _) ->
                    add(
                        buildJsonObject {
                            put("alt", image.altText.orEmpty())
                            put("image", blobObj)
                            if (image.width > 0 && image.height > 0) {
                                put(
                                    "aspectRatio",
                                    buildJsonObject {
                                        put("width", image.width)
                                        put("height", image.height)
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
    }
}
