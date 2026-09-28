package blue.catbird.mls

import androidx.room.withTransaction
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.*
import blue.catbird.di.DatabaseProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.Instant
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class ProjectionLifecycleFence(
    val generation: Long? = null, val stateVersion: Long? = null,
    val resetGeneration: Int? = null, val resetPendingTargetGroupId: String? = null,
) { fun unknown() = generation == null && stateVersion == null && resetGeneration == null && resetPendingTargetGroupId == null }

@Serializable
internal data class ProjectionAliasAuthority(
    val ownerUserDid: String, val canonicalConversationId: String, val canonicalGroupId: String,
    val aliasConversationId: String, val aliasGroupId: String,
    val canonicalIncarnation: Long, val aliasIncarnation: Long,
    val canonicalLifecycle: ProjectionLifecycleFence, val aliasLifecycle: ProjectionLifecycleFence,
)

@Serializable
internal data class ProjectionCommitInput(val ownerUserDid: String, val mode: String,
    val canonical: JsonObject? = null, val aliases: List<ProjectionAliasAuthority>, val canonicalLifecycle: ProjectionLifecycleFence)

/** Transactional host projection. Shared Rust supplies authority; this layer rechecks durable fences. */
@Singleton
class NativeConversationProjectionStore @Inject constructor(private val databases: DatabaseProvider) {
    private val json = Json { ignoreUnknownKeys = false }

    internal suspend fun <T> withCallbackTransaction(owner: String, requireOwner: () -> Unit, action: suspend () -> T): T {
        requireOwner()
        return databases.getDatabase(owner).withTransaction {
            requireOwner()
            val result = action()
            requireOwner()
            result
        }
    }

    internal suspend fun canonical(owner: String, id: String): JsonObject? =
        databases.getDatabase(owner).canonicalProjectionDao().view(owner, id)?.let { json.parseToJsonElement(it.viewJSON).jsonObject }

    internal suspend fun setNativeState(owner: String, state: FfiGroupState, requireOwner: () -> Unit) {
        require(state.epoch <= Long.MAX_VALUE.toULong())
        require(ConversationIdentity.decodeCanonicalGroupID(state.groupId)?.size == 32)
        val db = databases.getDatabase(owner)
        db.withTransaction {
            requireOwner()
            val prior = db.canonicalProjectionDao().nativeGroup(owner, state.groupId)
            check(prior == null || prior.epoch <= state.epoch.toLong()) { "Native incarnation regressed" }
            db.canonicalProjectionDao().putNativeGroup(NativeGroupIncarnationEntity(owner, state.groupId,
                state.conversationId, state.epoch.toLong(), JsonArray(state.members.map(::JsonPrimitive)).toString()))
            val row = db.conversationDao().getConversationForUser(state.conversationId, owner)
            if (row != null && ConversationIdentity.isCanonicalStableID(state.conversationId) &&
                normalizedGroup(row) == state.groupId && row.epoch <= state.epoch.toLong()) {
                check(db.conversationDao().updateConversationExact(row.copy(epoch = state.epoch.toLong(), updatedAt = Date())) == 1)
            }
            requireOwner()
        }
    }

    internal suspend fun nativeState(owner: String, group: String): FfiGroupState? =
        databases.getDatabase(owner).canonicalProjectionDao().nativeGroup(owner, group)?.takeIf { it.active }?.let {
            FfiGroupState(group, it.conversationID, it.epoch.toULong(), Json.parseToJsonElement(it.membersJSON).jsonArray.map { member -> member.jsonPrimitive.content })
        }

    internal suspend fun retireNativeState(owner: String, group: String) =
        databases.getDatabase(owner).canonicalProjectionDao().retireNativeGroup(owner, group)

    internal suspend fun commit(owner: String, requestJSON: String, requireOwner: () -> Unit): String {
        val request = json.decodeFromString<ProjectionCommitInput>(requestJSON)
        require(request.ownerUserDid == owner && owner.isNotBlank())
        require(request.mode in setOf("live", "replay") && (request.mode == "live") == (request.canonical != null))
        val db = databases.getDatabase(owner)
        return db.withTransaction {
            requireOwner()
            val id = request.canonical?.string("conversationId") ?: request.aliases.firstOrNull()?.canonicalConversationId
                ?: error("Missing canonical identity")
            require(ConversationIdentity.isCanonicalStableID(id))
            val previous = db.canonicalProjectionDao().view(owner, id)?.let { json.parseToJsonElement(it.viewJSON).jsonObject }
            val view = request.canonical ?: previous ?: error("Replay requires a durable canonical projection")
            val group = view.string("groupId")
            val bytes = requireNotNull(ConversationIdentity.decodeCanonicalGroupID(group)).also { require(it.size == 32) }
            val epoch = view.getValue("epoch").jsonPrimitive.long.also { require(it >= 0) }
            val policy = view.obj("canonicalState")
            val coordinates = policy?.obj("coordinates")
            if (policy != null) {
                require(coordinates != null && coordinates.string("conversationId") == id)
                require(PushRegistrationTranscript.decodeBytes(coordinates.getValue("groupId")).contentEquals(bytes))
                require(coordinates.long("epoch") in 0..epoch && coordinates.long("generation") >= 0 && coordinates.long("stateVersion") >= 0)
                require(policy.getValue("participants").jsonArray.any { it.jsonObject.string("userDid") == owner })
                if (request.mode == "live") require(request.canonicalLifecycle.generation == coordinates.long("generation") &&
                    request.canonicalLifecycle.stateVersion == coordinates.long("stateVersion"))
            } else require(request.canonicalLifecycle.unknown())
            val rows = db.conversationDao().getAllConversationsList(owner)
            val row = db.conversationDao().getConversation(id)
            if (row != null && row.currentUserDID != owner) return@withTransaction outcome("fenceMismatch")
            val oldCoordinates = previous?.obj("canonicalState")?.obj("coordinates")
            var generationAdvance = false
            if (oldCoordinates != null) {
                val incoming = coordinates ?: return@withTransaction outcome("fenceMismatch")
                val oldGeneration = oldCoordinates.long("generation")
                val generation = incoming.long("generation")
                val oldVersion = oldCoordinates.long("stateVersion")
                val version = incoming.long("stateVersion")
                if (generation < oldGeneration || (generation == oldGeneration && version < oldVersion) ||
                    (generation == oldGeneration && version == oldVersion && previous.obj("canonicalState") != policy) ||
                    (generation == oldGeneration && oldCoordinates.getValue("groupId") != incoming.getValue("groupId")) ||
                    (oldCoordinates.string("lifecycle") != "active" && incoming.string("lifecycle") == "active"))
                    return@withTransaction outcome("fenceMismatch")
                generationAdvance = generation > oldGeneration
            }
            if (row != null) {
                // A plain sync claim never completes or clears a pending reset.
                if (row.resetPending || row.resetPendingTargetGroupId != null ||
                    (normalizedGroup(row) != group && !generationAdvance) || row.epoch > epoch ||
                    (row.orchestratorState in setOf("closed", "device_removed") && coordinates?.string("lifecycle") == "active"))
                    return@withTransaction outcome("fenceMismatch")
                if (request.mode == "replay" && (normalizedGroup(row) != group || row.epoch != epoch ||
                        !lifecycleMatches(row, previous, request.canonicalLifecycle))) return@withTransaction outcome("fenceMismatch")
            } else if (request.mode == "replay") return@withTransaction outcome("fenceMismatch")
            val collisions = rows.filter { it.conversationID != id && normalizedGroup(it) == group }
            val competing = collisions.filter { ConversationIdentity.isCanonicalStableID(it.conversationID) }.map { it.conversationID }
            if (competing.isNotEmpty()) return@withTransaction outcome("ambiguous", ids = (competing + id).sorted())
            if (collisions.any { collision -> request.aliases.none { it.aliasConversationId == collision.conversationID } })
                return@withTransaction outcome("fenceMismatch")
            val native = db.canonicalProjectionDao().nativeGroup(owner, group)
            if ((request.mode == "replay" || request.aliases.isNotEmpty()) && (native?.active != true || native.epoch != epoch))
                return@withTransaction outcome("fenceMismatch")
            val retire = mutableListOf<ProjectionAliasAuthority>()
            val seen = mutableSetOf<String>()
            for (alias in request.aliases) {
                require(alias.ownerUserDid == owner && alias.canonicalConversationId == id && alias.canonicalGroupId == group &&
                    alias.aliasGroupId == group && alias.aliasConversationId == group && alias.aliasConversationId != id &&
                    alias.canonicalIncarnation == epoch && alias.aliasIncarnation in 0..epoch && seen.add(alias.aliasConversationId))
                if (alias.canonicalLifecycle != request.canonicalLifecycle) return@withTransaction outcome("fenceMismatch")
                val stored = db.canonicalProjectionDao().alias(owner, alias.aliasConversationId)
                val raw = db.conversationDao().getConversation(alias.aliasConversationId)
                if (stored != null) {
                    if (json.decodeFromString<ProjectionAliasAuthority>(stored.proofJSON) != alias || raw != null)
                        return@withTransaction outcome("fenceMismatch")
                    continue
                }
                val aliasView = db.canonicalProjectionDao().view(owner, alias.aliasConversationId)?.let { json.parseToJsonElement(it.viewJSON).jsonObject }
                if (raw == null || raw.currentUserDID != owner || normalizedGroup(raw) != group || raw.epoch != alias.aliasIncarnation ||
                    native?.active != true || native.epoch != alias.canonicalIncarnation || !lifecycleMatches(raw, aliasView, alias.aliasLifecycle))
                    return@withTransaction outcome("fenceMismatch")
                retire += alias
            }
            val now = Date()
            val metadata = view.obj("metadata")
            val base = row ?: ConversationEntity(id, owner, bytes, epoch, createdAt = now, updatedAt = now)
            val canonicalRow = base.copy(groupId = bytes, epoch = epoch, title = metadata?.optionalString("name") ?: base.title,
                description = metadata?.optionalString("description") ?: base.description,
                avatarURL = metadata?.optionalString("avatarUrl") ?: base.avatarURL,
                updatedAt = view.optionalString("updatedAt")?.let { Date.from(Instant.parse(it)) } ?: now,
                isActive = coordinates?.string("lifecycle")?.let { it == "active" } ?: base.isActive,
                orchestratorState = if (coordinates?.string("lifecycle")?.let { it != "active" } == true) "closed" else base.orchestratorState)
            // Every potentially failing fence above precedes the first write. Throwing below rolls everything back.
            requireOwner()
            for (alias in retire) {
                val raw = requireNotNull(db.conversationDao().getConversation(alias.aliasConversationId))
                val retirement = ConversationProjectionStore(db).retireRawAlias(owner, alias.aliasConversationId,
                    canonicalRow.copy(resetGeneration = raw.resetGeneration), raw.epoch, raw.resetGeneration, now.time)
                check(retirement is AliasRetirementResult.Retired) { "Alias retirement lost its exact fence" }
                db.canonicalProjectionDao().putAlias(CanonicalAliasProofEntity(owner, alias.aliasConversationId, json.encodeToString(ProjectionAliasAuthority.serializer(), alias)))
            }
            if (request.mode == "live") {
                val afterRetirement = db.conversationDao().getConversationForUser(id, owner)
                val preserved = afterRetirement?.copy(groupId = bytes, epoch = epoch, title = canonicalRow.title,
                    avatarURL = canonicalRow.avatarURL, description = canonicalRow.description, updatedAt = canonicalRow.updatedAt,
                    isActive = canonicalRow.isActive, orchestratorState = canonicalRow.orchestratorState) ?: canonicalRow
                if (afterRetirement == null) db.conversationDao().insertConversationAbort(preserved)
                else check(db.conversationDao().updateConversationExact(preserved) == 1)
                val oldMembers = db.memberDao().getMembersList(id).associateBy { it.did }
                db.memberDao().deleteAllMembersForConversation(id)
                view.getValue("members").jsonArray.forEachIndexed { index, item ->
                    val member = item.jsonObject
                    val did = member.string("did")
                    val old = oldMembers[did]
                    db.memberDao().insertMember(MemberEntity(memberID = "$id:$did", conversationID = id, currentUserDID = owner,
                        did = did, handle = old?.handle, displayName = old?.displayName, avatar = old?.avatar,
                        leafIndex = index, addedAt = old?.addedAt ?: now, updatedAt = now, isActive = true, role = member.string("role")))
                }
                db.canonicalProjectionDao().putView(CanonicalProjectionEntity(owner, id, view.toString()))
            }
            requireOwner()
            outcome(if (retire.isEmpty()) "alreadyAbsent" else "retired", retire.size + if (request.mode == "live") 1 else 0)
        }
    }

    private fun lifecycleMatches(row: ConversationEntity, view: JsonObject?, fence: ProjectionLifecycleFence): Boolean {
        val c = view?.obj("canonicalState")?.obj("coordinates")
        return !row.resetPending && row.resetPendingTargetGroupId == null &&
            row.orchestratorState !in setOf("closed", "device_removed") &&
            (fence.generation == null || c?.long("generation") == fence.generation) &&
            (fence.stateVersion == null || c?.long("stateVersion") == fence.stateVersion) &&
            (fence.resetGeneration == null || row.resetGeneration == fence.resetGeneration) &&
            fence.resetPendingTargetGroupId == null
    }
    private fun normalizedGroup(row: ConversationEntity) = (if (row.groupId.size == 32) row.groupId else
        ConversationIdentity.canonicalizeStoredGroupID(row.groupId))?.let(ConversationIdentity::encodeGroupID)
    private fun outcome(type: String, affected: Int = 0, ids: List<String>? = null) = buildJsonObject {
        put("type", type); put("affectedRows", affected); ids?.let { put("canonicalIds", JsonArray(it.map(::JsonPrimitive))) }
    }.toString()
}

private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content
private fun JsonObject.optionalString(key: String): String? = get(key)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
private fun JsonObject.long(key: String): Long = getValue(key).jsonPrimitive.long
private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeUnless { it is JsonNull }?.jsonObject
