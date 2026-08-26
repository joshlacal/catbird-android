package blue.catbird.feature.composer.interactionsettings

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.ThreadViewPrefs
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyGraphGetListsOutput
import blue.catbird.petrel.generated.getLists
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

import blue.catbird.util.MainDispatcherRule
import org.junit.Rule

class PostInteractionDefaultsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)

    private fun samplePrefs(postInteractionSettings: AppBskyActorDefsPostInteractionSettingsPref? = null) =
        PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(postInteractionSettings = postInteractionSettings)

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyGraphGetListsKt")
        every { sessionManager.getSession() } returns null
    }

    @Test
    fun `save writes empty allow for nobody and re-baselines canSave`() = runTest {
        val prefsFlow = MutableStateFlow(samplePrefs(postInteractionSettings = null))
        every { preferencesRepository.preferences } returns prefsFlow
        coEvery { preferencesRepository.setPostInteractionSettings(any(), any()) } returns Result.success(Unit)

        val vm = PostInteractionDefaultsViewModel(preferencesRepository, atProtoClient, sessionManager)

        assertFalse(vm.uiState.value.canSave)

        // Change settings
        vm.onChange(listOf(ThreadgateSetting.Nobody), quotesDisabled = true)
        assertTrue(vm.uiState.value.canSave)

        vm.save()

        coVerify {
            preferencesRepository.setPostInteractionSettings(
                match { it?.isEmpty() == true },
                match { it?.size == 1 },
            )
        }

        assertFalse(vm.uiState.value.canSave)
        assertNull(vm.uiState.value.error)
    }
}
