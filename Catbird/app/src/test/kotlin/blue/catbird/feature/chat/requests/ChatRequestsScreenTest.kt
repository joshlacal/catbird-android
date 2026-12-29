package blue.catbird.feature.chat.requests

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyReaction
import blue.catbird.feature.chat.bluesky.BskyMembersSheet
import blue.catbird.feature.chat.bluesky.ReactionsDetailSheet
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Date

@RunWith(RobolectricTestRunner::class)
class ChatRequestsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun requestItemRow_unreadDisplaysTimestampAndUnreadStateDescription() {
        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                RequestItemRow(
                    convoId = "c1",
                    avatarUrl = null,
                    displayName = "Elena Park",
                    handle = "elenapark.bsky.social",
                    previewText = "Hey! Saw your thread on local-first sync engines.",
                    timestamp = "2m",
                    unread = true,
                    isSelected = false,
                    onClick = {},
                    onAccept = {},
                    onRejectClick = {},
                )
            }
        }

        composeTestRule
            .onNodeWithTag("chat_request_item_c1")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"))
        composeTestRule.onNodeWithText("Elena Park", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("@elenapark.bsky.social", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("2m", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_request_accept_c1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_request_reject_c1").assertIsDisplayed()
    }

    @Test
    fun requestItemRow_readOmitsUnreadStateDescription() {
        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                RequestItemRow(
                    convoId = "c2",
                    avatarUrl = null,
                    displayName = "Priya Nair",
                    handle = "priyanair.bsky.social",
                    previewText = "Thanks for sharing the guide!",
                    timestamp = "3h",
                    unread = false,
                    isSelected = false,
                    onClick = {},
                    onAccept = {},
                    onRejectClick = {},
                )
            }
        }

        composeTestRule
            .onNodeWithTag("chat_request_item_c2")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun rejectFlow_opensSheetAndGuardsBlockBehindConfirmationDialog() {
        var blockedConvoId: String? = null
        var blockedDid: String? = null
        var deletedConvoId: String? = null

        composeTestRule.setContent {
            RejectFlowTestHarness(
                onDelete = { deletedConvoId = it },
                onConfirmBlock = { convoId, did ->
                    blockedConvoId = convoId
                    blockedDid = did
                },
            )
        }

        composeTestRule.onNodeWithTag("chat_request_reject_c1").performClick()
        composeTestRule.onNodeWithText("Reject request from Elena Park").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete for me").assertIsDisplayed()
        composeTestRule.onNodeWithText("Block account").assertIsDisplayed()
        composeTestRule.onNodeWithText("Requires confirmation before blocking").assertIsDisplayed()
        composeTestRule.onNodeWithText("Report").assertIsDisplayed()

        composeTestRule.onNodeWithTag("chat_reject_block_account").performClick()
        assertEquals(null, blockedConvoId)
        composeTestRule.onNodeWithText("Block Elena Park?").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Blocked accounts cannot message you, reply to your posts, or view your profile.")
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("chat_block_cancel_button").performClick()
        assertEquals(null, blockedConvoId)
        assertEquals(null, deletedConvoId)

        composeTestRule.onNodeWithTag("chat_request_reject_c1").performClick()
        composeTestRule.onNodeWithTag("chat_reject_block_account").performClick()
        composeTestRule.onNodeWithTag("chat_block_confirm_button").performClick()

        assertEquals("c1", blockedConvoId)
        assertEquals("did:plc:elena", blockedDid)
    }

    @androidx.compose.runtime.Composable
    private fun RejectFlowTestHarness(
        onDelete: (String) -> Unit,
        onConfirmBlock: (String, String?) -> Unit,
    ) {
        val request =
            remember {
                BlueskyConvo(
                    id = "c1",
                    rev = "1",
                    members =
                        listOf(
                            BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                            BlueskyProfile("did:plc:elena", "elenapark.bsky.social", "Elena Park", null),
                        ),
                    lastMessage =
                        BlueskyMessage(
                            id = "m1",
                            rev = "1",
                            senderDid = "did:plc:elena",
                            text = "Hey there!",
                            sentAt = Date(System.currentTimeMillis() - 120_000L),
                        ),
                    unreadCount = 1,
                    muted = false,
                    status = "request",
                )
            }
        CatbirdTheme(dynamicColor = false) {
            var rejectSheetTarget by remember { mutableStateOf<ChatRequestActionTarget?>(null) }
            var blockConfirmTarget by remember { mutableStateOf<ChatRequestActionTarget?>(null) }

            ChatRequestsListPane(
                uiState =
                    ChatRequestsUiState(
                        requests = listOf(request),
                        currentUserDid = "did:plc:me",
                        isLoading = false,
                        hasUnread = true,
                    ),
                selectedConvoId = null,
                snackbarHostState = remember { SnackbarHostState() },
                onBack = {},
                onRefresh = {},
                onMarkAllRead = {},
                onRequestClick = {},
                onAvatarClick = null,
                onAccept = {},
                onRejectClick = { rejectSheetTarget = it },
            )

            rejectSheetTarget?.let { target ->
                RejectRequestActionSheet(
                    displayName = target.displayName,
                    canReport = target.requesterDid != null,
                    onDismiss = { rejectSheetTarget = null },
                    onDeleteForMe = {
                        rejectSheetTarget = null
                        onDelete(target.convoId)
                    },
                    onBlockAccount = {
                        rejectSheetTarget = null
                        blockConfirmTarget = target
                    },
                    onReport = { rejectSheetTarget = null },
                )
            }

            blockConfirmTarget?.let { target ->
                BlockRequesterConfirmationDialog(
                    displayName = target.displayName,
                    onDismiss = { blockConfirmTarget = null },
                    onConfirm = {
                        blockConfirmTarget = null
                        onConfirmBlock(target.convoId, target.requesterDid)
                    },
                )
            }
        }
    }

    @Test
    fun emptyRequestsState_rendersCatbirdEmptyState() {
        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true, systemContrast = 1f),
            ) {
                ChatRequestsListPane(
                    uiState =
                        ChatRequestsUiState(
                            requests = emptyList(),
                            currentUserDid = "did:plc:me",
                            isLoading = false,
                            hasUnread = false,
                        ),
                    selectedConvoId = null,
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onRefresh = {},
                    onMarkAllRead = {},
                    onRequestClick = {},
                    onAvatarClick = null,
                    onAccept = {},
                    onRejectClick = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("chat_requests_empty_state").assertIsDisplayed()
        composeTestRule.onNode(hasText("No chat requests") and isHeading()).assertIsDisplayed()
        composeTestRule.onNodeWithText("You're all caught up!").assertIsDisplayed()
    }

    @Test
    fun detailPlaceholder_rendersLocalizedEmptyState() {
        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true, systemContrast = 1f),
            ) {
                ChatRequestDetailPlaceholder()
            }
        }

        composeTestRule.onNodeWithTag("chat_requests_detail_placeholder").assertIsDisplayed()
        composeTestRule.onNode(hasText("Select a chat request") and isHeading()).assertIsDisplayed()
    }

    @Test
    fun formatRequestTimestamp_formatsRelativeIntervals() {
        val now = 1_700_000_000_000L
        assertEquals("now", formatRequestTimestamp(now - 10_000L, now))
        assertEquals("2m", formatRequestTimestamp(now - 2 * 60_000L, now))
        assertEquals("18m", formatRequestTimestamp(now - 18 * 60_000L, now))
        assertEquals("3h", formatRequestTimestamp(now - 3 * 3_600_000L, now))
        assertEquals("2d", formatRequestTimestamp(now - 2 * 86_400_000L, now))
    }

    @Test
    fun bskyMembersSheet_scrollsAndInvokesProfileNavigation() {
        val members =
            (1..25).map { idx ->
                BlueskyProfile(
                    did = "did:plc:member$idx",
                    handle = "member$idx.bsky.social",
                    displayName = "Member $idx",
                    avatarUrl = null,
                )
            }
        var clickedDid: String? = null

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                BskyMembersSheet(
                    members = members,
                    onDismiss = {},
                    onMemberClick = { clickedDid = it },
                )
            }
        }

        composeTestRule
            .onNodeWithTag("bsky_members_list")
            .assert(hasScrollAction())
            .performScrollToNode(hasText("Member 25"))
        composeTestRule.onNodeWithText("Member 25").performClick()

        assertEquals("did:plc:member25", clickedDid)
    }

    @Test
    fun reactionsDetailSheet_scrollsAndInvokesProfileNavigation() {
        val members =
            (1..25).map { idx ->
                BlueskyProfile(
                    did = "did:plc:reactor$idx",
                    handle = "reactor$idx.bsky.social",
                    displayName = "Reactor $idx",
                    avatarUrl = null,
                )
            }
        val reactions =
            (1..25).map { idx ->
                BlueskyReaction(
                    value = "🔥",
                    senderDid = "did:plc:reactor$idx",
                    createdAt = Date(1_700_000_000_000L),
                )
            }
        var clickedDid: String? = null

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                ReactionsDetailSheet(
                    reactions = reactions,
                    members = members,
                    onDismiss = {},
                    onMemberClick = { clickedDid = it },
                )
            }
        }

        composeTestRule
            .onNodeWithTag("reactions_detail_list")
            .assert(hasScrollAction())
            .performScrollToNode(hasText("Reactor 25"))
        composeTestRule.onNodeWithText("Reactor 25").performClick()

        assertEquals("did:plc:reactor25", clickedDid)
    }
}
