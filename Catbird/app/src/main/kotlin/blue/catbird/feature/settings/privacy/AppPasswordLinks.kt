package blue.catbird.feature.settings.privacy

/**
 * App passwords cannot be managed from inside Catbird. Every Catbird session is an OAuth
 * session (through the nest gateway, or direct OAuth), and:
 * - the reference PDS refuses `com.atproto.server.listAppPasswords`, `createAppPassword` and
 *   `revokeAppPassword` for OAuth credentials ("OAuth credentials are not supported for this
 *   endpoint");
 * - nest additionally never proxies `createAppPassword` / `revokeAppPassword`.
 *
 * So instead of a screen that can only fail, Privacy and Security explains this and links to
 * the Bluesky web app, where a password sign-in can manage app passwords.
 */
object AppPasswordLinks {
    const val MANAGE_URL = "https://bsky.app/settings/app-passwords"
}
