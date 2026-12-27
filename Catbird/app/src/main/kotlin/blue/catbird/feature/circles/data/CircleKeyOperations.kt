package blue.catbird.feature.circles.data

import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleKeyWrapRequest
import blue.catbird.mls.CircleKeyWrapResult
import blue.catbird.mls.CirclePostSealRequest
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.types.SpaceRef
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

internal object CircleKeyOperations {
    fun requireActiveClient(
        mls: MlsSdkManager,
        accountDid: String,
    ): CatbirdMlsClient =
        mls.activeCircleClient(accountDid)
            ?: throw IllegalStateException(
                "Enable Encrypted Chat & Backup first so this device can encrypt and verify Circle keys.",
            )

    suspend fun writeNewKeyVersion(
        session: CircleBoundSession,
        client: CatbirdMlsClient,
        accountDid: String,
        spaceUri: String,
        circleId: String,
        serverMemberDids: List<String>,
        serverHighestKeyVersion: ULong,
        reason: String,
        createdAt: String = Instant.now().toString(),
    ): CircleKeyWrapResult {
        val key = client.circleKeyGenerate()
        try {
            val outcome =
                client.circleKeyWrap(
                    CircleKeyWrapRequest(
                        circleId = circleId,
                        keyVersion = null,
                        spaceUri = spaceUri,
                        reason = reason,
                        serverMemberDids = serverMemberDids,
                        serverHighestKeyVersion = serverHighestKeyVersion,
                        createdAt = createdAt,
                    ),
                    key,
                )
            val expectedRkey = outcome.keyVersion.toString().padStart(6, '0')
            check(outcome.createsVersion && outcome.rkey == expectedRkey) {
                "Unexpected Circle key version ${outcome.keyVersion} / rkey ${outcome.rkey}"
            }
            session
                .post(
                    "com.atproto.space.putRecord",
                    CircleRawSplice.buildRawPutRecordBody(
                        space = spaceUri,
                        repo = accountDid,
                        collection = CIRCLE_KEY,
                        rkey = outcome.rkey,
                        rawRecordJson = outcome.recordJson,
                    ),
                ).requireObject()
            val stored =
                checkNotNull(readKeyRecord(session, spaceUri, accountDid, outcome.keyVersion)) {
                    "The Circle key record was not stored on the server."
                }
            client.recordCircleKeyVersion(circleId, stored)
            return outcome
        } finally {
            key.fill(0)
        }
    }

    suspend fun rewrapKeyVersion(
        session: CircleBoundSession,
        client: CatbirdMlsClient,
        accountDid: String,
        ownerDid: String,
        spaceUri: String,
        circleId: String,
        keyVersion: ULong,
        serverMemberDids: List<String>,
        serverHighestKeyVersion: ULong,
        reason: String,
        createdAt: String = Instant.now().toString(),
    ): CircleKeyWrapResult {
        val canonicalOwner = MlsSdkManager.stripDidFragment(ownerDid)
        val existingJson =
            checkNotNull(readKeyRecord(session, spaceUri, canonicalOwner, keyVersion)) {
                "Circle key version $keyVersion was not found on the server."
            }
        val opened =
            client.circleKeyOpen(existingJson, spaceUri, canonicalOwner)
                ?: error("This device does not have Circle key version $keyVersion yet.")
        try {
            check(opened.keyVersion == keyVersion && opened.circleId == circleId && opened.circleKey.size == 32) {
                "Circle encryption key version $keyVersion failed integrity verification."
            }
            val outcome =
                client.circleKeyWrap(
                    CircleKeyWrapRequest(
                        circleId = circleId,
                        keyVersion = keyVersion,
                        spaceUri = spaceUri,
                        reason = reason,
                        serverMemberDids = serverMemberDids,
                        serverHighestKeyVersion = serverHighestKeyVersion,
                        createdAt = createdAt,
                    ),
                    opened.circleKey,
                )
            val expectedRkey = keyVersion.toString().padStart(6, '0')
            check(!outcome.createsVersion && outcome.keyVersion == keyVersion && outcome.rkey == expectedRkey) {
                "Unexpected re-wrapped Circle key version ${outcome.keyVersion} / rkey ${outcome.rkey}"
            }
            session
                .post(
                    "com.atproto.space.putRecord",
                    CircleRawSplice.buildRawPutRecordBody(
                        space = spaceUri,
                        repo = accountDid,
                        collection = CIRCLE_KEY,
                        rkey = outcome.rkey,
                        rawRecordJson = outcome.recordJson,
                    ),
                ).requireObject()
            return outcome
        } finally {
            opened.circleKey.fill(0)
        }
    }

    suspend fun readKeyRecord(
        session: CircleBoundSession,
        spaceUri: String,
        ownerDid: String,
        version: ULong,
    ): String? {
        val params =
            mapOf(
                "space" to spaceUri,
                "repo" to ownerDid,
                "collection" to CIRCLE_KEY,
                "rkey" to version.toString().padStart(6, '0'),
            )
        val result = session.request("com.atproto.space.getRecord", params)
        val absent = result.status == 404 || (result.status == 400 && result.errorName() == "RecordNotFound")
        return if (absent) null else result.requireObject().requireField("value").raw()
    }

    suspend fun sealPostApplyBody(
        session: CircleBoundSession,
        mls: MlsSdkManager,
        accountDid: String,
        circle: CircleInfo,
        rkey: String,
        text: String,
        createdAt: String,
        replyObj: JsonObject?,
        mediaEntries: List<JsonObject> = emptyList(),
        attachmentsJson: List<String> = emptyList(),
    ): String {
        val client = requireActiveClient(mls, accountDid)
        val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
        val circleId = resolveCircleId(session, circle)
        val (version, circleKey) = openLatestPostingKey(session, client, circle.space, ownerDid, circleId)
        try {
            val postUri = "at://${MlsSdkManager.stripDidFragment(accountDid)}/$ENCRYPTED_POST/$rkey"
            val payloadJson = CircleRawSplice.buildSealedPostPayloadJson(text, createdAt, replyObj, mediaEntries)
            val sealedJson =
                client.circlePostSeal(
                    CirclePostSealRequest(
                        circleId = circleId,
                        keyVersion = version,
                        circleKey = circleKey,
                        postUri = postUri,
                        authorDid = MlsSdkManager.stripDidFragment(accountDid),
                        createdAt = createdAt,
                        payloadJson = payloadJson,
                        replyJson = replyObj?.toString(),
                        attachmentsJson = attachmentsJson,
                    ),
                )
            CircleRawSplice.verifySealedPostEnvelope(
                recordJson = sealedJson,
                expectedCreatedAt = createdAt,
                expectedVersion = version,
                expectedAttachmentCount = attachmentsJson.size,
            )
            return CircleRawSplice.buildRawApplyCreateBody(
                space = circle.space,
                repo = accountDid,
                collection = ENCRYPTED_POST,
                rkey = rkey,
                rawRecordJson = sealedJson,
            )
        } finally {
            circleKey.fill(0)
        }
    }

    suspend fun resolveCircleId(
        session: CircleBoundSession,
        circle: CircleInfo,
    ): String {
        if (circle.circleId.isNotBlank()) return circle.circleId
        val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
        val meta =
            session
                .request(
                    "com.atproto.space.getRecord",
                    mapOf(
                        "space" to circle.space,
                        "repo" to ownerDid,
                        "collection" to CIRCLE_METADATA,
                        "rkey" to "self",
                    ),
                ).requireObject()
                .requireField("value")
        return checkNotNull(meta.requireField("circleId").string)
    }

    suspend fun paginateMemberDids(
        session: CircleBoundSession,
        spaceUri: String,
    ): List<String> {
        val dids = mutableListOf<String>()
        val seenCursors = HashSet<String>()
        var cursor: String? = null
        do {
            val params =
                buildMap {
                    put("space", spaceUri)
                    if (cursor != null) put("cursor", cursor!!)
                }
            val root = session.request("com.atproto.memberspace.listMembers", params).requireObject()
            root.requireField("members").array().forEach { entry ->
                entry["did"]?.string?.let(dids::add)
            }
            val next = root["cursor"]?.string?.takeIf { it.isNotBlank() }
            cursor = if (next != null && seenCursors.add(next)) next else null
        } while (cursor != null)
        return dids.distinct()
    }

    suspend fun grantMembersOnAcl(
        session: CircleBoundSession,
        spaceUri: String,
        memberDids: List<String>,
    ) {
        if (memberDids.isEmpty()) return
        val body =
            buildJsonObject {
                put("space", spaceUri)
                put(
                    "members",
                    buildJsonArray {
                        memberDids.forEach { did ->
                            add(
                                buildJsonObject {
                                    put("did", did)
                                    put("read", true)
                                    put("write", true)
                                },
                            )
                        }
                    },
                )
            }.toString()
        session.post("com.atproto.memberspace.putMembers", body).requireSuccess("Could not add members to Circle.")
    }

    suspend fun fetchLatestKeyVersion(
        session: CircleBoundSession,
        spaceUri: String,
    ): ULong {
        val page = session.request("$CIRCLE.getKeys", mapOf("space" to spaceUri)).requireObject()
        val raw =
            page["latestKeyVersion"]?.number
                ?: page
                    .requireField("keys")
                    .array()
                    .mapNotNull { it["keyVersion"]?.number }
                    .maxOrNull()
                ?: 0L
        return raw.coerceAtLeast(0L).toULong()
    }

    private suspend fun openLatestPostingKey(
        session: CircleBoundSession,
        client: CatbirdMlsClient,
        spaceUri: String,
        ownerDid: String,
        circleId: String,
    ): Pair<ULong, ByteArray> {
        val page = session.request("$CIRCLE.getKeys", mapOf("space" to spaceUri)).requireObject()
        val entries = page.requireField("keys").array()
        val newest =
            entries.maxByOrNull { it.requireField("keyVersion").number ?: 0L }
                ?: error("No encryption key is available for this Circle yet.")
        val version = checkNotNull(newest.requireField("keyVersion").number)
        val serverLatest = page["latestKeyVersion"]?.number ?: version
        check(version >= serverLatest && version > 0L) {
            "A newer Circle encryption key exists on the server; refresh access before posting."
        }
        val opened =
            client.circleKeyOpen(newest.requireField("record").raw(), spaceUri, ownerDid)
                ?: error("This device does not have the current Circle encryption key yet.")
        val valid = opened.keyVersion == version.toULong() && opened.circleId == circleId && opened.circleKey.size == 32
        if (!valid) {
            opened.circleKey.fill(0)
            error("Circle encryption key failed integrity verification.")
        }
        return opened.keyVersion to opened.circleKey
    }
}

/**
 * Excludes tombstoned accounts from every key-recipient list. When [approvedDids] is provided,
 * only accounts present in both [rosterDids] and [approvedDids] receive keys (H2).
 */
internal fun filterCircleWrapRecipients(
    rosterDids: List<String>,
    pendingRemovalDids: Set<String>,
    approvedDids: Set<String>? = null,
): List<String> {
    val canonicalPending = pendingRemovalDids.map { MlsSdkManager.stripDidFragment(it) }.toSet()
    val canonicalApproved = approvedDids?.map { MlsSdkManager.stripDidFragment(it) }?.toSet()
    return rosterDids
        .map { MlsSdkManager.stripDidFragment(it) }
        .filter { it.isNotBlank() && it !in canonicalPending && (canonicalApproved == null || it in canonicalApproved) }
        .distinct()
}
