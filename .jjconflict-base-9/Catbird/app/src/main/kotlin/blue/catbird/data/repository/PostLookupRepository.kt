package blue.catbird.data.repository

import blue.catbird.di.IoDispatcher
import blue.catbird.feature.chat.bluesky.EmbeddedPostPreview
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.getPosts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

interface PostLookupRepository {
  suspend fun getPost(uri: String): Result<EmbeddedPostPreview>
}

@Singleton
class PostLookupRepositoryImpl @Inject constructor(
  private val atProtoClient: ATProtoClient,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : PostLookupRepository {

  override suspend fun getPost(uri: String): Result<EmbeddedPostPreview> = runCatching {
    withContext(ioDispatcher) {
      val response = atProtoClient.app.bsky.feed.getPosts(
        AppBskyFeedGetPostsParameters(uris = listOf(ATProtocolURI(uri)))
      )
      val post = response.data?.posts?.firstOrNull()
        ?: throw NoSuchElementException("Post not found for $uri")

      val text = (post.record as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
      val labels = post.labels.orEmpty().map { it.`val` }
      val indexedAt = try {
        Date.from(Instant.parse(post.indexedAt.toString()))
      } catch (_: Exception) {
        Date()
      }

      EmbeddedPostPreview(
        uri = post.uri.toString(),
        cid = post.cid.toString(),
        authorDid = post.author.did.toString(),
        authorHandle = post.author.handle.toString(),
        authorDisplayName = post.author.displayName,
        authorAvatarUrl = post.author.avatar?.toString(),
        text = text,
        mediaCount = 0,
        indexedAt = indexedAt,
        labels = labels,
      )
    }
  }
}
