package blue.catbird.data.prefs

import android.content.Context
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.local.entities.PreferencesCacheEntity
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsAdultContentPref
import blue.catbird.petrel.generated.AppBskyActorDefsContentLabelPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesOutput
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesParameters
import blue.catbird.petrel.generated.AppBskyActorPutPreferencesInput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    fun setContentLabelPref_round_trips_through_putPreferences_and_preserves_unknown_prefs() = runTest {
        val unknown = AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(
            buildJsonObject { put("customField", "xyz") }
        )
        val initialRaw = listOf(
            AppBskyActorDefsPreferencesPreferencesUnion.AdultContentPref(
                AppBskyActorDefsAdultContentPref(enabled = false)
            ),
            unknown
        )

        val getOutput = AppBskyActorGetPreferencesOutput(preferences = initialRaw)
        val getResp = ATProtoResponse(responseCode = 200, data = getOutput, errorBody = null)

        coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } returns getResp

        val putSlot = slot<AppBskyActorPutPreferencesInput>()
        val putResp = ATProtoResponse<Unit>(responseCode = 200, data = Unit, errorBody = null)
        coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } returns putResp

        val repo = PreferencesRepository(
            context = context,
            atProtoClient = atProtoClient,
            dao = dao,
            authRepository = authRepository,
            settingsRepository = settingsRepository,
            scope = testScope
        )

        repo.setContentLabelPref("nudity", LabelPreference.HIDE, labelerDid = null).getOrThrow()

        val written = putSlot.captured.preferences
        assertTrue("Unexpected preference should survive mutation", written.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected })

        val contentLabels = written.filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref>()
        val nudityLabel = contentLabels.find { it.value.label == "nudity" }
        assertEquals("hide", nudityLabel?.value?.visibility)
    }
}
