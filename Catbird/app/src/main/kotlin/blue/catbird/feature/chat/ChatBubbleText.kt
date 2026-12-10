package blue.catbird.feature.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.ui.components.rememberHighlightedPostText

/**
 * Link, mention and hashtag highlight for text on a sent (accent-gradient) bubble. Uses the
 * bubble's own contrast-verified [ink] (never the accent color, which would sit on the accent
 * gradient) and marks spans by weight + underline instead of hue.
 */
internal fun sentBubbleHighlightStyle(ink: Color): SpanStyle =
    SpanStyle(
        color = ink,
        fontWeight = FontWeight.SemiBold,
        textDecoration = TextDecoration.Underline,
    )

/**
 * Message text for Bluesky and MLS bubbles. Links, mentions and hashtags come from [facets]
 * (Bluesky DMs) or, when there are none (MLS, older DMs), local detection at render time; taps
 * go through the shared rich-text handler (link warning, in-app routes, browser). Sent bubbles
 * mark spans with the bubble [ink] + underline; received bubbles use the accent style.
 */
@Composable
internal fun ChatBubbleText(
    text: String,
    ink: Color,
    isSentBubble: Boolean,
    modifier: Modifier = Modifier,
    facets: List<RichTextFacet> = emptyList(),
) {
    val highlight = if (isSentBubble) remember(ink) { sentBubbleHighlightStyle(ink) } else null
    Text(
        text = rememberHighlightedPostText(text, highlightStyle = highlight, facets = facets),
        style = MaterialTheme.typography.bodyLarge,
        color = ink,
        modifier = modifier,
    )
}
