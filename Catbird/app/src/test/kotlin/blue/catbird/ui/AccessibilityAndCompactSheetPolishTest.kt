package blue.catbird.ui

import android.app.Application
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.search.SearchFilters
import blue.catbird.feature.chat.EncryptedChatReportDialog
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.ui.CirclePostComposerSheet
import blue.catbird.feature.circles.ui.CircleReportDialog
import blue.catbird.feature.composer.PostInteractionSettingsForm
import blue.catbird.feature.composer.VideoCaptionsSheet
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.profile.SubscribeActivitySheet
import blue.catbird.feature.search.AdvancedSearchSheet
import blue.catbird.feature.thread.ThreadOptionsMenu
import blue.catbird.feature.thread.ThreadSortOption
import blue.catbird.feature.thread.ThreadViewOption
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.MembershipPickerRowItem
import blue.catbird.ui.components.ProfileRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
class AccessibilityAndCompactSheetPolishTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun hasRole(expected: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, expected)

    @Test
    fun `ProfileRow follow buttons keep at least 48dp height at 2x font scale`() {
        var toggles = 0
        val profile =
            ProfileView(
                did = "did:plc:alice1",
                handle = "alice.bsky.social",
                displayName = "Alice",
                avatarUrl = null,
                description = "Builder",
                isFollowing = false,
                isFollowedBy = true,
            )

        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                CatbirdTheme {
                    Box(modifier = Modifier.size(width = 320.dp, height = 200.dp)) {
                        ProfileRow(
                            profile = profile,
                            showFollowButton = true,
                            onToggleFollow = { toggles += 1 },
                        )
                    }
                }
            }
        }

        composeTestRule
            .onNodeWithText("Follow back")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, toggles)
    }

    @Test
    fun `PostInteractionSettingsForm merges quote switch into single toggleable row`() {
        var quotesDisabled by mutableStateOf(false)

        composeTestRule.setContent {
            CatbirdTheme {
                PostInteractionSettingsForm(
                    settings = listOf(ThreadgateSetting.Everybody),
                    quotesDisabled = quotesDisabled,
                    myLists = emptyList(),
                    onChange = { _, nextDisabled -> quotesDisabled = nextDisabled },
                )
            }
        }

        val switchNodes = composeTestRule.onAllNodes(isToggleable())
        assertEquals(
            "Expected exactly one toggleable semantics node for quote posts row",
            1,
            switchNodes.fetchSemanticsNodes().size,
        )

        composeTestRule
            .onNode(isToggleable())
            .assert(hasRole(Role.Switch))
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(quotesDisabled)
        composeTestRule.onNode(isToggleable()).assertIsOff()
    }

    @Test
    fun `MembershipPickerRowItem merges checkbox semantics onto single row`() {
        var checked by mutableStateOf(false)

        composeTestRule.setContent {
            CatbirdTheme {
                MembershipPickerRowItem(
                    title = "Core Team",
                    subtitle = "12 members",
                    checked = checked,
                    onToggle = { checked = !checked },
                    cornerRadius = 16.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    titleWeight = FontWeight.SemiBold,
                    leading = {},
                )
            }
        }

        assertEquals(
            "Expected exactly one toggleable semantics node for membership row",
            1,
            composeTestRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size,
        )

        composeTestRule
            .onNode(isToggleable())
            .assert(hasRole(Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(checked)
        composeTestRule.onNode(isToggleable()).assertIsOn()
    }

    @Test
    fun `ThreadOptionsMenu exposes RadioButton role and selection state`() {
        var currentView by mutableStateOf(ThreadViewOption.LINEAR)
        var currentSort by mutableStateOf(ThreadSortOption.HOTNESS)

        composeTestRule.setContent {
            CatbirdTheme {
                ThreadOptionsMenu(
                    currentSort = currentSort,
                    currentView = currentView,
                    onSortChange = { currentSort = it },
                    onViewChange = { currentView = it },
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Thread options").performClick()

        composeTestRule
            .onNodeWithText("Linear")
            .assert(hasRole(Role.RadioButton))
            .assertIsSelected()

        composeTestRule
            .onNodeWithText("Threaded")
            .assert(hasRole(Role.RadioButton))
            .performClick()

        assertEquals(ThreadViewOption.TREE, currentView)
    }

    @Test
    fun `SubscribeActivitySheet merges switches and scrolls to Save at 320dp and 2x font scale`() {
        var saved: ActivitySubscription? = null

        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                CatbirdTheme {
                    Box(modifier = Modifier.size(width = 320.dp, height = 420.dp)) {
                        SubscribeActivitySheet(
                            handle = "alice.bsky.social",
                            currentSubscription = ActivitySubscription(post = false, reply = false),
                            onDismiss = {},
                            onSave = { saved = it },
                        )
                    }
                }
            }
        }

        val switches = composeTestRule.onAllNodes(isToggleable())
        assertEquals(
            "Expected exactly 2 merged switch rows (Posts & Replies)",
            2,
            switches.fetchSemanticsNodes().size,
        )
        switches[0]
            .assert(hasRole(Role.Switch))
            .assertIsOff()
            .performClick()
        composeTestRule
            .onNodeWithText("Save")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        assertEquals(ActivitySubscription(post = true, reply = false), saved)
    }

    @Test
    fun `EncryptedChatReportDialog exposes single RadioButton semantics per option`() {
        var chatSubmitted: String? = null

        composeTestRule.setContent {
            CatbirdTheme {
                EncryptedChatReportDialog(
                    title = "Report chat",
                    onDismiss = {},
                    onSubmit = { chatSubmitted = it },
                )
            }
        }

        val chatRadios = composeTestRule.onAllNodes(isSelectable())
        assertEquals(3, chatRadios.fetchSemanticsNodes().size)
        chatRadios[1]
            .assert(hasRole(Role.RadioButton))
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        chatRadios[1].assertIsSelected()
        composeTestRule.onNodeWithText("Submit Report").performClick()
        assertEquals("com.atproto.moderation.defs#reasonSpam", chatSubmitted)
    }

    @Test
    fun `CircleReportDialog exposes single RadioButton semantics per option`() {
        var circleSubmitted: String? = null

        composeTestRule.setContent {
            CatbirdTheme {
                CircleReportDialog(
                    targetHandle = "bob.bsky.social",
                    reportMemberOnly = false,
                    busy = false,
                    onDismiss = {},
                    onSubmit = { circleSubmitted = it.name },
                )
            }
        }

        val circleRadios = composeTestRule.onAllNodes(isSelectable())
        assertTrue(circleRadios.fetchSemanticsNodes().size >= 3)
        circleRadios[1]
            .assert(hasRole(Role.RadioButton))
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        circleRadios[1].assertIsSelected()
        composeTestRule.onNodeWithText("Submit Report").performClick()
        assertTrue(!circleSubmitted.isNullOrBlank())
    }

    @Test
    fun `VideoCaptionsSheet scrolls to bottom actions at 320dp and 2x font scale`() {
        val captions =
            listOf("en", "es", "ja", "fr", "de").map { lang ->
                VideoCaption(lang = lang, vttUri = "content://captions/$lang.vtt")
            }

        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                CatbirdTheme {
                    Box(modifier = Modifier.size(width = 320.dp, height = 420.dp)) {
                        VideoCaptionsSheet(
                            captions = captions,
                            defaultLanguage = "pt-BR",
                            error = null,
                            onPickFile = {},
                            onRemove = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("caption_add_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Done").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-port-mdpi")
    fun `AdvancedSearchSheet wraps FilterChips within 320dp at 2x font scale`() {
        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                CatbirdTheme {
                    Box(modifier = Modifier.size(width = 320.dp, height = 640.dp)) {
                        AdvancedSearchSheet(
                            q = "",
                            filters = SearchFilters(),
                            onSubmit = { _, _ -> },
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        for (action in listOf("Reset", "Apply")) {
            composeTestRule.onNodeWithText(action).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        for (chipLabel in listOf("Replies only", "Has video", "Following")) {
            val bounds =
                composeTestRule
                    .onNodeWithText(chipLabel)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            assertTrue(
                "Chip '$chipLabel' should wrap inside 320dp width instead of clipping (right=${bounds.right})",
                bounds.right <= 320.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-port-mdpi")
    fun `compact additional filter keeps space to type a handle and remove the row`() {
        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
                CatbirdTheme {
                    AdvancedSearchSheet(q = "", filters = SearchFilters(), onSubmit = { _, _ -> }, onDismiss = {})
                }
            }
        }
        composeTestRule.onNodeWithText("Add filter row").performScrollTo().performClick()
        composeTestRule.onNodeWithContentDescription("Remove row").performScrollTo().assertWidthIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("search_filter_value_1").performScrollTo().assertWidthIsAtLeast(120.dp)
    }

    @Test
    fun `CirclePostComposerSheet scrolls to submit button at 320dp and 2x font scale`() {
        composeTestRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                CatbirdTheme {
                    Box(modifier = Modifier.size(width = 320.dp, height = 420.dp)) {
                        CirclePostComposerSheet(
                            circle = CircleInfo(space = "s1", name = "Close Friends", encrypted = true),
                            replyTarget = null,
                            supportsImages = false,
                            busy = false,
                            onDismiss = {},
                            onPublish = {},
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("circle_composer_submit").performScrollTo().assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("Cancel").fetchSemanticsNodes().isNotEmpty())
    }
}
