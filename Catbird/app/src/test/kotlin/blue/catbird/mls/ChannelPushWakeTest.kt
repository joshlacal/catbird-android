package blue.catbird.mls

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.services.notifications.MLSNotificationHandler
import blue.catbird.services.notifications.NotificationHelper
import blue.catbird.workers.MLSSyncWorker
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class ChannelPushWakeTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun testKeyStore(): AndroidKeyStoreBridge {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        return AndroidKeyStoreBridge.inMemoryForTesting(keyGen.generateKey())
    }

    private fun buildNotificationHandler(
        storageDir: File,
        accountDid: String,
    ): MLSNotificationHandler {
        Shadows.shadowOf(context as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationHelper.createNotificationChannels(context)
        val handler =
            Robolectric.buildService(MLSNotificationHandler::class.java).get().apply {
                keyStoreBridge = testKeyStore()
                sdkManager = mockk(relaxed = true)
                sessionManager = mockk(relaxed = true)
                gatewaySessionStore = mockk(relaxed = true)
                settingsRepository = mockk(relaxed = true)
                unreadNotificationsManager = mockk(relaxed = true)
                notificationPrefsRepository = mockk(relaxed = true)
            }
        coEvery { handler.gatewaySessionStore.getAllDids() } returns listOf(accountDid)
        every { handler.sessionManager.getGatewaySession() } returns GatewaySessionData(accountDid, "sess-1", "alice.bsky.social")
        every { handler.sessionManager.getSession() } returns null
        every { handler.settingsRepository.notifyDirectMessages } returns true
        every { handler.sdkManager.isMlsChatEnabled() } returns true
        every { handler.sdkManager.storageRootPath() } returns storageDir.absolutePath
        every { handler.sdkManager.pushFetchTransportOrNull() } returns null
        return handler
    }

    @Test
    fun `evaluatePushNotificationDecision suppresses non-displayable Mentions and Muted channel wakes`() {
        val storageDir = tempFolder.newFolder("channel-suppress-root")
        val aliceDid = "did:plc:alice0000000000000000001"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)
        val wake =
            PushWakePayload(
                kind = "applicationMessage",
                conversationId = "convo-large-channel",
                generation = 1L,
                entrySeq = 55L,
                messageId = "msg-55",
                recipientAccountHash = aliceHash,
                fetchRequired = true,
                senderDid = null,
                inlineCiphertext = null,
            )
        assertTrue(CatbirdFirebaseMessagingService.isContentFreeWake(wake))

        // Rust processor returns `fallbackGeneric = true, isDisplayable = false` for Mentions / Muted channel wakes.
        val suppressedPreview =
            NotificationPreview(
                messageId = "msg-55",
                conversationId = "convo-large-channel",
                senderDid = "",
                senderDisplayName = null,
                groupTitle = "#engineering",
                body = "New encrypted message",
                epoch = 3L,
                seq = 55L,
                fromCache = false,
                fallbackGeneric = true,
                darwinNotificationName = "blue.catbird.mls.message-decrypted",
                receiptVerified = false,
                isOwnSiblingSender = false,
                isDisplayable = false,
            )

        val decision =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = suppressedPreview,
                wake = wake,
                storageRoot = storageDir.absolutePath,
                recipientAccountDid = aliceDid,
            )
        assertTrue(
            "Suppressed channel wake (isDisplayable == false) must return SuppressNonDisplayable",
            decision is CatbirdFirebaseMessagingService.PushNotificationDecision.SuppressNonDisplayable,
        )
        assertFalse(
            "Suppressed channel wake must not trigger background WorkManager sync storm",
            CatbirdFirebaseMessagingService.shouldTriggerBackgroundGetEntriesSync(wake, suppressedPreview),
        )
    }

    @Test
    fun `MLSNotificationHandler suppresses Mentions-Muted channel wake without posting notification`() =
        runTest {
            val storageDir = tempFolder.newFolder("channel-muted-root")
            val aliceDid = "did:plc:alice0000000000000000001"
            val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)
            File(storageDir, "$aliceHash.db").writeBytes(ByteArray(32) { 1 })

            val handler = buildNotificationHandler(storageDir, aliceDid)
            var backgroundSyncEnqueued = false
            handler.immediateSyncEnqueuerOverride = { _, _ -> backgroundSyncEnqueued = true }
            handler.pushProcessorOverride = { _, _, _, transport, wake ->
                assertNull("Missing cached token must keep push transport null", transport)
                assertNull("Content-free wake must omit inline ciphertext", wake.inlineCiphertext)
                NotificationPreview(
                    messageId = wake.messageId,
                    conversationId = wake.conversationId,
                    senderDid = "",
                    senderDisplayName = null,
                    groupTitle = "#announcements",
                    body = "New encrypted message",
                    epoch = 2L,
                    seq = wake.entrySeq,
                    fromCache = false,
                    fallbackGeneric = true,
                    darwinNotificationName = "blue.catbird.mls.message-decrypted",
                    receiptVerified = false,
                    isOwnSiblingSender = false,
                    isDisplayable = false,
                )
            }

            val notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationManager.cancelAll()
            val shadowManager = Shadows.shadowOf(notificationManager)

            handler.handleDataMessage(
                data =
                    mapOf(
                        "wakeKind" to "applicationMessage",
                        "conversationId" to "convo-large-muted",
                        "generation" to "1",
                        "seq" to "88",
                        "recipientAccountHash" to aliceHash,
                    ),
                context = context,
            )

            assertTrue("Mentions/Muted suppressed channel wake must post zero notifications", shadowManager.allNotifications.isEmpty())
            assertFalse("Suppressed channel wake must not enqueue WorkManager catch-up", backgroundSyncEnqueued)
            verify(exactly = 1) { handler.sdkManager.onContentFreePushWake(aliceHash, "convo-large-muted") }
        }

    private fun contentFreePreview(
        wake: PushWakePayload,
        groupTitle: String,
        body: String,
        isDisplayable: Boolean,
    ): NotificationPreview =
        NotificationPreview(
            messageId = wake.messageId,
            conversationId = wake.conversationId,
            senderDid = "",
            senderDisplayName = null,
            groupTitle = groupTitle,
            body = body,
            epoch = 9L,
            seq = wake.entrySeq,
            fromCache = false,
            fallbackGeneric = true,
            darwinNotificationName = "blue.catbird.mls.message-decrypted",
            receiptVerified = false,
            isOwnSiblingSender = false,
            isDisplayable = isDisplayable,
        )

    @Test
    fun `MLSNotificationHandler handles over-100-leaf content-free wake cleanly and triggers getEntries sync`() =
        runTest {
            val storageDir = tempFolder.newFolder("channel-content-free-root")
            val aliceDid = "did:plc:alice0000000000000000001"
            val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)
            File(storageDir, "$aliceHash.db").writeBytes(ByteArray(32) { 2 })

            val handler = buildNotificationHandler(storageDir, aliceDid)
            val enqueuedConversations = mutableListOf<String>()
            handler.immediateSyncEnqueuerOverride = { _, cid -> enqueuedConversations += cid }
            handler.pushProcessorOverride = { _, _, _, _, wake ->
                assertTrue(wake.fetchRequired)
                assertNull(wake.inlineCiphertext)
                contentFreePreview(
                    wake = wake,
                    groupTitle = "#engineering",
                    body = CatbirdFirebaseMessagingService.CONTENT_FREE_CHANNEL_BODY,
                    isDisplayable = true,
                )
            }

            val notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationManager.cancelAll()
            val shadowManager = Shadows.shadowOf(notificationManager)

            handler.handleDataMessage(
                data =
                    mapOf(
                        "wakeKind" to "applicationMessage",
                        "conversationId" to "convo-large-all",
                        "generation" to "1",
                        "seq" to "104",
                        "recipientAccountHash" to aliceHash,
                    ),
                context = context,
            )

            val notifications = shadowManager.allNotifications
            assertEquals("Content-free All-mode channel wake must post 1 notification", 1, notifications.size)
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notifications.first())
            assertNotNull(style)
            val firstMsg = style!!.messages.first()
            assertEquals(CatbirdFirebaseMessagingService.CONTENT_FREE_CHANNEL_BODY, firstMsg.text.toString())
            assertEquals("#engineering", firstMsg.person?.name?.toString())
            assertEquals(listOf("convo-large-all"), enqueuedConversations)
            verify(exactly = 1) { handler.sdkManager.onContentFreePushWake(aliceHash, "convo-large-all") }
        }

    @Test
    fun `MLSSyncWorker immediate sync request sets connected network constraint and conversationId`() {
        val request = MLSSyncWorker.buildImmediateSyncRequest("convo-sync-1")
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertEquals("convo-sync-1", request.workSpec.input.getString(MLSSyncWorker.KEY_CONVERSATION_ID))
    }
}
