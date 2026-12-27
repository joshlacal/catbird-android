package blue.catbird.feature.circles.data

import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleKeyWrapRequest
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

    fun pendingRemovalDids(
        mls: MlsSdkManager,
        circleId: String,
    ): Set<String> = CircleRawSplice.parsePendingRemovalDids(mls.getCircleOwnerState(circleId))

    suspend fun writeVersion(
        session: CircleBoundSession,
        mls: MlsSdkManager,
        accountDid: String,
        spaceUri: String,
        circleId: String,
        version: ULong,
        rosterDids: List<String>,
        reason: String,
        createdAt: String,
        addedDids: List<String>,
        pendingRemovalDid: String?,
        approvedDids: Set<String>? = null,
    ) {
        val client = requireActiveClient(mls, accountDid)
        val existingState = mls.getCircleOwnerState(circleId)
        val tombstoned =
            CircleRawSplice.parsePendingRemovalDids(existingState) +
                listOfNotNull(pendingRemovalDid?.let { MlsSdkManager.stripDidFragment(it) })
        val filteredRecipients = filterCircleWrapRecipients(rosterDids, tombstoned, approvedDids)
        val filteredAdded = filterCircleWrapRecipients(addedDids, tombstoned, approvedDids)
        val key = client.circleKeyGenerate()
        try {
            val outcome =
                client.circleKeyWrap(
                    CircleKeyWrapRequest(
                        circleId = circleId,
                        keyVersion = version,
                        spaceUri = spaceUri,
                        reason = reason,
                        memberDids = filteredRecipients,
                        createdAt = createdAt,
                    ),
                    key,
                )
            val expectedRkey = version.toString().padStart(6, '0')
            check(outcome.rkey == expectedRkey) { "Unexpected Circle key rkey ${outcome.rkey}" }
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
            val updatedState =
                CircleRawSplice.buildOwnerStateUpdate(
                    circleId = circleId,
                    spaceUri = spaceUri,
                    keyVersion = version,
                    existing = existingState,
                    addedDids = filteredAdded,
                    pendingRemovalDid = pendingRemovalDid,
                    pendingRemovalRotated = true,
                )
            mls.mergeCircleOwnerState(updatedState)
        } finally {
            key.fill(0)
        }
    }

    suspend fun rotateAndWrite(
        session: CircleBoundSession,
        mls: MlsSdkManager,
        accountDid: String,
        spaceUri: String,
        circleId: String,
        rosterDids: List<String>,
        reason: String,
        addedDids: List<String>,
        pendingRemovalDid: String?,
        approvedDids: Set<String>? = null,
    ) {
        val remoteLatest = fetchLatestKeyVersion(session, spaceUri)
        val localLatest = mls.getCircleOwnerState(circleId)?.currentKeyVersion ?: 0uL
        val nextVersion = maxOf(localLatest, remoteLatest.coerceAtLeast(0L).toULong()) + 1uL
        writeVersion(
            session = session,
            mls = mls,
            accountDid = accountDid,
            spaceUri = spaceUri,
            circleId = circleId,
            version = nextVersion,
            rosterDids = rosterDids,
            reason = reason,
            createdAt = Instant.now().toString(),
            addedDids = addedDids,
            pendingRemovalDid = pendingRemovalDid,
            approvedDids = approvedDids,
        )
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

    private suspend fun fetchLatestKeyVersion(
        session: CircleBoundSession,
        spaceUri: String,
    ): Long {
        val page = session.request("$CIRCLE.getKeys", mapOf("space" to spaceUri)).requireObject()
        return page["latestKeyVersion"]?.number
            ?: page
                .requireField("keys")
                .array()
                .mapNotNull { it["keyVersion"]?.number }
                .maxOrNull()
            ?: 0L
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

/**
 * Persists an `__acl__:<memberDid>` pending-removal tombstone BEFORE any network call (M18).
 * Failures propagate so removal/rotation never proceeds without a durable marker.
 */
internal fun persistPendingRemovalTombstone(
    mls: MlsSdkManager,
    spaceUri: String,
    circleId: String,
    memberDid: String,
) {
    val existingState = mls.getCircleOwnerState(circleId)
    val baseVersion = existingState?.currentKeyVersion ?: 0uL
    val updatedState =
        CircleRawSplice.buildOwnerStateUpdate(
            circleId = circleId,
            spaceUri = spaceUri,
            keyVersion = baseVersion,
            existing = existingState,
            pendingRemovalDid = memberDid,
            pendingRemovalRotated = false,
        )
    mls.mergeCircleOwnerState(updatedState)
}
