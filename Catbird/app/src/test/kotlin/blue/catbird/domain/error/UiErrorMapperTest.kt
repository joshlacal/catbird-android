package blue.catbird.domain.error

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.feed.FeedError
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.bsky.BskyAgentException
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdInlineErrorBanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
class UiErrorMapperTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun map_classifiesOfflineTimeoutAuthRateLimitAndServerWithoutLeakingRawText() {
        val offline = UiErrorMapper.map(UnknownHostException("Unable to resolve host bsky.social"))
        assertEquals(UiError.Kind.OFFLINE, offline.kind)
        assertTrue(offline.isRetryable)
        assertFalse(offline.message.contains("UnknownHostException"))
        assertFalse(offline.message.contains("bsky.social"))

        val wrappedOffline = UiErrorMapper.map(
            GatewayException.NetworkError(ConnectException("ECONNREFUSED 10.0.0.1:443"))
        )
        assertEquals(UiError.Kind.OFFLINE, wrappedOffline.kind)
        assertFalse(wrappedOffline.message.contains("10.0.0.1"))

        val timeout = UiErrorMapper.map(SocketTimeoutException("Read timed out after 30000ms"))
        assertEquals(UiError.Kind.TIMEOUT, timeout.kind)
        assertTrue(timeout.isRetryable)
        assertFalse(timeout.message.contains("30000ms"))

        val auth = UiErrorMapper.map(GatewayException.SessionExpired())
        assertEquals(UiError.Kind.AUTH, auth.kind)
        assertFalse(auth.isRetryable)

        val unauthenticated = UiErrorMapper.map(BskyAgentException.NotAuthenticated())
        assertEquals(UiError.Kind.AUTH, unauthenticated.kind)
        assertFalse(unauthenticated.isRetryable)

        val rateLimited = UiErrorMapper.mapHttpStatus(429)
        assertEquals(UiError.Kind.RATE_LIMITED, rateLimited.kind)
        assertTrue(rateLimited.isRetryable)

        val server = UiErrorMapper.mapHttpStatus(503)
        assertEquals(UiError.Kind.SERVER, server.kind)
        assertTrue(server.isRetryable)

        val wrappedHttp = UiErrorMapper.map(RuntimeException("HTTP 429 rate limit exceeded for secret_token=abc"))
        assertEquals(UiError.Kind.RATE_LIMITED, wrappedHttp.kind)
        assertFalse(wrappedHttp.message.contains("secret_token"))
    }

    @Test
    fun map_unknownExceptionNeverExposesRawMessageOrClassName() {
        val sensitive = IllegalStateException("NullPointerException at blue.catbird.secret.TokenStore:42 jwt=eyJhbGci")
        val uiError = UiErrorMapper.map(sensitive)
        assertEquals(UiError.Kind.UNKNOWN, uiError.kind)
        assertTrue(uiError.isRetryable)
        assertFalse(uiError.title.contains("IllegalStateException"))
        assertFalse(uiError.message.contains("NullPointerException"))
        assertFalse(uiError.message.contains("TokenStore"))
        assertFalse(uiError.message.contains("eyJhbGci"))
    }

    @Test
    fun mapFeedError_handlesAllFeedErrorVariantsPlainly() {
        val offlineGen = UiErrorMapper.mapFeedError(
            FeedError.FeedgenDown(
                kind = FeedError.FeedgenDown.Kind.OFFLINE,
                feedUri = "at://did:plc:1/app.bsky.feed.generator/news",
                ownerDid = "did:plc:1",
                message = "502 bad gateway upstream",
            )
        )
        assertEquals(UiError.Kind.FEEDGEN_DOWN, offlineGen.kind)
        assertTrue(offlineGen.isRetryable)
        assertFalse(offlineGen.message.contains("502"))

        val deletedGen = UiErrorMapper.mapFeedError(
            FeedError.FeedgenDown(
                kind = FeedError.FeedgenDown.Kind.DOES_NOT_EXIST,
                feedUri = "at://did:plc:1/app.bsky.feed.generator/gone",
                ownerDid = "did:plc:1",
                message = "UnknownFeed",
            )
        )
        assertEquals(UiError.Kind.FEEDGEN_DOWN, deletedGen.kind)
        assertFalse(deletedGen.isRetryable)

        val blocked = UiErrorMapper.mapFeedError(FeedError.Blocked("BlockedActor"))
        assertEquals(UiError.Kind.BLOCKED, blocked.kind)
        assertFalse(blocked.isRetryable)
    }

    @Test
    fun stateViews_errorAndInlineBannerRenderAndInvokeActions() {
        var retryClicks = 0
        var dismissClicks = 0

        composeRule.setContent {
            CatbirdTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    CatbirdErrorState(
                        title = "Couldn't load feeds",
                        message = "Check your internet connection and try again.",
                        onRetry = { retryClicks++ },
                    )
                    CatbirdInlineErrorBanner(
                        message = "Partial sync failed",
                        onDismiss = { dismissClicks++ },
                        dismissContentDescription = "Dismiss error",
                    )
                }
            }
        }

        composeRule.onNodeWithText("Couldn't load feeds").assertIsDisplayed()
        composeRule.onNodeWithText("Try again").performClick()
        assertEquals(1, retryClicks)

        composeRule.onNodeWithText("Partial sync failed").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Dismiss error").performClick()
        assertEquals(1, dismissClicks)
    }

    @Test
    fun stateViews_emptyStateRendersAndInvokesAction() {
        var emptyClicks = 0

        composeRule.setContent {
            CatbirdTheme(darkTheme = false) {
                CatbirdEmptyState(
                    title = "No feeds found",
                    message = "Try a different query.",
                    actionLabel = "Refresh",
                    onAction = { emptyClicks++ },
                )
            }
        }

        composeRule.onNodeWithText("No feeds found").assertIsDisplayed()
        composeRule.onNodeWithText("Try a different query.").assertIsDisplayed()
        composeRule.onNodeWithText("Refresh").performClick()
        assertEquals(1, emptyClicks)
    }
}
