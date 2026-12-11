package blue.catbird.feature.settings.repobrowser

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import java.time.LocalDate

class RepositoryArchiveTest {
    @Test
    fun parsesFiltersOrdersAndExportsLocalRecords() =
        runBlocking {
            val bytes = testArchiveBytes()
            val archive = RepositoryArchive.open(bytes.inputStream(), bytes.size)
            assertEquals(2, archive.collections.size)
            assertEquals("app.bsky.graph.follow/friend", archive.filter(ArchiveFilter("", ArchiveSection.All, false)).first().key)
            assertEquals("app.bsky.feed.post/first", archive.filter(ArchiveFilter("", ArchiveSection.All, true)).first().key)
            assertEquals("A river in winter", archive.filter(ArchiveFilter("WINTER", ArchiveSection.Posts, false)).single().summary)
            assertTrue(archive.filter(ArchiveFilter("winter", ArchiveSection.Connections, true)).isEmpty())
            assertEquals(1, archive.filter(ArchiveFilter("2026-12-02", ArchiveSection.All, false)).size)
            val day = LocalDate.parse("2026-12-01").toEpochDay()
            assertEquals("A river in winter", archive.filter(ArchiveFilter(dateRange = day..day)).single().summary)
            val output = StringWriter()
            archive.writeTo(output, ArchiveFormat.JSON)
            assertEquals(
                2,
                Json
                    .parseToJsonElement(output.toString())
                    .jsonObject
                    .getValue("records")
                    .jsonArray.size,
            )
            val csv = StringWriter()
            archive.writeTo(csv, ArchiveFormat.CSV)
            assertTrue(csv.toString().contains("\"A river in winter\""))
            val html = StringWriter()
            archive.writeTo(html, ArchiveFormat.HTML)
            assertTrue(html.toString().endsWith("</body></html>"))
        }

    @Test(expected = IllegalArgumentException::class)
    fun refusesDamagedBlock() =
        runBlocking {
            val bytes = testArchiveBytes()
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
            RepositoryArchive.open(bytes.inputStream(), bytes.size)
            Unit
        }
}
