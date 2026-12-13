package blue.catbird.feature.circles.data

import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.CircleKeyWrapRequest
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.types.SpaceRef
import blue.catbird.petrel.core.types.TID
import blue.catbird.util.Tid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
    ) {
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
                val dryRunReason = dryRunWrapExclusionReason(accountDid, candidate.did, hasMailbox && hasDevice)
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
                    )
                }
                CircleKeyOperations.grantMembersOnAcl(session, spaceUri, eligibleMembers)
                val activated =
                    session
                        .post("$CIRCLE.activateCircle", buildJsonObject { put("space", spaceUri) }.toString())
                        .requireObject()
                CircleSummary(activated.requireField("circle"))
                    .info
                    .copy(description = description?.trim()?.takeIf { it.isNotEmpty() })
            }

        suspend fun listMembers(
            accountDid: String,
            circle: CircleInfo,
        ): List<CircleMemberProfile> =
            withContext(io) {
                val session = transport.bind(accountDid)
                val ownerDid = circle.ownerDid.ifBlank { SpaceRef.parse(circle.space).spaceDID }
                val aclDids = CircleKeyOperations.paginateMemberDids(session, circle.space)
                val allDids = (listOf(ownerDid) + aclDids).distinct()
                val resolvedByDid =
                    searchRepository
                        .getProfiles(allDids)
                        .getOrDefault(emptyList())
                        .associateBy { it.did }
                allDids.map { did ->
                    val p = resolvedByDid[did]
                    CircleMemberProfile(
                        did = did,
                        handle = p?.handle ?: did,
                        displayName = p?.displayName,
                        avatarUrl = p?.avatarUrl,
                        isOwner = MlsSdkManager.canonicalDidEquals(did, ownerDid),
                    )
                }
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
                val existingAcl = CircleKeyOperations.paginateMemberDids(session, circle.space)
                val combined = (existingAcl + additions).distinct()
                if (circle.encrypted) {
                    val circleId = CircleKeyOperations.resolveCircleId(session, circle)
                    CircleKeyOperations.rotateAndWrite(
                        session = session,
                        mls = mls,
                        accountDid = accountDid,
                        spaceUri = circle.space,
                        circleId = circleId,
                        rosterDids = combined,
                        reason = "memberAdded",
                        addedDids = additions,
                        pendingRemovalDid = null,
                    )
                }
                CircleKeyOperations.grantMembersOnAcl(session, circle.space, additions)
                circle.copy(memberCount = combined.size)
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
                val remaining =
                    CircleKeyOperations
                        .paginateMemberDids(session, circle.space)
                        .filterNot { MlsSdkManager.canonicalDidEquals(it, memberDid) }
                val circleId = if (circle.encrypted) CircleKeyOperations.resolveCircleId(session, circle) else ""
                if (circle.encrypted) {
                    CircleKeyOperations.rotateAndWrite(
                        session = session,
                        mls = mls,
                        accountDid = accountDid,
                        spaceUri = circle.space,
                        circleId = circleId,
                        rosterDids = remaining,
                        reason = "memberRemoved",
                        addedDids = emptyList(),
                        pendingRemovalDid = memberDid,
                    )
                }
                val removeBody =
                    buildJsonObject {
                        put("space", circle.space)
                        put("dids", buildJsonArray { add(JsonPrimitive(memberDid)) })
                    }.toString()
                session.post("com.atproto.memberspace.removeMembers", removeBody)
                if (circle.encrypted && circleId.isNotBlank()) {
                    runCatching { mls.clearCircleAclTombstone(circleId, memberDid) }
                }
                circle.copy(memberCount = remaining.size)
            }

        suspend fun publishPost(
            accountDid: String,
            circle: CircleInfo,
            text: String,
            replyParentUri: String? = null,
            replyParentCid: String? = null,
            replyRootUri: String? = null,
            replyRootCid: String? = null,
        ): String =
            withContext(io) {
                val trimmed = text.trim()
                require(trimmed.isNotEmpty()) { "Post text cannot be empty." }
                require(trimmed.length <= 1000) { "Circle posts support up to 1,000 characters." }
                val session = transport.bind(accountDid)
                val now = Instant.now()
                val rkey = Tid.next(now)
                val createdAt = now.toString()
                val replyObj = CircleRawSplice.buildReplyJson(replyParentUri, replyParentCid, replyRootUri, replyRootCid)
                val applyBody =
                    if (circle.encrypted) {
                        CircleKeyOperations.sealPostApplyBody(session, mls, accountDid, circle, rkey, trimmed, createdAt, replyObj)
                    } else {
                        CircleRawSplice.buildPlaintextApplyCreateBody(circle.space, accountDid, rkey, trimmed, createdAt, replyObj)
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
            session.applyWrites(deleteBody)
            Unit
        }

        private fun dryRunWrapExclusionReason(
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
