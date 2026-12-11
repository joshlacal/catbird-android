package blue.catbird

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.feature.feeds.communities.CommunityContent
import blue.catbird.feature.feeds.communities.CommunityDetail
import blue.catbird.feature.feeds.communities.CommunityLink
import blue.catbird.feature.feeds.communities.CommunityState
import blue.catbird.feature.feeds.communities.CommunitySummary
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommunityDiscoveryTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun opensCommunityAndRoutesHydratedMemberAndPost() {
        val community = CommunitySummary(7, "Urban birders", "Field notes from neighborhood walks.", "Outdoors")
        val profile = CommunityLink("did:plc:222222222222222222222222", "Mira", "@mira.example")
        val post = CommunityLink("at://${profile.key}/app.bsky.feed.post/first", profile.subtitle, "First kingfisher of the season")
        var opened = ""
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                var state by remember { mutableStateOf(CommunityState(entries = listOf(community), loading = false)) }
                CommunityContent(
                    state = state,
                    onSearch = {},
                    onSelect = {
                        state =
                            state.copy(selected = it, detail = CommunityDetail(it, listOf(profile), emptyList(), listOf(post), emptyList()))
                    },
                    onMore = {},
                    onMoreMembers = {},
                    onRetry = {},
                    onOpenProfile = { opened = it },
                    onOpenPost = { opened = it },
                )
            }
        }
        ui
            .onNode(hasClickAction() and hasText(community.title))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        captureExpressiveScreen("community-discovery", ui.onRoot())
        val list = ui.onNode(hasScrollToIndexAction())
        list.performScrollToKey(post.key)
        ui.onNodeWithText(post.subtitle).performClick()
        ui.runOnIdle { assertEquals(post.key, opened) }
        list.performScrollToKey(profile.key)
        ui.onNodeWithText(profile.title).performClick()
        ui.runOnIdle { assertEquals(profile.key, opened) }
    }
}
