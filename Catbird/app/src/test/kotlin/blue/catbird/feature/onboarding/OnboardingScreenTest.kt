package blue.catbird.feature.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.LocalAccessibilityPreferences
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OnboardingScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleProfile = ProfileView("did:plc:elena", "elenalin.tech", "Elena Lin", null, null)
    private val samplePack =
        StarterPackItem(
            uri = "at://did:plc:elena/app.bsky.graph.starterpack/1",
            cid = "cid1",
            name = "Tech Journalists",
            description = "Writers covering Android and distributed social.",
            creatorHandle = "elenalin.tech",
            creatorDisplayName = "Elena Lin",
            sampleAvatarUrls = emptyList(),
            joinedCount = 12,
        )

    private fun mountOnboarding(initialStep: OnboardingStep = OnboardingStep.INTERESTS): () -> OnboardingUiState {
        var state by mutableStateOf(
            OnboardingUiState(
                currentStep = initialStep,
                suggestedAccounts = listOf(sampleProfile),
                suggestedStarterPacks = listOf(samplePack),
            ),
        )
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
                ) {
                    OnboardingContent(
                        state = state,
                        onPrevious = {
                            val prev = OnboardingStep.entries[state.currentStep.ordinal - 1]
                            state = state.copy(currentStep = prev)
                        },
                        onNext = {
                            val next = OnboardingStep.entries[state.currentStep.ordinal + 1]
                            state = state.copy(currentStep = next)
                        },
                        onFinished = {},
                        onInterest = {},
                        onFollow = { did ->
                            val updated =
                                if (did in state.followedDids) {
                                    state.followedDids - did
                                } else {
                                    state.followedDids + did
                                }
                            state = state.copy(followedDids = updated)
                        },
                        onFollowPack = { uri ->
                            state = state.copy(followedStarterPackUris = state.followedStarterPackUris + uri)
                        },
                        onSelectStep = { target -> state = state.copy(currentStep = target) },
                    )
                }
            }
        }
        return { state }
    }

    @Test
    fun `step transitions snap under Reduce Motion and progress bar supports tap-to-jump`() {
        val currentState = mountOnboarding()

        composeTestRule
            .onNodeWithTag("onboarding_primary_cta")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(56.dp)

        composeTestRule
            .onNodeWithTag("onboarding_step_progress")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Step 1 of 3"))

        composeTestRule.onNodeWithTag("onboarding_primary_cta").performClick()
        composeTestRule.waitForIdle()
        assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, currentState().currentStep)
        composeTestRule.onNodeWithText("Find people to follow").assertIsDisplayed()
        composeTestRule.onNodeWithText("What are your interests?").assertDoesNotExist()
        composeTestRule
            .onNodeWithTag("onboarding_step_progress")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Step 2 of 3"))

        composeTestRule.onNodeWithTag("onboarding_step_segment_0").performClick()
        composeTestRule.waitForIdle()
        assertEquals(OnboardingStep.INTERESTS, currentState().currentStep)
        composeTestRule.onNodeWithText("What are your interests?").assertIsDisplayed()

        composeTestRule.onNodeWithTag("onboarding_step_segment_1").performClick()
        composeTestRule.waitForIdle()
        assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, currentState().currentStep)
    }

    @Test
    fun `suggested account and starter pack buttons meet 48dp touch target and toggle selection`() {
        val currentState = mountOnboarding(initialStep = OnboardingStep.SUGGESTED_ACCOUNTS)

        composeTestRule
            .onNodeWithTag("onboarding_follow_button_${sampleProfile.did}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule.onNodeWithText("Following").assertIsDisplayed()

        composeTestRule.onNodeWithTag("onboarding_primary_cta").performClick()
        composeTestRule.waitForIdle()
        assertEquals(OnboardingStep.SUGGESTED_STARTER_PACKS, currentState().currentStep)
        composeTestRule
            .onNodeWithTag("onboarding_pack_follow_button_${samplePack.uri}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule.onNodeWithText("Added").assertIsDisplayed()
    }
}
