package blue.catbird.feature.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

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
