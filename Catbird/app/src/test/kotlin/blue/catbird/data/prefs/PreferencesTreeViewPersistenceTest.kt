package blue.catbird.data.prefs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsFeedViewPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsThreadViewPref
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesOutput
import blue.catbird.petrel.generated.AppBskyActorPutPreferencesInput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Tree view has no lexicon field, so it is stored locally per account and must survive
 * restarts, server refreshes and unrelated preference writes without leaking across accounts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PreferencesTreeViewPersistenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val dao = mockk<PreferencesCacheDao>(relaxed = true)
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val authFlow = MutableStateFlow<AuthState>(AuthState.Authenticated(ALICE))
    private val putSlot = slot<AppBskyActorPutPreferencesInput>()

    @Before
    fun setup() {
        every { authRepository.authState } returns authFlow
        coEvery { dao.get(any()) } returns null
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorGetPreferencesKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorPutPreferencesKt")
        val serverPrefs =
            listOf<AppBskyActorDefsPreferencesPreferencesUnion>(
                AppBskyActorDefsPreferencesPreferencesUnion.ThreadViewPref(AppBskyActorDefsThreadViewPref(sort = "oldest")),
                // A server feed pref marks legacy local-settings migration as already done.
                AppBskyActorDefsPreferencesPreferencesUnion.FeedViewPref(AppBskyActorDefsFeedViewPref(feed = "home")),
            )
        coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns
            ATProtoResponse(responseCode = 200, data = AppBskyActorGetPreferencesOutput(preferences = serverPrefs), errorBody = null)
        coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } returns
            ATProtoResponse(responseCode = 200, data = Unit, errorBody = null)
    }

    private fun newRepo() =
        PreferencesRepository(
            context = context,
            atProtoClient = atProtoClient,
            dao = dao,
            authRepository = authRepository,
            settingsRepository = settingsRepository,
            scope = TestScope(UnconfinedTestDispatcher()),
        )

    private fun PreferencesRepository.treeView() = preferences.value.threadViewPrefs.treeViewEnabled

    @Test
    fun treeView_survivesRefreshUnrelatedWriteAndRestart() =
        runTest {
            val repo = newRepo()
            assertFalse(repo.treeView())

            repo.setThreadViewPrefs(treeViewEnabled = true).getOrThrow()
            assertTrue(repo.treeView())
            coVerify(exactly = 0) { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) }

            repo.refresh().getOrThrow()
            assertTrue("server refresh must not reset tree view", repo.treeView())

            repo.setThreadViewPrefs(sort = "newest").getOrThrow()
            assertTrue("unrelated write must not reset tree view", repo.treeView())
            assertEquals("newest", repo.preferences.value.threadViewPrefs.sort)
            val writtenThreadPref =
                putSlot.captured.preferences
                    .filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.ThreadViewPref>()
                    .single()
            assertEquals("sort still syncs to the server", "newest", writtenThreadPref.value.sort)

            // Restart: a fresh repository loads for the same account.
            val restarted = newRepo()
            assertTrue("tree view survives restart", restarted.treeView())
        }

    @Test
    fun treeView_isIsolatedPerAccount() =
        runTest {
            val repo = newRepo()
            repo.setThreadViewPrefs(treeViewEnabled = true).getOrThrow()
            assertTrue(repo.treeView())

            authFlow.value = AuthState.Authenticated(BOB)
            assertFalse("account B must not inherit account A tree view", repo.treeView())
            repo.setThreadViewPrefs(treeViewEnabled = false).getOrThrow()

            authFlow.value = AuthState.Authenticated(ALICE)
            assertTrue("switching back restores account A tree view", repo.treeView())
        }

    private companion object {
        const val ALICE = "did:plc:treealice"
        const val BOB = "did:plc:treebob"
    }
}
