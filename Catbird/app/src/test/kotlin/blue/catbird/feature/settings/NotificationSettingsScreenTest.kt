package blue.catbird.feature.settings

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.repository.PrefInclude
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.NotificationReason
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.LocalRequestReauthentication
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [Build.VERSION_CODES.TIRAMISU],
    application = android.app.Application::class,
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class NotificationSettingsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private class FakeNotificationPrefsRepository(
        initialPrefs: Map<PrefCategory, NotificationPref>?,
        var refreshHandler: suspend (MutableStateFlow<Map<PrefCategory, NotificationPref>?>) -> Result<Unit> = {
            Result.success(Unit)
        },
    ) : NotificationPrefsRepository {
        private val _preferences = MutableStateFlow(initialPrefs)
        override val preferences: StateFlow<Map<PrefCategory, NotificationPref>?> = _preferences.asStateFlow()

        private val _isPriorityEnabled = MutableStateFlow(false)
        override val isPriorityEnabled: StateFlow<Boolean> = _isPriorityEnabled.asStateFlow()

        val recordedUpdates = mutableListOf<Pair<PrefCategory, NotificationPref>>()
        var refreshCount = 0

        override suspend fun refresh(): Result<Unit> {
            refreshCount++
            return refreshHandler(_preferences)
        }

        override suspend fun update(
            category: PrefCategory,
            pref: NotificationPref,
        ): Result<Unit> {
            recordedUpdates.add(category to pref)
            val current = _preferences.value.orEmpty().toMutableMap()
            current[category] = pref
            _preferences.value = current
            return Result.success(Unit)
        }

        override suspend fun setPriorityEnabled(enabled: Boolean): Result<Unit> {
            _isPriorityEnabled.value = enabled
            return Result.success(Unit)
        }

        override suspend fun isPushEnabled(reason: NotificationReason): Boolean = true
    }

    private fun renderSettingsScreen(
        fakeRepo: FakeNotificationPrefsRepository,
        onNavigateToActivitySettings: (() -> Unit)? = null,
        onRequestReauth: (() -> Unit)? = null,
    ): NotificationSettingsViewModel {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.observeNotifyDirectMessages() } returns flowOf(true)
        every { settingsRepo.notifyDirectMessages } returns true
        val viewModel = NotificationSettingsViewModel(fakeRepo, settingsRepo)

        composeTestRule.setContent {
            CompositionLocalProvider(LocalRequestReauthentication provides onRequestReauth) {
                CatbirdTheme {
                    NotificationSettingsScreen(
                        onBack = {},
                        onNavigateToActivitySettings = onNavigateToActivitySettings,
                        viewModel = viewModel,
                    )
                }
            }
        }
        return viewModel
    }

    @Test
    fun `preference bottom sheet stays open across multiple edits and closes on Done`() {
        val fakeRepo =
            FakeNotificationPrefsRepository(
                initialPrefs =
                    mapOf(
                        PrefCategory.LIKE to NotificationPref(push = true, list = true, include = PrefInclude.ALL),
                    ),
            )
        renderSettingsScreen(fakeRepo)

        // Open the Likes preference sheet
        composeTestRule.onNodeWithText("Likes").assertIsDisplayed().performClick()

        // 1. Toggle Push notifications off -> saves immediately and keeps sheet open
        composeTestRule
            .onNodeWithText("Push notifications")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.onNodeWithText("In-app notifications").performScrollTo().assertIsDisplayed()

        // 2. Switch From radio option to People I follow -> saves immediately and keeps sheet open
        composeTestRule
            .onNodeWithText("People I follow")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.onNodeWithText("In-app notifications").performScrollTo().assertIsDisplayed()

        // 3. Toggle In-app notifications off -> saves immediately and keeps sheet open
        composeTestRule
            .onNodeWithText("In-app notifications")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule
            .onNodeWithText("Done")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        composeTestRule.runOnIdle {
            assertEquals(
                listOf(
                    PrefCategory.LIKE to NotificationPref(push = false, list = true, include = PrefInclude.ALL),
                    PrefCategory.LIKE to NotificationPref(push = false, list = true, include = PrefInclude.FOLLOWS),
                    PrefCategory.LIKE to NotificationPref(push = false, list = false, include = PrefInclude.FOLLOWS),
                ),
                fakeRepo.recordedUpdates,
            )
        }

        // 4. Tap Done -> dismisses the sheet
        composeTestRule.onNodeWithText("Done").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Push notifications").assertDoesNotExist()
    }

    @Test
    fun `uncached load failure shows error state with working retry while keeping local controls usable`() {
        var activityNavClicked = false
        val fakeRepo =
            FakeNotificationPrefsRepository(
                initialPrefs = null,
                refreshHandler = { Result.failure(UnknownHostException("offline")) },
            )
        renderSettingsScreen(
            fakeRepo = fakeRepo,
            onNavigateToActivitySettings = { activityNavClicked = true },
        )

        composeTestRule.onNodeWithText("Can't connect").assertIsDisplayed()
        composeTestRule.onNodeWithText("Try again").assertIsDisplayed()
        composeTestRule.onNodeWithText("Direct messages").assertIsDisplayed()
        composeTestRule.onNodeWithText("Activity subscription list").assertIsDisplayed().performClick()
        assertTrue(activityNavClicked)

        // Retry succeeds and loads preference items
        fakeRepo.refreshHandler = { prefsFlow ->
            prefsFlow.value = mapOf(PrefCategory.LIKE to NotificationPref(push = true, list = true, include = PrefInclude.ALL))
            Result.success(Unit)
        }
        composeTestRule.onNodeWithText("Try again").performClick()

        composeTestRule.onNodeWithText("Likes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Can't connect").assertDoesNotExist()
    }

    @Test
    fun `uncached auth error shows Sign in again wired to LocalRequestReauthentication`() {
        var reauthRequested = false
        val fakeRepo =
            FakeNotificationPrefsRepository(
                initialPrefs = null,
                refreshHandler = { Result.failure(GatewayException.SessionExpired()) },
            )
        renderSettingsScreen(
            fakeRepo = fakeRepo,
            onRequestReauth = { reauthRequested = true },
        )

        composeTestRule.onNodeWithText("Your session expired. Please sign in again to continue.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Try again").assertDoesNotExist()
        // Tap the "Sign in again" button (title + button both have text, button has click action)
        composeTestRule
            .onAllNodes(
                androidx.compose.ui.test
                    .hasText("Sign in again") and
                    androidx.compose.ui.test
                        .hasClickAction(),
            )[0]
            .performClick()
        assertTrue(reauthRequested)
    }

    @Test
    fun `cached preferences stay visible with dismissible inline banner when refresh fails`() {
        val fakeRepo =
            FakeNotificationPrefsRepository(
                initialPrefs =
                    mapOf(
                        PrefCategory.LIKE to NotificationPref(push = true, list = true, include = PrefInclude.ALL),
                    ),
                refreshHandler = { Result.failure(UnknownHostException("offline")) },
            )
        val viewModel = renderSettingsScreen(fakeRepo)

        composeTestRule.onNodeWithText("Likes").assertIsDisplayed()

        // Trigger refresh failure
        viewModel.refresh()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Likes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Check your internet connection and try again.").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Dismiss").performClick()
        composeTestRule.onNodeWithText("Check your internet connection and try again.").assertDoesNotExist()
    }
}
