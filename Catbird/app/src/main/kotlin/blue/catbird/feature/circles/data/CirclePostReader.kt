package blue.catbird.feature.circles.data

import blue.catbird.mls.CirclePostOpenRequest
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.types.SpaceRef
import blue.catbird.petrel.core.types.TID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import java.util.Base64
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.coroutines.CoroutineContext

private const val EPOCH_PROBE_WAVE_SIZE = 8
private const val MAX_EPOCH_LOOKBACK = 64L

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
    private val scopeJob = SupervisorJob()
    private val lookupLock = Any()
    private val keyJobs = mutableMapOf<Triple<String, String, Long>, Deferred<ByteArray?>>()
    private val epochJobs = mutableMapOf<Pair<String, String>, Deferred<String>>()
    private val keysLock = Any()
    private val openedKeys = mutableListOf<ByteArray>()

    @Volatile
    private var closed = false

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
        val head = record.requireField("authorEpochHead").requireField("\$bytes").string
        val expected = Base64.getDecoder().decode(checkNotNull(head)).also { check(it.size == 32) }
        val (key, epoch) =
            coroutineScope {
                val keyDeferred = async { keyFor(circle, version) }
                val epochDeferred = async { epochFor(author, expected) }
                keyDeferred.await() to epochDeferred.await()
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
        return getOrStartLookup(keyJobs, index) {
            fetchAndOpenKey(circle, version)
        } ?: throw CircleMissingKey()
    }

    private suspend fun fetchAndOpenKey(
        circle: CircleSummary,
        version: Long,
    ): ByteArray? {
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
            synchronized(keysLock) {
                if (closed) {
                    opened.circleKey.fill(0)
                    throw CancellationException("CirclePostReader is closed.")
                }
                openedKeys += opened.circleKey
            }
        }
        return opened?.circleKey
    }

    private suspend fun epochFor(
        author: String,
        expected: ByteArray,
    ): String {
        val epochIndex = author to Base64.getEncoder().encodeToString(expected)
        return getOrStartLookup(epochJobs, epochIndex) {
            val pds = transport.authorPds(author)
            findAuthorEpoch(expected) { rkey ->
                activeClient()
                transport.mailboxRecord(author, pds, rkey)
            }
        }
    }

    private suspend fun <K, V> getOrStartLookup(
        jobs: MutableMap<K, Deferred<V>>,
        key: K,
        block: suspend () -> V,
    ): V {
        val dispatcherContext = currentCoroutineContext().minusKey(Job)
        val deferred =
            synchronized(lookupLock) {
                if (closed) throw CancellationException("CirclePostReader is closed.")
                jobs[key] ?: startLookupLocked(jobs, key, dispatcherContext, block)
            }
        return deferred.await()
    }

    private fun <K, V> startLookupLocked(
        jobs: MutableMap<K, Deferred<V>>,
        key: K,
        dispatcherContext: CoroutineContext,
        block: suspend () -> V,
    ): Deferred<V> {
        lateinit var created: Deferred<V>
        created =
            CoroutineScope(scopeJob + dispatcherContext).async(start = CoroutineStart.LAZY) {
                var succeeded = false
                try {
                    block().also { succeeded = true }
                } finally {
                    if (!succeeded) {
                        removeLookup(jobs, key, created)
                    }
                }
            }
        jobs[key] = created
        created.invokeOnCompletion { cause ->
            if (cause != null) {
                removeLookup(jobs, key, created)
            }
        }
        return created
    }

    private fun <K, V> removeLookup(
        jobs: MutableMap<K, Deferred<V>>,
        key: K,
        deferred: Deferred<V>,
    ) {
        synchronized(lookupLock) {
            if (jobs[key] === deferred) {
                jobs.remove(key)
            }
        }
    }

    override fun close() {
        synchronized(keysLock) {
            closed = true
            openedKeys.forEach { it.fill(0) }
            openedKeys.clear()
        }
        synchronized(lookupLock) {
            keyJobs.clear()
            epochJobs.clear()
        }
        scopeJob.cancel()
    }
}

private fun parseAuthorEpoch(record: CircleRawJson): Pair<Long, ByteArray>? =
    runCatching {
        val epoch = record["current"] ?: record
        val number = checkNotNull(epoch.requireField("epochNumber").number)
        check(number in 0..(1L shl 40))
        val head = checkNotNull(epoch.requireField("epochHead").requireField("\$bytes").string)
        number to Base64.getDecoder().decode(head)
    }.getOrNull()

internal suspend fun findAuthorEpoch(
    expected: ByteArray,
    fetch: suspend (String) -> CircleRawJson?,
): String {
    val current = checkNotNull(fetch("self"))
    val (number, head) = checkNotNull(parseAuthorEpoch(current))
    if (head.contentEquals(expected)) return current.raw()
    val candidates = (1L..minOf(number, MAX_EPOCH_LOOKBACK)).map { number - it }
    for (wave in candidates.chunked(EPOCH_PROBE_WAVE_SIZE)) {
        val matched = probeEpochWave(wave, expected, fetch)
        if (matched != null) return matched
    }
    error("The author's verification record is unavailable.")
}

private suspend fun probeEpochWave(
    wave: List<Long>,
    expected: ByteArray,
    fetch: suspend (String) -> CircleRawJson?,
): String? =
    supervisorScope {
        val waveJob = SupervisorJob(coroutineContext[Job])
        val matched = CompletableDeferred<String>()
        val failures = AtomicReferenceArray<Throwable?>(wave.size)
        try {
            val probeJobs =
                wave.mapIndexed { index, candidate ->
                    launch(waveJob, start = CoroutineStart.LAZY) {
                        val record =
                            runCatchingCancellable {
                                fetch(candidate.toString().padStart(12, '0'))
                            }.onFailure { failure ->
                                failures.set(index, failure)
                            }.getOrNull() ?: return@launch
                        val copy = parseAuthorEpoch(record)
                        if (copy?.first == candidate && copy.second.contentEquals(expected)) {
                            if (matched.complete(record.raw())) {
                                waveJob.cancel()
                            }
                        }
                    }
                }
            probeJobs.forEach { it.start() }
            probeJobs.joinAll()
        } finally {
            waveJob.cancel()
        }
        coroutineContext.ensureActive()
        when {
            matched.isCompleted -> matched.await()
            else -> {
                (0 until wave.size).firstNotNullOfOrNull { failures.get(it) }?.let { throw it }
                null
            }
        }
    }
