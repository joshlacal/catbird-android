package blue.catbird.navigation

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.MainActivity
import blue.catbird.data.auth.AuthState
import blue.catbird.services.notifications.NotificationHelper
import blue.catbird.services.notifications.NotificationTrampolineActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class DeepLinkHandlerNotificationTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun `rejects external intent with notification_route and recipient_did lacking internal token`() {
        val externalIntent = Intent().apply {
            putExtra("notification_route", "thread/at%3A%2F%2Fdid%3Aplc%3A123%2Fapp.bsky.feed.post%2F456")
            putExtra("notification_recipient_did", "did:plc:victim")
        }

        val result = DeepLinkHandler.parse(externalIntent)
        assertNull(result.route)
        assertNull(result.requiredDid)
    }

    @Test
    fun `rejects external intent with forged auth token or raw conversationId extras`() {
        val forgedTokenIntent = Intent().apply {
            putExtra("notification_route", Routes.NOTIFICATIONS)
            putExtra("notification_recipient_did", "did:plc:victim")
            putExtra(InternalNotificationIntentAuth.EXTRA_INTERNAL_AUTH_TOKEN, "forged-token-value")
        }
        val forgedResult = DeepLinkHandler.parse(forgedTokenIntent)
        assertNull(forgedResult.route)
        assertNull(forgedResult.requiredDid)

        val externalConvoIntent = Intent().apply {
            putExtra("conversationId", "convo-123")
            putExtra("convo_id", "convo-123")
            putExtra("is_bsky", false)
        }
        val convoResult = DeepLinkHandler.parse(externalConvoIntent)
        assertNull(convoResult.route)
        assertNull(convoResult.requiredDid)
    }

    @Test
    fun `trampoline authenticated notification_route and recipient_did parse allowlisted destinations`() {
        val rawThread = Intent().apply {
            putExtra("notification_route", "thread/at%3A%2F%2Fdid%3Aplc%3A123%2Fapp.bsky.feed.post%2F456")
            putExtra("notification_recipient_did", "did:plc:recipient1234567890abcdef")
        }
        val forwardedThread = NotificationTrampolineActivity.buildForwardIntent(context, rawThread)
        val threadResult = DeepLinkHandler.parse(forwardedThread)
        assertEquals(
            Routes.thread("at://did:plc:123/app.bsky.feed.post/456"),
            threadResult.route,
        )
        assertEquals("did:plc:recipient1234567890abcdef", threadResult.requiredDid)

        val rawProfile = Intent().apply {
            putExtra("notification_route", Routes.profile("did:plc:alice123"))
        }
        val profileResult = DeepLinkHandler.parse(NotificationTrampolineActivity.buildForwardIntent(context, rawProfile))
        assertEquals(Routes.profile("did:plc:alice123"), profileResult.route)
        assertNull(profileResult.requiredDid)

        val rawNotifs = Intent().apply {
            putExtra("notification_route", Routes.NOTIFICATIONS)
        }
        val notifsResult = DeepLinkHandler.parse(NotificationTrampolineActivity.buildForwardIntent(context, rawNotifs))
        assertEquals(Routes.NOTIFICATIONS, notifsResult.route)
    }

    @Test
    fun `trampoline authenticated conversation intent routes to MLS or Bluesky conversation`() {
        val mlsSource = Intent().apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "convo-123")
            putExtra(NotificationHelper.EXTRA_IS_BSKY, false)
        }
        val mlsResult = DeepLinkHandler.parse(NotificationTrampolineActivity.buildForwardIntent(context, mlsSource))
        assertEquals(Routes.conversationDetail("convo-123"), mlsResult.route)
        assertNull(mlsResult.requiredDid)

        val bskySource = Intent().apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "bsky-456")
            putExtra(NotificationHelper.EXTRA_IS_BSKY, true)
        }
        val bskyResult = DeepLinkHandler.parse(NotificationTrampolineActivity.buildForwardIntent(context, bskySource))
        assertEquals(Routes.bskyConversation("bsky-456"), bskyResult.route)
    }

    @Test
    fun `drops disallowed routes and invalid recipient DIDs even when internally authenticated`() {
        val disallowedRoutes = listOf(
            "settings/account",
            "settings/labyrinth",
            "post_composer",
            "post_composer?initialText=evil",
            "login",
            "profile/me",
            "profile/alice/followers",
            "thread/https%3A%2F%2Fevil.example",
            "notifications?injected=1",
            "conversation/..",
            "conversation/a/b",
            "bsky_conversation/c1?pendingEmbedUri=evil",
        )
        for (badRoute in disallowedRoutes) {
            val intent = InternalNotificationIntentAuth.attachToken(
                Intent().putExtra("notification_route", badRoute),
            )
            val result = DeepLinkHandler.parse(intent)
            assertNull("Disallowed route '$badRoute' must be dropped", result.route)
            assertNull("Disallowed route '$badRoute' must not carry requiredDid", result.requiredDid)
        }

        val badDidIntent = InternalNotificationIntentAuth.attachToken(
            Intent()
                .putExtra("notification_route", Routes.NOTIFICATIONS)
                .putExtra("notification_recipient_did", "../not-a-did"),
        )
        val badDidResult = DeepLinkHandler.parse(badDidIntent)
        assertNull("Invalid notification_recipient_did must fail closed", badDidResult.route)
        assertNull(badDidResult.requiredDid)
    }

    @Test
    fun `route builders URL-encode path traversal and special characters into a single segment`() {
        val traversal = "../settings/account?foo=bar#frag"
        val convoRoute = Routes.conversationDetail(traversal)
        assertTrue(convoRoute.startsWith("conversation/"))
        assertEquals(2, convoRoute.split('/').size)
        assertFalse(convoRoute.contains('?'))
        assertFalse(convoRoute.contains('#'))
        assertEquals(traversal, Routes.decodeRouteParam(convoRoute.substringAfter("conversation/")))

        val profileRoute = Routes.profile(traversal)
        assertTrue(profileRoute.startsWith("profile/"))
        assertEquals(2, profileRoute.split('/').size)
        assertFalse(profileRoute.contains('?'))
        assertEquals(traversal, Routes.decodeRouteParam(profileRoute.substringAfter("profile/")))

        val dotDotRoute = Routes.conversationDetail("..")
        assertEquals("conversation/%2E%2E", dotDotRoute)
        assertEquals("..", Routes.decodeRouteParam(dotDotRoute.substringAfter("conversation/")))

        val bskyRoute = Routes.bskyConversation(traversal)
        assertTrue(bskyRoute.startsWith("bsky_conversation/"))
        assertEquals(2, bskyRoute.split('/').size)
        assertFalse(bskyRoute.contains('?'))

        val followersRoute = Routes.profileFollowers("did:plc:alice/../../settings")
        assertEquals(3, followersRoute.split('/').size)
        assertTrue(followersRoute.endsWith("/followers"))

        val searchRoute = Routes.profileSearch("did:plc:alice/../../settings")
        assertEquals(3, searchRoute.split('/').size)
        assertTrue(searchRoute.endsWith("/search"))
    }

    @Test
    fun `direct share shortcut URI routes safely without trusting raw extras`() {
        val shortcutIntent = Intent(Intent.ACTION_SEND).apply {
            data = Uri.parse("blue.catbird://bsky_conversation/conv-share-1")
        }
        val result = DeepLinkHandler.parse(shortcutIntent)
        assertEquals(Routes.bskyConversation("conv-share-1"), result.route)
    }

    @Test
    fun `MainActivity deep link execution gate requires Authenticated, unlocked, and RESUMED state`() {
        assertFalse(MainActivity.canExecuteDeepLinkNavigation(AuthState.Loading, isAppLocked = false, isResumed = true))
        assertFalse(MainActivity.canExecuteDeepLinkNavigation(AuthState.Unauthenticated, isAppLocked = false, isResumed = true))
        assertFalse(MainActivity.canExecuteDeepLinkNavigation(AuthState.OAuthLoginRequired("https://catbird.blue"), isAppLocked = false, isResumed = true))
        assertFalse(MainActivity.canExecuteDeepLinkNavigation(AuthState.AuthenticationFailed("err"), isAppLocked = false, isResumed = true))
        assertFalse(MainActivity.canExecuteDeepLinkNavigation(AuthState.Authenticated("did:plc:alice"), isAppLocked = true, isResumed = true))
        // Warm-start onNewIntent arrives before onResume evaluates app-lock grace period:
        assertFalse(MainActivity.canExecuteDeepLinkNavigation(AuthState.Authenticated("did:plc:alice"), isAppLocked = false, isResumed = false))
        assertTrue(MainActivity.canExecuteDeepLinkNavigation(AuthState.Authenticated("did:plc:alice"), isAppLocked = false, isResumed = true))
    }

    @Test
    fun `MainActivity allows logged-out starter pack landing routes while blocking all other unauthenticated routes`() {
        val landingRoute = Routes.starterPackLanding(uri = "at://did:plc:alice/app.bsky.graph.starterpack/3labc")
        val starterPackRoute = Routes.starterPack("at://did:plc:alice/app.bsky.graph.starterpack/3labc")
        val shortPackRoute = Routes.starterPackShort("AbCdEf123")

        // Allowed when Unauthenticated, unlocked, resumed, and no account-switch requiredDid
        assertTrue(
            MainActivity.canExecuteDeepLinkNavigation(
                authState = AuthState.Unauthenticated,
                isAppLocked = false,
                isResumed = true,
                route = landingRoute,
            ),
        )
        assertTrue(
            MainActivity.canExecuteDeepLinkNavigation(
                authState = AuthState.Unauthenticated,
                isAppLocked = false,
                isResumed = true,
                route = starterPackRoute,
            ),
        )
        assertTrue(
            MainActivity.canExecuteDeepLinkNavigation(
                authState = AuthState.Unauthenticated,
                isAppLocked = false,
                isResumed = true,
                route = shortPackRoute,
            ),
        )

        // Starter pack routes map to StarterPackLanding with preserved PendingStarterPackContext
        val resolvedFull = MainActivity.resolveUnauthenticatedStarterPackRoute(starterPackRoute)
        assertEquals(landingRoute, resolvedFull?.landingRoute)
        assertEquals("at://did:plc:alice/app.bsky.graph.starterpack/3labc", resolvedFull?.pendingContext?.uri)

        val resolvedShort = MainActivity.resolveUnauthenticatedStarterPackRoute(shortPackRoute)
        assertEquals(Routes.starterPackLanding(shortCode = "AbCdEf123"), resolvedShort?.landingRoute)
        assertEquals("AbCdEf123", resolvedShort?.pendingContext?.shortCode)

        // Blocked while Loading, app-locked, paused/not-resumed, or carrying requiredDid
        assertFalse(
            MainActivity.canExecuteDeepLinkNavigation(
                authState = AuthState.Loading,
                isAppLocked = false,
                isResumed = true,
                route = landingRoute,
            ),
        )
        assertFalse(
            MainActivity.canExecuteDeepLinkNavigation(
                authState = AuthState.Unauthenticated,
                isAppLocked = true,
                isResumed = true,
                route = landingRoute,
            ),
        )
        assertFalse(
            MainActivity.canExecuteDeepLinkNavigation(
                authState = AuthState.Unauthenticated,
                isAppLocked = false,
                isResumed = false,
                route = landingRoute,
            ),
        )
        assertFalse(
            MainActivity.canExecuteDeepLinkNavigation(
                authState = AuthState.Unauthenticated,
                isAppLocked = false,
                isResumed = true,
                route = landingRoute,
                requiredDid = "did:plc:victim",
            ),
        )

        // Strictly block all authenticated, notification, composer, wizard, and traversal routes while logged out
        val blockedUnauthRoutes = listOf(
            Routes.NOTIFICATIONS,
            Routes.thread("at://did:plc:alice/app.bsky.feed.post/123"),
            Routes.profile("did:plc:alice"),
            Routes.conversationDetail("convo-1"),
            Routes.bskyConversation("convo-2"),
            Routes.SETTINGS_ACCOUNT,
            Routes.POST_COMPOSER,
            Routes.starterPackWizard(),
            Routes.ADD_ACCOUNT,
            "starterpack/wizard/edit",
            "starterpack/../settings",
            "starterpack_landing/../../settings",
            "starterpack/short/code?injected=1",
        )
        for (blocked in blockedUnauthRoutes) {
            assertFalse(
                "Unauthenticated route '$blocked' must remain blocked",
                MainActivity.canExecuteDeepLinkNavigation(
                    authState = AuthState.Unauthenticated,
                    isAppLocked = false,
                    isResumed = true,
                    route = blocked,
                ),
            )
        }
    }

    @Test
    fun `DeepLinkHandler routes share intents through ShareIntentParser for images video and multiple images`() {
        val imageUri = Uri.parse("content://media/external/images/media/42")
        val imageIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_TEXT, "Check this photo")
            putExtra(Intent.EXTRA_STREAM, imageUri)
        }
        val imageResult = DeepLinkHandler.parse(imageIntent)
        assertEquals("Check this photo", imageResult.shareText)
        assertEquals(ShareIntentParser.toComposerRoute(imageIntent), imageResult.route)
        assertTrue(imageResult.route!!.contains("sharedImageUris="))
        assertFalse(imageResult.route!!.contains("openGallery=true"))

        val videoUri = Uri.parse("content://media/external/video/media/99")
        val videoIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, videoUri)
        }
        val videoResult = DeepLinkHandler.parse(videoIntent)
        assertEquals(ShareIntentParser.toComposerRoute(videoIntent), videoResult.route)
        assertTrue(videoResult.route!!.contains("sharedVideoUri="))

        val multiIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf(
                    Uri.parse("content://media/external/images/media/1"),
                    Uri.parse("file:///data/data/blue.catbird/databases/secret.db"),
                    Uri.parse("content://media/external/images/media/2"),
                ),
            )
        }
        val multiResult = DeepLinkHandler.parse(multiIntent)
        assertEquals(ShareIntentParser.toComposerRoute(multiIntent), multiResult.route)
        val encoded = multiResult.route!!.substringAfter("sharedImageUris=").substringBefore("&")
        assertEquals(
            listOf(
                "content://media/external/images/media/1",
                "content://media/external/images/media/2",
            ),
            ShareIntentParser.decodeUriList(encoded),
        )
    }
}
