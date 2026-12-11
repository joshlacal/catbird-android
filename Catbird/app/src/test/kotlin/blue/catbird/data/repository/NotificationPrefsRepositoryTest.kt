package blue.catbird.data.repository

import android.content.Context
import android.content.SharedPreferences
import blue.catbird.data.auth.AccountManager
import blue.catbird.domain.model.NotificationReason
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyNotificationDefsChatPreference
import blue.catbird.petrel.generated.AppBskyNotificationDefsFilterablePreference
import blue.catbird.petrel.generated.AppBskyNotificationDefsPreference
import blue.catbird.petrel.generated.AppBskyNotificationDefsPreferences
import blue.catbird.petrel.generated.AppBskyNotificationPutPreferencesV2Input
import blue.catbird.petrel.generated.AppBskyNotificationPutPreferencesV2Output
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferencesV2
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPrefsRepositoryTest {
    private val context = mockk<Context>(relaxed = true)
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val sharedPrefs = mockk<SharedPreferences>(relaxed = true)
    private val currentDidFlow = MutableStateFlow<String?>("did:plc:me")

    private val testDispatcher = StandardTestDispatcher()
    private val appScope = kotlinx.coroutines.CoroutineScope(testDispatcher + kotlinx.coroutines.SupervisorJob())

    private lateinit var repo: NotificationPrefsRepositoryImpl

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationPutPreferencesV2Kt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationGetPreferencesKt")
        every { accountManager.currentDid } returns currentDidFlow
        every { context.getSharedPreferences(any(), any()) } returns sharedPrefs
        every { sharedPrefs.getString(any(), any()) } returns null

        repo =
            NotificationPrefsRepositoryImpl(
                context = context,
                atProtoClient = client,
                accountManager = accountManager,
                scope = appScope,
            )
    }

    @org.junit.After
    fun tearDown() {
        appScope.cancel()
    }

    private fun sampleDefs() =
        AppBskyNotificationDefsPreferences(
            chat = AppBskyNotificationDefsChatPreference(include = "all", push = true),
            follow = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            like = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            likeViaRepost = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            mention = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            quote = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            reply = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            repost = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            repostViaRepost = AppBskyNotificationDefsFilterablePreference(include = "all", list = true, push = true),
            starterpackJoined = AppBskyNotificationDefsPreference(list = true, push = true),
            subscribedPost = AppBskyNotificationDefsPreference(list = true, push = true),
            unverified = AppBskyNotificationDefsPreference(list = true, push = true),
            verified = AppBskyNotificationDefsPreference(list = true, push = true),
        )

    @Test
    fun `removing verification updates only its own preference`() =
        runTest(testDispatcher) {
            val inputSlot = slot<AppBskyNotificationPutPreferencesV2Input>()
            coEvery {
                client.app.bsky.notification
                    .putPreferencesV2(capture(inputSlot))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyNotificationPutPreferencesV2Output(preferences = sampleDefs()),
                )

            val result =
                repo.update(
                    PrefCategory.UNVERIFIED,
                    NotificationPref(push = false, list = true, include = null),
                )
            advanceUntilIdle()

            assertTrue(result.isSuccess)
            val input = inputSlot.captured
            assertNull(input.starterpackJoined)
            assertNull(input.verified)
            assertEquals(false, input.unverified?.push)
            assertNull(input.like)
        }

    @Test
    fun `legacy cache expands the combined preference until the server can refresh`() =
        runTest(testDispatcher) {
            every { sharedPrefs.getString("prefs_json", null) } returns
                """{"EVERYTHING_ELSE":{"push":false,"list":true},"VERIFIED":{"push":true,"list":false}}"""
            coEvery {
                client.app.bsky.notification
                    .getPreferences(any())
            } throws IllegalStateException("offline")
            advanceUntilIdle()

            val prefs = repo.preferences.value.orEmpty()
            assertEquals(NotificationPref(push = false, list = true), prefs[PrefCategory.STARTER_PACK_JOINED])
            assertEquals(NotificationPref(push = false, list = true), prefs[PrefCategory.UNVERIFIED])
            assertEquals(NotificationPref(push = true, list = false), prefs[PrefCategory.VERIFIED])
        }

    @Test
    fun `like update sends single partial field in putPreferencesV2`() =
        runTest(testDispatcher) {
            val inputSlot = slot<AppBskyNotificationPutPreferencesV2Input>()
            coEvery {
                client.app.bsky.notification
                    .putPreferencesV2(capture(inputSlot))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyNotificationPutPreferencesV2Output(preferences = sampleDefs()),
                )

            val result =
                repo.update(
                    PrefCategory.LIKE,
                    NotificationPref(push = true, list = false, include = PrefInclude.FOLLOWS),
                )
            advanceUntilIdle()

            assertTrue(result.isSuccess)
            val input = inputSlot.captured
            assertNotNull(input.like)
            assertEquals(true, input.like?.push)
            assertEquals(false, input.like?.list)
            assertEquals("follows", input.like?.include)
            assertNull(input.starterpackJoined)
            assertNull(input.repost)
        }

    @Test
    fun `isPushEnabled respects updated preference`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            coEvery {
                client.app.bsky.notification
                    .putPreferencesV2(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyNotificationPutPreferencesV2Output(
                            preferences =
                                sampleDefs().copy(
                                    like = sampleDefs().like.copy(push = false),
                                ),
                        ),
                )

            repo.update(
                PrefCategory.LIKE,
                NotificationPref(push = false, list = true, include = PrefInclude.ALL),
            )
            advanceUntilIdle()

            val isLikeEnabled = repo.isPushEnabled(NotificationReason.LIKE)
            val isRepostEnabled = repo.isPushEnabled(NotificationReason.REPOST)

            assertEquals(false, isLikeEnabled)
            assertEquals(true, isRepostEnabled)
        }
}
