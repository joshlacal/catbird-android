package blue.catbird.feature.profile.live

import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsOutput
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamplaceRepositoryTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun publicRecordsUseAuthorUrlsNanosecondDurationAndOpaqueCursor() {
        val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
        val uri = "at://$did/place.stream.video/3lqjx"
        val cid = "bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi"
        val record =
            """
            {"uri":"$uri","cid":"$cid","value":{"${'$'}type":"place.stream.video",
                "title":"Fledglings","duration":61000000000,"createdAt":"2026-01-01T12:00:00Z",
                "thumb":{"${'$'}type":"blob","mimeType":"image/jpeg","size":1,"ref":{"${'$'}link":"$cid"}}
            }}
            """.trimIndent()
        val output =
            json.decodeFromString<ComAtprotoRepoListRecordsOutput>(
                """{"records":[$record,$record],"cursor":"next#20"}""",
            )
        val repository = StreamplaceRepository(json)
        val page = repository.mapPage(did, "https://pds.example", output, null)
        assertEquals("next#20", page.cursor)
        val video = page.rows.single()
        assertEquals("Fledglings", video.title)
        assertEquals(61L, video.durationSeconds)
        assertEquals(uri, video.playlist.toHttpUrl().queryParameter("uri"))
        val thumb = requireNotNull(video.thumbnail).toHttpUrl()
        assertEquals("pds.example", thumb.host)
        assertEquals(cid, thumb.queryParameter("cid"))
        assertEquals(did, thumb.queryParameter("did"))
        assertNull(repository.mapPage(did, "https://pds.example", output, "next#20").cursor)
    }
}
