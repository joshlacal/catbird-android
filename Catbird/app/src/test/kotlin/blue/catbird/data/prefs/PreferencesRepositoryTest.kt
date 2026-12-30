package blue.catbird.data.prefs

import android.content.Context
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsAdultContentPref
import blue.catbird.petrel.generated.AppBskyActorDefsContentLabelPref
import blue.catbird.petrel.generated.AppBskyActorDefsInterestsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesRepositoryTest {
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
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorPutPreferencesKt")
    }

    @Test
    fun setContentLabelPref_round_trips_through_putPreferences_and_preserves_unknown_prefs() =
        runTest {
            val unknown =
                AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(
                    buildJsonObject { put("customField", "xyz") },
                )
            val initialRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.AdultContentPref(
                        AppBskyActorDefsAdultContentPref(enabled = false),
                    ),
                    unknown,
                )

            val getOutput = AppBskyActorGetPreferencesOutput(preferences = initialRaw)
            val getResp = ATProtoResponse(responseCode = 200, data = getOutput, errorBody = null)

            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns getResp

            val putSlot = slot<AppBskyActorPutPreferencesInput>()
            val putResp = ATProtoResponse<Unit>(responseCode = 200, data = Unit, errorBody = null)
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } returns putResp

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            repo.setContentLabelPref("nudity", LabelPreference.HIDE, labelerDid = null).getOrThrow()

            val written = putSlot.captured.preferences
            assertTrue(
                "Unexpected preference should survive mutation",
                written.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected },
            )

            val contentLabels = written.filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref>()
            val nudityLabel = contentLabels.find { it.value.label == "nudity" }
            assertEquals("hide", nudityLabel?.value?.visibility)
        }

    @Test
    fun setInterests_with_expectedDid_writes_for_matching_account_and_preserves_legacy_tags_and_unknown_prefs() =
        runTest {
            val unknown =
                AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(
                    buildJsonObject { put("customField", "keep-me") },
                )
            val initialRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref(
                        AppBskyActorDefsInterestsPref(tags = listOf("travel", "news")),
                    ),
                    unknown,
                )
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(initialRaw), null)

            val putSlot = slot<AppBskyActorPutPreferencesInput>()
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } returns
                ATProtoResponse(200, Unit, null)

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            val result = repo.setInterests(listOf("travel", "news", "tech"), expectedDid = "did:plc:testuser123")
            assertTrue(result.isSuccess)
            val writtenInterests =
                putSlot.captured.preferences
                    .filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref>()
                    .single()
                    .value
                    .tags
            assertEquals(listOf("travel", "news", "tech"), writtenInterests)
            assertTrue(putSlot.captured.preferences.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected })
        }

    @Test
    fun setInterests_with_expectedDid_aborts_when_account_switches_before_acquiring_write_mutex() =
        runTest {
            val serverPrefs =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref(
                        AppBskyActorDefsContentLabelPref(label = "nsfw", visibility = "warn"),
                    ),
                )
            val firstGetStarted = CompletableDeferred<Unit>()
            val releaseFirstWrite = CompletableDeferred<Unit>()
            var getCalls = 0

            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                getCalls++
                if (getCalls == 2) {
                    // Call 1 is init refresh(); call 2 is the first mutation holding writeMutex.
                    firstGetStarted.complete(Unit)
                    releaseFirstWrite.await()
                }
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(serverPrefs), null)
            }
            val putInputs = mutableListOf<AppBskyActorPutPreferencesInput>()
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putInputs)) } returns
                ATProtoResponse(200, Unit, null)

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            val holderWrite = async { repo.setAdultContentEnabled(true) }
            firstGetStarted.await()

            // Queue Alice's interests write behind writeMutex
            val queuedInterestsWrite =
                async {
                    repo.setInterests(listOf("tech"), expectedDid = "did:plc:testuser123")
                }

            // Switch active account to Bob before writeMutex is released
            authFlow.value = AuthState.Authenticated("did:plc:otheruser456")
            releaseFirstWrite.complete(Unit)

            assertTrue(holderWrite.await().isSuccess)
            val queuedResult = queuedInterestsWrite.await()
            assertTrue(queuedResult.isFailure)
            assertTrue(queuedResult.exceptionOrNull() is PreferencesAccountChangedException)
            // Only the holder write called putPreferences; Alice's stale setInterests never wrote to Bob
            coVerify(exactly = 1) { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) }
            assertTrue(
                putInputs.none { input ->
                    input.preferences.any { it is AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref }
                },
            )
        }

    @Test
    fun setInterests_with_expectedDid_aborts_before_putPreferences_when_account_switches_during_getPreferences() =
        runTest {
            val serverPrefs =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref(
                        AppBskyActorDefsContentLabelPref(label = "nsfw", visibility = "warn"),
                    ),
                )
            var getCalls = 0
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                getCalls++
                if (getCalls == 2) {
                    authFlow.value = AuthState.Authenticated("did:plc:otheruser456")
                }
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(serverPrefs), null)
            }
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) } returns
                ATProtoResponse(200, Unit, null)

            val repo =
                PreferencesRepository(
                    context = context,
                    atProtoClient = atProtoClient,
                    dao = dao,
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    scope = testScope,
                )

            val result = repo.setInterests(listOf("gaming"), expectedDid = "did:plc:testuser123")
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is PreferencesAccountChangedException)
            coVerify(exactly = 0) { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) }
        }

    @Test
    fun setInterests_with_expectedDid_skips_publish_when_account_switches_during_putPreferences() =
        runTest {
            val bobRaw =
                listOf(
                    AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref(
                        AppBskyActorDefsInterestsPref(tags = listOf("science")),
                    ),
                )
            coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } coAnswers {
                val activeDid = (authFlow.value as? AuthState.Authenticated)?.did
                val raw = if (activeDid == "did:plc:otheruser456") bobRaw else emptyList()
                ATProtoResponse(200, AppBskyActorGetPreferencesOutput(raw), null)
            }
            coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(any()) } coAnswers {
                authFlow.value = AuthState.Authenticated("did:plc:otheruser456")
                ATProtoResponse(200, Unit, null)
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

            val result = repo.setInterests(listOf("gaming"), expectedDid = "did:plc:testuser123")
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is PreferencesAccountChangedException)
            assertEquals(listOf("science"), repo.preferences.value.interests)
        }
}
