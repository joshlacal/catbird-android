package blue.catbird.feature.circles.ui

import android.os.Build
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.home.FeedPickerDrawerContent
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class CirclesUnavailableCardTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun unsupportedAccountRendersStructuredFallbackCardWithWorkingActions() {
        var backToHomeCalls = 0
        var retryCalls = 0

        compose.setContent {
            CatbirdTheme {
                CirclesContent(
                    state =
                        CirclesState(
                            ownerDid = "did:plc:standardbsky",
                            loading = false,
                            availability = CircleAvailability.Unsupported,
                        ),
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onBackToHome = { backToHomeCalls++ },
                    onOpenCircle = {},
                    onOpenThread = null,
                    onOpenEncryptedSetup = null,
                    onRefresh = { retryCalls++ },
                    onNextPage = {},
                    loadImage = { error("unused") },
                    onToggleLike = {},
                    onEnableCircles = {},
                    onSearchCandidates = { _, _ -> },
                    onCreateCircle = { _, _, _, _ -> },
                    onManageMembers = { _, _ -> },
                    onPublishPost = { _, _, _, _ -> },
                    onModerate = { _, _, _ -> },
                    onConfirmRoster = {},
                )
            }
        }

        compose.onNodeWithTag("circles_unavailable_card").assertIsDisplayed()
        compose.onNodeWithText("Circles isn’t supported on this server").assertIsDisplayed()
        compose.onNodeWithTag("circles_back_to_home_cta").assertIsDisplayed().performClick()
        compose.onNodeWithTag("circles_unavailable_retry_cta").assertIsDisplayed().performClick()

        assertEquals(1, backToHomeCalls)
        assertEquals(1, retryCalls)
    }

    @Test
    fun disabledAccountRendersDisabledCopyAndWorkingActions() {
        var backToHomeCalls = 0
        var retryCalls = 0

        compose.setContent {
            CatbirdTheme {
                CirclesContent(
                    state =
                        CirclesState(
                            ownerDid = "did:plc:disabledaccount",
                            loading = false,
                            availability = CircleAvailability.Disabled,
                        ),
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onBackToHome = { backToHomeCalls++ },
                    onOpenCircle = {},
                    onOpenThread = null,
                    onOpenEncryptedSetup = null,
                    onRefresh = { retryCalls++ },
                    onNextPage = {},
                    loadImage = { error("unused") },
                    onToggleLike = {},
                    onEnableCircles = {},
                    onSearchCandidates = { _, _ -> },
                    onCreateCircle = { _, _, _, _ -> },
                    onManageMembers = { _, _ -> },
                    onPublishPost = { _, _, _, _ -> },
                    onModerate = { _, _, _ -> },
                    onConfirmRoster = {},
                )
            }
        }

        compose.onNodeWithTag("circles_unavailable_card").assertIsDisplayed()
        compose.onNodeWithText("Circles is currently unavailable").assertIsDisplayed()
        compose.onNodeWithTag("circles_back_to_home_cta").performClick()
        compose.onNodeWithTag("circles_unavailable_retry_cta").performClick()

        assertEquals(1, backToHomeCalls)
        assertEquals(1, retryCalls)
    }

    @Test
    fun drawerHidesCirclesShortcutWhenNavigationCallbackIsNull() {
        compose.setContent {
            CatbirdTheme {
                FeedPickerDrawerContent(
                    savedFeeds = emptyList(),
                    currentFeedUri = null,
                    onFeedSelected = {},
                    onManageFeeds = {},
                    onDiscoverFeeds = {},
                    onNavigateToCircles = null,
                )
            }
        }

        compose.onNodeWithText("Circles").assertDoesNotExist()
    }
}
