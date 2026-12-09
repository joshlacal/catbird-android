package blue.catbird.feature.thread

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.model.LikeUser
import blue.catbird.domain.model.RepostUser
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PostEngagementUsersScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun likedByScreen_rendersUsersAndHandlesCallbacks() {
        val state = MutableStateFlow(
            EngagementUiState(
                items = listOf(
                    LikeUser(
                        did = "did:plc:alice",
                        handle = "alice.bsky.social",
                        displayName = "Alice",
                        avatarUrl = null,
                        indexedAt = "2026-08-24T12:00:00Z",
                    ),
                    LikeUser(
                        did = "did:plc:bob",
                        handle = "bob.bsky.social",
                        displayName = "   ",
                        avatarUrl = null,
                        indexedAt = "2026-08-24T12:01:00Z",
                    ),
                ),
                cursor = null,
                isLoading = false,
            ),
        )
        val vm = mockk<PostEngagementViewModel>(relaxed = true)
        every { vm.likedBy } returns state

        var clickedDid: String? = null
        var backClicked = false

        composeTestRule.setContent {
            MaterialTheme {
                PostLikedByScreen(
                    onBack = { backClicked = true },
                    onUserClick = { clickedDid = it },
                    viewModel = vm,
                )
            }
        }

        composeTestRule.onNodeWithText("Liked by").assertIsDisplayed()
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("@alice.bsky.social").assertIsDisplayed()
        composeTestRule.onNodeWithText("bob.bsky.social").assertIsDisplayed()
        composeTestRule.onNodeWithText("@bob.bsky.social").assertIsDisplayed()

        composeTestRule.onNodeWithText("Alice").performClick()
        assertEquals("did:plc:alice", clickedDid)

        composeTestRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backClicked)

        verify(atLeast = 1) { vm.loadInitial(EngagementKind.LIKES) }
    }

    @Test
    fun likedByScreen_emptyAndErrorStatesShowLikesCopyAndRetry() {
        val state = MutableStateFlow(
            EngagementUiState<LikeUser>(
                items = emptyList(),
                isLoading = false,
                error = null,
            ),
        )
        val vm = mockk<PostEngagementViewModel>(relaxed = true)
        every { vm.likedBy } returns state

        composeTestRule.setContent {
            MaterialTheme {
                PostLikedByScreen(onBack = {}, viewModel = vm)
            }
        }

        composeTestRule.onNodeWithText("No likes yet").assertIsDisplayed()

        state.value = EngagementUiState(
            items = emptyList(),
            isLoading = false,
            error = "Network offline",
        )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Network offline").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        verify(exactly = 1) { vm.refresh(EngagementKind.LIKES) }
    }

    @Test
    fun repostedByScreen_rendersRepostsCopyUsersAndRetry() {
        val state = MutableStateFlow(
            EngagementUiState<RepostUser>(
                items = emptyList(),
                isLoading = false,
                error = null,
            ),
        )
        val vm = mockk<PostEngagementViewModel>(relaxed = true)
        every { vm.repostedBy } returns state

        var clickedDid: String? = null

        composeTestRule.setContent {
            MaterialTheme {
                PostRepostedByScreen(
                    onBack = {},
                    onUserClick = { clickedDid = it },
                    viewModel = vm,
                )
            }
        }

        composeTestRule.onNodeWithText("Reposted by").assertIsDisplayed()
        composeTestRule.onNodeWithText("No reposts yet").assertIsDisplayed()
        verify(atLeast = 1) { vm.loadInitial(EngagementKind.REPOSTS) }

        state.value = EngagementUiState(
            items = emptyList(),
            isLoading = false,
            error = "Rate limited",
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Rate limited").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        verify(exactly = 1) { vm.refresh(EngagementKind.REPOSTS) }

        state.value = EngagementUiState(
            items = listOf(
                RepostUser(
                    did = "did:plc:carol",
                    handle = "carol.bsky.social",
                    displayName = "Carol",
                    avatarUrl = null,
                ),
            ),
            isLoading = false,
            error = null,
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Carol").performClick()
        assertEquals("did:plc:carol", clickedDid)
    }
}
