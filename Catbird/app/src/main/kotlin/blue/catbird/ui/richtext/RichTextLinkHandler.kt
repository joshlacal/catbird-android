package blue.catbird.ui.richtext

import androidx.compose.runtime.staticCompositionLocalOf

/** Receives taps on rich-text spans. One app-wide instance lives in [RichTextLinkHost]. */
fun interface RichTextLinkHandler {
    fun onLinkClick(target: RichLinkTarget)
}

/** Null outside [RichTextLinkHost] (previews, tests): text then renders styled but not tappable. */
val LocalRichTextLinkHandler = staticCompositionLocalOf<RichTextLinkHandler?> { null }
