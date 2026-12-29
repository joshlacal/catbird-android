package blue.catbird.feature.settings

import android.os.Build
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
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
import blue.catbird.theme.CatbirdTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class NotificationSettingsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private class FakeNotificationPrefsRepository(
        initialPrefs: Map<PrefCategory, NotificationPref>,
    ) : NotificationPrefsRepository {
        private val _preferences = MutableStateFlow<Map<PrefCategory, NotificationPref>?>(initialPrefs)
        override val preferences: StateFlow<Map<PrefCategory, NotificationPref>?> = _preferences.asStateFlow()

        private val _isPriorityEnabled = MutableStateFlow(false)
        override val isPriorityEnabled: StateFlow<Boolean> = _isPriorityEnabled.asStateFlow()

        val recordedUpdates = mutableListOf<Pair<PrefCategory, NotificationPref>>()

        override suspend fun refresh(): Result<Unit> = Result.success(Unit)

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

    private fun renderSettingsScreen(fakeRepo: FakeNotificationPrefsRepository) {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.observeNotifyDirectMessages() } returns flowOf(true)
        every { settingsRepo.notifyDirectMessages } returns true
        val viewModel = NotificationSettingsViewModel(fakeRepo, settingsRepo)

        composeTestRule.setContent {
            CatbirdTheme {
                NotificationSettingsScreen(
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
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
}
