package blue.catbird.ui.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.ui.components.LinkWarningDialog
import blue.catbird.util.InAppBrowser

/** Receives taps on rich-text spans. One app-wide instance lives in [RichTextLinkHost]. */
fun interface RichTextLinkHandler {
    fun onLinkClick(target: RichLinkTarget)
}

/** Null outside [RichTextLinkHost] (previews, tests): text then renders styled but not tappable. */
val LocalRichTextLinkHandler = staticCompositionLocalOf<RichTextLinkHandler?> { null }

private val PressedLinkStyles = TextLinkStyles(pressedStyle = SpanStyle(textDecoration = TextDecoration.Underline))

/**
 * Applies [style] to every span and, when [onClick] is set, a [LinkAnnotation.Clickable] over it.
 * Only the span bounds take the tap, so taps on plain text still reach the parent (e.g. open post).
 */
fun buildRichText(
    text: String,
    spans: List<RichTextSpan>,
    style: SpanStyle,
    onClick: ((RichLinkTarget) -> Unit)?,
): AnnotatedString =
    buildAnnotatedString {
        append(text)
        for (span in spans) {
            addStyle(style, span.start, span.end)
            if (onClick != null) {
                val target = span.target
                addLink(
                    LinkAnnotation.Clickable(tag = "richtext", styles = PressedLinkStyles) { onClick(target) },
                    start = span.start,
                    end = span.end,
                )
            }
        }
    }

/**
 * Provides the shared tap handler: profile and hashtag routes go to [onNavigate] (or the
 * mention / hashtag overrides), links through [resolveRichLinkAction] and the link warning
 * before [InAppBrowser].
 */
@Composable
fun RichTextLinkHost(
    onNavigate: ((String) -> Unit)?,
    onMentionClick: ((String) -> Unit)? = null,
    onHashtagClick: ((String) -> Unit)? = null,
    onUrlClick: ((RichLinkTarget.Url) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val settings = remember(context) { SettingsRepository(context.applicationContext) }
    var pendingWarningUrl by remember { mutableStateOf<String?>(null) }
    val navigate by rememberUpdatedState(onNavigate)
    val mention by rememberUpdatedState(onMentionClick)
    val hashtag by rememberUpdatedState(onHashtagClick)
    val url by rememberUpdatedState(onUrlClick)

    val handler =
        remember(context, settings) {
            RichTextLinkHandler { target ->
                val mentionOverride = mention
                val hashtagOverride = hashtag
                val urlOverride = url
                when {
                    target is RichLinkTarget.Url && urlOverride != null -> urlOverride(target)
                    target is RichLinkTarget.Mention && mentionOverride != null -> mentionOverride(target.didOrHandle)
                    target is RichLinkTarget.Hashtag && hashtagOverride != null -> hashtagOverride(target.tag)
                    else ->
                        when (val action = resolveRichLinkAction(target, inAppRoute = { url -> navigate?.let { deepLinkRouteFor(url) } })) {
                            is RichLinkAction.Navigate -> navigate?.invoke(action.route)
                            is RichLinkAction.OpenUrl -> InAppBrowser.openUrl(context, action.url, settings.useInAppBrowser)
                            is RichLinkAction.ConfirmUrl -> pendingWarningUrl = action.url
                        }
                }
            }
        }

    CompositionLocalProvider(LocalRichTextLinkHandler provides handler, content = content)

    pendingWarningUrl?.let { url ->
        LinkWarningDialog(
            targetUrl = url,
            onConfirm = {
                pendingWarningUrl = null
                InAppBrowser.openUrl(context, url, settings.useInAppBrowser)
            },
            onDismiss = { pendingWarningUrl = null },
        )
    }
}
