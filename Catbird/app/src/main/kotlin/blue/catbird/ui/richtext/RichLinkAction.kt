package blue.catbird.ui.richtext

import androidx.core.net.toUri
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.navigation.Routes
import blue.catbird.util.LinkWarningHelper

/** What a tap on a rich-text span does. */
sealed interface RichLinkAction {
    data class Navigate(
        val route: String,
    ) : RichLinkAction

    /** Open in the browser without asking. */
    data class OpenUrl(
        val url: String,
    ) : RichLinkAction

    /** Show the link warning first; [url] opens only after the user confirms. */
    data class ConfirmUrl(
        val url: String,
    ) : RichLinkAction

    /** Open the contextual hashtag action sheet with optional author context. */
    data class OpenHashtagMenu(
        val tag: String,
        val authorHandle: String? = null,
    ) : RichLinkAction
}

/**
 * Pure tap routing shared by posts, bios and chat. Mentions go to the profile (DID from a facet,
 * or a handle the profile screen resolves), hashtags open the contextual hashtag action sheet.
 * Links whose target and visible text disagree, or whose target is unsafe, always go through the
 * warning first; clean bsky.app / catbird.blue links open in app; everything else opens in the
 * browser.
 */
fun resolveRichLinkAction(
    target: RichLinkTarget,
    requiresWarning: (url: String, label: String) -> Boolean = LinkWarningHelper::linkRequiresWarning,
    inAppRoute: (url: String) -> String? = ::deepLinkRouteFor,
): RichLinkAction =
    when (target) {
        is RichLinkTarget.Mention -> RichLinkAction.Navigate(Routes.profile(target.didOrHandle))
        is RichLinkTarget.Hashtag ->
            RichLinkAction.OpenHashtagMenu(
                tag = target.tag,
                authorHandle = HashtagUtils.normalizeAuthorHandle(target.authorHandle),
            )
        is RichLinkTarget.Url ->
            when {
                requiresWarning(target.url, target.label) -> RichLinkAction.ConfirmUrl(target.url)
                else -> inAppRoute(target.url)?.let { RichLinkAction.Navigate(it) } ?: RichLinkAction.OpenUrl(target.url)
            }
    }

/** In-app route for a Bluesky / Catbird web link, never an OAuth callback. */
internal fun deepLinkRouteFor(url: String): String? = runCatching { DeepLinkHandler.parseUri(url.toUri()).route }.getOrNull()
