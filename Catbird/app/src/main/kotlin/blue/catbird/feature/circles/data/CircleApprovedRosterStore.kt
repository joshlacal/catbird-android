package blue.catbird.feature.circles.data

import android.content.Context
import androidx.core.content.edit
import blue.catbird.mls.MlsSdkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class CircleApprovedRoster(
    val ownerDid: String,
    val circleId: String,
    val approvedDids: List<String>,
    val confirmed: Boolean,
    val updatedAt: String,
)

data class CircleRosterComparison(
    val wrapDids: List<String>,
    val unexpectedPdsDids: List<String>,
    val missingFromPdsDids: List<String>,
    val needsConfirmation: Boolean,
)

internal interface CircleApprovedRosterBacking {
    fun load(accountDid: String): List<CircleApprovedRoster>

    fun save(
        accountDid: String,
        rosters: List<CircleApprovedRoster>,
    )
}

internal class InMemoryApprovedRosterBacking : CircleApprovedRosterBacking {
    private val byAccount = HashMap<String, List<CircleApprovedRoster>>()

    @Synchronized
    override fun load(accountDid: String): List<CircleApprovedRoster> = byAccount[accountDid].orEmpty()

    @Synchronized
    override fun save(
        accountDid: String,
        rosters: List<CircleApprovedRoster>,
    ) {
        byAccount[accountDid] = rosters
    }
}

private class SharedPrefsApprovedRosterBacking(
    context: Context,
) : CircleApprovedRosterBacking {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun load(accountDid: String): List<CircleApprovedRoster> {
        val raw = prefs.getString(keyFor(accountDid), null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<CircleApprovedRoster>>(raw) }.getOrDefault(emptyList())
    }

    @Synchronized
    override fun save(
        accountDid: String,
        rosters: List<CircleApprovedRoster>,
    ) {
        prefs.edit { putString(keyFor(accountDid), json.encodeToString(rosters)) }
    }

    private fun keyFor(accountDid: String): String = "roster:${MlsSdkManager.stripDidFragment(accountDid)}"

    private companion object {
        const val PREFS_NAME = "catbird_circle_approved_rosters"
    }
}

/**
 * Local owner-approved member list store closing the client-side gap of H2 against current `:mlsffi`.
 *
 * Keys are wrapped ONLY to accounts present in BOTH the owner-approved list AND the PDS
 * `com.atproto.memberspace.listMembers` response, minus any pending-removal tombstones.
 *
 * Follow-up once newer `catbird-mls` bindings land (`eca07080e` parity): mirror this approved list
 * inside the encrypted `OwnerMailbox` via `circleRoster`, `approveCircleMember`,
 * `removeCircleMember`, `setCircleHistoryPolicy`, `replaceCircleKey`, `recordCircleKeyVersion`,
 * and `checkCircleKeyRecipient` so approvals sync across the owner's devices.
 */
@Singleton
class CircleApprovedRosterStore internal constructor(
    private val backing: CircleApprovedRosterBacking,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(SharedPrefsApprovedRosterBacking(context))

    @Synchronized
    fun get(
        accountDid: String,
        ownerDid: String,
        circleId: String,
    ): CircleApprovedRoster? {
        val owner = MlsSdkManager.stripDidFragment(ownerDid)
        return backing
            .load(MlsSdkManager.stripDidFragment(accountDid))
            .firstOrNull { it.ownerDid == owner && it.circleId == circleId }
    }

    @Synchronized
    fun recordConfirmed(
        accountDid: String,
        ownerDid: String,
        circleId: String,
        memberDids: List<String>,
    ): CircleApprovedRoster {
        val canonicalOwner = MlsSdkManager.stripDidFragment(ownerDid)
        val normalized = normalizeDids(memberDids, canonicalOwner)
        val updated =
            CircleApprovedRoster(
                ownerDid = canonicalOwner,
                circleId = circleId,
                approvedDids = normalized,
                confirmed = true,
                updatedAt = Instant.now().toString(),
            )
        upsert(accountDid, updated)
        return updated
    }

    @Synchronized
    fun recordAdditions(
        accountDid: String,
        ownerDid: String,
        circleId: String,
        addedDids: List<String>,
    ): CircleApprovedRoster? {
        val existing = get(accountDid, ownerDid, circleId)
        return if (existing == null || !existing.confirmed) {
            existing
        } else {
            val canonicalOwner = MlsSdkManager.stripDidFragment(ownerDid)
            val merged = normalizeDids(existing.approvedDids + addedDids, canonicalOwner)
            existing.copy(approvedDids = merged, updatedAt = Instant.now().toString()).also { upsert(accountDid, it) }
        }
    }

    @Synchronized
    fun recordRemoval(
        accountDid: String,
        ownerDid: String,
        circleId: String,
        removedDid: String,
    ): CircleApprovedRoster? {
        val existing = get(accountDid, ownerDid, circleId) ?: return null
        val target = MlsSdkManager.stripDidFragment(removedDid)
        val remaining = existing.approvedDids.filterNot { MlsSdkManager.stripDidFragment(it) == target }
        val updated = existing.copy(approvedDids = remaining, updatedAt = Instant.now().toString())
        upsert(accountDid, updated)
        return updated
    }

    /**
     * Intersects [pdsDids] with the local owner-approved list and excludes [pendingRemovalDids].
     *
     * When a confirmed approved list exists, any DID returned by the PDS that is not on the
     * approved list is excluded from [CircleRosterComparison.wrapDids] and reported in
     * [CircleRosterComparison.unexpectedPdsDids].
     */
    fun compareWithPds(
        accountDid: String,
        ownerDid: String,
        circleId: String,
        pdsDids: List<String>,
        pendingRemovalDids: Set<String>,
    ): CircleRosterComparison {
        val canonicalOwner = MlsSdkManager.stripDidFragment(ownerDid)
        val canonicalPending = pendingRemovalDids.map { MlsSdkManager.stripDidFragment(it) }.toSet()
        val pdsFiltered =
            pdsDids
                .map { MlsSdkManager.stripDidFragment(it) }
                .distinct()
                .filterNot { it == canonicalOwner || it in canonicalPending }
        val roster = get(accountDid, canonicalOwner, circleId)
        if (roster == null || !roster.confirmed) {
            return CircleRosterComparison(
                wrapDids = emptyList(),
                unexpectedPdsDids = pdsFiltered,
                missingFromPdsDids = emptyList(),
                needsConfirmation = true,
            )
        }
        val approvedSet = roster.approvedDids.map { MlsSdkManager.stripDidFragment(it) }.toSet()
        val pdsSet = pdsFiltered.toSet()
        val wrapDids = pdsFiltered.filter { it in approvedSet }
        val unexpected = pdsFiltered.filterNot { it in approvedSet }
        val missing = roster.approvedDids.map { MlsSdkManager.stripDidFragment(it) }.filterNot { it in pdsSet || it in canonicalPending }
        return CircleRosterComparison(
            wrapDids = wrapDids,
            unexpectedPdsDids = unexpected,
            missingFromPdsDids = missing,
            needsConfirmation = false,
        )
    }

    private fun upsert(
        accountDid: String,
        entry: CircleApprovedRoster,
    ) {
        val canonicalAccount = MlsSdkManager.stripDidFragment(accountDid)
        val list = backing.load(canonicalAccount).toMutableList()
        val idx = list.indexOfFirst { it.ownerDid == entry.ownerDid && it.circleId == entry.circleId }
        if (idx >= 0) list[idx] = entry else list.add(entry)
        backing.save(canonicalAccount, list)
    }

    private fun normalizeDids(
        dids: List<String>,
        ownerDid: String,
    ): List<String> =
        dids
            .map { MlsSdkManager.stripDidFragment(it) }
            .filter { it.isNotBlank() && it != ownerDid }
            .distinct()
}
