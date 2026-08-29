package blue.catbird.data.repository

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GifRepositoryTest {

    private val httpClient = mockk<OkHttpClient>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var repository: GifRepository

    @Before
    fun setup() {
        repository = GifRepository(httpClient, json)
    }

    @Test
    fun `featured parses klipy payload and dims correctly`() = runTest {
        val sampleJson = """
            {
                "results": [
                    {
                        "title": "Happy Cat",
                        "content_description": "A very happy cat jumping",
                        "media_formats": {
                            "gif": {
                                "url": "https://media.tenor.com/abc.gif",
                                "dims": [498, 280]
                            },
                            "preview": {
                                "url": "https://media.tenor.com/preview.png"
                            }
                        }
                    }
                ],
                "next": "cursor123"
            }
        """.trimIndent()

        val mockCall = mockk<Call>()
        val response = Response.Builder()
            .request(Request.Builder().url("https://gifs.bsky.app/klipy/v2/featured").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(sampleJson.toResponseBody("application/json".toMediaType()))
            .build()

        coEvery { httpClient.newCall(any()) } returns mockCall
        coEvery { mockCall.execute() } returns response

        val result = repository.featured()
        assertTrue(result.isSuccess)
        val page = result.getOrThrow()
        assertEquals(1, page.gifs.size)
        assertEquals("cursor123", page.next)

        val gif = page.gifs[0]
        assertEquals("https://media.tenor.com/abc.gif", gif.url)
        assertEquals(498, gif.width)
        assertEquals(280, gif.height)
        assertEquals("Happy Cat", gif.title)
        assertEquals("https://media.tenor.com/preview.png", gif.previewUrl)
    }
}
