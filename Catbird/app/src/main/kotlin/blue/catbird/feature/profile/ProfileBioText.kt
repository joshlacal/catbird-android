package blue.catbird.feature.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import blue.catbird.ui.components.rememberHighlightedPostText
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.ui.richtext.RichTextLinkHost

/**
 * Profile bio with tappable links, mentions and hashtags through the shared rich-text handler.
 * Mentions and hashtags use the caller's navigation; links defer to the app-wide handler when
 * one is installed (in-app routes for Bluesky links), else the warning check + in-app browser.
 */
@Composable
fun ProfileBioText(
    text: String,
    onMentionClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    val outer = LocalRichTextLinkHandler.current
    RichTextLinkHost(
        onNavigate = null,
        onMentionClick = onMentionClick,
        onHashtagClick = onHashtagClick,
        onUrlClick = outer?.let { handler -> { target: RichLinkTarget.Url -> handler.onLinkClick(target) } },
    ) {
        Text(
            text = rememberHighlightedPostText(text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    }
}
