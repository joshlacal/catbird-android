package blue.catbird

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.navigation.Routes
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.PostEmbed
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkAction
import blue.catbird.ui.richtext.RichTextLinkHandler
import blue.catbird.ui.richtext.resolveRichLinkAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LinkedRecordInteractionTest {
    @get:Rule
    val ui = createComposeRule()

    @Test
    fun embeddedFeedTakesTheFeedRouteWhenTapped() {
        val choices = mutableListOf<RichLinkAction>()
        val uri = "at://did:plc:ewvi7nxzyoun6zhxrhs64oiz/app.bsky.feed.generator/3ju"
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalRichTextLinkHandler provides RichTextLinkHandler { choices += resolveRichLinkAction(it) }) {
                    PostEmbed(
                        FeedEmbed.LinkedRecord(
                            "Feed",
                            "Birdwatching",
                            "https://bsky.app/profile/did:plc:ewvi7nxzyoun6zhxrhs64oiz/feed/3ju",
                        ),
                    )
                }
            }
        }
        captureExpressiveScreen("feed-linked-record", ui.onRoot())
        ui.onNodeWithText("Birdwatching").performClick()
        ui.runOnIdle { assertEquals(listOf(RichLinkAction.Navigate(Routes.feedDetail(uri))), choices) }
    }
}
