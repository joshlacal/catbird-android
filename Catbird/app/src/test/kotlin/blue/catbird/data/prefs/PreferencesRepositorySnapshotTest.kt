package blue.catbird.data.prefs

import android.content.Context
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsInterestsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesOutput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesRepositorySnapshotTest {
    private val context = mockk<Context>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val dao = mockk<PreferencesCacheDao>(relaxed = true)
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private val authFlow = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:testuser123"))

    @Before
    fun setup() {
        every { authRepository.authState } returns authFlow
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorGetPreferencesKt")
    }

    @Test
    fun preferencesSnapshot_clears_on_account_switch_and_publishes_identical_preferences_for_new_account() =
        runTest {
            val sharedSportsRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref(
                        AppBskyActorDefsInterestsPref(tags = listOf("sports")),
                    ),
                )
            val releaseBobFetch = CompletableDeferred<Unit>()
            coEvery { dao.get(any()) } returns null
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                val activeDid = (authFlow.value as? AuthState.Authenticated)?.did
                if (activeDid == "did:plc:otheruser456") {
                    releaseBobFetch.await()
                }
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(sharedSportsRaw), null)
            }

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            val aliceSnapshot = repo.preferencesSnapshot.value
            assertEquals("did:plc:testuser123", aliceSnapshot?.accountDid)
            assertEquals(listOf("sports"), aliceSnapshot?.preferences?.interests)

            // Switch to Bob while Bob's preferences are still loading: snapshot must clear immediately
            authFlow.value = AuthState.Authenticated("did:plc:otheruser456")
            assertNull(repo.preferencesSnapshot.value)

            // Bob's preferences happen to be identical ([sports]): snapshot publishes with Bob's DID
            releaseBobFetch.complete(Unit)
            val bobSnapshot = repo.preferencesSnapshot.value
            assertEquals("did:plc:otheruser456", bobSnapshot?.accountDid)
            assertEquals(listOf("sports"), bobSnapshot?.preferences?.interests)

            // Sign out clears snapshot
            authFlow.value = AuthState.Unauthenticated
            assertNull(repo.preferencesSnapshot.value)
        }
}
