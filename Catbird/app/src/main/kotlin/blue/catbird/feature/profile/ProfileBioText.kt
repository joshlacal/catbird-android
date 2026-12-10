package blue.catbird.feature.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.theme.accentTextColor
import blue.catbird.ui.components.HighlightKind
import blue.catbird.ui.components.HighlightToken
import blue.catbird.ui.components.LinkWarningDialog
import blue.catbird.ui.components.findHighlightTokens
import blue.catbird.util.InAppBrowser
import blue.catbird.util.LinkWarningHelper

/** Where a tapped bio token leads. */
sealed interface BioLinkTarget {
    data class Url(val url: String, val label: String) : BioLinkTarget
    data class Mention(val handle: String) : BioLinkTarget
    data class Hashtag(val tag: String) : BioLinkTarget
}

/** Maps a token from [findHighlightTokens] to its destination; bare domains open over https. */
fun bioLinkTarget(token: HighlightToken): BioLinkTarget = when (token.kind) {
    HighlightKind.MENTION -> BioLinkTarget.Mention(token.text.removePrefix("@"))
    HighlightKind.HASHTAG -> BioLinkTarget.Hashtag(token.text.removePrefix("#"))
    HighlightKind.URL -> {
        val lower = token.text.lowercase()
        val url = if (lower.startsWith("http://") || lower.startsWith("https://")) token.text else "https://${token.text}"
        BioLinkTarget.Url(url = url, label = token.text)
    }
}

/**
 * Profile bio with tappable links, mentions and hashtags. Links go through the shared
 * link-warning check and [InAppBrowser]; mentions and hashtags use the caller's navigation.
 */
@Composable
fun ProfileBioText(
    text: String,
    onMentionClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    val context = LocalContext.current
    val settings = remember(context) { SettingsRepository(context.applicationContext) }
    var pendingWarningUrl by remember { mutableStateOf<String?>(null) }
    val accentColor = accentTextColor()

    val onTarget: (BioLinkTarget) -> Unit = { target ->
        when (target) {
            is BioLinkTarget.Mention -> onMentionClick(target.handle)
            is BioLinkTarget.Hashtag -> onHashtagClick(target.tag)
            is BioLinkTarget.Url ->
                if (LinkWarningHelper.linkRequiresWarning(target.url, target.label)) {
                    pendingWarningUrl = target.url
                } else {
                    InAppBrowser.openUrl(context, target.url, settings.useInAppBrowser)
                }
        }
    }

    val currentOnTarget by rememberUpdatedState(onTarget)
    val annotated = remember(text, accentColor) {
        val linkStyles = TextLinkStyles(style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium))
        buildAnnotatedString {
            append(text)
            for (token in findHighlightTokens(text)) {
                val target = bioLinkTarget(token)
                addLink(
                    LinkAnnotation.Clickable(tag = token.text, styles = linkStyles) { currentOnTarget(target) },
                    start = token.start,
                    end = token.end,
                )
            }
        }
    }

    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )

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
