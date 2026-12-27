package blue.catbird

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PostModerationInteractionTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun guardedMediaNeverEntersTheTreeBeforeRevealAndTighteningOrChangingPostResetsIt() {
        val warning = ModerationUi(filter = false, blur = true, alert = false, inform = false, noOverride = false, primaryCause = null)
        val title = "Protected media title"
        val initial =
            PostCardData(
                authorDid = "did:plc:ewvi7nxzyoun6zhxrhs64oiz",
                authorName = "River",
                authorHandle = "river.example",
                authorAvatarUrl = null,
                text = "The post caption",
                postUri = "at://did:plc:ewvi7nxzyoun6zhxrhs64oiz/app.bsky.feed.post/one",
                embed = FeedEmbed.LinkedRecord("Feed", title, "https://bsky.app/profile/river.example/feed/birds"),
                moderationMediaUi = warning,
            )
        val post = mutableStateOf(initial)
        val reveal = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.post_moderation_reveal)
        ui.setContent { CatbirdTheme(dynamicColor = false) { PostCard(post.value) } }

        ui.onNodeWithText(title, useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithContentDescription(title, substring = true).assertDoesNotExist()
        ui.onNodeWithText(reveal).assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen("post-media-warning", ui.onRoot())
        ui.onNodeWithText(reveal).performClick()
        ui.onNodeWithText(title, useUnmergedTree = true).assertExists()

        ui.runOnIdle { post.value = initial.copy(postUri = initial.postUri + "-two") }
        ui.onNodeWithText(title, useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithText(reveal).performClick()

        ui.runOnIdle { post.value = post.value.copy(moderationListUi = warning.copy(noOverride = true)) }
        ui.onNodeWithText(reveal).assertDoesNotExist()
        ui.onNodeWithText(initial.text, useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithContentDescription(initial.text, substring = true).assertDoesNotExist()
    }
}
