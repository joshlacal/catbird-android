package blue.catbird.feature.settings

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.LabelerSubscriptionService
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModerationHomeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val labelerSubscriptionService = mockk<LabelerSubscriptionService>()

    private val prefsFlow = MutableStateFlow(
        PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
            moderationPrefs = ModerationPrefs(
                adultContentEnabled = false,
                labels = emptyMap(),
                labelersPrefs = emptyMap(),
                labelers = listOf("did:plc:ok", "did:plc:gone", BSKY_MODERATION_DID),
                mutedWords = emptyList(),
                hiddenPosts = emptySet()
            )
        )
    )

    private fun sampleLabeler(did: String) = LabelerView(
        uri = "at://$did/app.bsky.labeler.service/self",
        did = did,
        handle = "labeler",
        displayName = "Labeler",
        description = null,
        avatarUrl = null,
        likeCount = 0,
        likeUri = null,
        labelValues = emptyList(),
        definitions = emptyList(),
        reasonTypes = null,
        subjectTypes = null,
        subjectCollections = null,
        isAppLabeler = did == BSKY_MODERATION_DID,
        isRegionallyMandated = false
    )

    private val labelersFlow = MutableStateFlow<List<LabelerView>>(listOf(sampleLabeler("did:plc:ok")))

    private lateinit var viewModel: ModerationHomeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns prefsFlow
        every { labelerSubscriptionService.myLabelers } returns labelersFlow
        viewModel = ModerationHomeViewModel(preferencesRepository, labelerSubscriptionService)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `unavailable labelers computed from prefs minus fetched minus mandated`() = runTest {
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value

        assertFalse(state.isLoading)
        assertEquals(listOf("did:plc:gone"), state.unavailableLabelerDids)
    }
}
