package blue.catbird.feature.chat.bluesky

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.input.TextFieldValue
import blue.catbird.domain.model.BlueskyEmbedMediaThumbnail
import blue.catbird.domain.model.BlueskyMessageEmbed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MessageEmbedAndInputBarTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `MessageInputBar enables Send with staged embed even when text is blank`() {
        var sentCount = 0
        composeTestRule.setContent {
            MaterialTheme {
                MessageInputBar(
                    value = TextFieldValue(""),
                    hasStagedEmbed = true,
                    onValueChange = {},
                    onSend = { sentCount++ },
                )
            }
        }

        composeTestRule
            .onNodeWithTag("bsky_send_button")
            .assertIsEnabled()
            .performClick()
        assertEquals(1, sentCount)
    }

    @Test
    fun `MessageInputBar disables Send when text is blank and no embed is staged`() {
        composeTestRule.setContent {
            MaterialTheme {
                MessageInputBar(
                    value = TextFieldValue("   "),
                    hasStagedEmbed = false,
                    onValueChange = {},
                    onSend = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("bsky_send_button").assertIsNotEnabled()
    }

    @Test
    fun `MessageEmbedCard renders thumbnails, video badge, overflow badge, and rich record cards`() {
        var clickedFeed: String? = null
        var clickedList: String? = null
        var clickedLabeler: String? = null
        var clickedStarterPack: String? = null
        var clickedInviteUrl: String? = null

        val postWithMedia =
            BlueskyMessageEmbed.Post(
                uri = "at://did:plc:a/app.bsky.feed.post/1",
                cid = "cid1",
                authorDid = "did:plc:a",
                authorHandle = "alice.bsky.social",
                authorDisplayName = "Alice",
                authorAvatarUrl = null,
                text = "Media post",
                mediaCount = 6,
                indexedAt = Date(),
                labels = emptyList(),
                mediaThumbnails =
                    listOf(
                        BlueskyEmbedMediaThumbnail("https://cdn.example/1.jpg", "one", isVideo = false),
                        BlueskyEmbedMediaThumbnail("https://cdn.example/2.jpg", "two", isVideo = true),
                        BlueskyEmbedMediaThumbnail("https://cdn.example/3.jpg", "three", isVideo = false),
                        BlueskyEmbedMediaThumbnail("https://cdn.example/4.jpg", "four", isVideo = false),
                        BlueskyEmbedMediaThumbnail("https://cdn.example/5.jpg", "five", isVideo = false),
                    ),
            )
        val feed =
            BlueskyMessageEmbed.Feed(
                uri = "at://did:plc:c/app.bsky.feed.generator/hot",
                cid = "cid2",
                displayName = "Discover",
                creatorDid = "did:plc:c",
                creatorHandle = "bsky.app",
                description = "Trending posts",
                avatarUrl = null,
                likeCount = 10,
            )
        val list =
            BlueskyMessageEmbed.ListRecord(
                uri = "at://did:plc:c/app.bsky.graph.list/1",
                cid = "cid3",
                name = "Designers",
                creatorDid = "did:plc:c",
                creatorHandle = "alice.bsky.social",
                purpose = "app.bsky.graph.defs#curatelist",
                description = null,
                avatarUrl = null,
                listItemCount = 8,
            )
        val labeler =
            BlueskyMessageEmbed.Labeler(
                uri = "at://did:plc:lab/app.bsky.labeler.service/self",
                cid = "cid4",
                creatorDid = "did:plc:lab",
                creatorHandle = "mod.bsky.social",
                creatorDisplayName = "Moderation Service",
                avatarUrl = null,
                description = "Community labels",
                likeCount = 5,
            )
        val starterPack =
            BlueskyMessageEmbed.StarterPack(
                uri = "at://did:plc:c/app.bsky.graph.starterpack/1",
                cid = "cid5",
                name = "Kotlin Pack",
                creatorDid = "did:plc:c",
                creatorHandle = "kotlin.bsky.social",
                description = "Follow Kotlin devs",
                listItemCount = 12,
                joinedAllTimeCount = 45,
            )
        val activeInvite =
            BlueskyMessageEmbed.GroupInvite(
                code = "JOIN99",
                name = "Weekend Crew",
                memberCount = 3,
                memberLimit = 25,
                isAvailable = true,
            )
        val deadInvite =
            BlueskyMessageEmbed.GroupInvite(
                code = "EXPIRED",
                name = null,
                memberCount = null,
                memberLimit = null,
                isAvailable = false,
            )

        composeTestRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MessageEmbedCard(embed = postWithMedia, onPostClick = {})
                    MessageEmbedCard(embed = feed, onPostClick = {}, onFeedClick = { clickedFeed = it })
                    MessageEmbedCard(embed = list, onPostClick = {}, onListClick = { clickedList = it })
                    MessageEmbedCard(embed = labeler, onPostClick = {}, onLabelerClick = { clickedLabeler = it })
                    MessageEmbedCard(embed = starterPack, onPostClick = {}, onStarterPackClick = { clickedStarterPack = it })
                    MessageEmbedCard(embed = activeInvite, onPostClick = {}, onGroupInviteClick = { clickedInviteUrl = it })
                    MessageEmbedCard(embed = deadInvite, onPostClick = {})
                }
            }
        }

        composeTestRule.onNodeWithTag("dm_embed_media_strip", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("dm_embed_video_badge", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("dm_embed_overflow_badge", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("+2", useUnmergedTree = true).performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("dm_embed_feed").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("dm_embed_list").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("dm_embed_labeler").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("dm_embed_starter_pack").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("dm_embed_group_invite").performScrollTo().performClick()
        composeTestRule.onNodeWithText("This invite is no longer available").performScrollTo().assertIsDisplayed()

        assertEquals(feed.uri, clickedFeed)
        assertEquals(list.uri, clickedList)
        assertEquals(labeler.creatorDid, clickedLabeler)
        assertEquals(starterPack.uri, clickedStarterPack)
        assertTrue(clickedInviteUrl == "https://bsky.app/chat/JOIN99")
    }
}
