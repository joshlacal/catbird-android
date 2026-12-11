package blue.catbird.feature.settings.repobrowser

import androidx.compose.runtime.Immutable
import blue.catbird.petrel.core.cbor.DagCbor
import blue.catbird.petrel.core.cbor.DagCborLimits
import blue.catbird.petrel.core.repo.CarRepo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId

@Immutable
internal data class ArchiveRecord(
    val key: String,
    val cid: String,
    val summary: String,
    val date: Instant?,
    val media: Boolean,
) {
    val collection: String get() = key.substringBefore('/')
}

internal enum class ArchiveSection { All, Posts, Profiles, Connections, Media }

@Immutable
internal data class ArchiveFilter(
    val query: String = "",
    val section: ArchiveSection = ArchiveSection.All,
    val oldestFirst: Boolean = false,
    val dateRange: LongRange? = null,
)

internal class RepositoryArchive private constructor(
    val did: String,
    val revision: String,
    val rootCid: String,
    val blockCount: Int,
    val records: List<ArchiveRecord>,
    private val data: Map<String, ByteArray>,
) {
    val collections = records.groupingBy { it.collection }.eachCount().toSortedMap()

    fun recordJson(key: String): JsonElement = DagCbor.decode(data.getValue(key), DagCborLimits.REPOSITORY_BLOCK).toJsonElement()

    suspend fun filter(options: ArchiveFilter): List<ArchiveRecord> {
        val context = currentCoroutineContext()
        val term = options.query.trim()
        val zone = ZoneId.systemDefault()
        val result =
            records.filter { record ->
                context.ensureActive()
                val matchesSection =
                    when (options.section) {
                        ArchiveSection.All -> true
                        ArchiveSection.Posts -> record.collection == "app.bsky.feed.post"
                        ArchiveSection.Profiles -> record.collection == "app.bsky.actor.profile"
                        ArchiveSection.Connections -> record.collection in connectionCollections
                        ArchiveSection.Media -> record.media
                    }
                val range = options.dateRange
                val inRange =
                    range == null ||
                        record.date
                            ?.atZone(zone)
                            ?.toLocalDate()
                            ?.toEpochDay()
                            ?.let { it in range } == true
                inRange &&
                    matchesSection &&
                    (
                        term.isEmpty() ||
                            record.key.contains(term, true) ||
                            record.summary.contains(term, true) ||
                            recordJson(record.key).toString().contains(term, true)
                    )
            }
        val order = if (options.oldestFirst) compareBy<ArchiveRecord> { it.date } else compareByDescending { it.date }
        return result.sortedWith(order.thenBy { it.key })
    }

    companion object {
        private val connectionCollections = setOf("app.bsky.graph.follow", "app.bsky.graph.block", "app.bsky.graph.listitem")
        val prettyJson = Json { prettyPrint = true }

        suspend fun open(
            input: InputStream,
            maxBytes: Int,
        ): RepositoryArchive {
            val archive = CarRepo.readCarStream(input, maxArchiveBytes = maxBytes)
            val commit = CarRepo.parseCommit(archive.rootCid, archive.blocks.getValue(archive.rootCid))
            val entries = CarRepo.walkMst(commit.dataCid, archive.blocks)
            val blocks = HashMap<String, ByteArray>(entries.size)
            val rows =
                entries.map { entry ->
                    currentCoroutineContext().ensureActive()
                    val bytes = requireNotNull(archive.blocks[entry.cid]) { "Missing record block" }
                    blocks[entry.key] = bytes
                    val value = DagCbor.decode(bytes, DagCborLimits.REPOSITORY_BLOCK).toJsonElement() as? JsonObject
                    requireNotNull(value) { "Invalid record" }
                    val summary =
                        sequenceOf("text", "displayName", "name", "alt", "description", "subject", "title")
                            .mapNotNull { (value[it] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
                            .firstOrNull()
                            ?.take(320) ?: entry.rkey
                    val timestamp = (value["createdAt"] as? JsonPrimitive)?.content
                    val date = timestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }
                    ArchiveRecord(entry.key, entry.cid.toString(), summary, date, hasMedia(value))
                }
            return RepositoryArchive(commit.did.value, commit.rev.toString(), archive.rootCid.toString(), archive.frameCount, rows, blocks)
        }

        private fun hasMedia(value: JsonObject): Boolean {
            val embed = value["embed"] as? JsonObject ?: return value["avatar"] != null || value["banner"] != null
            val media = embed["media"] as? JsonObject ?: embed
            return listOf("images", "video", "items").any { media.containsKey(it) } ||
                (media["external"] as? JsonObject)?.get("thumb") != null
        }
    }
}
