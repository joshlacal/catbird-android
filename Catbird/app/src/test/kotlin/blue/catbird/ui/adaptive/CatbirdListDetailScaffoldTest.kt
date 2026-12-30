package blue.catbird.ui.adaptive

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneExpansionAnchor
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import blue.catbird.feature.settings.SettingsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class CatbirdListDetailScaffoldTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun shouldShowDetailBackButton_hidesOnlyAtDualPaneRoot() {
        assertTrue(shouldShowDetailBackButton(isDualPane = false, isNestedDetail = false))
        assertTrue(shouldShowDetailBackButton(isDualPane = false, isNestedDetail = true))
        assertFalse(shouldShowDetailBackButton(isDualPane = true, isNestedDetail = false))
        assertTrue(shouldShowDetailBackButton(isDualPane = true, isNestedDetail = true))
    }

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @Test
    fun paneExpansionAnchors_defineCanonicalSnapPoints() {
        assertEquals(
            listOf(
                PaneExpansionAnchor.Offset.fromStart(360.dp),
                PaneExpansionAnchor.Proportion(0.5f),
                PaneExpansionAnchor.Proportion(0f),
            ),
            CatbirdPaneExpansionAnchors,
        )
    }

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @Config(qualifiers = "w840dp-h800dp")
    @Test
    fun dualPaneRoot_rendersDragHandleAndHidesDetailBackButton() {
        var observedShowBackButton: Boolean? = null

        composeTestRule.setContent {
            MaterialTheme {
                val directive =
                    PaneScaffoldDirective(
                        maxHorizontalPartitions = 2,
                        horizontalPartitionSpacerSize = 0.dp,
                        maxVerticalPartitions = 1,
                        verticalPartitionSpacerSize = 0.dp,
                        defaultPanePreferredWidth = 360.dp,
                        excludedBounds = emptyList(),
                    )
                val navigator =
                    rememberListDetailPaneScaffoldNavigator<String>(
                        scaffoldDirective = directive,
                        initialDestinationHistory =
                            listOf(
                                ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                                ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, "root-item"),
                            ),
                    )
                CatbirdListDetailScaffold(
                    navigator = navigator,
                    isNestedDetail = false,
                    listPane = {
                        AnimatedPane { Text("List", modifier = Modifier.testTag("list_pane")) }
                    },
                    detailPane = { showBackButton ->
                        observedShowBackButton = showBackButton
                        AnimatedPane { Text("Detail", modifier = Modifier.testTag("detail_pane")) }
                    },
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("list_pane").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_pane").assertIsDisplayed()
        composeTestRule
            .onNodeWithTag("adaptive_pane_drag_handle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
        assertEquals(false, observedShowBackButton)
    }

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @Test
    fun dualPaneNestedDetail_showsDetailBackButton() {
        var observedShowBackButton: Boolean? = null

        composeTestRule.setContent {
            MaterialTheme {
                val directive =
                    PaneScaffoldDirective(
                        maxHorizontalPartitions = 2,
                        horizontalPartitionSpacerSize = 0.dp,
                        maxVerticalPartitions = 1,
                        verticalPartitionSpacerSize = 0.dp,
                        defaultPanePreferredWidth = 360.dp,
                        excludedBounds = emptyList(),
                    )
                val navigator =
                    rememberListDetailPaneScaffoldNavigator<String>(
                        scaffoldDirective = directive,
                        initialDestinationHistory =
                            listOf(
                                ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                                ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, "root-item"),
                                ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, "nested-item"),
                            ),
                    )
                CatbirdListDetailScaffold(
                    navigator = navigator,
                    isNestedDetail = true,
                    listPane = {
                        AnimatedPane { Text("List") }
                    },
                    detailPane = { showBackButton ->
                        observedShowBackButton = showBackButton
                        AnimatedPane { Text("Nested Detail") }
                    },
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(true, observedShowBackButton)
    }

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @Test
    fun singlePaneDetail_showsDetailBackButton() {
        var observedShowBackButton: Boolean? = null

        composeTestRule.setContent {
            MaterialTheme {
                val directive =
                    PaneScaffoldDirective(
                        maxHorizontalPartitions = 1,
                        horizontalPartitionSpacerSize = 0.dp,
                        maxVerticalPartitions = 1,
                        verticalPartitionSpacerSize = 0.dp,
                        defaultPanePreferredWidth = 360.dp,
                        excludedBounds = emptyList(),
                    )
                val navigator =
                    rememberListDetailPaneScaffoldNavigator<String>(
                        scaffoldDirective = directive,
                        initialDestinationHistory =
                            listOf(
                                ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                                ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, "item-1"),
                            ),
                    )
                CatbirdListDetailScaffold(
                    navigator = navigator,
                    isNestedDetail = false,
                    listPane = {
                        AnimatedPane { Text("List") }
                    },
                    detailPane = { showBackButton ->
                        observedShowBackButton = showBackButton
                        AnimatedPane { Text("Detail") }
                    },
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(true, observedShowBackButton)
    }

    @Test
    fun settingsDestination_marksNestedSubRoutes() {
        assertFalse(SettingsDestination.Account.isNested)
        assertFalse(SettingsDestination.Privacy.isNested)
        assertFalse(SettingsDestination.Moderation.isNested)
        assertFalse(SettingsDestination.Notifications.isNested)
        assertFalse(SettingsDestination.ContentMedia.isNested)
        assertFalse(SettingsDestination.Appearance.isNested)
        assertFalse(SettingsDestination.Chat.isNested)
        assertFalse(SettingsDestination.Devices.isNested)
        assertFalse(SettingsDestination.About.isNested)

        assertTrue(SettingsDestination.RepositoryBrowser.isNested)
        assertTrue(SettingsDestination.PrivacyActivity.isNested)
        assertTrue(SettingsDestination.ModerationInbox.isNested)
        assertTrue(SettingsDestination.ModerationMuted.isNested)
        assertTrue(SettingsDestination.ModerationBlocked.isNested)
        assertTrue(SettingsDestination.ModerationLists.isNested)
        assertTrue(SettingsDestination.ModerationInteraction.isNested)
        assertTrue(SettingsDestination.ModerationVerification.isNested)
        assertTrue(SettingsDestination.NotificationsActivity.isNested)
        assertTrue(SettingsDestination.SmartFilters.isNested)
        assertTrue(SettingsDestination.ExternalMedia.isNested)
        assertTrue(SettingsDestination.Interests.isNested)
        assertTrue(SettingsDestination.FollowingFeedPrefs.isNested)
        assertTrue(SettingsDestination.ThreadPrefs.isNested)
        assertTrue(SettingsDestination.Labyrinth.isNested)
    }
}
