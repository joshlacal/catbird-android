package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.feed.FeedPageState
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.SmartFilterAction
import blue.catbird.domain.feed.SmartFilterRule
import blue.catbird.domain.feed.SmartPostKind
import blue.catbird.feature.smartfilters.SmartFiltersContent
import blue.catbird.feature.smartfilters.SmartFiltersUiState
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.feed.FeedPageList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmartFiltersTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun createDisableEditAndDeleteFollowingRule() {
        val state = mutableStateOf(SmartFiltersUiState("did:plc:owner"))
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                SmartFiltersContent(
                    state.value,
                    false,
                    null,
                    {},
                    {},
                    onSave = { _, rule, _, done ->
                        state.value = state.value.copy(rules = listOf(rule))
                        done()
                    },
                    onEnable = { _, _, enabled ->
                        state.value = state.value.copy(rules = state.value.rules.map { it.copy(enabled = enabled) })
                    },
                    onRemove = { _, _ -> state.value = state.value.copy(rules = emptyList()) },
                )
            }
        }
        compose.onNodeWithText("Add filter").performClick()
        compose
            .onNodeWithText("Hide")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        captureExpressiveScreen("following-filter-editor", compose.onNode(isRoot() and hasAnyDescendant(hasText("Cancel"))))
        compose.onNodeWithText("Save").performClick()
        compose
            .onNodeWithText("Replies")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
            .assertIsOff()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("Quote posts").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle {
            assertEquals(
                setOf(SmartPostKind.Reply, SmartPostKind.Quote),
                state.value.rules
                    .single()
                    .kinds,
            )
        }
        compose.onNodeWithText("Delete").performClick()
        compose.runOnIdle { assertEquals(emptyList<SmartFilterRule>(), state.value.rules) }
    }

    @Test
    fun collapsedFollowingRowRevealsOnlyItsRequestedSlice() {
        val rule = SmartFilterRule("rule", setOf(SmartPostKind.Repost), SmartFilterAction.Collapse)
        val disclosure = FeedRow.CollapsedByFilter("slice", rule)
        val opened = mutableListOf<FeedRow.CollapsedByFilter>()
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                FeedPageList(
                    state = FeedPageState(rows = listOf(disclosure), hasMore = false),
                    descriptor = FeedDescriptor.Following,
                    listState = rememberLazyListState(),
                    onRefresh = {},
                    onLoadMore = {},
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                    onRevealFilter = { opened += it },
                )
            }
        }
        captureExpressiveScreen("following-collapsed-filter", compose.onRoot())
        compose.onNodeWithText("Show post").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf(disclosure), opened) }
    }
}
