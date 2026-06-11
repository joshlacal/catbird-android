package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ListWithMembers
import blue.catbird.domain.model.ListsPage
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyFeedGetListFeedParameters
import blue.catbird.petrel.generated.AppBskyGraphGetListParameters
import blue.catbird.petrel.generated.AppBskyGraphGetListsParameters
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getList
import blue.catbird.petrel.generated.getListFeed
import blue.catbird.petrel.generated.getLists
import blue.catbird.petrel.generated.putRecord
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

interface ListRepository {
  suspend fun getUserLists(actor: String, cursor: String? = null): Result<ListsPage>
  suspend fun getList(listUri: String, cursor: String? = null): Result<ListWithMembers>
  suspend fun getListFeed(listUri: String, cursor: String? = null): Result<FeedPage>
  suspend fun createList(
    name: String,
    purpose: ListPurpose,
    description: String? = null,
    avatar: ByteArray? = null,
  ): Result<String>
  suspend fun updateList(
    listUri: String,
    name: String? = null,
    description: String? = null,
    avatar: ByteArray? = null,
  ): Result<Unit>
  suspend fun deleteList(listUri: String): Result<Unit>
  suspend fun addMember(listUri: String, did: String): Result<String>
  suspend fun removeMember(itemUri: String): Result<Unit>
}

@Singleton
class ListRepositoryImpl @Inject constructor(
  private val atProtoClient: ATProtoClient,
  private val sessionManager: SessionManager,
) : ListRepository {

  private val currentDid: String
    get() = sessionManager.getSession()?.did
      ?: throw IllegalStateException("No active session")

  override suspend fun getUserLists(actor: String, cursor: String?): Result<ListsPage> =
    runCatching {
      val params = AppBskyGraphGetListsParameters(
        actor = ATIdentifier.parse(actor),
        limit = 50,
        cursor = cursor,
      )
      val response = atProtoClient.app.bsky.graph.getLists(params)
      val output = response.data
        ?: throw IllegalStateException("Empty lists response (HTTP ${response.responseCode})")

      ListsPage(
        lists = output.lists.map { it.toAppList() },
        cursor = output.cursor,
        hasMore = output.cursor != null,
      )
    }

  override suspend fun getList(listUri: String, cursor: String?): Result<ListWithMembers> =
    runCatching {
      val params = AppBskyGraphGetListParameters(
        list = ATProtocolURI(listUri),
        limit = 50,
        cursor = cursor,
      )
      val response = atProtoClient.app.bsky.graph.getList(params)
      val output = response.data
        ?: throw IllegalStateException("Empty list response (HTTP ${response.responseCode})")

      ListWithMembers(
        list = output.list.toAppList(),
        members = output.items.map { item ->
          ListMember(
            did = item.subject.did.toString(),
            handle = item.subject.handle.value,
            displayName = item.subject.displayName,
            avatarUrl = item.subject.avatar?.toString(),
            itemUri = item.uri.value,
          )
        },
        cursor = output.cursor,
        hasMore = output.cursor != null,
      )
    }

  override suspend fun getListFeed(listUri: String, cursor: String?): Result<FeedPage> =
    runCatching {
      val params = AppBskyFeedGetListFeedParameters(
        list = ATProtocolURI(listUri),
        limit = 50,
        cursor = cursor,
      )
      val response = atProtoClient.app.bsky.feed.getListFeed(params)
      val output = response.data
        ?: throw IllegalStateException("Empty feed response (HTTP ${response.responseCode})")

      FeedPage(
        posts = output.feed.mapNotNull { feedViewPost ->
          extractFeedPost(feedViewPost)
        },
        cursor = output.cursor,
        hasMore = output.cursor != null,
      )
    }

  override suspend fun createList(
    name: String,
    purpose: ListPurpose,
    description: String?,
    avatar: ByteArray?,
  ): Result<String> = runCatching {
    val avatarBlob = avatar?.let { uploadAvatar(it) }

    val record = buildJsonObject {
      put("\$type", "app.bsky.graph.list")
      put("purpose", purpose.apiValue)
      put("name", name)
      if (description != null) put("description", description)
      if (avatarBlob != null) put("avatar", avatarBlob)
      put("createdAt", Instant.now().toString())
    }

    val input = ComAtprotoRepoCreateRecordInput(
      repo = ATIdentifier.parse(currentDid),
      collection = NSID.parse("app.bsky.graph.list"),
      record = record,
    )
    val response = atProtoClient.com.atproto.repo.createRecord(input)
    val output = response.data
      ?: throw IllegalStateException("Failed to create list (HTTP ${response.responseCode})")
    output.uri.value
  }

  override suspend fun updateList(
    listUri: String,
    name: String?,
    description: String?,
    avatar: ByteArray?,
  ): Result<Unit> = runCatching {
    val rkey = listUri.substringAfterLast("/")
    val avatarBlob = avatar?.let { uploadAvatar(it) }

    // Fetch existing record to merge changes
    val existing = getList(listUri).getOrThrow()

    val record = buildJsonObject {
      put("\$type", "app.bsky.graph.list")
      put("purpose", existing.list.purpose.apiValue)
      put("name", name ?: existing.list.name)
      put("description", description ?: existing.list.description ?: "")
      if (avatarBlob != null) put("avatar", avatarBlob)
      put("createdAt", existing.list.indexedAt)
    }

    val input = ComAtprotoRepoPutRecordInput(
      repo = ATIdentifier.parse(currentDid),
      collection = NSID.parse("app.bsky.graph.list"),
      rkey = rkey,
      record = record,
    )
    val response = atProtoClient.com.atproto.repo.putRecord(input)
    if (response.data == null) {
      throw IllegalStateException("Failed to update list (HTTP ${response.responseCode})")
    }
  }

  override suspend fun deleteList(listUri: String): Result<Unit> = runCatching {
    val rkey = listUri.substringAfterLast("/")
    val input = ComAtprotoRepoDeleteRecordInput(
      repo = ATIdentifier.parse(currentDid),
      collection = NSID.parse("app.bsky.graph.list"),
      rkey = rkey,
    )
    atProtoClient.com.atproto.repo.deleteRecord(input)
  }

  override suspend fun addMember(listUri: String, did: String): Result<String> = runCatching {
    val record = buildJsonObject {
      put("\$type", "app.bsky.graph.listitem")
      put("subject", did)
      put("list", listUri)
      put("createdAt", Instant.now().toString())
    }
    val input = ComAtprotoRepoCreateRecordInput(
      repo = ATIdentifier.parse(currentDid),
      collection = NSID.parse("app.bsky.graph.listitem"),
      record = record,
    )
    val response = atProtoClient.com.atproto.repo.createRecord(input)
    val output = response.data
      ?: throw IllegalStateException("Failed to add member (HTTP ${response.responseCode})")
    output.uri.value
  }

  override suspend fun removeMember(itemUri: String): Result<Unit> = runCatching {
    val rkey = itemUri.substringAfterLast("/")
    val input = ComAtprotoRepoDeleteRecordInput(
      repo = ATIdentifier.parse(currentDid),
      collection = NSID.parse("app.bsky.graph.listitem"),
      rkey = rkey,
    )
    atProtoClient.com.atproto.repo.deleteRecord(input)
  }

  private suspend fun uploadAvatar(data: ByteArray): JsonElement {
    val response = atProtoClient.networkService.performRequest<JsonElement>(
      method = "POST",
      endpoint = "com.atproto.repo.uploadBlob",
      headers = mapOf(
        "Content-Type" to "image/jpeg",
        "Accept" to "application/json",
      ),
      body = data,
    )
    return response.data?.jsonObject?.get("blob")
      ?: throw IllegalStateException("Failed to upload avatar")
  }

  @Suppress("TooGenericExceptionCaught")
  private fun extractFeedPost(feedViewPost: Any): FeedPost? {
    return try {
      val json = when (feedViewPost) {
        is JsonElement -> feedViewPost.jsonObject
        else -> return null
      }
      val post = json["post"]?.jsonObject ?: return null
      val author = post["author"]?.jsonObject ?: return null
      val record = post["record"]?.jsonObject

      FeedPost(
        uri = post["uri"]?.jsonPrimitive?.contentOrNull ?: return null,
        cid = post["cid"]?.jsonPrimitive?.contentOrNull ?: return null,
        author = FeedAuthor(
          did = author["did"]?.jsonPrimitive?.contentOrNull ?: return null,
          handle = author["handle"]?.jsonPrimitive?.contentOrNull ?: "",
          displayName = author["displayName"]?.jsonPrimitive?.contentOrNull,
          avatarUrl = author["avatar"]?.jsonPrimitive?.contentOrNull,
        ),
        text = record?.get("text")?.jsonPrimitive?.contentOrNull ?: "",
        indexedAt = post["indexedAt"]?.jsonPrimitive?.contentOrNull ?: "",
        replyCount = post["replyCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
        repostCount = post["repostCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
        likeCount = post["likeCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
        quoteCount = post["quoteCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
        isLiked = post["viewer"]?.jsonObject?.get("like")?.jsonPrimitive?.contentOrNull != null,
        isReposted = post["viewer"]?.jsonObject?.get("repost")?.jsonPrimitive?.contentOrNull != null,
        isBookmarked = false,
        likeUri = post["viewer"]?.jsonObject?.get("like")?.jsonPrimitive?.contentOrNull,
        repostUri = post["viewer"]?.jsonObject?.get("repost")?.jsonPrimitive?.contentOrNull,
        embed = null,
        labels = emptyList(),
        reason = null,
        reply = null,
      )
    } catch (e: Exception) {
      Timber.w(e, "Failed to parse feed post")
      null
    }
  }
}

private fun blue.catbird.petrel.generated.AppBskyGraphDefsListView.toAppList(): AppList = AppList(
  uri = uri.value,
  cid = cid.value,
  name = name,
  purpose = ListPurpose.fromApiValue(purpose.name),
  description = description,
  avatarUrl = avatar?.toString(),
  creator = ListCreator(
    did = creator.did.toString(),
    handle = creator.handle.value,
    displayName = creator.displayName,
    avatarUrl = creator.avatar?.toString(),
  ),
  memberCount = listItemCount ?: 0,
  indexedAt = indexedAt.value,
)
