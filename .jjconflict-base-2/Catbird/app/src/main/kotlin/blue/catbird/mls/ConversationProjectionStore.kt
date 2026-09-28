package blue.catbird.mls

import androidx.room.withTransaction
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationAliasEntity
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.EpochKeyEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.PendingLocalDeleteEntity
import blue.catbird.data.local.db.entity.RecoveryBackoffEntity
import java.security.MessageDigest
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

internal sealed interface AliasRetirementResult {
    data object Retired : AliasRetirementResult
    data object AlreadyRetired : AliasRetirementResult
    data class FenceMismatch(val reason: String) : AliasRetirementResult
    data class Ambiguous(val reason: String) : AliasRetirementResult
}

internal sealed interface ConversationResolution {
    data class Resolved(
        val canonicalConversationID: String,
        val historyConversationIDs: List<String>,
    ) : ConversationResolution

    data object Missing : ConversationResolution
    data class Ambiguous(val reason: String) : ConversationResolution
}

/**
 * Owns the atomic boundary between mutable MLS group identities and the stable
 * server conversation UUID used by UI/API routes.
 */
@Singleton
class ConversationProjectionStore(
    private val databaseProvider: () -> MLSDatabase,
) {
    @Inject
    constructor(currentDb: blue.catbird.di.CurrentMlsDatabase) : this({ currentDb.require() })

    constructor(database: MLSDatabase) : this({ database })

    private val database get() = databaseProvider()
    private val conversations get() = database.conversationDao()
    private val aliases get() = database.conversationAliasDao()
    private val members get() = database.memberDao()
    private val epochKeys get() = database.epochKeyDao()
    private val recovery get() = database.recoveryStateDao()
    private val receipts get() = database.sequencerReceiptDao()

    internal suspend fun <T> transaction(block: suspend () -> T): T =
        database.withTransaction { block() }

    internal suspend fun resolveStableOrAlias(
        ownerUserDID: String,
        suppliedID: String,
        allowAlias: Boolean,
    ): ConversationResolution = database.withTransaction {
        if (ConversationIdentity.isCanonicalStableID(suppliedID)) {
            val exact = conversations.getConversation(suppliedID)
            if (exact == null) return@withTransaction ConversationResolution.Missing
            if (exact.currentUserDID != ownerUserDID) {
                return@withTransaction ConversationResolution.Ambiguous("stable id belongs to another owner")
            }
            return@withTransaction resolvedWithHistory(ownerUserDID, exact.conversationID)
        }
        if (!allowAlias) return@withTransaction ConversationResolution.Missing

        val matches = aliases.findByAliasID(ownerUserDID, suppliedID)
        val canonicalIDs = matches.map { it.canonicalConversationID }.distinct()
        when (canonicalIDs.size) {
            0 -> {
                // Internal pre-v17 recovery only. A raw row is never returned
                // by list projection or accepted as server authority, and is
                // retired as soon as an authenticated stable snapshot arrives.
                val raw = conversations.getConversation(suppliedID)
                when {
                    raw == null -> ConversationResolution.Missing
                    raw.currentUserDID != ownerUserDID ->
                        ConversationResolution.Ambiguous("legacy key belongs to another owner")
                    else -> ConversationResolution.Resolved(raw.conversationID, listOf(raw.conversationID))
                }
            }
            1 -> {
                val authoritativeGroups = matches
                    .map { ConversationIdentity.encodeGroupID(it.groupId) }
                    .distinct()
                if (authoritativeGroups.size != 1) {
                    ConversationResolution.Ambiguous("alias has conflicting group authority")
                } else {
                    resolvedWithHistory(ownerUserDID, canonicalIDs.single())
                }
            }
            else -> ConversationResolution.Ambiguous("alias maps to multiple stable conversations")
        }
    }

    internal suspend fun resolveGroup(
        ownerUserDID: String,
        canonicalGroupID: ByteArray,
    ): ConversationResolution = database.withTransaction {
        val canonicalIDs = linkedSetOf<String>()
        conversations.getAllConversationsList(ownerUserDID).forEach { conversation ->
            if (ConversationIdentity.canonicalizeStoredGroupID(conversation.groupId)
                    ?.contentEquals(canonicalGroupID) == true
            ) {
                canonicalIDs += conversation.conversationID
            }
        }
        aliases.findByGroupID(ownerUserDID, canonicalGroupID).forEach { alias ->
            canonicalIDs += alias.canonicalConversationID
        }
        when (canonicalIDs.size) {
            0 -> ConversationResolution.Missing
            1 -> resolvedWithHistory(ownerUserDID, canonicalIDs.single())
            else -> ConversationResolution.Ambiguous("group id maps to multiple stable conversations")
        }
    }

    /**
     * Find and retire the one legacy group-keyed projection represented by an
     * authoritative server snapshot. Zero candidates means this is a genuinely
     * new conversation; multiple candidates fail closed.
     */
    internal suspend fun adoptServerSnapshot(
        canonical: ConversationEntity,
    ): AliasRetirementResult? = database.withTransaction {
        if (!ConversationIdentity.isCanonicalStableID(canonical.conversationID)) {
            return@withTransaction AliasRetirementResult.Ambiguous("server conversation id is not canonical UUIDv4")
        }
        val canonicalGroup = ConversationIdentity.canonicalizeStoredGroupID(canonical.groupId)
            ?: return@withTransaction AliasRetirementResult.Ambiguous("server group id is malformed")
        val exact = conversations.getConversation(canonical.conversationID)
        if (exact != null && exact.currentUserDID != canonical.currentUserDID) {
            return@withTransaction AliasRetirementResult.Ambiguous(
                "stable id already belongs to another owner",
            )
        }
        if (exact != null &&
            ConversationIdentity.canonicalizeStoredGroupID(exact.groupId)
                ?.contentEquals(canonicalGroup) != true
        ) {
            return@withTransaction AliasRetirementResult.Ambiguous(
                "stable id already maps to another group",
            )
        }
        val groupCandidates = conversations.getAllConversationsList(canonical.currentUserDID)
            .filterNot { ConversationIdentity.isCanonicalStableID(it.conversationID) }
            .filter {
                ConversationIdentity.canonicalizeStoredGroupID(it.groupId)
                    ?.contentEquals(canonicalGroup) == true
            }
        if (groupCandidates.size == 1 &&
            groupCandidates.single().resetGeneration != canonical.resetGeneration
        ) {
            return@withTransaction AliasRetirementResult.FenceMismatch(
                "server snapshot does not authenticate the legacy reset generation",
            )
        }
        when (groupCandidates.size) {
            0 -> {
                if (exact != null && !exact.groupId.contentEquals(canonicalGroup)) {
                    val normalized = conversations.updateGroupIdIfExact(
                        conversationID = exact.conversationID,
                        userDID = canonical.currentUserDID,
                        expectedGroupId = exact.groupId,
                        newGroupId = canonicalGroup,
                        updatedAt = Date(),
                    )
                    if (normalized != 1) {
                        throw ProjectionIntegrityException(
                            "stable group normalization lost its exact owner fence",
                        )
                    }
                }
                null
            }
            1 -> retireRawAliasLocked(
                ownerUserDID = canonical.currentUserDID,
                rawAlias = groupCandidates.single(),
                canonical = canonical.copy(groupId = canonicalGroup),
                expectedIncarnationEpoch = groupCandidates.single().epoch,
                expectedResetGeneration = groupCandidates.single().resetGeneration,
                retiredAtMs = System.currentTimeMillis(),
            )
            else -> AliasRetirementResult.Ambiguous("multiple legacy projections match one group")
        }
    }

    internal suspend fun retireRawAlias(
        ownerUserDID: String,
        rawAliasID: String,
        canonical: ConversationEntity,
        expectedIncarnationEpoch: Long,
        expectedResetGeneration: Int,
        retiredAtMs: Long,
    ): AliasRetirementResult = database.withTransaction {
        val raw = conversations.getConversation(rawAliasID)
            ?: return@withTransaction alreadyOrMissing(
                ownerUserDID = ownerUserDID,
                rawAliasID = rawAliasID,
                canonical = canonical,
                expectedIncarnationEpoch = expectedIncarnationEpoch,
                expectedResetGeneration = expectedResetGeneration,
            )
        retireRawAliasLocked(
            ownerUserDID = ownerUserDID,
            rawAlias = raw,
            canonical = canonical,
            expectedIncarnationEpoch = expectedIncarnationEpoch,
            expectedResetGeneration = expectedResetGeneration,
            retiredAtMs = retiredAtMs,
        )
    }

    internal suspend fun completeResetWithHistoricalAlias(
        ownerUserDID: String,
        canonicalConversationID: String,
        expectedGeneration: Int,
        expectedNewGroupIdHex: String,
        landedEpoch: Long,
        completedAtMs: Long,
    ): Boolean = database.withTransaction {
        if (!ConversationIdentity.isCanonicalStableID(canonicalConversationID)) return@withTransaction false
        val newGroupID = ConversationIdentity.decodeCanonicalGroupID(expectedNewGroupIdHex)
            ?: return@withTransaction false
        val current = conversations.getConversationForUser(canonicalConversationID, ownerUserDID)
            ?: return@withTransaction false
        if (!current.resetPending ||
            current.resetPendingGeneration != expectedGeneration ||
            current.resetPendingTargetGroupId != expectedNewGroupIdHex
        ) {
            return@withTransaction false
        }
        val predecessor = ConversationIdentity.canonicalizeStoredGroupID(current.groupId)
            ?: throw ProjectionIntegrityException("stored predecessor group id is malformed")
        if (predecessor.contentEquals(newGroupID)) {
            throw ProjectionIntegrityException("reset target must differ from its predecessor group")
        }
        insertAliasIdempotently(
            ConversationAliasEntity(
                ownerUserDID = ownerUserDID,
                aliasKind = ConversationAliasEntity.KIND_HISTORICAL,
                aliasID = ConversationIdentity.encodeGroupID(predecessor),
                canonicalConversationID = canonicalConversationID,
                groupId = predecessor,
                incarnationEpoch = current.epoch,
                resetGeneration = expectedGeneration,
                retiredAt = completedAtMs,
            ),
        )
        val updated = conversations.completeResetPendingForUser(
            conversationID = canonicalConversationID,
            userDID = ownerUserDID,
            expectedGeneration = expectedGeneration,
            expectedNewGroupIdHex = expectedNewGroupIdHex,
            newGroupId = newGroupID,
            landedEpoch = landedEpoch,
            updatedAt = Date(completedAtMs),
        )
        if (updated != 1) {
            // Throw so Room rolls back the historical alias inserted above.
            throw ProjectionIntegrityException("reset completion lost its exact generation fence")
        }
        true
    }

    private suspend fun retireRawAliasLocked(
        ownerUserDID: String,
        rawAlias: ConversationEntity,
        canonical: ConversationEntity,
        expectedIncarnationEpoch: Long,
        expectedResetGeneration: Int,
        retiredAtMs: Long,
    ): AliasRetirementResult {
        if (!ConversationIdentity.isCanonicalStableID(canonical.conversationID)) {
            return AliasRetirementResult.Ambiguous("canonical id is not lowercase UUIDv4")
        }
        if (rawAlias.conversationID == canonical.conversationID ||
            ConversationIdentity.isCanonicalStableID(rawAlias.conversationID)
        ) {
            return AliasRetirementResult.Ambiguous("raw alias is not an exact legacy projection key")
        }
        if (ownerUserDID != canonical.currentUserDID || rawAlias.currentUserDID != ownerUserDID) {
            return AliasRetirementResult.Ambiguous("projection owner mismatch")
        }
        if (rawAlias.epoch != expectedIncarnationEpoch ||
            rawAlias.resetGeneration != expectedResetGeneration
        ) {
            return AliasRetirementResult.FenceMismatch("alias incarnation changed")
        }
        if (rawAlias.resetPending) {
            return AliasRetirementResult.FenceMismatch(
                "reset-pending projection cannot be retired without successor authority",
            )
        }
        if (canonical.resetGeneration != expectedResetGeneration) {
            return AliasRetirementResult.FenceMismatch("canonical reset generation does not match alias fence")
        }
        val rawGroup = ConversationIdentity.canonicalizeStoredGroupID(rawAlias.groupId)
            ?: return AliasRetirementResult.FenceMismatch("alias group id is malformed")
        val canonicalGroup = ConversationIdentity.canonicalizeStoredGroupID(canonical.groupId)
            ?: return AliasRetirementResult.Ambiguous("canonical group id is malformed")
        if (!rawGroup.contentEquals(canonicalGroup)) {
            return AliasRetirementResult.FenceMismatch("alias group does not match canonical group")
        }

        val crossOwnerCanonical = conversations.getConversation(canonical.conversationID)
        if (crossOwnerCanonical != null && crossOwnerCanonical.currentUserDID != ownerUserDID) {
            return AliasRetirementResult.Ambiguous("canonical id belongs to another owner")
        }
        val existingMappings = aliases.findByAliasID(ownerUserDID, rawAlias.conversationID)
        if (existingMappings.isNotEmpty()) {
            val exact = existingMappings.singleOrNull()
            if (exact == null || exact.canonicalConversationID != canonical.conversationID ||
                !exact.groupId.contentEquals(canonicalGroup) ||
                exact.incarnationEpoch != expectedIncarnationEpoch ||
                exact.resetGeneration != expectedResetGeneration
            ) {
                return AliasRetirementResult.Ambiguous("alias already has conflicting authority")
            }
        }

        var canonicalRow = crossOwnerCanonical
        var groupPublicationFence: ByteArray? = null
        if (canonicalRow == null) {
            val temporaryGroup = unusedTemporaryGroup(ownerUserDID, canonical.conversationID)
            groupPublicationFence = temporaryGroup
            canonicalRow = mergeProjectionState(
                canonical = canonical.copy(groupId = temporaryGroup),
                rawAlias = rawAlias,
            )
            conversations.insertConversationAbort(canonicalRow)
        } else {
            val existingGroup = ConversationIdentity.canonicalizeStoredGroupID(canonicalRow.groupId)
            if (existingGroup?.contentEquals(canonicalGroup) != true) {
                return AliasRetirementResult.Ambiguous("canonical row maps to another group")
            }
            val existingStoredGroup = canonicalRow.groupId
            canonicalRow = mergeProjectionState(canonicalRow, rawAlias).copy(
                groupId = existingStoredGroup,
            )
            if (conversations.updateConversationExact(canonicalRow) != 1) {
                throw ProjectionIntegrityException("canonical projection merge lost its exact row")
            }
            if (!existingStoredGroup.contentEquals(canonicalGroup)) {
                groupPublicationFence = existingStoredGroup
            }
        }

        insertAliasIdempotently(
            ConversationAliasEntity(
                ownerUserDID = ownerUserDID,
                aliasKind = ConversationAliasEntity.KIND_RAW,
                aliasID = rawAlias.conversationID,
                canonicalConversationID = canonical.conversationID,
                groupId = canonicalGroup,
                incarnationEpoch = expectedIncarnationEpoch,
                resetGeneration = expectedResetGeneration,
                retiredAt = retiredAtMs,
            ),
        )

        migrateChildren(
            ownerUserDID = ownerUserDID,
            rawAliasID = rawAlias.conversationID,
            canonicalConversationID = canonical.conversationID,
        )
        val deleted = conversations.deleteProjectionIfFenceMatches(
            conversationID = rawAlias.conversationID,
            userDID = ownerUserDID,
            expectedStoredGroupId = rawAlias.groupId,
            expectedEpoch = expectedIncarnationEpoch,
            expectedResetGeneration = expectedResetGeneration,
        )
        if (deleted != 1) throw ProjectionIntegrityException("alias fence changed before exact retirement")

        val publicationFence = groupPublicationFence
        if (publicationFence != null) {
            val updated = conversations.updateGroupIdIfExact(
                conversationID = canonical.conversationID,
                userDID = ownerUserDID,
                expectedGroupId = publicationFence,
                newGroupId = canonicalGroup,
                updatedAt = Date(retiredAtMs),
            )
            if (updated != 1) throw ProjectionIntegrityException("canonical group publication lost its fence")
        }
        return AliasRetirementResult.Retired
    }

    private suspend fun alreadyOrMissing(
        ownerUserDID: String,
        rawAliasID: String,
        canonical: ConversationEntity,
        expectedIncarnationEpoch: Long,
        expectedResetGeneration: Int,
    ): AliasRetirementResult {
        val mappings = aliases.findByAliasID(ownerUserDID, rawAliasID)
        val exact = mappings.singleOrNull()
        val canonicalGroup = ConversationIdentity.canonicalizeStoredGroupID(canonical.groupId)
        val durableCanonical = conversations.getConversationForUser(
            canonical.conversationID,
            ownerUserDID,
        )
        val durableGroup = durableCanonical?.let {
            ConversationIdentity.canonicalizeStoredGroupID(it.groupId)
        }
        return if (exact != null &&
            exact.canonicalConversationID == canonical.conversationID &&
            canonicalGroup != null &&
            exact.groupId.contentEquals(canonicalGroup) &&
            durableGroup?.contentEquals(canonicalGroup) == true &&
            exact.incarnationEpoch == expectedIncarnationEpoch &&
            exact.resetGeneration == expectedResetGeneration &&
            durableCanonical != null
        ) {
            AliasRetirementResult.AlreadyRetired
        } else if (mappings.isEmpty()) {
            AliasRetirementResult.FenceMismatch("exact raw alias no longer exists")
        } else {
            AliasRetirementResult.Ambiguous("raw alias maps to conflicting authority")
        }
    }

    private suspend fun resolvedWithHistory(
        ownerUserDID: String,
        canonicalConversationID: String,
    ): ConversationResolution {
        val canonical = conversations.getConversationForUser(canonicalConversationID, ownerUserDID)
            ?: return ConversationResolution.Missing
        if (!ConversationIdentity.isCanonicalStableID(canonical.conversationID)) {
            return ConversationResolution.Ambiguous("resolved target is not a canonical stable id")
        }
        val history = buildList {
            add(canonicalConversationID)
            aliases.listForCanonical(ownerUserDID, canonicalConversationID).forEach { add(it.aliasID) }
        }.distinct()
        return ConversationResolution.Resolved(canonicalConversationID, history)
    }

    private suspend fun insertAliasIdempotently(alias: ConversationAliasEntity) {
        val existing = aliases.findByAliasID(alias.ownerUserDID, alias.aliasID)
            .singleOrNull { it.aliasKind == alias.aliasKind }
        if (existing == null) {
            aliases.insert(alias)
        } else if (existing.canonicalConversationID != alias.canonicalConversationID ||
            !existing.groupId.contentEquals(alias.groupId) ||
            existing.incarnationEpoch != alias.incarnationEpoch ||
            existing.resetGeneration != alias.resetGeneration
        ) {
            throw ProjectionIntegrityException("alias replay conflicts with durable authority")
        }
    }

    private suspend fun migrateChildren(
        ownerUserDID: String,
        rawAliasID: String,
        canonicalConversationID: String,
    ) {
        listOf(rawAliasID, canonicalConversationID).forEach { conversationID ->
            requireNoForeignOwnerRows(
                "messages",
                "conversationID",
                "currentUserDID",
                conversationID,
                ownerUserDID,
            )
            requireNoForeignOwnerRows(
                "members",
                "conversationID",
                "currentUserDID",
                conversationID,
                ownerUserDID,
            )
            requireNoForeignOwnerRows(
                "epoch_keys",
                "conversationID",
                "currentUserDID",
                conversationID,
                ownerUserDID,
            )
            requireNoForeignOwnerRows(
                "membership_events",
                "conversationID",
                "currentUserDID",
                conversationID,
                ownerUserDID,
            )
        }

        exec(
            """
            UPDATE messages
            SET cryptoBindingConversationID = COALESCE(cryptoBindingConversationID, conversationID)
            WHERE conversationID = ? AND currentUserDID = ?
            """.trimIndent(),
            rawAliasID,
            ownerUserDID,
        )
        exec(
            "UPDATE messages SET conversationID = ? WHERE conversationID = ? AND currentUserDID = ?",
            canonicalConversationID,
            rawAliasID,
            ownerUserDID,
        )
        migrateMembers(ownerUserDID, rawAliasID, canonicalConversationID)
        migrateEpochKeys(ownerUserDID, rawAliasID, canonicalConversationID)
        exec(
            "UPDATE membership_events SET conversationID = ? " +
                "WHERE conversationID = ? AND currentUserDID = ?",
            canonicalConversationID,
            rawAliasID,
            ownerUserDID,
        )
        exec(
            "UPDATE reactions SET conversationId = ? WHERE conversationId = ?",
            canonicalConversationID,
            rawAliasID,
        )
        exec(
            "UPDATE pending_messages SET conversationId = ? WHERE conversationId = ?",
            canonicalConversationID,
            rawAliasID,
        )
        migrateRecoveryState(ownerUserDID, rawAliasID, canonicalConversationID)
        migrateSequencerReceipts(ownerUserDID, rawAliasID, canonicalConversationID)
    }

    private suspend fun migrateMembers(
        ownerUserDID: String,
        rawAliasID: String,
        canonicalConversationID: String,
    ) {
        val canonicalRows = members.getMembersList(canonicalConversationID)
        val duplicateCanonicalDid = canonicalRows
            .groupBy { ConversationIdentity.normalizeDid(it.did) }
            .entries
            .firstOrNull { it.value.size > 1 }
        if (duplicateCanonicalDid != null) {
            throw ProjectionIntegrityException("canonical roster contains an ambiguous normalized DID")
        }
        val canonicalByDid = canonicalRows
            .associateBy { ConversationIdentity.normalizeDid(it.did) }
            .toMutableMap()
        members.getMembersList(rawAliasID).forEach { raw ->
            val did = ConversationIdentity.normalizeDid(raw.did)
            val existing = canonicalByDid[did]
            val merged = mergeMember(existing, raw, ownerUserDID, canonicalConversationID, did)
            if (existing?.memberID == merged.memberID) {
                members.updateMember(merged)
            } else {
                members.insertMemberAbort(merged)
                existing?.let { members.deleteMemberById(it.memberID) }
            }
            members.deleteMemberById(raw.memberID)
            canonicalByDid[did] = merged
        }
    }

    private suspend fun migrateEpochKeys(
        ownerUserDID: String,
        rawAliasID: String,
        canonicalConversationID: String,
    ) {
        val all = epochKeys.getEpochKeysList(canonicalConversationID) +
            epochKeys.getEpochKeysList(rawAliasID)
        all.groupBy { it.epoch }.forEach { (_, rows) ->
            val firstSecret = rows.first().keyMaterial
            if (rows.any { !it.keyMaterial.contentEquals(firstSecret) }) {
                throw ProjectionIntegrityException("conflicting epoch secrets for one projection epoch")
            }
            val preferred = rows.filter { it.conversationID == canonicalConversationID }
                .minByOrNull { it.epochKeyID }
                ?: rows.minBy { it.epochKeyID }
            if (preferred.currentUserDID != ownerUserDID) {
                throw ProjectionIntegrityException("epoch key owner mismatch")
            }
            if (preferred.conversationID == rawAliasID) {
                val moved = epochKeys.moveEpochKeyToCanonical(
                    epochKeyID = preferred.epochKeyID,
                    expectedConversationID = rawAliasID,
                    ownerUserDID = ownerUserDID,
                    canonicalConversationID = canonicalConversationID,
                )
                if (moved != 1) throw ProjectionIntegrityException("epoch key move lost its fence")
            }
            val merged = mergeEpochKey(preferred, rows, canonicalConversationID)
            epochKeys.updateEpochKey(merged)
            rows.filterNot { it.epochKeyID == preferred.epochKeyID }
                .forEach { epochKeys.deleteEpochKeyById(it.epochKeyID) }
        }
    }

    private suspend fun migrateRecoveryState(
        ownerUserDID: String,
        rawAliasID: String,
        canonicalConversationID: String,
    ) {
        val rawBackoff = recovery.getBackoff(ownerUserDID, rawAliasID)
        val canonicalBackoff = recovery.getBackoff(ownerUserDID, canonicalConversationID)
        if (rawBackoff != null) {
            recovery.upsertBackoff(
                RecoveryBackoffEntity(
                    ownerUserDID = ownerUserDID,
                    conversationId = canonicalConversationID,
                    failedRejoinCount = maxOf(
                        rawBackoff.failedRejoinCount,
                        canonicalBackoff?.failedRejoinCount ?: 0,
                    ),
                    lastAttemptAtMs = maxOf(
                        rawBackoff.lastAttemptAtMs,
                        canonicalBackoff?.lastAttemptAtMs ?: Long.MIN_VALUE,
                    ),
                    quarantinedUntilMs = listOfNotNull(
                        rawBackoff.quarantinedUntilMs,
                        canonicalBackoff?.quarantinedUntilMs,
                    ).maxOrNull(),
                ),
            )
            recovery.clearBackoff(ownerUserDID, rawAliasID)
        }

        val rawDelete = recovery.getPendingLocalDelete(ownerUserDID, rawAliasID)
        val canonicalDelete = recovery.getPendingLocalDelete(ownerUserDID, canonicalConversationID)
        if (rawDelete != null) {
            val groups = listOfNotNull(rawDelete.groupIdHex, canonicalDelete?.groupIdHex).distinct()
            if (groups.size > 1) throw ProjectionIntegrityException("pending delete group fence conflicts")
            recovery.upsertPendingLocalDelete(
                PendingLocalDeleteEntity(
                    ownerUserDID = ownerUserDID,
                    conversationId = canonicalConversationID,
                    groupIdHex = groups.singleOrNull(),
                    markedAtMs = minOf(
                        rawDelete.markedAtMs,
                        canonicalDelete?.markedAtMs ?: Long.MAX_VALUE,
                    ),
                ),
            )
            recovery.clearPendingLocalDelete(ownerUserDID, rawAliasID)
        }
    }

    private suspend fun migrateSequencerReceipts(
        ownerUserDID: String,
        rawAliasID: String,
        canonicalConversationID: String,
    ) {
        val tenantKey = ownerTenantKey(ownerUserDID)
        val foreignRows = count(
            "SELECT COUNT(*) FROM sequencer_receipts WHERE convoId = ? AND tenantKey != ?",
            rawAliasID,
            tenantKey,
        )
        if (foreignRows != 0) throw ProjectionIntegrityException("sequencer receipt owner mismatch")
        val canonicalRows = receipts.getByConvo(tenantKey, canonicalConversationID, null)
        receipts.getByConvo(tenantKey, rawAliasID, null).forEach { receipt ->
            val existing = canonicalRows.singleOrNull { canonical ->
                canonical.epoch == receipt.epoch &&
                    canonical.sequencerTerm == receipt.sequencerTerm &&
                    canonical.commitHash.contentEquals(receipt.commitHash)
            }
            if (existing != null &&
                (existing.sequencerDid != receipt.sequencerDid ||
                    existing.issuedAt != receipt.issuedAt ||
                    !existing.signature.contentEquals(receipt.signature))
            ) {
                throw ProjectionIntegrityException("sequencer receipt replay conflicts with signed content")
            }
            if (existing == null) {
                val inserted = receipts.insertIgnore(receipt.copy(convoId = canonicalConversationID))
                if (inserted == -1L) {
                    throw ProjectionIntegrityException("sequencer receipt insert lost its exact key fence")
                }
            }
        }
        receipts.deleteByConvo(tenantKey, rawAliasID)
    }

    private fun mergeProjectionState(
        canonical: ConversationEntity,
        rawAlias: ConversationEntity,
    ): ConversationEntity = canonical.copy(
        epoch = maxOf(canonical.epoch, rawAlias.epoch),
        joinEpoch = maxOf(canonical.joinEpoch, rawAlias.joinEpoch),
        title = canonical.title ?: rawAlias.title,
        avatarURL = canonical.avatarURL ?: rawAlias.avatarURL,
        createdAt = minOf(canonical.createdAt, rawAlias.createdAt),
        updatedAt = maxOf(canonical.updatedAt, rawAlias.updatedAt),
        lastMessageAt = listOfNotNull(canonical.lastMessageAt, rawAlias.lastMessageAt).maxOrNull(),
        isActive = canonical.isActive || rawAlias.isActive,
        needsRejoin = canonical.needsRejoin || rawAlias.needsRejoin,
        rejoinRequestedAt = listOfNotNull(
            canonical.rejoinRequestedAt,
            rawAlias.rejoinRequestedAt,
        ).maxOrNull(),
        description = canonical.description ?: rawAlias.description,
        mutedUntil = listOfNotNull(canonical.mutedUntil, rawAlias.mutedUntil).maxOrNull(),
        lastSyncedSeq = maxOf(canonical.lastSyncedSeq, rawAlias.lastSyncedSeq),
        resetPending = canonical.resetPending || rawAlias.resetPending,
        unrecoverableLocal = canonical.unrecoverableLocal || rawAlias.unrecoverableLocal,
        rejoinAttempts = maxOf(canonical.rejoinAttempts, rawAlias.rejoinAttempts),
        resetGeneration = maxOf(
            canonical.resetGeneration,
            rawAlias.resetGeneration,
        ),
        resetPendingTargetGroupId = canonical.resetPendingTargetGroupId ?: rawAlias.resetPendingTargetGroupId,
        resetPendingGeneration = canonical.resetPendingGeneration ?: rawAlias.resetPendingGeneration,
        pendingResetNotifiedAtMs = canonical.pendingResetNotifiedAtMs
            ?: rawAlias.pendingResetNotifiedAtMs,
        orchestratorState = canonical.orchestratorState ?: rawAlias.orchestratorState,
        isQuarantined = canonical.isQuarantined || rawAlias.isQuarantined,
        quarantineReasonTag = canonical.quarantineReasonTag ?: rawAlias.quarantineReasonTag,
        quarantineSinceMs = listOfNotNull(
            canonical.quarantineSinceMs,
            rawAlias.quarantineSinceMs,
        ).minOrNull(),
        quarantineSuspectedDids = canonical.quarantineSuspectedDids
            ?: rawAlias.quarantineSuspectedDids,
    )

    private fun mergeMember(
        canonical: MemberEntity?,
        raw: MemberEntity,
        ownerUserDID: String,
        canonicalConversationID: String,
        normalizedDid: String,
    ): MemberEntity {
        val credential = mergeSecurityBytes(canonical?.credentialData, raw.credentialData, "credential")
        val signature = mergeSecurityBytes(
            canonical?.signaturePublicKey,
            raw.signaturePublicKey,
            "signature public key",
        )
        return raw.copy(
            memberID = "$canonicalConversationID:$normalizedDid",
            conversationID = canonicalConversationID,
            currentUserDID = ownerUserDID,
            did = normalizedDid,
            handle = canonical?.handle?.takeIf { it.isNotBlank() } ?: raw.handle,
            displayName = canonical?.displayName?.takeIf { it.isNotBlank() } ?: raw.displayName,
            avatar = canonical?.avatar?.takeIf { it.isNotBlank() } ?: raw.avatar,
            leafIndex = canonical?.takeIf { it.isActive }?.leafIndex ?: raw.leafIndex,
            credentialData = credential,
            signaturePublicKey = signature,
            addedAt = minOf(canonical?.addedAt ?: raw.addedAt, raw.addedAt),
            updatedAt = maxOf(canonical?.updatedAt ?: raw.updatedAt, raw.updatedAt),
            removedAt = listOfNotNull(canonical?.removedAt, raw.removedAt).maxOrNull(),
            isActive = canonical?.isActive == true || raw.isActive,
            role = canonical?.role ?: raw.role,
            capabilitiesJSON = canonical?.capabilitiesJSON ?: raw.capabilitiesJSON,
        )
    }

    private fun mergeEpochKey(
        preferred: EpochKeyEntity,
        rows: List<EpochKeyEntity>,
        canonicalConversationID: String,
    ): EpochKeyEntity = preferred.copy(
        conversationID = canonicalConversationID,
        createdAt = rows.minOf { it.createdAt },
        expiresAt = rows.mapNotNull { it.expiresAt }.maxOrNull(),
        isActive = rows.any { it.isActive },
    )

    private fun mergeSecurityBytes(first: ByteArray?, second: ByteArray?, label: String): ByteArray? {
        if (first != null && second != null && !first.contentEquals(second)) {
            throw ProjectionIntegrityException("conflicting member $label")
        }
        return first ?: second
    }

    private suspend fun unusedTemporaryGroup(ownerUserDID: String, stableID: String): ByteArray {
        repeat(32) { counter ->
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("projection:$ownerUserDID:$stableID:$counter".toByteArray())
            if (conversations.getConversationsByGroupIdForUser(ownerUserDID, digest).isEmpty()) {
                return digest
            }
        }
        throw ProjectionIntegrityException("unable to allocate temporary canonical projection")
    }

    private fun requireNoForeignOwnerRows(
        table: String,
        conversationColumn: String,
        ownerColumn: String,
        rawAliasID: String,
        ownerUserDID: String,
    ) {
        val foreign = count(
            "SELECT COUNT(*) FROM $table WHERE $conversationColumn = ? AND $ownerColumn != ?",
            rawAliasID,
            ownerUserDID,
        )
        if (foreign != 0) throw ProjectionIntegrityException("$table contains another owner's rows")
    }

    private fun ownerTenantKey(ownerUserDID: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(ownerUserDID.toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { byte -> "%02x".format(byte) }

    private fun count(sql: String, vararg args: Any?): Int =
        database.openHelper.writableDatabase.query(sql, args).use { cursor ->
            if (!cursor.moveToFirst()) 0 else cursor.getInt(0)
        }

    private fun exec(sql: String, vararg args: Any?) {
        database.openHelper.writableDatabase.execSQL(sql, args)
    }
}

internal class ProjectionIntegrityException(message: String) : IllegalStateException(message)
