package blue.catbird.services.moderation

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.ModerationPrefs
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModerationStateProviderTest {

    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository = mockk<PreferencesRepository>()
    private val definitionsRepository = mockk<LabelerDefinitionsRepository>()
    private val accountManager = mockk<AccountManager>()

    private val prefsFlow = MutableStateFlow(
        PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
            moderationPrefs = ModerationPrefs(
                adultContentEnabled = false,
                labels = emptyMap(),
                labelersPrefs = emptyMap(),
                labelers = emptyList(),
                mutedWords = emptyList(),
                hiddenPosts = emptySet()
            )
        )
    )
    private val labelDefsFlow = MutableStateFlow<Map<String, Map<String, InterpretedLabelDefinition>>>(emptyMap())
    private val currentDidFlow = MutableStateFlow<String?>(null)

    private lateinit var provider: ModerationStateProvider

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns prefsFlow
        every { definitionsRepository.labelDefs } returns labelDefsFlow
        every { accountManager.currentDid } returns currentDidFlow
        provider = ModerationStateProvider(
            preferencesRepository,
            definitionsRepository,
            accountManager,
            CoroutineScope(testDispatcher)
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `ready is false when bsky labeler not present and true when present`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(provider.ready.value)

        labelDefsFlow.value = mapOf(BSKY_MODERATION_DID to emptyMap())
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(provider.ready.value)
    }
}
