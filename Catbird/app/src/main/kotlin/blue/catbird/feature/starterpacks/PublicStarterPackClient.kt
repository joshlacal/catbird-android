package blue.catbird.feature.starterpacks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class PublicStarterPackMember(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

data class PublicStarterPackFeed(
    val uri: String,
    val displayName: String,
    val avatarUrl: String?,
)

data class PublicStarterPackPreview(
    val uri: String,
    val cid: String,
    val name: String,
    val description: String?,
    val creatorDid: String,
    val creatorHandle: String,
    val creatorDisplayName: String?,
    val creatorAvatarUrl: String?,
    val joinedCount: Int,
    val sampleMembers: List<PublicStarterPackMember>,
    val feeds: List<PublicStarterPackFeed>,
)

/**
 * Strictly read-only, unauthenticated client for previewing starter packs on
 * `public.api.bsky.app` and resolving `bsky.app/starter-pack-short/{code}` links
 * before sign-in. Never attaches OAuth/gateway headers or follows arbitrary redirects.
 */
@Singleton
class PublicStarterPackClient @Inject constructor() {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun resolveShortCodeToAtUri(shortCode: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanCode = shortCode.trim()
            require(cleanCode.matches(SHORT_CODE_REGEX)) { "Invalid starter pack short code" }

            val request = Request.Builder()
                .url("https://bsky.app/starter-pack-short/$cleanCode")
                .header("Accept", "text/html")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val location = response.header("Location")
                    ?: throw IllegalStateException("Short starter pack link did not redirect (HTTP ${response.code})")
                parseBskyStarterPackLocation(location)
                    ?: throw IllegalStateException("Unexpected redirect target for starter pack short link")
            }
        }
    }

    suspend fun fetchStarterPackPreview(atUriOrShortCode: String, isShortCode: Boolean = false): Result<PublicStarterPackPreview> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rawAtUri = if (isShortCode) {
                    resolveShortCodeToAtUri(atUriOrShortCode).getOrThrow()
                } else {
                    normalizeAtUri(atUriOrShortCode)
                }

                val resolvedAtUri = resolveHandleAuthorityIfNeeded(rawAtUri)
                val encodedUri = URLEncoder.encode(resolvedAtUri, "UTF-8")
                val request = Request.Builder()
                    .url("https://public.api.bsky.app/xrpc/app.bsky.graph.getStarterPack?starterPack=$encodedUri")
                    .header("Accept", "application/json")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful || body.isBlank()) {
                        throw IllegalStateException("Failed to fetch starter pack preview (HTTP ${response.code})")
                    }
                    parsePreviewJson(body)
                }
            }
        }

    private fun resolveHandleAuthorityIfNeeded(atUri: String): String {
        val withoutPrefix = atUri.removePrefix("at://")
        val parts = withoutPrefix.split("/")
        if (parts.size < 3) return atUri
        val authority = parts[0]
        if (authority.startsWith("did:")) return atUri

        val encodedHandle = URLEncoder.encode(authority, "UTF-8")
        val request = Request.Builder()
            .url("https://public.api.bsky.app/xrpc/com.atproto.identity.resolveHandle?handle=$encodedHandle")
            .header("Accept", "application/json")
            .get()
            .build()

        return runCatching {
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use atUri
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val did = obj["did"]?.jsonPrimitive?.contentOrNull
                if (!did.isNullOrBlank() && did.startsWith("did:")) {
                    "at://$did/${parts.drop(1).joinToString("/")}"
                } else {
                    atUri
                }
            }
        }.getOrDefault(atUri)
    }

    internal fun parsePreviewJson(rawJson: String): PublicStarterPackPreview {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val pack = root["starterPack"]?.jsonObject
            ?: throw IllegalStateException("Missing starterPack payload")

        val uri = pack["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val cid = pack["cid"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val record = pack["record"] as? JsonObject
        val name = record?.get("name")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: "Starter Pack"
        val description = record?.get("description")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }

        val creator = pack["creator"]?.jsonObject
        val creatorDid = creator?.get("did")?.jsonPrimitive?.contentOrNull.orEmpty()
        val creatorHandle = creator?.get("handle")?.jsonPrimitive?.contentOrNull.orEmpty()
        val creatorDisplayName = creator?.get("displayName")?.jsonPrimitive?.contentOrNull
        val creatorAvatarUrl = creator?.get("avatar")?.jsonPrimitive?.contentOrNull

        val joinedCount = pack["joinedAllTimeCount"]?.jsonPrimitive?.intOrNull
            ?: pack["joinedWeekCount"]?.jsonPrimitive?.intOrNull
            ?: 0

        val members = pack["listItemsSample"]?.jsonArray?.mapNotNull { el ->
            val subject = el.jsonObject["subject"]?.jsonObject ?: return@mapNotNull null
            val did = subject["did"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val handle = subject["handle"]?.jsonPrimitive?.contentOrNull ?: did
            PublicStarterPackMember(
                did = did,
                handle = handle,
                displayName = subject["displayName"]?.jsonPrimitive?.contentOrNull,
                avatarUrl = subject["avatar"]?.jsonPrimitive?.contentOrNull,
            )
        }.orEmpty()

        val feeds = pack["feeds"]?.jsonArray?.mapNotNull { el ->
            val obj = el.jsonObject
            val feedUri = obj["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val displayName = obj["displayName"]?.jsonPrimitive?.contentOrNull ?: feedUri
            PublicStarterPackFeed(
                uri = feedUri,
                displayName = displayName,
                avatarUrl = obj["avatar"]?.jsonPrimitive?.contentOrNull,
            )
        }.orEmpty()

        return PublicStarterPackPreview(
            uri = uri,
            cid = cid,
            name = name,
            description = description,
            creatorDid = creatorDid,
            creatorHandle = creatorHandle,
            creatorDisplayName = creatorDisplayName,
            creatorAvatarUrl = creatorAvatarUrl,
            joinedCount = joinedCount,
            sampleMembers = members,
            feeds = feeds,
        )
    }

    companion object {
        private val SHORT_CODE_REGEX = Regex("^[A-Za-z0-9_-]{3,64}$")

        fun normalizeAtUri(uri: String): String {
            val trimmed = uri.trim()
            if (trimmed.startsWith("at://")) return trimmed
            val parts = trimmed.removePrefix("/").split("/")
            return if (parts.size >= 2) {
                "at://${parts[0]}/app.bsky.graph.starterpack/${parts[1]}"
            } else {
                trimmed
            }
        }

        fun parseBskyStarterPackLocation(location: String): String? {
            val candidate = if (location.startsWith("/")) {
                "https://bsky.app$location"
            } else {
                location
            }
            val parsed = candidate.toHttpUrlOrNull() ?: return null
            if (parsed.scheme != "https") return null
            if (parsed.host != "bsky.app" && parsed.host != "www.bsky.app") return null
            val segs = parsed.pathSegments.filter { it.isNotBlank() }
            if (segs.size < 3) return null
            val prefix = segs[0]
            if (prefix != "starter-pack" && prefix != "start") return null
            val actor = segs[1]
            val rkey = segs[2]
            if (actor.isBlank() || rkey.isBlank()) return null
            return "at://$actor/app.bsky.graph.starterpack/$rkey"
        }
    }
}
