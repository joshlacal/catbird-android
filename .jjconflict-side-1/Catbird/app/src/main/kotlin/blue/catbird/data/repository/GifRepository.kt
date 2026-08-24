package blue.catbird.data.repository

import blue.catbird.feature.composer.state.ComposerGif
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class KlipyResponse(
    val results: List<KlipyResult> = emptyList(),
    val next: String? = null,
)

@Serializable
private data class KlipyResult(
    val title: String? = null,
    @SerialName("content_description")
    val contentDescription: String? = null,
    @SerialName("media_formats")
    val mediaFormats: KlipyMediaFormats? = null,
)

@Serializable
private data class KlipyMediaFormats(
    val gif: KlipyMediaFormat? = null,
    val tinygif: KlipyMediaFormat? = null,
    val preview: KlipyMediaFormat? = null,
    val mp4: KlipyMediaFormat? = null,
    val webm: KlipyMediaFormat? = null,
)

@Serializable
private data class KlipyMediaFormat(
    val url: String = "",
    val dims: List<Int> = emptyList(),
)

@Singleton
class GifRepository @Inject constructor(
    private val httpClient: OkHttpClient,
    private val json: Json,
) {
    data class GifPage(val gifs: List<ComposerGif>, val next: String?)

    private val baseUrl = "https://gifs.bsky.app/klipy/v2"

    suspend fun featured(pos: String? = null): Result<GifPage> = withContext(Dispatchers.IO) {
        runCatching {
            val urlBuilder = "$baseUrl/featured".toHttpUrl().newBuilder()
                .addQueryParameter("client_key", "bluesky-android")
                .addQueryParameter("limit", "30")
                .addQueryParameter("locale", Locale.getDefault().language.ifBlank { "en" })

            pos?.let { urlBuilder.addQueryParameter("pos", it) }

            fetchGifs(urlBuilder.build().toString())
        }
    }

    suspend fun search(query: String, pos: String? = null): Result<GifPage> = withContext(Dispatchers.IO) {
        runCatching {
            val urlBuilder = "$baseUrl/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("client_key", "bluesky-android")
                .addQueryParameter("limit", "30")
                .addQueryParameter("locale", Locale.getDefault().language.ifBlank { "en" })

            pos?.let { urlBuilder.addQueryParameter("pos", it) }

            fetchGifs(urlBuilder.build().toString())
        }
    }

    private fun fetchGifs(url: String): GifPage {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        val response = httpClient.newCall(request).execute()
        if (!response.isSuccessful) {
            throw Exception("GIF request failed: HTTP ${response.code}")
        }

        val body = response.body?.string() ?: throw Exception("Empty GIF response body")
        val parsed = json.decodeFromString(KlipyResponse.serializer(), body)

        val gifs = parsed.results.mapNotNull { item ->
            val gifFormat = item.mediaFormats?.gif ?: item.mediaFormats?.tinygif ?: return@mapNotNull null
            val previewFormat = item.mediaFormats?.preview ?: item.mediaFormats?.tinygif ?: gifFormat
            val dims = gifFormat.dims
            val width = dims.getOrNull(0) ?: 0
            val height = dims.getOrNull(1) ?: 0
            val title = item.title?.ifBlank { null } ?: item.contentDescription ?: ""

            ComposerGif(
                url = gifFormat.url,
                width = width,
                height = height,
                title = title,
                previewUrl = previewFormat.url.ifBlank { gifFormat.url },
                alt = "",
                mp4Slug = item.mediaFormats?.mp4?.url,
                webmSlug = item.mediaFormats?.webm?.url,
            )
        }

        return GifPage(gifs = gifs, next = parsed.next)
    }
}
