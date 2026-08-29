package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.di.IoDispatcher
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ChatBskyActorDeclaration
import blue.catbird.petrel.generated.ChatBskyNotificationDefsChatPreference
import blue.catbird.petrel.generated.ChatBskyNotificationPutPreferencesInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.petrel.generated.putRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class AllowIncoming(val wire: String) {
  ALL("all"),
  FOLLOWING("following"),
  NONE("none");

  companion object {
    fun fromWire(s: String?): AllowIncoming =
      entries.firstOrNull { it.wire == s } ?: FOLLOWING
  }
}

data class ChatNotificationPrefs(
  val newMessagesPush: Boolean,
  val newMessagesList: Boolean,
  val requestsPush: Boolean,
  val requestsList: Boolean,
)

interface ChatSettingsRepository {
  suspend fun getDeclaration(): Result<AllowIncoming>
  suspend fun setDeclaration(allowIncoming: AllowIncoming): Result<Unit>
  suspend fun getNotificationPrefs(): Result<ChatNotificationPrefs>
  suspend fun setNotificationPrefs(prefs: ChatNotificationPrefs): Result<Unit>
}

@Singleton
class ChatSettingsRepositoryImpl @Inject constructor(
  private val atProtoClient: ATProtoClient,
  private val sessionManager: SessionManager,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ChatSettingsRepository {

  companion object {
    private const val TAG = "ChatSettingsRepo"
    private const val DECLARATION_COLLECTION = "chat.bsky.actor.declaration"
    private const val DECLARATION_RKEY = "self"
  }

  override suspend fun getDeclaration(): Result<AllowIncoming> = runCatching {
    withContext(ioDispatcher) {
      val myDid = sessionManager.getSession()?.did
        ?: throw IllegalStateException("Not authenticated")

      val response = atProtoClient.com.atproto.repo.getRecord(
        ComAtprotoRepoGetRecordParameters(
          repo = ATIdentifier.parse(myDid),
          collection = NSID.parse(DECLARATION_COLLECTION),
          rkey = DECLARATION_RKEY,
        )
      )

      val output = response.data
      if (output != null) {
        val allowIncomingStr = output.value.jsonObject["allowIncoming"]?.jsonPrimitive?.contentOrNull
        AllowIncoming.fromWire(allowIncomingStr)
      } else {
        AllowIncoming.FOLLOWING
      }
    }
  }.recover {
    // 400 / RecordNotFound defaults to FOLLOWING
    AllowIncoming.FOLLOWING
  }

  override suspend fun setDeclaration(allowIncoming: AllowIncoming): Result<Unit> = runCatching {
    withContext(ioDispatcher) {
      val myDid = sessionManager.getSession()?.did
        ?: throw IllegalStateException("Not authenticated")

      // Fetch existing record to preserve allowGroupInvites
      var existingGroupInvites: String? = null
      try {
        val existingResp = atProtoClient.com.atproto.repo.getRecord(
          ComAtprotoRepoGetRecordParameters(
            repo = ATIdentifier.parse(myDid),
            collection = NSID.parse(DECLARATION_COLLECTION),
            rkey = DECLARATION_RKEY,
          )
        )
        val valueObj = existingResp.data?.value?.jsonObject
        existingGroupInvites = valueObj?.get("allowGroupInvites")?.jsonPrimitive?.contentOrNull
      } catch (_: Exception) {
        // Record might not exist yet
      }

      val declaration = ChatBskyActorDeclaration(
        allowIncoming = allowIncoming.wire,
        allowGroupInvites = existingGroupInvites,
      )

      val recordJson = Json.encodeToJsonElement(declaration)

      val putResp = atProtoClient.com.atproto.repo.putRecord(
        ComAtprotoRepoPutRecordInput(
          repo = ATIdentifier.parse(myDid),
          collection = NSID.parse(DECLARATION_COLLECTION),
          rkey = DECLARATION_RKEY,
          record = recordJson,
        )
      )

      if (putResp.data == null && putResp.responseCode !in 200..299) {
        throw IllegalStateException("Failed to put declaration record (HTTP ${putResp.responseCode})")
      }
      Unit
    }
  }.onFailure { Timber.e(it, "$TAG: setDeclaration failed") }

  override suspend fun getNotificationPrefs(): Result<ChatNotificationPrefs> = runCatching {
    withContext(ioDispatcher) {
      val response = atProtoClient.chat.bsky.notification.getPreferences()
      val output = response.data
        ?: throw IllegalStateException("Failed to get notification prefs (HTTP ${response.responseCode})")

      val chatPref = output.preferences.chat
      val requestPref = output.preferences.chatRequest

      ChatNotificationPrefs(
        newMessagesPush = chatPref.push,
        newMessagesList = chatPref.include != "none",
        requestsPush = requestPref.push,
        requestsList = requestPref.include != "none",
      )
    }
  }.onFailure { Timber.e(it, "$TAG: getNotificationPrefs failed") }

  override suspend fun setNotificationPrefs(prefs: ChatNotificationPrefs): Result<Unit> = runCatching {
    withContext(ioDispatcher) {
      val input = ChatBskyNotificationPutPreferencesInput(
        chat = ChatBskyNotificationDefsChatPreference(
          include = if (prefs.newMessagesList) "all" else "none",
          push = prefs.newMessagesPush,
        ),
        chatRequest = ChatBskyNotificationDefsChatPreference(
          include = if (prefs.requestsList) "all" else "none",
          push = prefs.requestsPush,
        ),
      )

      val response = atProtoClient.chat.bsky.notification.putPreferences(input)
      if (response.data == null && response.responseCode !in 200..299) {
        throw IllegalStateException("Failed to put notification prefs (HTTP ${response.responseCode})")
      }
      Unit
    }
  }.onFailure { Timber.e(it, "$TAG: setNotificationPrefs failed") }
}
