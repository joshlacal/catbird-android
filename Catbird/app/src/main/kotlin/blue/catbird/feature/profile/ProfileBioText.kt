package blue.catbird.feature.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import blue.catbird.ui.components.rememberHighlightedPostText
import blue.catbird.ui.richtext.HashtagUtils
import blue.catbird.ui.richtext.LocalRichTextAuthorHandle
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.ui.richtext.RichTextLinkHost

/**
 * Profile bio with tappable links, mentions and hashtags through the shared rich-text handler.
 * Mentions use the caller's navigation; hashtags and links defer to the app-wide handler when
 * one is installed (opening the hashtag action sheet with [authorHandle] context and in-app
 * routes for Bluesky links), else fall back to [onHashtagClick] / link warning + in-app browser.
 */
@Composable
fun ProfileBioText(
    text: String,
    onMentionClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    authorHandle: String? = null,
) {
    val outer = LocalRichTextLinkHandler.current
    val normalizedAuthor = HashtagUtils.normalizeAuthorHandle(authorHandle)
    RichTextLinkHost(
        onNavigate = null,
        onMentionClick = onMentionClick,
        onHashtagClick =
            if (outer != null) {
                { tag -> outer.onLinkClick(RichLinkTarget.Hashtag(tag = tag, authorHandle = normalizedAuthor)) }
            } else {
                onHashtagClick
            },
        onUrlClick = outer?.let { handler -> { target: RichLinkTarget.Url -> handler.onLinkClick(target) } },
    ) {
        CompositionLocalProvider(LocalRichTextAuthorHandle provides normalizedAuthor) {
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
}
