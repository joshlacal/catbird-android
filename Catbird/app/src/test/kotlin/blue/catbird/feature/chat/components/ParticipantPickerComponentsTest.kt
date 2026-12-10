package blue.catbird.feature.chat.components

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import blue.catbird.domain.model.TypeaheadProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class ParticipantPickerComponentsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val alice = TypeaheadProfile(did = "did:plc:alice", handle = "alice.test", displayName = "Alice", avatarUrl = null)
    private val bob = TypeaheadProfile(did = "did:plc:bob", handle = "bob.test", displayName = null, avatarUrl = null)

    @Test
    fun `chips fall back to handle and report the removed did`() {
        var removed: String? = null
        composeTestRule.setContent {
            SelectedParticipantChips(participants = listOf(alice, bob), onRemove = { removed = it })
        }
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("@bob.test").assertIsDisplayed().performClick()
        assertEquals("did:plc:bob", removed)
    }

    @Test
    fun `search field forwards typed query and error renders only when present`() {
        var query = ""
        composeTestRule.setContent {
            Column {
                ParticipantSearchField(query = "", onQueryChange = { query = it })
                ParticipantPickerError(error = "Lookup failed")
                ParticipantPickerError(error = null)
            }
        }
        composeTestRule.onNodeWithText("Search people").performTextInput("ali")
        assertEquals("ali", query)
        composeTestRule.onAllNodesWithText("Lookup failed").assertCountEquals(1)
    }

    @Test
    fun `action button shows label and is disabled while loading`() {
        var clicks = 0
        composeTestRule.setContent {
            Column {
                ParticipantPickerActionButton(label = "Add 2 Members", isLoading = false, onClick = { clicks++ })
                ParticipantPickerActionButton(label = "Hidden while loading", isLoading = true, onClick = { clicks++ })
            }
        }
        composeTestRule.onNodeWithText("Add 2 Members").performClick()
        assertEquals(1, clicks)
        composeTestRule.onAllNodesWithText("Hidden while loading").assertCountEquals(0)
        composeTestRule.onAllNodes(hasClickAction())[1].assertIsNotEnabled()
    }

    @Test
    fun `results list selects a profile and shows handle for rows without display name`() {
        var selected: TypeaheadProfile? = null
        composeTestRule.setContent {
            ParticipantSearchResults(results = listOf(alice, bob), isSearching = true, onSelect = { selected = it })
        }
        composeTestRule.onNodeWithText("@alice.test").assertIsDisplayed()
        composeTestRule.onNodeWithText("@bob.test").performClick()
        assertTrue(selected == bob)
    }
}
