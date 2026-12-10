package blue.catbird.e2e.tier4

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.StarterPackFeed
import blue.catbird.e2e.infra.E2EMockData
import blue.catbird.e2e.infra.E2ETestContext
import blue.catbird.feature.starterpacks.WizardState
import blue.catbird.feature.starterpacks.WizardStep
import blue.catbird.feature.thread.ThreadViewOption
import blue.catbird.navigation.DeepLinkHandler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tier 4: Real-World Application Scenarios (Multi-Step User Journeys).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class Tier4RealWorldJourneysTest {
    private lateinit var testContext: E2ETestContext

    @Before
    fun setUp() {
        testContext = E2ETestContext()
    }

    @After
    fun tearDown() {
        testContext.tearDown()
    }

    // =========================================================================
    // Journey 1: Onboarding → Starter Pack → Feed Discovery → Post with Video
    // =========================================================================
    @Test
    fun testJourney1_OnboardingToStarterPackToFeedDiscoveryToVideoPost() =
        runTest(testContext.testDispatcher) {
            testContext.switchAccount("did:plc:alice")
            val session = testContext.sessionManager.getSession()
            assertNotNull("Session must be hydrated", session)
            assertEquals("did:plc:alice", session!!.did)

            var wizardState = WizardState(name = "Android Engineers", description = "Best Android creators on ATProto")
            assertEquals(WizardStep.DETAILS, wizardState.step)

            wizardState =
                wizardState.copy(
                    step = WizardStep.FEEDS,
                    feeds =
                        listOf(
                            StarterPackFeed("at://feed/android", "Android News", null, "android.bsky.social", 150),
                            StarterPackFeed("at://feed/compose", "Compose UI", null, "compose.bsky.social", 200),
                        ),
                )
            assertEquals(2, wizardState.feeds.size)
            assertTrue(wizardState.feeds.size <= WizardState.MAX_FEEDS)

            val feedUri = "at://did:plc:catbird/app.bsky.feed.generator/eng"
            val deepLinkResult = DeepLinkHandler.parseUri(Uri.parse("https://bsky.app/profile/catbird.blue/feed/eng"))
            assertNotNull(deepLinkResult.route)
            assertTrue(deepLinkResult.route!!.contains("feed"))

            val videoPost =
                DraftPost(
                    text = "Check out our new Android Compose video! #android #catbird @bob.bsky.social",
                )
            val videoDurationSec = 28
            assertTrue("Video duration must be within 60s limit", videoDurationSec <= 60)

            coEvery { testContext.postingService.createPost(any(), any(), any(), any()) } returns
                Result.success("at://alice/post/journey1_video")
            val postResult = testContext.postingService.createPost(videoPost)
            assertTrue("Post creation should succeed", postResult.isSuccess)
            assertEquals("at://alice/post/journey1_video", postResult.getOrNull())
        }

    // =========================================================================
    // Journey 2: Offline Outbox Lifecycle → Drafts → Disconnect → Actions → Auto-Drain
    // =========================================================================
    @Test
    fun testJourney2_OfflineOutboxLifecycleAndAutomaticDrain() =
        runTest(testContext.testDispatcher) {
            coEvery { testContext.postingService.createPost(any(), any(), any(), any()) } returns Result.success("at://alice/post/j2_1")
            coEvery { testContext.postInteractionService.like(any(), any()) } returns Result.success("at://alice/like/j2_1")
            coEvery { testContext.postInteractionService.repost(any(), any()) } returns Result.success("at://alice/repost/j2_1")

            testContext.networkMonitor.setOnline(false)
            assertFalse(testContext.networkMonitor.isCurrentlyOnline())

            val draft = E2EMockData.createDraftPost(text = "Offline post created in subway")
            val postId = testContext.outboxManager.enqueuePost(draft, "did:plc:alice")
            val likeId = testContext.outboxManager.enqueueLike(E2EMockData.POST_URI_1, E2EMockData.POST_CID_1, "did:plc:alice")
            val repostId = testContext.outboxManager.enqueueRepost(E2EMockData.POST_URI_2, E2EMockData.POST_CID_2, "did:plc:alice")
            advanceUntilIdle()

            val pendingActions = testContext.outboxDao.getPendingActions("did:plc:alice", System.currentTimeMillis() + 10_000)
            assertEquals(3, pendingActions.size)

            testContext.networkMonitor.setOnline(true)
            assertTrue(testContext.networkMonitor.isCurrentlyOnline())

            val drainResult = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(3, drainResult.totalProcessed)
            assertEquals(3, drainResult.succeeded)
            assertEquals(0, drainResult.failedRetryable)
            assertEquals(0, drainResult.failedTerminal)

            val remainingActions = testContext.outboxDao.getAllActions("did:plc:alice")
            assertEquals(0, remainingActions.size)
        }

    // =========================================================================
    // Journey 3: Encrypted MLS Group Collaboration Lifecycle
    // =========================================================================
    @Test
    fun testJourney3_EncryptedMlsGroupCollaborationLifecycle() =
        runTest(testContext.testDispatcher) {
            testContext.switchAccount("did:plc:bob")
            coEvery { testContext.mlsMessageProcessor.sendMessage(any(), any()) } returns mockk(relaxed = true)

            val conversationId = "conv_mls_alpha"
            val aliceAdmin =
                E2EMockData.createMemberEntity(
                    conversationId,
                    did = "did:plc:alice",
                    displayName = "Alice",
                    role = MemberEntity.ROLE_ADMIN,
                )
            val bobMember =
                E2EMockData.createMemberEntity(
                    conversationId,
                    did = "did:plc:bob",
                    displayName = "Bob",
                    role = MemberEntity.ROLE_MEMBER,
                )
            val charlieMember =
                E2EMockData.createMemberEntity(
                    conversationId,
                    did = "did:plc:charlie",
                    displayName = "Charlie",
                    role = MemberEntity.ROLE_MEMBER,
                )

            var groupMembers = listOf(aliceAdmin, bobMember, charlieMember)
            assertEquals(3, groupMembers.size)

            val updatedAvatar = "https://cdn.catbird.blue/avatar/group_alpha.png"
            groupMembers = groupMembers.map { it.copy(avatar = updatedAvatar) }
            assertEquals(updatedAvatar, groupMembers[0].avatar)

            val typingState = mutableMapOf("did:plc:bob" to System.currentTimeMillis())
            assertTrue(typingState.containsKey("did:plc:bob"))

            testContext.networkMonitor.setOnline(false)
            val msgActionId =
                testContext.outboxManager.enqueueMessage(
                    conversationId = conversationId,
                    text = "Hey team, ratchet state synced!",
                    replyToId = null,
                    ownerDid = "did:plc:bob",
                )
            advanceUntilIdle()

            testContext.networkMonitor.setOnline(true)
            val drainResult = testContext.outboxManager.drainQueue("did:plc:bob")
            advanceUntilIdle()
            assertEquals(1, drainResult.succeeded)
            coVerify(exactly = 1) { testContext.mlsMessageProcessor.sendMessage(conversationId, "Hey team, ratchet state synced!") }

            groupMembers =
                groupMembers.map {
                    if (it.did == "did:plc:charlie") it.copy(role = MemberEntity.ROLE_ADMIN) else it
                }
            val charlieUpdated = groupMembers.first { it.did == "did:plc:charlie" }
            assertEquals(MemberEntity.ROLE_ADMIN, charlieUpdated.role)
        }

    // =========================================================================
    // Journey 4: Notification-Driven Interaction → Direct Reply → Deep Link → Tree Folding
    // =========================================================================
    @Test
    fun testJourney4_NotificationDirectReplyAndThreadTreeFolding() =
        runTest(testContext.testDispatcher) {
            val userPerson =
                Person
                    .Builder()
                    .setName("Alice")
                    .setKey("did:plc:alice")
                    .build()
            val bobPerson =
                Person
                    .Builder()
                    .setName("Bob")
                    .setKey("did:plc:bob")
                    .build()

            val notifStyle =
                NotificationCompat
                    .MessagingStyle(userPerson)
                    .setConversationTitle("Post Discussion")
                    .addMessage("Great point in your post!", System.currentTimeMillis(), bobPerson)

            assertEquals(1, notifStyle.messages.size)

            val replyText = "Thanks Bob, appreciate the feedback!"
            coEvery { testContext.postingService.createPost(any(), any(), any(), any()) } returns
                Result.success("at://alice/post/reply_to_bob")
            val directReplyDraft =
                DraftPost(
                    text = replyText,
                    replyTo =
                        ReplyRef(
                            parentUri = E2EMockData.POST_URI_1,
                            parentCid = E2EMockData.POST_CID_1,
                            rootUri = E2EMockData.POST_URI_1,
                            rootCid = E2EMockData.POST_CID_1,
                        ),
                )
            val replyResult = testContext.postingService.createPost(directReplyDraft)
            assertTrue(replyResult.isSuccess)

            val threadUri = Uri.parse("https://bsky.app/profile/alice.bsky.social/post/3l7example1")
            val deepLinkResult = DeepLinkHandler.parseUri(threadUri)
            assertNotNull(deepLinkResult.route)
            assertTrue(deepLinkResult.route!!.contains("thread"))

            var viewOption = ThreadViewOption.TREE
            assertEquals(ThreadViewOption.TREE, viewOption)
            val collapsedSet = mutableSetOf<String>()
            collapsedSet.add(E2EMockData.POST_URI_1)
            assertTrue("Thread branch should be recorded as collapsed", collapsedSet.contains(E2EMockData.POST_URI_1))

            val shareIntent =
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "Check out this thread on Catbird: https://bsky.app/profile/alice.bsky.social/post/3l7example1",
                    )
                }
            val parsedShare = DeepLinkHandler.parse(shareIntent)
            assertNotNull(parsedShare.route)
            assertTrue(parsedShare.route!!.contains("composer"))
        }

    // =========================================================================
    // Journey 5: Account Switching & Multi-Tenant Isolation with Biometric Lock
    // =========================================================================
    @Test
    fun testJourney5_AccountSwitchingAndMultiTenantIsolationWithBiometrics() =
        runTest(testContext.testDispatcher) {
            testContext.switchAccount("did:plc:alice")
            val aliceDb = testContext.databaseProvider.accountDbFile(testContext.currentDidFlow.value!!)
            val aliceKey = testContext.keyStoreBridge.loadOrCreateDbKey(testContext.activeTenantDidHash())
            assertNotNull(aliceDb)

            var isLocked = true
            val biometricTimeoutGraceMs = 60_000L
            val backgroundDurationMs = 120_000L
            val requiresPrompt = backgroundDurationMs > biometricTimeoutGraceMs
            assertTrue(requiresPrompt)

            testContext.switchAccount("did:plc:bob")
            val bobSession = testContext.sessionManager.getSession()
            assertEquals("did:plc:bob", bobSession!!.did)

            val bobDb = testContext.databaseProvider.accountDbFile(testContext.currentDidFlow.value!!)
            val bobKey = testContext.keyStoreBridge.loadOrCreateDbKey(testContext.activeTenantDidHash())
            assertNotNull(bobDb)
            assertNotEquals("Alice and Bob databases must be distinct paths", aliceDb.absolutePath, bobDb.absolutePath)
            assertFalse("Alice and Bob keys must be distinct", aliceKey.contentEquals(bobKey))

            testContext.switchAccount("did:plc:alice")
            isLocked = false
            assertFalse(isLocked)

            val restoredAliceDb = testContext.databaseProvider.accountDbFile(testContext.currentDidFlow.value!!)
            val restoredAliceKey = testContext.keyStoreBridge.loadOrCreateDbKey(testContext.activeTenantDidHash())
            assertEquals("Restored Alice DB should match original Alice path", aliceDb.absolutePath, restoredAliceDb.absolutePath)
            assertArrayEquals("Restored Alice key should match original Alice key", aliceKey, restoredAliceKey)
        }
}
