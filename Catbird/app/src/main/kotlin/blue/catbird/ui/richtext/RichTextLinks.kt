package blue.catbird.ui.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.navigation.Routes
import blue.catbird.ui.components.LinkWarningDialog
import blue.catbird.util.InAppBrowser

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
 * Provides the shared tap handler: profile routes go to [onNavigate] (or [onMentionClick]),
 * hashtags open [onHashtagMenu] (or [onHashtagClick] / tag feed fallback), and links go through
 * [resolveRichLinkAction] and the link warning before [InAppBrowser].
 */
@Composable
fun RichTextLinkHost(
    onNavigate: ((String) -> Unit)?,
    onMentionClick: ((String) -> Unit)? = null,
    onHashtagClick: ((String) -> Unit)? = null,
    onHashtagMenu: ((tag: String, authorHandle: String?) -> Unit)? = null,
    onUrlClick: ((RichLinkTarget.Url) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val settings = remember(context) { SettingsRepository(context.applicationContext) }
    var pendingWarningUrl by remember { mutableStateOf<String?>(null) }
    val navigate by rememberUpdatedState(onNavigate)
    val mention by rememberUpdatedState(onMentionClick)
    val hashtag by rememberUpdatedState(onHashtagClick)
    val hashtagMenu by rememberUpdatedState(onHashtagMenu)
    val url by rememberUpdatedState(onUrlClick)

    val handler =
        remember(context, settings) {
            RichTextLinkHandler { target ->
                dispatchRichLinkTarget(
                    target = target,
                    onNavigate = navigate,
                    onMentionClick = mention,
                    onHashtagClick = hashtag,
                    onHashtagMenu = hashtagMenu,
                    onUrlClick = url,
                    onOpenExternalUrl = { openUrl -> InAppBrowser.openUrl(context, openUrl, settings.useInAppBrowser) },
                    onConfirmUrl = { warnUrl -> pendingWarningUrl = warnUrl },
                )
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

@Suppress("LongParameterList")
private fun dispatchRichLinkTarget(
    target: RichLinkTarget,
    onNavigate: ((String) -> Unit)?,
    onMentionClick: ((String) -> Unit)?,
    onHashtagClick: ((String) -> Unit)?,
    onHashtagMenu: ((tag: String, authorHandle: String?) -> Unit)?,
    onUrlClick: ((RichLinkTarget.Url) -> Unit)?,
    onOpenExternalUrl: (String) -> Unit,
    onConfirmUrl: (String) -> Unit,
) {
    when {
        target is RichLinkTarget.Url && onUrlClick != null -> onUrlClick(target)
        target is RichLinkTarget.Mention && onMentionClick != null -> onMentionClick(target.didOrHandle)
        target is RichLinkTarget.Hashtag && onHashtagClick != null -> onHashtagClick(target.tag)
        else ->
            when (val action = resolveRichLinkAction(target, inAppRoute = { url -> onNavigate?.let { deepLinkRouteFor(url) } })) {
                is RichLinkAction.Navigate -> onNavigate?.invoke(action.route)
                is RichLinkAction.OpenUrl -> onOpenExternalUrl(action.url)
                is RichLinkAction.ConfirmUrl -> onConfirmUrl(action.url)
                is RichLinkAction.OpenHashtagMenu -> {
                    if (onHashtagMenu != null) {
                        onHashtagMenu(action.tag, action.authorHandle)
                    } else {
                        onNavigate?.invoke(Routes.hashtag(HashtagUtils.routeTag(action.tag), author = action.authorHandle))
                    }
                }
            }
    }
}
