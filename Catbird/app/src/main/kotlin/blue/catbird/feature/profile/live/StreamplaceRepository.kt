package blue.catbird.feature.profile.live

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsOutput
import blue.catbird.petrel.generated.ComAtprotoRepoListRecordsParameters
import blue.catbird.petrel.generated.PlaceStreamVideo
import blue.catbird.petrel.generated.listRecords
import blue.catbird.petrel.identity.IdentityResolver
import blue.catbird.petrel.network.NetworkService
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import javax.inject.Inject
import javax.inject.Singleton

internal data class StreamRecording(
    val uri: String,
    val title: String,
    val description: String?,
    val durationSeconds: Long?,
    val thumbnail: String?,
) {
    val playlist: String get() =
        "https://vod-beta.stream.place/xrpc/place.stream.playback.getVideoPlaylist"
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("uri", uri)
            .build()
            .toString()
}

internal data class RecordingPage(
    val rows: List<StreamRecording>,
    val cursor: String?,
)

@Singleton
internal class StreamplaceRepository
    @Inject
    constructor(
        private val json: Json,
    ) {
        private val identity by lazy { IdentityResolver() }

        suspend fun page(
            did: String,
            cursor: String?,
        ): RecordingPage {
            val origin = identity.resolveDidToPdsUrl(did)
            // Public records live on the profile owner's PDS, which may differ from the reader's PDS.
            val httpClient =
                HttpClient(Android) {
                    install(ContentNegotiation) {
                        json(json)
                    }
                    install(HttpRedirect) {
                        checkHttpMethod = true
                        allowHttpsDowngrade = false
                    }
                }
            val transport = NetworkService(baseUrl = origin, client = httpClient, json = json)
            try {
                val response =
                    ATProtoClient(transport).com.atproto.repo.listRecords(
                        ComAtprotoRepoListRecordsParameters(
                            ATIdentifier.parse(did),
                            NSID.parse(PlaceStreamVideo.TYPE_IDENTIFIER),
                            limit = 50,
                            cursor = cursor,
                            reverse = true,
                        ),
                    )
                check(response.responseCode in 200..299) {
                    val detail =
                        response.errorBody
                            ?.takeIf { it.isNotBlank() }
                            ?.let { ": $it" }
                            .orEmpty()
                    "Couldn't load recordings (HTTP ${response.responseCode}$detail)."
                }
                return mapPage(did, origin, checkNotNull(response.data), cursor)
            } finally {
                transport.close()
            }
        }

        internal fun mapPage(
            did: String,
            origin: String,
            output: ComAtprotoRepoListRecordsOutput,
            previousCursor: String?,
        ): RecordingPage {
            val rows =
                output.records
                    .mapNotNull { record ->
                        val uri = record.uri.value
                        if (!uri.startsWith("at://$did/${PlaceStreamVideo.TYPE_IDENTIFIER}/")) return@mapNotNull null
                        val video =
                            try {
                                json.decodeFromJsonElement<PlaceStreamVideo>(record.value)
                            } catch (_: IllegalArgumentException) {
                                return@mapNotNull null
                            }
                        val thumb =
                            (video.thumb?.ref?.link ?: video.thumb?.cid)?.let { cid ->
                                origin
                                    .toHttpUrl()
                                    .newBuilder()
                                    .addPathSegments("xrpc/com.atproto.sync.getBlob")
                                    .addQueryParameter("did", did)
                                    .addQueryParameter("cid", cid)
                                    .build()
                                    .toString()
                            }
                        StreamRecording(uri, video.title, video.description, video.duration?.coerceAtLeast(0)?.div(1_000_000_000L), thumb)
                    }.distinctBy { it.uri }
            return RecordingPage(rows, output.cursor?.takeUnless { it.isEmpty() || it == previousCursor })
        }
    }
