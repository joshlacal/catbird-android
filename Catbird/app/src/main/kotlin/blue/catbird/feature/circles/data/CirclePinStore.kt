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
data class CirclePin(
    val ownerDid: String,
    val circleId: String,
    val spaceUri: String,
    val encrypted: Boolean,
    val pinnedAt: String,
)

class CirclePinMismatchException(
    message: String,
) : SecurityException(message)

internal interface CirclePinBacking {
    fun load(accountDid: String): List<CirclePin>

    fun save(
        accountDid: String,
        pins: List<CirclePin>,
    )
}

internal class InMemoryCirclePinBacking : CirclePinBacking {
    private val byAccount = HashMap<String, List<CirclePin>>()

    @Synchronized
    override fun load(accountDid: String): List<CirclePin> = byAccount[accountDid].orEmpty()

    @Synchronized
    override fun save(
        accountDid: String,
        pins: List<CirclePin>,
    ) {
        byAccount[accountDid] = pins
    }
}

private class SharedPrefsCirclePinBacking(
    context: Context,
) : CirclePinBacking {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun load(accountDid: String): List<CirclePin> {
        val raw = prefs.getString(keyFor(accountDid), null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<CirclePin>>(raw) }.getOrDefault(emptyList())
    }

    @Synchronized
    override fun save(
        accountDid: String,
        pins: List<CirclePin>,
    ) {
        prefs.edit { putString(keyFor(accountDid), json.encodeToString(pins)) }
    }

    private fun keyFor(accountDid: String): String = "pins:${MlsSdkManager.stripDidFragment(accountDid)}"

    private companion object {
        const val PREFS_NAME = "catbird_circle_pins"
    }
}

/**
 * Per-account durable pin store defending against M11 (server-initiated Circle downgrade or Space swap).
 *
 * Records `(ownerDid, circleId, spaceUri, encrypted)` for every Circle this account creates or observes.
 * Refuses operations if a known encrypted Circle reappears under a different Space or as unencrypted.
 * Allows an explicit `unencrypted -> encrypted` upgrade and updates the stored pin.
 */
@Singleton
class CirclePinStore internal constructor(
    private val backing: CirclePinBacking,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(SharedPrefsCirclePinBacking(context))

    @Synchronized
    fun checkAndPin(
        accountDid: String,
        circle: CircleInfo,
    ): CirclePin? {
        val canonicalAccount = MlsSdkManager.stripDidFragment(accountDid)
        val pins = backing.load(canonicalAccount).toMutableList()
        validateAgainstSpacePins(pins, circle)

        val ownerDid = canonicalOwnerDid(circle)
        if (ownerDid.isBlank() || circle.circleId.isBlank()) return null

        val idx = pins.indexOfFirst { it.ownerDid == ownerDid && it.circleId == circle.circleId }
        val existing = if (idx >= 0) pins[idx] else null
        return if (existing != null) {
            val outcome = evaluatePinTransition(existing, circle)
            if (outcome != existing) {
                pins[idx] = outcome
                backing.save(canonicalAccount, pins)
            }
            outcome
        } else {
            val fresh =
                CirclePin(
                    ownerDid = ownerDid,
                    circleId = circle.circleId,
                    spaceUri = circle.space,
                    encrypted = circle.encrypted,
                    pinnedAt = Instant.now().toString(),
                )
            pins.add(fresh)
            backing.save(canonicalAccount, pins)
            fresh
        }
    }

    @Synchronized
    fun checkExisting(
        accountDid: String,
        circle: CircleInfo,
    ) {
        val canonicalAccount = MlsSdkManager.stripDidFragment(accountDid)
        val pins = backing.load(canonicalAccount)
        validateAgainstSpacePins(pins, circle)

        val ownerDid = canonicalOwnerDid(circle)
        if (ownerDid.isBlank() || circle.circleId.isBlank()) return
        val existing = pins.firstOrNull { it.ownerDid == ownerDid && it.circleId == circle.circleId } ?: return
        evaluatePinTransition(existing, circle)
    }

    @Synchronized
    fun listPins(accountDid: String): List<CirclePin> = backing.load(MlsSdkManager.stripDidFragment(accountDid))

    private fun validateAgainstSpacePins(
        pins: List<CirclePin>,
        circle: CircleInfo,
    ) {
        val bySpace = pins.firstOrNull { it.spaceUri == circle.space } ?: return
        if (bySpace.encrypted && !circle.encrypted) {
            throw CirclePinMismatchException(
                "This encrypted Circle appeared as unencrypted from the server. Refusing to continue for your safety.",
            )
        }
        if (circle.circleId.isNotBlank() && bySpace.circleId != circle.circleId) {
            throw CirclePinMismatchException(
                "This Circle's identifier changed unexpectedly. Refusing to continue for your safety.",
            )
        }
    }

    private fun evaluatePinTransition(
        existing: CirclePin,
        incoming: CircleInfo,
    ): CirclePin {
        val mismatch =
            when {
                existing.encrypted && !incoming.encrypted ->
                    "This encrypted Circle reappeared as unencrypted. Refusing to post or load it for your safety."
                existing.encrypted && existing.spaceUri != incoming.space ->
                    "This encrypted Circle moved to a different Space than the one saved on this device. " +
                        "Refusing to continue for your safety."
                !existing.encrypted && !incoming.encrypted && existing.spaceUri != incoming.space ->
                    "This Circle moved to a different Space than the one saved on this device. Refusing to continue for your safety."
                else -> null
            }
        if (mismatch != null) throw CirclePinMismatchException(mismatch)
        return if (!existing.encrypted && incoming.encrypted) {
            existing.copy(
                spaceUri = incoming.space,
                encrypted = true,
                pinnedAt = Instant.now().toString(),
            )
        } else {
            existing
        }
    }

    private fun canonicalOwnerDid(circle: CircleInfo): String {
        val raw =
            circle.ownerDid.ifBlank {
                runCatching {
                    blue.catbird.petrel.core.types.SpaceRef
                        .parse(circle.space)
                        .spaceDID
                }.getOrDefault("")
            }
        return MlsSdkManager.stripDidFragment(raw)
    }
}
