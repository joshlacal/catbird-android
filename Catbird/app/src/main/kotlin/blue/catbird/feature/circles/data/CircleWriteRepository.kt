package blue.catbird.feature.circles.data

import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleApproval
import blue.catbird.mls.CircleFfiException
import blue.catbird.mls.CircleRosterConfirmRequest
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.cbor.CidV1
import blue.catbird.petrel.core.types.SpaceRef
import blue.catbird.petrel.core.types.TID
import blue.catbird.util.Tid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import kotlin.coroutines.CoroutineContext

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
        internal val caches = CircleEligibilityCaches(onClear = { runCatching { transport.clearPdsCache() } })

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
                            eligibilityStatus = CircleEligibilityStatus.Checking,
                        )
                    }
            }

        suspend fun checkPeerEligibility(
            accountDid: String,
            candidate: CircleMemberProfile,
            verifyKeyWrap: Boolean = false,
        ): CircleMemberProfile =
            withContext(io) {
                currentCoroutineContext().ensureActive()
                val canonicalAccount = MlsSdkManager.stripDidFragment(accountDid)
                val canonicalCandidate = MlsSdkManager.stripDidFragment(candidate.did)
                caches.ensureAccount(canonicalAccount)
                val pdsResult = resolvePdsEligibility(transport, caches, candidate.did, canonicalCandidate)
                if (pdsResult == null) {
                    return@withContext candidate.copy(
                        hasChatDevice = false,
                        hasLabyrinthKeys = false,
                        eligibilityNote = "Could not verify encrypted keys on their server.",
                        eligibilityStatus = CircleEligibilityStatus.Ineligible,
                    )
                }
                val baseNote = pdsEligibilityNote(pdsResult.hasDevice, pdsResult.hasMailbox)
                val finalNote =
                    if (baseNote != null || !verifyKeyWrap) {
                        baseNote
                    } else {
                        val wrapReason =
                            caches.coalesceWrapCheck(canonicalAccount to canonicalCandidate) {
                                currentCoroutineContext().ensureActive()
                                CircleWriteMediaHelper.recipientCheckReason(mls, accountDid, candidate.did, hasRecords = true)
                            }
                        wrapReason?.let { "Encrypted key check: $it" }
                    }
                candidate.copy(
                    hasChatDevice = pdsResult.hasDevice,
                    hasLabyrinthKeys = pdsResult.hasMailbox,
                    eligibilityNote = finalNote,
                    eligibilityStatus =
                        when {
                            finalNote != null || !pdsResult.hasDevice || !pdsResult.hasMailbox ->
                                CircleEligibilityStatus.Ineligible
                            verifyKeyWrap -> CircleEligibilityStatus.Verified
                            else -> CircleEligibilityStatus.Preliminary
                        },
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
                val eligibleMembers = canonicalDids(memberDids).filterNot { MlsSdkManager.canonicalDidEquals(it, accountDid) }
                if (encrypted) {
                    initializeEncryptedCircle(
                        session = session,
                        mls = mls,
                        rosterStore = rosterStore,
                        accountDid = accountDid,
                        spaceUri = spaceUri,
                        circleId = circleId,
                        eligibleMembers = eligibleMembers,
                        createdAt = createdAt,
                    )
                } else {
                    CircleKeyOperations.grantMembersOnAcl(session, spaceUri, eligibleMembers)
                }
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
                        val comparison =
                            runCatching {
                                compareRosterInternal(session, mls, rosterStore, accountDid, circle, aclDids)
                            }.getOrNull()
                        if (comparison != null && !comparison.needsConfirmation) comparison.unexpectedPdsDids.toSet() else emptySet()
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
                val aclDids = CircleKeyOperations.paginateMemberDids(session, circle.space)
                compareRosterInternal(session, mls, rosterStore, accountDid, circle, aclDids)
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
                val aclDids = canonicalDids(CircleKeyOperations.paginateMemberDids(session, circle.space))
                val highest = CircleKeyOperations.fetchLatestKeyVersion(session, circle.space)
                val approvedList = canonicalDids(approvedDids).filterNot { MlsSdkManager.canonicalDidEquals(it, ownerDid) }
                val approvedSet = approvedList.toSet()
                val rejected = aclDids.filterNot { it in approvedSet }
                val client = CircleKeyOperations.requireActiveClient(mls, accountDid)
                client.confirmCircleRoster(
                    CircleRosterConfirmRequest(
                        circleId = circleId,
                        spaceUri = circle.space,
                        approvedDids = approvedList,
                        rejectedDids = rejected,
                        serverMemberDids = aclDids,
                        newMembersSeeHistory = true,
                        serverHighestKeyVersion = highest,
                    ),
                )
                rosterStore.recordConfirmed(accountDid, ownerDid, circleId, approvedList)
                compareRosterInternal(session, mls, rosterStore, accountDid, circle.copy(circleId = circleId), aclDids)
            }

        suspend fun inviteMembers(
            accountDid: String,
            circle: CircleInfo,
            newMemberDids: List<String>,
        ): CircleInfo =
            withContext(io) {
                val additions = canonicalDids(newMemberDids).filterNot { MlsSdkManager.canonicalDidEquals(it, accountDid) }
                if (additions.isEmpty()) return@withContext circle
                val session = transport.bind(accountDid)
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                val resolvedCircle = resolveEncryptedCircleId(session, circle)
                pinStore.checkAndPin(accountDid, resolvedCircle)
                val existingAcl = canonicalDids(CircleKeyOperations.paginateMemberDids(session, resolvedCircle.space))
                val combined = (existingAcl + additions).distinct()
                if (resolvedCircle.encrypted) {
                    return@withContext inviteEncryptedMembers(
                        session = session,
                        mls = mls,
                        rosterStore = rosterStore,
                        accountDid = accountDid,
                        ownerDid = ownerDid,
                        circle = resolvedCircle,
                        existingAcl = existingAcl,
                        additions = additions,
                        combined = combined,
                    )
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
                val canonicalMember = MlsSdkManager.stripDidFragment(memberDid)
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                require(!MlsSdkManager.canonicalDidEquals(canonicalMember, ownerDid)) { "The Circle owner cannot be removed." }
                val session = transport.bind(accountDid)
                val resolvedCircle = resolveEncryptedCircleId(session, circle)
                pinStore.checkAndPin(accountDid, resolvedCircle)
                val circleId = resolvedCircle.circleId
                val client = if (resolvedCircle.encrypted) CircleKeyOperations.requireActiveClient(mls, accountDid) else null
                // M18 + H2: persist removal in encrypted OwnerMailbox BEFORE any network call.
                val rosterAfterRemove = client?.removeCircleMember(circleId, canonicalMember)
                if (resolvedCircle.encrypted) {
                    rosterStore.recordRemoval(accountDid, ownerDid, circleId, canonicalMember)
                }
                val aclDids = canonicalDids(CircleKeyOperations.paginateMemberDids(session, resolvedCircle.space))
                val remaining = aclDids.filterNot { MlsSdkManager.canonicalDidEquals(it, canonicalMember) }
                if (client != null) {
                    val highest = CircleKeyOperations.fetchLatestKeyVersion(session, resolvedCircle.space)
                    CircleKeyOperations.writeNewKeyVersion(
                        session = session,
                        client = client,
                        accountDid = accountDid,
                        spaceUri = resolvedCircle.space,
                        circleId = circleId,
                        serverMemberDids = remaining,
                        serverHighestKeyVersion = highest,
                        reason = "memberRemoved",
                    )
                }
                val removeBody =
                    buildJsonObject {
                        put("space", resolvedCircle.space)
                        put("dids", buildJsonArray { add(JsonPrimitive(canonicalMember)) })
                    }.toString()
                session
                    .post("com.atproto.memberspace.removeMembers", removeBody)
                    .requireSuccess("Could not remove member from Circle.")
                if (client != null && rosterAfterRemove != null) {
                    val entry =
                        rosterAfterRemove.members.firstOrNull {
                            MlsSdkManager.canonicalDidEquals(it.did, canonicalMember)
                        }
                    if (entry != null) {
                        runCatching { client.settleCircleMember(circleId, MlsSdkManager.stripDidFragment(entry.did), entry.seq) }
                            .onFailure { Timber.w(it, "Could not settle Circle member removal after confirmed 2xx") }
                    }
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
                val resolvedCircle = resolveEncryptedCircleId(session, circle)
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

private fun canonicalDids(dids: List<String>): List<String> =
    dids.map { MlsSdkManager.stripDidFragment(it) }.filter { it.isNotBlank() }.distinct()

internal data class PeerPdsEligibility(
    val hasMailbox: Boolean,
    val hasDevice: Boolean,
)

internal class CircleEligibilityCaches(
    nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val onClear: () -> Unit = {},
) {
    private val accountLock = Any()
    private var lastAccountDid: String? = null
    private val wrapInFlightLock = Any()
    private val wrapInFlight = HashMap<Pair<String, String>, Deferred<String?>>()
    val pdsEligibility =
        CoalescingLruTtlCache<String, PeerPdsEligibility>(
            maxEntries = ELIGIBILITY_CACHE_MAX_ENTRIES,
            ttlMs = ELIGIBILITY_CACHE_TTL_MS,
            clockMs = nowMs,
        )

    suspend fun coalesceWrapCheck(
        key: Pair<String, String>,
        fetch: suspend () -> String?,
    ): String? {
        val dispatcherContext = currentCoroutineContext().minusKey(Job)
        val deferred =
            synchronized(wrapInFlightLock) {
                wrapInFlight[key] ?: createWrapInFlightLocked(key, dispatcherContext, fetch)
            }
        return deferred.await()
    }

    private fun createWrapInFlightLocked(
        key: Pair<String, String>,
        dispatcherContext: CoroutineContext,
        fetch: suspend () -> String?,
    ): Deferred<String?> {
        lateinit var created: Deferred<String?>
        created =
            CoroutineScope(SupervisorJob() + dispatcherContext).async(start = CoroutineStart.LAZY) {
                try {
                    fetch()
                } finally {
                    synchronized(wrapInFlightLock) {
                        if (wrapInFlight[key] === created) {
                            wrapInFlight.remove(key)
                        }
                    }
                }
            }
        wrapInFlight[key] = created
        return created
    }

    fun ensureAccount(canonicalAccountDid: String) {
        val switched =
            synchronized(accountLock) {
                val changed = lastAccountDid != null && lastAccountDid != canonicalAccountDid
                lastAccountDid = canonicalAccountDid
                changed
            }
        if (switched) clear()
    }

    fun clear() {
        pdsEligibility.clear()
        synchronized(wrapInFlightLock) {
            wrapInFlight.clear()
        }
        onClear()
    }

    private companion object {
        const val ELIGIBILITY_CACHE_MAX_ENTRIES = 256
        const val ELIGIBILITY_CACHE_TTL_MS = 3L * 60_000L
    }
}

private class PdsUnavailableException : Exception()

private suspend fun resolvePdsEligibility(
    transport: CircleReadTransport,
    caches: CircleEligibilityCaches,
    candidateDid: String,
    canonicalCandidate: String,
): PeerPdsEligibility? =
    try {
        caches.pdsEligibility.getOrFetch(canonicalCandidate) {
            val pds =
                runCatching { transport.authorPds(candidateDid) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                    ?: throw PdsUnavailableException()
            coroutineScope {
                val mailboxDeferred =
                    async {
                        runCatching { transport.mailboxRecord(candidateDid, pds, "self") != null }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrDefault(false)
                    }
                val deviceDeferred =
                    async {
                        runCatching {
                            transport.hasPublishedCollectionRecords(candidateDid, pds, "blue.catbird.chat.device")
                        }.onFailure { if (it is CancellationException) throw it }
                            .getOrDefault(false)
                    }
                PeerPdsEligibility(
                    hasMailbox = mailboxDeferred.await(),
                    hasDevice = deviceDeferred.await(),
                )
            }
        }
    } catch (_: PdsUnavailableException) {
        null
    }

private fun pdsEligibilityNote(
    hasDevice: Boolean,
    hasMailbox: Boolean,
): String? =
    when {
        !hasDevice && !hasMailbox -> "Encrypted chat & backup not enabled yet."
        !hasDevice -> "No active encrypted chat device published."
        !hasMailbox -> "Encrypted backup keys not set up yet."
        else -> null
    }

private fun collectRewrapVersions(
    approvals: List<CircleApproval>,
    createdVersion: ULong?,
    effectiveHighest: ULong,
): List<ULong> =
    approvals
        .flatMap { approval ->
            val maxExisting =
                minOf(
                    effectiveHighest,
                    if (approval.needsNewKeyVersion) {
                        if (approval.keyVersion > 0uL) approval.keyVersion - 1uL else 0uL
                    } else {
                        approval.keyVersion
                    },
                )
            if (approval.historyFrom >= 1uL && approval.historyFrom <= maxExisting) {
                (approval.historyFrom..maxExisting).filter { it != createdVersion }
            } else {
                emptyList()
            }
        }.distinct()
        .sorted()

private suspend fun inviteEncryptedMembers(
    session: CircleBoundSession,
    mls: MlsSdkManager,
    rosterStore: CircleApprovedRosterStore,
    accountDid: String,
    ownerDid: String,
    circle: CircleInfo,
    existingAcl: List<String>,
    additions: List<String>,
    combined: List<String>,
): CircleInfo {
    val client = CircleKeyOperations.requireActiveClient(mls, accountDid)
    val highest = CircleKeyOperations.fetchLatestKeyVersion(session, circle.space)
    val current =
        readVerifiedRoster(client, circle.circleId, existingAcl, highest)
            ?: error("Confirm this Circle's member list on this device before inviting new members.")
    check(current.unrecordedKeyVersion == null) {
        "Another device changed this Circle's key without a record. Review the member list before inviting."
    }
    // Preflight all additions before mutating OwnerMailbox so a failing recipient leaves roster untouched.
    for (did in additions) {
        val check = client.checkCircleKeyRecipient(did)
        check(check.canReceiveKey) { check.reason ?: "This account can't receive encrypted Circle posts yet." }
    }
    val approvedMap = additions.map { did -> did to client.approveCircleMember(circle.circleId, did, false) }
    val needsNewKey = current.needsNewKeyVersion || approvedMap.any { it.second.needsNewKeyVersion }
    var effectiveHighest = highest
    var createdVersion: ULong? = null
    if (needsNewKey) {
        val created =
            CircleKeyOperations.writeNewKeyVersion(
                session = session,
                client = client,
                accountDid = accountDid,
                spaceUri = circle.space,
                circleId = circle.circleId,
                serverMemberDids = combined,
                serverHighestKeyVersion = highest,
                reason = "memberAdded",
            )
        createdVersion = created.keyVersion
        effectiveHighest = maxOf(effectiveHighest, created.keyVersion)
    }
    for (version in collectRewrapVersions(approvedMap.map { it.second }, createdVersion, effectiveHighest)) {
        CircleKeyOperations.rewrapKeyVersion(
            session = session,
            client = client,
            accountDid = accountDid,
            ownerDid = ownerDid,
            spaceUri = circle.space,
            circleId = circle.circleId,
            keyVersion = version,
            serverMemberDids = combined,
            serverHighestKeyVersion = effectiveHighest,
            reason = "memberAdded",
        )
    }
    CircleKeyOperations.grantMembersOnAcl(session, circle.space, additions)
    approvedMap.forEach { (did, approval) -> client.settleCircleMember(circle.circleId, did, approval.seq) }
    rosterStore.recordAdditions(accountDid, ownerDid, circle.circleId, additions)
    val approvedDids = current.members.filter { it.approved }.map { MlsSdkManager.stripDidFragment(it.did) }
    return circle.copy(memberCount = (approvedDids + additions).distinct().size)
}

private suspend fun initializeEncryptedCircle(
    session: CircleBoundSession,
    mls: MlsSdkManager,
    rosterStore: CircleApprovedRosterStore,
    accountDid: String,
    spaceUri: String,
    circleId: String,
    eligibleMembers: List<String>,
    createdAt: String,
) {
    val client = CircleKeyOperations.requireActiveClient(mls, accountDid)
    client.confirmCircleRoster(
        CircleRosterConfirmRequest(
            circleId = circleId,
            spaceUri = spaceUri,
            approvedDids = eligibleMembers,
            rejectedDids = emptyList(),
            serverMemberDids = emptyList(),
            newMembersSeeHistory = true,
            serverHighestKeyVersion = 0uL,
        ),
    )
    rosterStore.recordConfirmed(accountDid, accountDid, circleId, eligibleMembers)
    CircleKeyOperations.writeNewKeyVersion(
        session = session,
        client = client,
        accountDid = accountDid,
        spaceUri = spaceUri,
        circleId = circleId,
        serverMemberDids = eligibleMembers,
        serverHighestKeyVersion = 0uL,
        reason = "created",
        createdAt = createdAt,
    )
    CircleKeyOperations.grantMembersOnAcl(session, spaceUri, eligibleMembers)
    settleApprovedMembers(client, circleId, eligibleMembers, 1uL)
}

private suspend fun resolveEncryptedCircleId(
    session: CircleBoundSession,
    circle: CircleInfo,
): CircleInfo =
    if (circle.encrypted && circle.circleId.isBlank()) {
        circle.copy(circleId = CircleKeyOperations.resolveCircleId(session, circle))
    } else {
        circle
    }

private suspend fun compareRosterInternal(
    session: CircleBoundSession,
    mls: MlsSdkManager,
    rosterStore: CircleApprovedRosterStore,
    accountDid: String,
    circle: CircleInfo,
    aclDids: List<String>,
): CircleRosterComparison {
    val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
    val circleId = CircleKeyOperations.resolveCircleId(session, circle)
    val canonicalAcl = canonicalDids(aclDids)
    val client = mls.activeCircleClient(accountDid)
    return if (client != null) {
        val highest = CircleKeyOperations.fetchLatestKeyVersion(session, circle.space)
        try {
            val roster = client.circleRoster(circleId, canonicalAcl, highest)
            if (roster.needsConfirmation != null) {
                CircleRosterComparison(emptyList(), canonicalAcl, emptyList(), needsConfirmation = true)
            } else {
                val approvedCanonical =
                    roster.members
                        .filter { it.approved }
                        .map { MlsSdkManager.stripDidFragment(it.did) }
                        .toSet()
                val unapproved = roster.unapproved.map { it.did }
                val unapprovedCanonical = unapproved.map { MlsSdkManager.stripDidFragment(it) }.toSet()
                val wrapDids = canonicalAcl.filter { it in approvedCanonical && it !in unapprovedCanonical }
                CircleRosterComparison(wrapDids, unapproved, roster.missing, needsConfirmation = false)
            }
        } catch (_: CircleFfiException.NeedsConfirmation) {
            CircleRosterComparison(emptyList(), canonicalAcl, emptyList(), needsConfirmation = true)
        }
    } else {
        rosterStore.compareWithPds(accountDid, ownerDid, circleId, canonicalAcl, emptySet())
    }
}

private fun readVerifiedRoster(
    client: CatbirdMlsClient,
    circleId: String,
    serverDids: List<String>,
    highestVersion: ULong,
): blue.catbird.mls.CircleRoster? =
    try {
        client.circleRoster(circleId, serverDids, highestVersion).takeIf { it.needsConfirmation == null }
    } catch (_: CircleFfiException.NeedsConfirmation) {
        null
    }

private fun settleApprovedMembers(
    client: CatbirdMlsClient,
    circleId: String,
    memberDids: List<String>,
    highestVersion: ULong,
) {
    val canonical = canonicalDids(memberDids)
    if (canonical.isEmpty()) return
    runCatching {
        val roster = client.circleRoster(circleId, canonical, highestVersion)
        val targets = canonical.toSet()
        roster.members
            .filter { it.approved && !it.settled && MlsSdkManager.stripDidFragment(it.did) in targets }
            .forEach { client.settleCircleMember(circleId, MlsSdkManager.stripDidFragment(it.did), it.seq) }
    }.onFailure { Timber.w(it, "Could not settle initial Circle members") }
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
        try {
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
                }
            }
        } finally {
            attachments.forEach { it.jpegBytes.fill(0) }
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
        try {
            for (image in attachments) {
                val blobObj = uploadCheckedBlob(json, session, image.jpegBytes, CIRCLE_PLAINTEXT_IMAGE_MIME, expectedCid = null)
                val cid = checkNotNull((blobObj["ref"] as? JsonObject)?.get("\$link")?.let { (it as? JsonPrimitive)?.content })
                uploaded.add(Triple(blobObj, image, cid))
            }
        } finally {
            attachments.forEach { it.jpegBytes.fill(0) }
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

    fun recipientCheckReason(
        mls: MlsSdkManager,
        accountDid: String,
        candidateDid: String,
        hasRecords: Boolean,
    ): String? {
        val client = if (hasRecords) mls.activeCircleClient(accountDid) else null
        return if (client == null) {
            null
        } else {
            runCatching {
                val check = client.checkCircleKeyRecipient(MlsSdkManager.stripDidFragment(candidateDid))
                if (check.canReceiveKey) null else check.reason ?: "Key verification unavailable"
            }.getOrElse { err ->
                err.message ?: "Key verification unavailable"
            }
        }
    }
}
