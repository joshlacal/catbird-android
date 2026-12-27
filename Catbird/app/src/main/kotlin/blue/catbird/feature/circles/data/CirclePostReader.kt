package blue.catbird.feature.circles.data

import blue.catbird.mls.CirclePostOpenRequest
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.types.SpaceRef
import blue.catbird.petrel.core.types.TID
import java.util.Base64

internal class CircleSummary(
    raw: CircleRawJson,
) {
    val space = SpaceRef.parse(checkNotNull(raw.requireField("uri").string))
    val circleId = checkNotNull(raw.requireField("circleId").string).also { check(TID.isValid(it)) }
    private val ownerDid = checkNotNull(raw.requireField("owner").string)
    val info =
        CircleInfo(
            space = space.value,
            name = checkNotNull(raw.requireField("name").string),
            encrypted = space.spaceType == ENCRYPTED_SPACE,
            circleId = circleId,
            ownerDid = ownerDid,
            memberCount = raw["memberCount"]?.number?.toInt() ?: 0,
            latestKeyVersion = raw["latestKeyVersion"]?.number,
        )

    init {
        check(space.spaceDID == ownerDid && space.spaceType in setOf(CIRCLE, ENCRYPTED_SPACE))
    }
}

internal class CircleMissingKey : Exception()

/** One page owns the opened content keys. An account switch or an SDK reopen invalidates the page. */
internal class CirclePostReader(
    val session: CircleBoundSession,
    private val transport: CircleReadTransport,
    private val mls: MlsSdkManager,
    private val pinStore: CirclePinStore? = null,
) : AutoCloseable {
    private val native = mls.activeCircleClient(session.did)
    private val keys = mutableMapOf<Triple<String, String, Long>, ByteArray?>()
    private val epochs = mutableMapOf<Pair<String, String>, String>()

    suspend fun open(
        view: CircleRawJson,
        circle: CircleSummary,
    ): CircleRawJson {
        pinStore?.checkExisting(session.did, circle.info)
        val uri = checkNotNull(view.requireField("uri").string)
        val author = checkNotNull(view.requireField("author").requireField("did").string)
        val record = view.requireField("record")
        val version = checkNotNull(record.requireField("keyVersion").number)
        check(circle.info.encrypted && record.requireField("circleId").string == circle.circleId && version > 0)
        val prefix = "at://$author/$ENCRYPTED_POST/"
        check(uri.startsWith(prefix) && TID.isValid(uri.removePrefix(prefix)))
        val client = activeClient()
        val key = keyFor(circle, version)
        val head = record.requireField("authorEpochHead").requireField("\$bytes").string
        val expected = Base64.getDecoder().decode(checkNotNull(head)).also { check(it.size == 32) }
        val epochIndex = author to Base64.getEncoder().encodeToString(expected)
        val epoch =
            epochs[epochIndex] ?: run {
                val pds = transport.authorPds(author)
                findAuthorEpoch(expected) { rkey ->
                    activeClient()
                    transport.mailboxRecord(author, pds, rkey)
                }.also { epochs[epochIndex] = it }
            }
        activeClient()
        val payload = client.circlePostOpen(CirclePostOpenRequest(record.raw(), uri, author, key, epoch))
        activeClient()
        return CircleRawJson.parse(payload.encodeToByteArray())
    }

    private fun activeClient(): blue.catbird.mls.CatbirdMlsClient {
        session.checkActive()
        val client = native ?: throw CircleMissingKey()
        check(mls.activeCircleClient(session.did) === client)
        return client
    }

    private suspend fun keyFor(
        circle: CircleSummary,
        version: Long,
    ): ByteArray {
        val index = Triple(circle.space.value, circle.circleId, version)
        if (!keys.containsKey(index)) {
            val params = mapOf("space" to circle.space.value, "sinceVersion" to (version - 1).toString(), "limit" to "1")
            val page = session.request("$CIRCLE.getKeys", params).requireObject()
            val entry =
                page
                    .requireField("keys")
                    .array()
                    .singleOrNull()
                    ?.takeIf { it.requireField("keyVersion").number == version }
            val opened =
                entry?.let {
                    activeClient().circleKeyOpen(it.requireField("record").raw(), circle.space.value, circle.space.spaceDID)
                }
            if (opened != null) {
                val matches = opened.keyVersion == version.toULong() && opened.circleId == circle.circleId && opened.circleKey.size == 32
                if (!matches) {
                    opened.circleKey.fill(0)
                    error("Invalid Circle key.")
                }
            }
            keys[index] = opened?.circleKey
        }
        return keys[index] ?: throw CircleMissingKey()
    }

    override fun close() {
        keys.values.filterNotNull().forEach { it.fill(0) }
        keys.clear()
        epochs.clear()
    }
}

internal suspend fun findAuthorEpoch(
    expected: ByteArray,
    fetch: suspend (String) -> CircleRawJson?,
): String {
    fun parse(record: CircleRawJson): Pair<Long, ByteArray>? =
        runCatching {
            val epoch = record["current"] ?: record
            val number = checkNotNull(epoch.requireField("epochNumber").number)
            check(number in 0..(1L shl 40))
            val head = checkNotNull(epoch.requireField("epochHead").requireField("\$bytes").string)
            number to Base64.getDecoder().decode(head)
        }.getOrNull()
    val current = checkNotNull(fetch("self"))
    val (number, head) = checkNotNull(parse(current))
    if (head.contentEquals(expected)) return current.raw()
    for (delta in 1..minOf(number, 64L)) {
        val candidate = number - delta
        val record = fetch(candidate.toString().padStart(12, '0')) ?: continue
        val copy = parse(record)
        if (copy?.first == candidate && copy.second.contentEquals(expected)) return record.raw()
    }
    error("The author's verification record is unavailable.")
}
