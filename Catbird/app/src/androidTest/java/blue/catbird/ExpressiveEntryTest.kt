package blue.catbird

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.feature.auth.LoginContent
import blue.catbird.feature.auth.LoginUiState
import blue.catbird.feature.onboarding.OnboardingContent
import blue.catbird.feature.onboarding.OnboardingStep
import blue.catbird.feature.onboarding.OnboardingUiState
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpressiveEntryTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun loginRetainsIdentityAndRoutesBothSubmitActions() {
        var submitted = emptyList<String>()
        var state by mutableStateOf(LoginUiState())
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CatbirdTheme(dynamicColor = false) { LoginContent(state, onSubmit = { submitted += it }) }
        }
        val field = compose.onNode(hasSetTextAction())
        val button = compose.onNodeWithText("Sign in")
        button.assertIsNotEnabled()
        field.performTextInput("reader.example.test")
        restoration.emulateSavedInstanceStateRestore()
        field.assertTextContains("reader.example.test")
        button.performScrollTo().assertIsEnabled().performClick()
        field.performClick().performImeAction()
        compose.runOnIdle {
            assertEquals(listOf("reader.example.test", "reader.example.test"), submitted)
            state = LoginUiState(isLoading = true)
        }
        compose.onNodeWithText("Signing in…").assertIsNotEnabled()
        compose.runOnIdle { state = LoginUiState(error = "Could not connect.") }
        compose.onNodeWithText("Could not connect.", useUnmergedTree = true).assertExists()
        field.assertTextContains("reader.example.test")
        button.assertIsEnabled()
    }

    @Test
    fun darkLargeTextRtlLoginKeepsControlsReachable() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, 1.8f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                CatbirdTheme(darkTheme = true, dynamicColor = false) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.widthIn(max = 320.dp).fillMaxSize()) {
                            LoginContent(LoginUiState(), onSubmit = {})
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("catbird").assertExists()
        compose.onNode(hasSetTextAction()).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Sign in").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        captureExpressiveScreen("entry-dark-large-type-rtl", compose.onRoot())
    }

    @Test
    fun shortLandscapeLargeTextShowsSignInWithoutScrolling() {
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(640.dp, 320.dp)) then
                    DeviceConfigurationOverride.FontScale(2f),
            ) {
                CatbirdTheme(dynamicColor = false) {
                    LoginContent(LoginUiState(), onSubmit = {})
                }
            }
        }
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText("Sign in").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun choosesInterestsAccountsAndPacksThenFinishes() {
        val account = ProfileView("did:example:reader", "reader.example.test", "Reader", null, null)
        val pack = StarterPackItem("at://did:example:reader/app.bsky.graph.starterpack/a", "a",
            "Local artists", null, account.handle, null, emptyList(), 4)
        var state by mutableStateOf(OnboardingUiState(suggestedAccounts = listOf(account), suggestedStarterPacks = listOf(pack)))
        var completions = 0
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                OnboardingContent(
                    state = state,
                    onPrevious = { state = state.copy(currentStep = OnboardingStep.entries[state.currentStep.ordinal - 1]) },
                    onNext = { state = state.copy(currentStep = OnboardingStep.entries[state.currentStep.ordinal + 1]) },
                    onFinished = { completions++ },
                    onInterest = { state = state.copy(selectedInterests = state.selectedInterests.toggle(it)) },
                    onFollow = { state = state.copy(followedDids = state.followedDids.toggle(it)) },
                    onFollowPack = { state = state.copy(followedStarterPackUris = state.followedStarterPackUris.toggle(it)) },
                )
            }
        }
        val music = compose.onNodeWithText("Music", substring = true)
        music.performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        compose.waitForIdle()
        captureExpressiveScreen("entry-onboarding-interests", compose.onRoot())
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Follow").performClick()
        compose.onNodeWithText("Following").assertIsDisplayed()
        captureExpressiveScreen("entry-onboarding-accounts", compose.onRoot())
        compose.onNodeWithContentDescription("Back").performClick()
        music.assertIsSelected()
        compose.onNodeWithText("Skip").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Follow All").performClick()
        compose.onNodeWithText("Added").assertIsDisplayed()
        captureExpressiveScreen("entry-onboarding-packs", compose.onRoot())
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Welcome to Catbird!").assertIsDisplayed()
        captureExpressiveScreen("entry-onboarding-finished", compose.onRoot())
        compose.onNodeWithText("Get Started").performClick()
        compose.runOnIdle {
            assertEquals(setOf("music"), state.selectedInterests)
            assertEquals(setOf(account.did), state.followedDids)
            assertEquals(setOf(pack.uri), state.followedStarterPackUris)
            assertEquals(1, completions)
        }
    }

    @Test
    fun canSkipEmptyAndLoadingSuggestions() {
        var state by mutableStateOf(OnboardingUiState(currentStep = OnboardingStep.SUGGESTED_ACCOUNTS))
        compose.setContent {
            CatbirdTheme {
                OnboardingContent(
                    state = state, onPrevious = {}, onNext = {
                        state = state.copy(currentStep = OnboardingStep.SUGGESTED_STARTER_PACKS, isLoading = true)
                    },
                    onFinished = {}, onInterest = {}, onFollow = {}, onFollowPack = {},
                )
            }
        }
        compose.onNodeWithText("No suggestions available", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Skip").performClick()
        compose.onNodeWithText("Starter Packs").assertIsDisplayed()
        compose.onNodeWithText("Continue").assertIsEnabled()
        compose.runOnIdle { state = state.copy(isLoading = false) }
        compose.onNodeWithText("No starter packs found", substring = true).assertIsDisplayed()
    }

    private fun Set<String>.toggle(value: String) = if (value in this) this - value else this + value
}
