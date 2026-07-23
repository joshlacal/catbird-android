package blue.catbird.feature.settings

import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppearanceSettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)

    private val themeFlow = MutableStateFlow(ThemeMode.SYSTEM)
    private val textSizeFlow = MutableStateFlow(TextSize.DEFAULT)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { settingsRepository.observeTheme() } returns themeFlow
        every { settingsRepository.observeTextSize() } returns textSizeFlow
        every { settingsRepository.themeMode } returns ThemeMode.SYSTEM
        every { settingsRepository.textSize } returns TextSize.DEFAULT
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial uiState matches values from settingsRepository`() = runTest {
        val viewModel = AppearanceSettingsViewModel(settingsRepository)
        advanceUntilIdle()
        assertEquals(ThemeMode.SYSTEM, viewModel.uiState.value.themeMode)
        assertEquals(TextSize.DEFAULT, viewModel.uiState.value.textSize)
    }

    @Test
    fun `uiState updates when repository flows emit new values`() = runTest {
        val viewModel = AppearanceSettingsViewModel(settingsRepository)
        // stateIn(WhileSubscribed) needs an active collector for upstream to run.
        val collector = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        themeFlow.value = ThemeMode.DARK
        textSizeFlow.value = TextSize.LARGE
        advanceUntilIdle()

        assertEquals(ThemeMode.DARK, viewModel.uiState.value.themeMode)
        assertEquals(TextSize.LARGE, viewModel.uiState.value.textSize)
        collector.cancel()
    }

    @Test
    fun `setThemeMode delegates to SettingsRepository`() = runTest {
        val viewModel = AppearanceSettingsViewModel(settingsRepository)
        viewModel.setThemeMode(ThemeMode.LIGHT)

        verify { settingsRepository.themeMode = ThemeMode.LIGHT }
    }

    @Test
    fun `setTextSize delegates to SettingsRepository`() = runTest {
        val viewModel = AppearanceSettingsViewModel(settingsRepository)
        viewModel.setTextSize(TextSize.SMALL)

        verify { settingsRepository.textSize = TextSize.SMALL }
    }
}
