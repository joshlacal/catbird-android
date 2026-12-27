package blue.catbird.feature.composer

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.data.repository.DraftSummary
import blue.catbird.feature.composer.drafts.DraftsPanelState
import blue.catbird.feature.composer.drafts.DraftsSheet
import blue.catbird.feature.composer.drafts.ReplaceCurrentPostDialog
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class DraftSwitchAndReplyDiscardUiTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleDraft(
        id: String = "draft-1",
        text: String = "Thread idea on mobile offline workflows...",
    ) = DraftSummary(
        id = id,
        createdAt = "2026-12-09T00:00:00Z",
        updatedAt = "2026-12-09T00:00:00Z",
        draft = AppBskyDraftDefsDraft(posts = listOf(AppBskyDraftDefsDraftPost(text = text))),
        postCount = 2,
        mediaCount = 0,
        hasMissingMedia = false,
        isOriginatingDevice = true,
        previewText = text,
        localRefs = emptySet(),
    )

    @Test
    fun replaceCurrentPostDialog_displaysThreeActionsAndInvokesCallbacks() {
        var saved = false
        var discarded = false
        var cancelled = false

        composeTestRule.setContent {
            MaterialTheme {
                ReplaceCurrentPostDialog(
                    isSavingDraft = false,
                    onSaveAndSwitch = { saved = true },
                    onDiscardAndSwitch = { discarded = true },
                    onCancel = { cancelled = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Replace current post?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save & switch").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Discard & switch").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed().performClick()

        assertTrue(saved)
        assertTrue(discarded)
        assertTrue(cancelled)
    }

    @Test
    fun replaceCurrentPostDialog_disablesActionsWhileSaving() {
        composeTestRule.setContent {
            MaterialTheme {
                ReplaceCurrentPostDialog(
                    isSavingDraft = true,
                    onSaveAndSwitch = {},
                    onDiscardAndSwitch = {},
                    onCancel = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Saving...").assertIsDisplayed().assertIsNotEnabled()
        composeTestRule.onNodeWithText("Discard & switch").assertIsNotEnabled()
        composeTestRule.onNodeWithText("Cancel").assertIsNotEnabled()
    }

    @Test
    fun draftsSheet_withUnsavedEdits_opensReplaceDialogOnDraftTap() {
        val draft = sampleDraft()
        var pending by mutableStateOf<DraftSummary?>(null)
        var discarded = false

        composeTestRule.setContent {
            MaterialTheme {
                DraftsSheet(
                    state = DraftsPanelState(drafts = listOf(draft)),
                    hasUnsavedEdits = true,
                    pendingDraftSelection = pending,
                    onRetry = {},
                    onDraftSelected = { pending = it },
                    onSaveAndSwitch = {},
                    onDiscardAndSwitch = {
                        discarded = true
                        pending = null
                    },
                    onCancelSwitch = { pending = null },
                    onDeleteDraft = {},
                    onDismiss = {},
                )
            }
        }

        composeTestRule.onNodeWithText(draft.previewText).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Replace current post?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Discard & switch").performClick()

        assertTrue(discarded)
        composeTestRule.onNodeWithText("Replace current post?").assertDoesNotExist()
    }

    @Test
    fun draftsSheet_whenClean_selectsDraftImmediatelyWithoutReplaceDialog() {
        val draft = sampleDraft()
        var selected: DraftSummary? = null

        composeTestRule.setContent {
            MaterialTheme {
                DraftsSheet(
                    state = DraftsPanelState(drafts = listOf(draft)),
                    hasUnsavedEdits = false,
                    pendingDraftSelection = null,
                    onRetry = {},
                    onDraftSelected = { selected = it },
                    onDeleteDraft = {},
                    onDismiss = {},
                )
            }
        }

        composeTestRule.onNodeWithText(draft.previewText).assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals(draft, selected)
        composeTestRule.onNodeWithText("Replace current post?").assertDoesNotExist()
    }

    @Test
    fun discardReplyDialog_showsDiscardAndKeepEditingWithoutSaveButton() {
        var discarded = false
        var keptEditing = false

        composeTestRule.setContent {
            MaterialTheme {
                DiscardReplyDialog(
                    onDiscard = { discarded = true },
                    onKeepEditing = { keptEditing = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Discard reply?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save").assertDoesNotExist()
        composeTestRule.onNodeWithText("Save draft?").assertDoesNotExist()
        composeTestRule.onNodeWithText("Discard").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Keep editing").assertIsDisplayed().performClick()

        assertTrue(discarded)
        assertTrue(keptEditing)
    }
}
