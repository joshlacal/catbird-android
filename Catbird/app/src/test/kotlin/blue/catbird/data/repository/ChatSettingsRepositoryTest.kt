package blue.catbird.data.repository

import blue.catbird.util.recordFixtureCid
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.ChatBskyNotificationDefsChatPreference
import blue.catbird.petrel.generated.ChatBskyNotificationDefsPreferences
import blue.catbird.petrel.generated.ChatBskyNotificationGetPreferencesOutput
import blue.catbird.petrel.generated.ChatBskyNotificationPutPreferencesInput
import blue.catbird.petrel.generated.ChatBskyNotificationPutPreferencesOutput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordOutput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.putRecord
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatSettingsRepositoryTest {

  private val testDispatcher = StandardTestDispatcher()
  private val atProtoClient: ATProtoClient = mockk(relaxed = true)
  private val sessionManager: SessionManager = mockk(relaxed = true)
  private lateinit var repo: ChatSettingsRepositoryImpl

  @Before
  fun setUp() {
    mockkStatic("blue.catbird.petrel.generated.ChatBskyNotificationGetPreferencesKt")
    mockkStatic("blue.catbird.petrel.generated.ChatBskyNotificationPutPreferencesKt")
    mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoGetRecordKt")
    mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoPutRecordKt")
    every { sessionManager.getSession() } returns blue.catbird.data.auth.SessionData(
      did = "did:plc:me",
      email = "me@example.com",
      handle = "me.bsky.social"
    )
    repo = ChatSettingsRepositoryImpl(
      atProtoClient = atProtoClient,
      sessionManager = sessionManager,
      ioDispatcher = testDispatcher,
    )
  }

  @Test
  fun `missing declaration record defaults to following`() = runTest(testDispatcher) {
    coEvery {
      atProtoClient.com.atproto.repo.getRecord(any())
    } returns ATProtoResponse(
      responseCode = 400,
      data = null,
    )

    val result = repo.getDeclaration()
    assertTrue(result.isSuccess)
    assertEquals(AllowIncoming.FOLLOWING, result.getOrThrow())
  }

  @Test
  fun `getDeclaration returns parsed declaration`() = runTest(testDispatcher) {
    val json = buildJsonObject {
      put("allowIncoming", "all")
    }
    coEvery {
      atProtoClient.com.atproto.repo.getRecord(any())
    } returns ATProtoResponse(
      responseCode = 200,
      data = ComAtprotoRepoGetRecordOutput(
        uri = ATProtocolURI("at://did:plc:me/chat.bsky.actor.declaration/self"),
        value = json,
      ),
    )

    val result = repo.getDeclaration()
    assertTrue(result.isSuccess)
    assertEquals(AllowIncoming.ALL, result.getOrThrow())
  }

  @Test
  fun `setDeclaration preserves allowGroupInvites`() = runTest(testDispatcher) {
    val existingJson = buildJsonObject {
      put("allowIncoming", "following")
      put("allowGroupInvites", "all")
    }
    coEvery {
      atProtoClient.com.atproto.repo.getRecord(any())
    } returns ATProtoResponse(
      responseCode = 200,
      data = ComAtprotoRepoGetRecordOutput(
        uri = ATProtocolURI("at://did:plc:me/chat.bsky.actor.declaration/self"),
        value = existingJson,
      ),
    )

    val inputSlot = slot<ComAtprotoRepoPutRecordInput>()
    coEvery {
      atProtoClient.com.atproto.repo.putRecord(capture(inputSlot))
    } returns ATProtoResponse(
      responseCode = 200,
      data = ComAtprotoRepoPutRecordOutput(
        uri = ATProtocolURI("at://did:plc:me/chat.bsky.actor.declaration/self"),
        cid = CID(recordFixtureCid("chat declaration")),
      ),
    )

    val result = repo.setDeclaration(AllowIncoming.NONE)
    assertTrue(result.isSuccess)

    val recordObj = inputSlot.captured.record.jsonObject
    assertEquals("none", recordObj["allowIncoming"]?.jsonPrimitive?.content)
    assertEquals("all", recordObj["allowGroupInvites"]?.jsonPrimitive?.content)
  }

  @Test
  fun `getNotificationPrefs maps preferences`() = runTest(testDispatcher) {
    coEvery {
      atProtoClient.chat.bsky.notification.getPreferences()
    } returns ATProtoResponse(
      responseCode = 200,
      data = ChatBskyNotificationGetPreferencesOutput(
        preferences = ChatBskyNotificationDefsPreferences(
          chat = ChatBskyNotificationDefsChatPreference(include = "all", push = true),
          chatRequest = ChatBskyNotificationDefsChatPreference(include = "none", push = false),
        )
      ),
    )

    val result = repo.getNotificationPrefs()
    assertTrue(result.isSuccess)
    val prefs = result.getOrThrow()
    assertTrue(prefs.newMessagesPush)
    assertTrue(prefs.newMessagesList)
    assertTrue(!prefs.requestsPush)
    assertTrue(!prefs.requestsList)
  }
}
