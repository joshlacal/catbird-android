package blue.catbird.feature.settings

import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.LocalWipeOutcome
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.DarkThemeStyle
import blue.catbird.data.settings.FeatureFlags
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.ThemeMode
import blue.catbird.data.settings.UiPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsHomeViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun stubSettingsRepository(
        uiPrefs: UiPreferences = UiPreferences(),
        appLanguage: String = "",
        primaryLanguage: String = "en",
        selectedAppIcon: String = "default",
        notifyFlags: List<Boolean> = List(7) { true },
    ): SettingsRepository {
        val repo = mockk<SettingsRepository>(relaxed = true)
        every { repo.uiPreferences } returns uiPrefs
        every { repo.observeUiPreferences() } returns flowOf(uiPrefs)
        every { repo.appLanguage } returns appLanguage
        every { repo.observeAppLanguage() } returns flowOf(appLanguage)
        every { repo.primaryLanguage } returns primaryLanguage
        every { repo.observePrimaryLanguage() } returns flowOf(primaryLanguage)
        every { repo.selectedAppIcon } returns selectedAppIcon
        every { repo.observeSelectedAppIcon() } returns flowOf(selectedAppIcon)
        every { repo.notifyLikes } returns notifyFlags[0]
        every { repo.notifyReposts } returns notifyFlags[1]
        every { repo.notifyFollows } returns notifyFlags[2]
        every { repo.notifyMentions } returns notifyFlags[3]
        every { repo.notifyReplies } returns notifyFlags[4]
        every { repo.notifyQuotes } returns notifyFlags[5]
        every { repo.notifyDirectMessages } returns notifyFlags[6]
        every { repo.observeNotifyLikes() } returns flowOf(notifyFlags[0])
        every { repo.observeNotifyReposts() } returns flowOf(notifyFlags[1])
        every { repo.observeNotifyFollows() } returns flowOf(notifyFlags[2])
        every { repo.observeNotifyMentions() } returns flowOf(notifyFlags[3])
        every { repo.observeNotifyReplies() } returns flowOf(notifyFlags[4])
        every { repo.observeNotifyQuotes() } returns flowOf(notifyFlags[5])
        every { repo.observeNotifyDirectMessages() } returns flowOf(notifyFlags[6])
        return repo
    }

    @Test
    fun `signOutAll signs out every saved account by name`() =
        runTest(testDispatcher) {
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.accounts } returns
                MutableStateFlow(
                    listOf(Account("did:plc:a"), Account("did:plc:b"), Account("did:plc:c")),
                )
            every { accountManager.currentDid } returns MutableStateFlow<String?>("did:plc:a")
            val authRepository = mockk<AuthRepository>(relaxed = true)
            coEvery { authRepository.logoutAccount(any()) } returns LocalWipeOutcome.Complete
            coEvery { authRepository.logout() } returns LocalWipeOutcome.Complete
            val profileRepository = mockk<ProfileRepository>()
            coEvery { profileRepository.getProfile(any()) } returns Result.failure(IllegalStateException("offline"))
            val viewModel =
                SettingsHomeViewModel(
                    accountManager = accountManager,
                    profileRepository = profileRepository,
                    authRepository = authRepository,
                    featureFlags = mockk<FeatureFlags>(relaxed = true),
                    settingsRepository = stubSettingsRepository(),
                )

            var done = false
            viewModel.signOutAll { done = true }
            advanceUntilIdle()

            assertTrue(done)
            coVerifyOrder {
                authRepository.logoutAccount("did:plc:a")
                authRepository.logoutAccount("did:plc:b")
                authRepository.logoutAccount("did:plc:c")
                authRepository.logout()
            }
            // Moving the selection never chose which account a sign-out acts on; it only looked
            // as if it did, and left every account after the first signed in at the gateway.
            coVerify(exactly = 0) { accountManager.setCurrent(any()) }
            coVerify(exactly = 0) { authRepository.logoutCurrentAccount() }
        }

    @Test
    fun `uiState exposes formatted preference summaries from SettingsRepository`() =
        runTest(testDispatcher) {
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.accounts } returns MutableStateFlow(emptyList())
            every { accountManager.currentDid } returns MutableStateFlow(null)
            val profileRepository = mockk<ProfileRepository>(relaxed = true)
            val settingsRepository =
                stubSettingsRepository(
                    uiPrefs =
                        UiPreferences(
                            themeMode = ThemeMode.DARK,
                            darkThemeStyle = DarkThemeStyle.DARK,
                            accentColor = AccentChoice.Brand("catbird"),
                            increaseContrast = true,
                        ),
                    appLanguage = "en",
                    primaryLanguage = "en",
                    selectedAppIcon = "dark",
                    notifyFlags = listOf(true, true, true, true, true, true, true),
                )

            val viewModel =
                SettingsHomeViewModel(
                    accountManager = accountManager,
                    profileRepository = profileRepository,
                    authRepository = mockk<AuthRepository>(relaxed = true),
                    featureFlags = mockk<FeatureFlags>(relaxed = true),
                    settingsRepository = settingsRepository,
                )

            val state = viewModel.uiState.value
            assertEquals("True Black · Catbird Blue", state.appearanceSummary)
            assertEquals("High contrast", state.accessibilitySummary)
            assertEquals("English", state.languagesSummary)
            assertEquals("Dark", state.appIconSummary)
            assertEquals("All enabled", state.notificationsSummary)
        }

    @Test
    fun `format helpers handle Dim, Dynamic, partial notifications, and fallback language`() {
        assertEquals(
            "Dim · Dynamic",
            formatAppearanceSummary(
                UiPreferences(
                    themeMode = ThemeMode.DARK,
                    darkThemeStyle = DarkThemeStyle.DIM,
                    accentColor = AccentChoice.Dynamic,
                ),
            ),
        )
        assertEquals("Standard", formatAccessibilitySummary(UiPreferences()))
        assertEquals("English", formatLanguagesSummary(appLanguage = "", primaryLanguage = "en"))
        assertEquals("Muted", formatNotificationsSummary(List(7) { false }))
        assertEquals("3 of 7 enabled", formatNotificationsSummary(listOf(true, true, true, false, false, false, false)))
    }
}
