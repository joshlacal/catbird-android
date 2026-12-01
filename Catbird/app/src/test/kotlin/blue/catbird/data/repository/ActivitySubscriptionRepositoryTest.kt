package blue.catbird.data.repository

import blue.catbird.util.recordFixtureCid
import blue.catbird.data.auth.AccountManager
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyNotificationDefsActivitySubscription
import blue.catbird.petrel.generated.AppBskyNotificationListActivitySubscriptionsOutput
import blue.catbird.petrel.generated.AppBskyNotificationPutActivitySubscriptionInput
import blue.catbird.petrel.generated.AppBskyNotificationPutActivitySubscriptionOutput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordOutput
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.listActivitySubscriptions
import blue.catbird.petrel.generated.putActivitySubscription
import blue.catbird.petrel.generated.putRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ActivitySubscriptionRepositoryTest {

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)

    private lateinit var repo: ActivitySubscriptionRepositoryImpl

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoGetRecordKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoPutRecordKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationPutActivitySubscriptionKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationListActivitySubscriptionsKt")
        every { accountManager.currentDid } returns MutableStateFlow("did:plc:me")
        repo = ActivitySubscriptionRepositoryImpl(client, accountManager)
    }

    @Test
    fun `getDeclaration returns FOLLOWERS on missing record`() = runTest {
        coEvery {
            client.com.atproto.repo.getRecord(any())
        } returns ATProtoResponse(
            responseCode = 400,
            data = null,
        )

        val result = repo.getDeclaration()
        assertTrue(result.isSuccess)
        assertEquals(AllowSubscriptions.FOLLOWERS, result.getOrThrow())
    }

    @Test
    fun `getDeclaration returns parsed value when present`() = runTest {
        val recordJson = JsonObject(mapOf("allowSubscriptions" to JsonPrimitive("mutuals")))
        coEvery {
            client.com.atproto.repo.getRecord(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoGetRecordOutput(
                uri = ATProtocolURI("at://did:plc:me/app.bsky.notification.declaration/self"),
                cid = CID(recordFixtureCid("declaration")),
                value = recordJson,
            ),
        )

        val result = repo.getDeclaration()
        assertTrue(result.isSuccess)
        assertEquals(AllowSubscriptions.MUTUALS, result.getOrThrow())
    }

    @Test
    fun `setDeclaration writes self record`() = runTest {
        val inputSlot = slot<ComAtprotoRepoPutRecordInput>()
        coEvery {
            client.com.atproto.repo.putRecord(capture(inputSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoPutRecordOutput(
                uri = ATProtocolURI("at://did:plc:me/app.bsky.notification.declaration/self"),
                cid = CID(recordFixtureCid("declaration")),
            ),
        )

        val result = repo.setDeclaration(AllowSubscriptions.NONE)
        assertTrue(result.isSuccess)
        assertEquals("self", inputSlot.captured.rkey)
        assertEquals("app.bsky.notification.declaration", inputSlot.captured.collection.toString())
    }

    @Test
    fun `setSubscription calls putActivitySubscription`() = runTest {
        val inputSlot = slot<AppBskyNotificationPutActivitySubscriptionInput>()
        coEvery {
            client.app.bsky.notification.putActivitySubscription(capture(inputSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyNotificationPutActivitySubscriptionOutput(
                subject = DID.parse("did:plc:target"),
                activitySubscription = AppBskyNotificationDefsActivitySubscription(post = true, reply = false),
            ),
        )

        val result = repo.setSubscription("did:plc:target", ActivitySubscription(post = true, reply = false))
        assertTrue(result.isSuccess)
        assertEquals("did:plc:target", inputSlot.captured.subject.toString())
        assertEquals(true, inputSlot.captured.activitySubscription.post)
        assertEquals(false, inputSlot.captured.activitySubscription.reply)
    }
}
