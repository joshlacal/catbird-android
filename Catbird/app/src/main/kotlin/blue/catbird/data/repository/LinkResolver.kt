package blue.catbird.data.repository

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorParameters
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.AppBskyGraphGetListParameters
import blue.catbird.petrel.generated.AppBskyGraphGetStarterPackParameters
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.getFeedGenerator
import blue.catbird.petrel.generated.getList
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getStarterPack
import blue.catbird.petrel.generated.resolveHandle
import blue.catbird.services.posting.RemoteThumbnailFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ResolvedLink {
    data class External(
        val uri: String,
        val title: String,
        val description: String,
        val thumbUrl: String?,
    ) : ResolvedLink

    data class Record(
        val uri: String,
        val cid: String,
        val kind: Kind,
        val authorHandle: String? = null,
        val authorDisplayName: String? = null,
        val authorAvatarUrl: String? = null,
        val text: String? = null,
    ) : ResolvedLink {
        enum class Kind { POST, FEED, LIST, STARTER_PACK }
    }
}

@Serializable
private data class CardybResponse(
    val url: String? = null,
    val title: String? = null,
    val description: String? = null,
    val image: String? = null,
    val error: String? = null,
)

@Singleton
class LinkResolver
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val httpClient: OkHttpClient,
        private val json: Json,
    ) {
        class EmbeddingDisabledException : Exception("Embedding is disabled for this record")

        private val cache = ConcurrentHashMap<String, ResolvedLink>()

        private val postUrlRegex =
            Regex(
                "^https?://(?:staging\\.)?bsky\\.app/profile/([^/]+)/post/([^/?#]+)",
                RegexOption.IGNORE_CASE,
            )
        private val atPostUriRegex =
            Regex(
                "^at://([^/]+)/app\\.bsky\\.feed\\.post/([^/?#]+)$",
                RegexOption.IGNORE_CASE,
            )
        private val feedUrlRegex =
            Regex(
                "^https?://(?:staging\\.)?bsky\\.app/profile/([^/]+)/feed/([^/?#]+)",
                RegexOption.IGNORE_CASE,
            )
        private val listUrlRegex =
            Regex(
                "^https?://(?:staging\\.)?bsky\\.app/profile/([^/]+)/lists/([^/?#]+)",
                RegexOption.IGNORE_CASE,
            )
        private val starterPackUrlRegex =
            Regex(
                "^https?://(?:staging\\.)?bsky\\.app/(?:starter-pack|start)/([^/]+)/([^/?#]+)",
                RegexOption.IGNORE_CASE,
            )

        suspend fun resolve(url: String): Result<ResolvedLink> =
            withContext(Dispatchers.IO) {
                val trimmed = url.trim()
                cache[trimmed]?.let { return@withContext Result.success(it) }

                runCatching {
                    val resolved =
                        when {
                            atPostUriRegex.matches(trimmed) -> resolveAtPost(trimmed)
                            postUrlRegex.containsMatchIn(trimmed) -> resolvePost(trimmed)
                            feedUrlRegex.containsMatchIn(trimmed) -> resolveFeed(trimmed)
                            listUrlRegex.containsMatchIn(trimmed) -> resolveList(trimmed)
                            starterPackUrlRegex.containsMatchIn(trimmed) -> resolveStarterPack(trimmed)
                            else -> resolveCardyb(trimmed)
                        }
                    cache[trimmed] = resolved
                    resolved
                }
            }

        private suspend fun resolveDid(handleOrDid: String): String {
            if (handleOrDid.startsWith("did:")) return handleOrDid
            val resp =
                atProtoClient.com.atproto.identity.resolveHandle(
                    ComAtprotoIdentityResolveHandleParameters(handle = Handle(handleOrDid)),
                )
            return resp.data?.did?.toString()
                ?: throw Exception("Failed to resolve handle: $handleOrDid")
        }

        private suspend fun resolvePost(url: String): ResolvedLink.Record {
            val match = postUrlRegex.find(url) ?: throw IllegalArgumentException("Invalid post URL: $url")
            val handleOrDid = match.groupValues[1]
            val rkey = match.groupValues[2]
            val did = resolveDid(handleOrDid)
            val atUri = "at://$did/app.bsky.feed.post/$rkey"
            return fetchPostRecord(atUri)
        }

        private suspend fun resolveAtPost(atUri: String): ResolvedLink.Record {
            val match = atPostUriRegex.find(atUri) ?: throw IllegalArgumentException("Invalid AT post URI: $atUri")
            val authority = match.groupValues[1]
            val rkey = match.groupValues[2]
            val did = resolveDid(authority)
            return fetchPostRecord("at://$did/app.bsky.feed.post/$rkey")
        }

        private suspend fun fetchPostRecord(atUri: String): ResolvedLink.Record {
            val resp =
                atProtoClient.app.bsky.feed.getPosts(
                    AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(atUri))),
                )
            val post =
                resp.data?.posts?.firstOrNull()
                    ?: throw Exception("Post not found at $atUri")

            if (post.viewer?.embeddingDisabled == true) {
                throw EmbeddingDisabledException()
            }

            val postText =
                (post.record as? kotlinx.serialization.json.JsonObject)
                    ?.get("text")
                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }

            return ResolvedLink.Record(
                uri = post.uri.toString(),
                cid = post.cid.toString(),
                kind = ResolvedLink.Record.Kind.POST,
                authorHandle = post.author.handle.toString(),
                authorDisplayName = post.author.displayName,
                authorAvatarUrl = post.author.avatar?.toString(),
                text = postText,
            )
        }

        private suspend fun resolveFeed(url: String): ResolvedLink.Record {
            val match = feedUrlRegex.find(url) ?: throw Exception("Invalid feed URL: $url")
            val handleOrDid = match.groupValues[1]
            val rkey = match.groupValues[2]
            val did = resolveDid(handleOrDid)
            val atUri = "at://$did/app.bsky.feed.generator/$rkey"

            val resp =
                atProtoClient.app.bsky.feed.getFeedGenerator(
                    AppBskyFeedGetFeedGeneratorParameters(feed = ATProtocolURI(atUri)),
                )
            val view = resp.data?.view ?: throw Exception("Feed not found at $atUri")

            return ResolvedLink.Record(
                uri = view.uri.toString(),
                cid = view.cid.toString(),
                kind = ResolvedLink.Record.Kind.FEED,
            )
        }

        private suspend fun resolveList(url: String): ResolvedLink.Record {
            val match = listUrlRegex.find(url) ?: throw Exception("Invalid list URL: $url")
            val handleOrDid = match.groupValues[1]
            val rkey = match.groupValues[2]
            val did = resolveDid(handleOrDid)
            val atUri = "at://$did/app.bsky.graph.list/$rkey"

            val resp =
                atProtoClient.app.bsky.graph.getList(
                    AppBskyGraphGetListParameters(list = ATProtocolURI(atUri)),
                )
            val view = resp.data?.list ?: throw Exception("List not found at $atUri")

            return ResolvedLink.Record(
                uri = view.uri.toString(),
                cid = view.cid.toString(),
                kind = ResolvedLink.Record.Kind.LIST,
            )
        }

        private suspend fun resolveStarterPack(url: String): ResolvedLink.Record {
            val match = starterPackUrlRegex.find(url) ?: throw Exception("Invalid starter pack URL: $url")
            val handleOrDid = match.groupValues[1]
            val rkey = match.groupValues[2]
            val did = resolveDid(handleOrDid)
            val atUri = "at://$did/app.bsky.graph.starterpack/$rkey"

            val resp =
                atProtoClient.app.bsky.graph.getStarterPack(
                    AppBskyGraphGetStarterPackParameters(starterPack = ATProtocolURI(atUri)),
                )
            val view = resp.data?.starterPack ?: throw Exception("Starter pack not found at $atUri")

            return ResolvedLink.Record(
                uri = view.uri.toString(),
                cid = view.cid.toString(),
                kind = ResolvedLink.Record.Kind.STARTER_PACK,
            )
        }

        private fun resolveCardyb(url: String): ResolvedLink.External {
            return try {
                val encoded = URLEncoder.encode(url, "UTF-8")
                val cardybUrl = "https://cardyb.bsky.app/v1/extract?url=$encoded"
                val request =
                    Request
                        .Builder()
                        .url(cardybUrl)
                        .get()
                        .build()

                val response = httpClient.newCall(request).execute()
                if (!response.isSuccessful) {
                    return ResolvedLink.External(uri = url, title = "", description = "", thumbUrl = null)
                }

                val body =
                    response.body?.string()
                        ?: return ResolvedLink.External(uri = url, title = "", description = "", thumbUrl = null)

                val parsed = json.decodeFromString(CardybResponse.serializer(), body)
                if (parsed.error != null) {
                    return ResolvedLink.External(uri = url, title = "", description = "", thumbUrl = null)
                }

                ResolvedLink.External(
                    uri = parsed.url ?: url,
                    title = parsed.title ?: "",
                    description = parsed.description ?: "",
                    // Drop thumbnails that could never pass the publish-time fetch guard.
                    thumbUrl = parsed.image?.takeIf { RemoteThumbnailFetcher.isAcceptableUrl(it) },
                )
            } catch (e: Exception) {
                Timber.w(e, "Cardyb resolution failed for $url")
                ResolvedLink.External(uri = url, title = "", description = "", thumbUrl = null)
            }
        }
    }
