package blue.catbird.feature.circles.data

import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.CircleKeyWrapRequest
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.cbor.CidV1
import blue.catbird.petrel.core.types.SpaceRef
import blue.catbird.petrel.core.types.TID
import blue.catbird.util.Tid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.security.MessageDigest
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CircleWriteRepository
    @Inject
    internal constructor(
        private val transport: CircleReadTransport,
        private val mls: MlsSdkManager,
        private val searchRepository: SearchRepository,
        @param:IoDispatcher private val io: CoroutineDispatcher,
        private val pinStore: CirclePinStore,
        private val rosterStore: CircleApprovedRosterStore,
        private val mediaPrep: CircleMediaPrep?,
    ) {
        internal constructor(
            transport: CircleReadTransport,
            mls: MlsSdkManager,
            searchRepository: SearchRepository,
            io: CoroutineDispatcher,
        ) : this(
            transport = transport,
            mls = mls,
            searchRepository = searchRepository,
            io = io,
            pinStore = CirclePinStore(InMemoryCirclePinBacking()),
            rosterStore = CircleApprovedRosterStore(InMemoryApprovedRosterBacking()),
            mediaPrep = null,
        )

        private val json = Json { ignoreUnknownKeys = true }

        suspend fun prepareAttachment(attachment: CirclePendingAttachment): PreparedCircleImage {
            val prep = checkNotNull(mediaPrep) { "Photo preparation is unavailable." }
            return prep.prepare(attachment)
        }

        suspend fun searchCandidates(
            accountDid: String,
            query: String,
            excludedDids: Set<String> = emptySet(),
        ): List<CircleMemberProfile> =
            withContext(io) {
                val trimmed = query.trim()
                if (trimmed.isEmpty()) return@withContext emptyList()
                val canonicalSelf = MlsSdkManager.stripDidFragment(accountDid)
                searchRepository
                    .searchActorsTypeahead(trimmed, limit = 15)
                    .getOrDefault(emptyList())
                    .filterNot { MlsSdkManager.canonicalDidEquals(it.did, canonicalSelf) || it.did in excludedDids }
                    .map { actor ->
                        CircleMemberProfile(
                            did = actor.did,
                            handle = actor.handle,
                            displayName = actor.displayName,
                            avatarUrl = actor.avatarUrl,
                        )
                    }
            }

        suspend fun checkPeerEligibility(
            accountDid: String,
            candidate: CircleMemberProfile,
        ): CircleMemberProfile =
            withContext(io) {
                val pds = runCatching { transport.authorPds(candidate.did) }.getOrNull()
                if (pds == null) {
                    return@withContext candidate.copy(
                        hasChatDevice = false,
                        hasLabyrinthKeys = false,
                        eligibilityNote = "Could not verify encrypted keys on their server.",
                    )
                }
                val hasMailbox = runCatching { transport.mailboxRecord(candidate.did, pds, "self") != null }.getOrDefault(false)
                val hasDevice =
                    runCatching {
                        transport.hasPublishedCollectionRecords(candidate.did, pds, "blue.catbird.chat.device")
                    }.getOrDefault(false)
                val dryRunReason = CircleWriteMediaHelper.dryRunWrapExclusionReason(mls, accountDid, candidate.did, hasMailbox && hasDevice)
                val note =
                    when {
                        !hasDevice && !hasMailbox -> "Encrypted chat & backup not enabled yet."
                        !hasDevice -> "No active encrypted chat device published."
                        !hasMailbox -> "Encrypted backup keys not set up yet."
                        dryRunReason != null -> "Encrypted key check: $dryRunReason"
                        else -> null
                    }
                candidate.copy(
                    hasChatDevice = hasDevice,
                    hasLabyrinthKeys = hasMailbox,
                    eligibilityNote = note,
                )
            }

        suspend fun createCircle(
            accountDid: String,
            name: String,
            description: String?,
            memberDids: List<String>,
            encrypted: Boolean = true,
        ): CircleInfo =
            withContext(io) {
                val trimmedName = name.trim()
                require(trimmedName.length in 1..64) { "Circle name must be between 1 and 64 characters." }
                val session = transport.bind(accountDid)
                val now = Instant.now()
                val skey = Tid.next(now)
                val circleId = Tid.next(now.plusMillis(1))
                val spaceType = if (encrypted) ENCRYPTED_SPACE else CIRCLE
                val created =
                    session
                        .post("com.atproto.space.createSpace", CircleRawSplice.buildCreateSpaceBody(spaceType, skey))
                        .requireObject()
                val spaceUri = checkNotNull(created.requireField("space").string)
                val createdAt = now.toString()
                session
                    .post(
                        "com.atproto.space.putRecord",
                        CircleRawSplice.buildPutMetadataBody(
                            space = spaceUri,
                            ownerDid = accountDid,
                            circleId = circleId,
                            name = trimmedName,
                            description = description,
                            createdAt = createdAt,
                            encrypted = encrypted,
                        ),
                    ).requireObject()
                val eligibleMembers = memberDids.distinct().filterNot { MlsSdkManager.canonicalDidEquals(it, accountDid) }
                if (encrypted) {
                    rosterStore.recordConfirmed(accountDid, accountDid, circleId, eligibleMembers)
                    CircleKeyOperations.writeVersion(
                        session = session,
                        mls = mls,
                        accountDid = accountDid,
                        spaceUri = spaceUri,
                        circleId = circleId,
                        version = 1uL,
                        rosterDids = eligibleMembers,
                        reason = "created",
                        createdAt = createdAt,
                        addedDids = eligibleMembers,
                        pendingRemovalDid = null,
                        approvedDids = eligibleMembers.toSet(),
                    )
                }
                CircleKeyOperations.grantMembersOnAcl(session, spaceUri, eligibleMembers)
                val activated =
                    session
                        .post("$CIRCLE.activateCircle", buildJsonObject { put("space", spaceUri) }.toString())
                        .requireObject()
                val info =
                    CircleSummary(activated.requireField("circle"))
                        .info
                        .copy(description = description?.trim()?.takeIf { it.isNotEmpty() })
                pinStore.checkAndPin(accountDid, info)
                info
            }

        suspend fun listMembers(
            accountDid: String,
            circle: CircleInfo,
        ): List<CircleMemberProfile> =
            withContext(io) {
                val session = transport.bind(accountDid)
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                val isOwner = MlsSdkManager.canonicalDidEquals(accountDid, ownerDid)
                val aclDids = CircleKeyOperations.paginateMemberDids(session, circle.space)
                val unexpected =
                    if (circle.encrypted && isOwner) {
                        val circleId = runCatching { CircleKeyOperations.resolveCircleId(session, circle) }.getOrNull()
                        if (circleId != null) {
                            val pending = runCatching { CircleKeyOperations.pendingRemovalDids(mls, circleId) }.getOrDefault(emptySet())
                            rosterStore
                                .compareWithPds(accountDid, ownerDid, circleId, aclDids, pending)
                                .let { if (!it.needsConfirmation) it.unexpectedPdsDids.toSet() else emptySet() }
                        } else {
                            emptySet()
                        }
                    } else {
                        emptySet()
                    }
                val allDids = (listOf(ownerDid) + aclDids).distinct()
                val resolvedByDid =
                    searchRepository
                        .getProfiles(allDids)
                        .getOrDefault(emptyList())
                        .associateBy { it.did }
                allDids.map { did ->
                    val p = resolvedByDid[did]
                    val canonical = MlsSdkManager.stripDidFragment(did)
                    CircleMemberProfile(
                        did = did,
                        handle = p?.handle ?: did,
                        displayName = p?.displayName,
                        avatarUrl = p?.avatarUrl,
                        isOwner = MlsSdkManager.canonicalDidEquals(did, ownerDid),
                        isUnapprovedOnDevice = canonical in unexpected,
                    )
                }
            }

        suspend fun compareRoster(
            accountDid: String,
            circle: CircleInfo,
        ): CircleRosterComparison? =
            withContext(io) {
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                if (!circle.encrypted || !MlsSdkManager.canonicalDidEquals(accountDid, ownerDid)) return@withContext null
                val session = transport.bind(accountDid)
                val circleId = CircleKeyOperations.resolveCircleId(session, circle)
                val aclDids = CircleKeyOperations.paginateMemberDids(session, circle.space)
                val pending = runCatching { CircleKeyOperations.pendingRemovalDids(mls, circleId) }.getOrDefault(emptySet())
                rosterStore.compareWithPds(accountDid, ownerDid, circleId, aclDids, pending)
            }

        suspend fun confirmApprovedRoster(
            accountDid: String,
            circle: CircleInfo,
            approvedDids: List<String>,
        ): CircleRosterComparison =
            withContext(io) {
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                require(MlsSdkManager.canonicalDidEquals(accountDid, ownerDid)) { "Only the Circle owner can confirm the member list." }
                val session = transport.bind(accountDid)
                val circleId = CircleKeyOperations.resolveCircleId(session, circle)
                rosterStore.recordConfirmed(accountDid, ownerDid, circleId, approvedDids)
                val aclDids = CircleKeyOperations.paginateMemberDids(session, circle.space)
                val pending = runCatching { CircleKeyOperations.pendingRemovalDids(mls, circleId) }.getOrDefault(emptySet())
                rosterStore.compareWithPds(accountDid, ownerDid, circleId, aclDids, pending)
            }

        suspend fun inviteMembers(
            accountDid: String,
            circle: CircleInfo,
            newMemberDids: List<String>,
        ): CircleInfo =
            withContext(io) {
                val additions = newMemberDids.distinct().filterNot { MlsSdkManager.canonicalDidEquals(it, accountDid) }
                if (additions.isEmpty()) return@withContext circle
                val session = transport.bind(accountDid)
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                val resolvedCircle =
                    if (circle.encrypted && circle.circleId.isBlank()) {
                        circle.copy(circleId = CircleKeyOperations.resolveCircleId(session, circle))
                    } else {
                        circle
                    }
                pinStore.checkAndPin(accountDid, resolvedCircle)
                val existingAcl = CircleKeyOperations.paginateMemberDids(session, resolvedCircle.space)
                val combined = (existingAcl + additions).distinct()
                if (resolvedCircle.encrypted) {
                    val circleId = resolvedCircle.circleId
                    val pendingRemovals = CircleKeyOperations.pendingRemovalDids(mls, circleId)
                    val comparison = rosterStore.compareWithPds(accountDid, ownerDid, circleId, existingAcl, pendingRemovals)
                    check(!comparison.needsConfirmation) {
                        "Confirm this Circle's member list on this device before inviting new members."
                    }
                    val approvedSet =
                        (comparison.wrapDids + additions)
                            .map { MlsSdkManager.stripDidFragment(it) }
                            .filterNot { it in pendingRemovals }
                            .toSet()
                    val safeAdditions =
                        additions.filterNot { MlsSdkManager.stripDidFragment(it) in pendingRemovals }
                    check(safeAdditions.isNotEmpty()) {
                        "Finish removing pending member(s) before inviting them again."
                    }
                    CircleKeyOperations.rotateAndWrite(
                        session = session,
                        mls = mls,
                        accountDid = accountDid,
                        spaceUri = resolvedCircle.space,
                        circleId = circleId,
                        rosterDids = combined,
                        reason = "memberAdded",
                        addedDids = safeAdditions,
                        pendingRemovalDid = null,
                        approvedDids = approvedSet,
                    )
                    CircleKeyOperations.grantMembersOnAcl(session, resolvedCircle.space, safeAdditions)
                    rosterStore.recordAdditions(accountDid, ownerDid, circleId, safeAdditions)
                    return@withContext resolvedCircle.copy(memberCount = approvedSet.size)
                }
                CircleKeyOperations.grantMembersOnAcl(session, resolvedCircle.space, additions)
                resolvedCircle.copy(memberCount = combined.size)
            }

        suspend fun removeMember(
            accountDid: String,
            circle: CircleInfo,
            memberDid: String,
        ): CircleInfo =
            withContext(io) {
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                require(!MlsSdkManager.canonicalDidEquals(memberDid, ownerDid)) { "The Circle owner cannot be removed." }
                val session = transport.bind(accountDid)
                val resolvedCircle =
                    if (circle.encrypted && circle.circleId.isBlank()) {
                        circle.copy(circleId = CircleKeyOperations.resolveCircleId(session, circle))
                    } else {
                        circle
                    }
                pinStore.checkAndPin(accountDid, resolvedCircle)
                val circleId = resolvedCircle.circleId
                if (resolvedCircle.encrypted) {
                    CircleKeyOperations.requireActiveClient(mls, accountDid)
                    // M18: persist pending-removal tombstone BEFORE any network call.
                    persistPendingRemovalTombstone(mls, resolvedCircle.space, circleId, memberDid)
                    rosterStore.recordRemoval(accountDid, ownerDid, circleId, memberDid)
                }
                val aclDids = CircleKeyOperations.paginateMemberDids(session, resolvedCircle.space)
                val remaining = aclDids.filterNot { MlsSdkManager.canonicalDidEquals(it, memberDid) }
                if (resolvedCircle.encrypted) {
                    val pendingRemovals =
                        CircleKeyOperations.pendingRemovalDids(mls, circleId) + MlsSdkManager.stripDidFragment(memberDid)
                    val comparison = rosterStore.compareWithPds(accountDid, ownerDid, circleId, remaining, pendingRemovals)
                    val approvedSet = if (comparison.needsConfirmation) null else comparison.wrapDids.toSet()
                    CircleKeyOperations.rotateAndWrite(
                        session = session,
                        mls = mls,
                        accountDid = accountDid,
                        spaceUri = resolvedCircle.space,
                        circleId = circleId,
                        rosterDids = remaining,
                        reason = "memberRemoved",
                        addedDids = emptyList(),
                        pendingRemovalDid = memberDid,
                        approvedDids = approvedSet,
                    )
                }
                val removeBody =
                    buildJsonObject {
                        put("space", resolvedCircle.space)
                        put("dids", buildJsonArray { add(JsonPrimitive(memberDid)) })
                    }.toString()
                session
                    .post("com.atproto.memberspace.removeMembers", removeBody)
                    .requireSuccess("Could not remove member from Circle.")
                if (resolvedCircle.encrypted && circleId.isNotBlank()) {
                    runCatching { mls.clearCircleAclTombstone(circleId, memberDid) }
                        .onFailure { Timber.w(it, "Could not clear Circle ACL removal tombstone after confirmed 2xx") }
                }
                resolvedCircle.copy(memberCount = remaining.size)
            }

        suspend fun publishPost(
            accountDid: String,
            circle: CircleInfo,
            text: String,
            replyParentUri: String? = null,
            replyParentCid: String? = null,
            replyRootUri: String? = null,
            replyRootCid: String? = null,
            attachments: List<PreparedCircleImage> = emptyList(),
        ): String =
            withContext(io) {
                val trimmed = text.trim()
                require(trimmed.isNotEmpty() || attachments.isNotEmpty()) { "Post text cannot be empty." }
                require(trimmed.length <= 1000) { "Circle posts support up to 1,000 characters." }
                require(attachments.size <= MAX_CIRCLE_ATTACHMENTS) {
                    "Circle posts support up to $MAX_CIRCLE_ATTACHMENTS photos."
                }
                val session = transport.bind(accountDid)
                val resolvedCircle =
                    if (circle.encrypted && circle.circleId.isBlank()) {
                        circle.copy(circleId = CircleKeyOperations.resolveCircleId(session, circle))
                    } else {
                        circle
                    }
                // M11: refuse posting if a known Circle changed Space or downgraded from encrypted.
                pinStore.checkAndPin(accountDid, resolvedCircle)
                val now = Instant.now()
                val rkey = Tid.next(now)
                val createdAt = now.toString()
                val replyObj = CircleRawSplice.buildReplyJson(replyParentUri, replyParentCid, replyRootUri, replyRootCid)
                val applyBody =
                    if (resolvedCircle.encrypted) {
                        val (mediaEntries, attachmentJsonList) =
                            CircleWriteMediaHelper.uploadEncryptedAttachments(json, session, attachments)
                        CircleKeyOperations.sealPostApplyBody(
                            session = session,
                            mls = mls,
                            accountDid = accountDid,
                            circle = resolvedCircle,
                            rkey = rkey,
                            text = trimmed,
                            createdAt = createdAt,
                            replyObj = replyObj,
                            mediaEntries = mediaEntries,
                            attachmentsJson = attachmentJsonList,
                        )
                    } else {
                        val embedObj = CircleWriteMediaHelper.uploadPlaintextImageEmbed(json, session, attachments)
                        CircleRawSplice.buildPlaintextApplyCreateBody(
                            space = resolvedCircle.space,
                            repo = accountDid,
                            rkey = rkey,
                            text = trimmed,
                            createdAt = createdAt,
                            replyObj = replyObj,
                            embedObj = embedObj,
                        )
                    }
                val applied = session.applyWrites(applyBody).requireObject()
                val row = applied.requireField("results").array().single()
                check(row["\$type"]?.string == "$SPACE_APPLY_WRITES#createResult")
                checkNotNull(row.requireField("uri").string)
            }

        suspend fun deletePost(
            accountDid: String,
            circle: CircleInfo,
            postUri: String,
        ) = withContext(io) {
            val session = transport.bind(accountDid)
            val rkey = postUri.substringAfterLast('/')
            check(TID.isValid(rkey)) { "Invalid Circle post URI." }
            val collection = if (circle.encrypted) ENCRYPTED_POST else PUBLIC_POST
            val deleteBody =
                buildJsonObject {
                    put("space", circle.space)
                    put("repo", accountDid)
                    put("validate", !circle.encrypted)
                    put(
                        "writes",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("\$type", "$SPACE_APPLY_WRITES#delete")
                                    put("collection", collection)
                                    put("rkey", rkey)
                                },
                            )
                        },
                    )
                }.toString()
            session.applyWrites(deleteBody).requireSuccess("Could not delete Circle post.")
            Unit
        }
    }

private object CircleWriteMediaHelper {
    suspend fun uploadEncryptedAttachments(
        json: Json,
        session: CircleBoundSession,
        attachments: List<PreparedCircleImage>,
    ): Pair<List<JsonObject>, List<String>> {
        if (attachments.isEmpty()) return emptyList<JsonObject>() to emptyList()
        val mediaEntries = ArrayList<JsonObject>(attachments.size)
        val attachmentJsonList = ArrayList<String>(attachments.size)
        for (image in attachments) {
            val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(image.jpegBytes)
            try {
                val sha256 = MLSBlobCrypto.bytesToHex(MessageDigest.getInstance("SHA-256").digest(ciphertext))
                val expectedCid = CidV1.forRaw(ciphertext).toString()
                val blobObj = uploadCheckedBlob(json, session, ciphertext, CIRCLE_CIPHERTEXT_IMAGE_MIME, expectedCid)
                val cid = checkNotNull((blobObj["ref"] as? JsonObject)?.get("\$link")?.let { (it as? JsonPrimitive)?.content })
                mediaEntries.add(
                    buildEncryptedMediaEntry(
                        cid = cid,
                        key = key,
                        iv = iv,
                        sha256 = sha256,
                        mimeType = CIRCLE_PLAINTEXT_IMAGE_MIME,
                        alt = image.altText,
                        width = image.width,
                        height = image.height,
                    ),
                )
                attachmentJsonList.add(blobObj.toString())
            } finally {
                key.fill(0)
                iv.fill(0)
                image.jpegBytes.fill(0)
            }
        }
        return mediaEntries to attachmentJsonList
    }

    suspend fun uploadPlaintextImageEmbed(
        json: Json,
        session: CircleBoundSession,
        attachments: List<PreparedCircleImage>,
    ): JsonObject? {
        if (attachments.isEmpty()) return null
        val uploaded = ArrayList<Triple<JsonObject, PreparedCircleImage, String>>(attachments.size)
        for (image in attachments) {
            try {
                val blobObj = uploadCheckedBlob(json, session, image.jpegBytes, CIRCLE_PLAINTEXT_IMAGE_MIME, expectedCid = null)
                val cid = checkNotNull((blobObj["ref"] as? JsonObject)?.get("\$link")?.let { (it as? JsonPrimitive)?.content })
                uploaded.add(Triple(blobObj, image, cid))
            } finally {
                image.jpegBytes.fill(0)
            }
        }
        return buildPlaintextImageEmbed(uploaded)
    }

    private suspend fun uploadCheckedBlob(
        json: Json,
        session: CircleBoundSession,
        bytes: ByteArray,
        mimeType: String,
        expectedCid: String?,
    ): JsonObject {
        val response = session.uploadBlob(bytes, mimeType).requireObject()
        val blobRaw = response.requireField("blob").raw()
        val blobObj = json.parseToJsonElement(blobRaw).jsonObject
        val refLink = (blobObj["ref"] as? JsonObject)?.get("\$link") as? JsonPrimitive
        val cid = refLink?.content
        check(!cid.isNullOrBlank()) { "Uploaded Circle photo is missing its blob reference." }
        if (expectedCid != null) {
            check(cid == expectedCid) { "Uploaded encrypted photo reference did not match ciphertext." }
        }
        val actualMime = (blobObj["mimeType"] as? JsonPrimitive)?.content
        check(actualMime == mimeType) { "Uploaded Circle photo had unexpected MIME type." }
        return blobObj
    }

    fun dryRunWrapExclusionReason(
        mls: MlsSdkManager,
        accountDid: String,
        candidateDid: String,
        hasRecords: Boolean,
    ): String? {
        val client = if (hasRecords) mls.activeCircleClient(accountDid) else null
        return if (client == null) {
            null
        } else {
            val key = client.circleKeyGenerate()
            try {
                runCatching {
                    val fakeId = Tid.next(Instant.now())
                    val spaceUri = "at:space/${MlsSdkManager.stripDidFragment(accountDid)}/$ENCRYPTED_SPACE/$fakeId"
                    val outcome =
                        client.circleKeyWrap(
                            CircleKeyWrapRequest(
                                circleId = fakeId,
                                keyVersion = 1uL,
                                spaceUri = spaceUri,
                                reason = "created",
                                memberDids = listOf(candidateDid),
                                createdAt = Instant.now().toString(),
                            ),
                            key,
                        )
                    outcome.excludedReasons.firstOrNull()?.takeIf { candidateDid in outcome.excludedDids }
                }.getOrElse { err ->
                    err.message ?: "Key verification unavailable"
                }
            } finally {
                key.fill(0)
            }
        }
    }
}
