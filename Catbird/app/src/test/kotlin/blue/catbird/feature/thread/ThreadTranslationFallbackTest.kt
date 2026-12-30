package blue.catbird.feature.thread

import android.app.Application
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import blue.catbird.services.translation.TranslationService
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.LocalExternalUrlOpener
import blue.catbird.ui.components.NO_UNAUTHENTICATED_LABEL
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = Application::class)
class ThreadTranslationFallbackTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
    private val date = "2026-12-30T12:00:00Z"

    private fun noUnauthLabel(uri: String): ComAtprotoLabelDefsLabel =
        ComAtprotoLabelDefsLabel(
            src = DID.parse(did),
            uri = URI.parse(uri),
            `val` = NO_UNAUTHENTICATED_LABEL,
            cts = ATProtocolDate(date),
        )

    private fun testPost(
        key: String,
        text: String,
        includeCreatedAt: Boolean = true,
        postLabels: List<ComAtprotoLabelDefsLabel>? = null,
        authorLabels: List<ComAtprotoLabelDefsLabel>? = null,
    ): AppBskyFeedDefsPostView {
        val postUri = "at://$did/app.bsky.feed.post/$key"
        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI(postUri),
            cid = CID("bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi"),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse(did),
                    handle = Handle("$key.example"),
                    displayName = "Author $key",
                    labels = authorLabels,
                ),
            indexedAt = ATProtocolDate(date),
            labels = postLabels,
            record =
                buildJsonObject {
                    put("text", text)
                    if (includeCreatedAt) {
                        put("createdAt", date)
                    }
                },
        )
    }

    private fun translationServiceWithError(
        postUri: String,
        text: String,
    ): TranslationService {
        val service = TranslationService(ApplicationProvider.getApplicationContext())
        runBlocking {
            service.translate(key = postUri, text = text, targetLang = "xx")
        }
        assertTrue(service.currentState(postUri) is TranslationService.TranslationState.Error)
        return service
    }

    private fun setThreadItemContent(
        post: AppBskyFeedDefsPostView,
        isAnchor: Boolean,
        translationService: TranslationService,
        onRetry: () -> Unit,
        onOpenExternalUrl: (String) -> Unit,
    ) {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(LocalExternalUrlOpener provides onOpenExternalUrl) {
                    Box(Modifier.width(390.dp)) {
                        ThreadPostItem(
                            item =
                                ThreadDisplayItem.Post(
                                    key = post.uri.value,
                                    item = ThreadItemV2(post.uri.value, if (isAnchor) 0 else 1, post),
                                    isAnchor = isAnchor,
                                    depth = if (isAnchor) 0 else 1,
                                    showChildLine = false,
                                ),
                            viewMode = ThreadViewOption.TREE,
                            translationService = translationService,
                            onRetryTranslate = onRetry,
                            onPostClick = {},
                            onToggleCollapse = {},
                            onAuthorClick = {},
                            onReplyClick = {},
                            onLikeClick = {},
                            onRepostClick = {},
                            onQuoteClick = {},
                            onBookmarkClick = {},
                            onShareClick = {},
                            onOverflowClick = {},
                            onLikedByClick = {},
                            onRepostedByClick = {},
                            onQuotesClick = {},
                            rootControls = {},
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `root post omits google translate for restricted post label and keeps retry and dismiss`() {
        val postUri = "at://$did/app.bsky.feed.post/root-post-label"
        val post = testPost("root-post-label", "Hola mundo", postLabels = listOf(noUnauthLabel(postUri)))
        val translationService = translationServiceWithError(post.uri.value, "Hola mundo")
        val openedUrls = mutableListOf<String>()
        var retries = 0

        setThreadItemContent(post, isAnchor = true, translationService, { retries += 1 }, { openedUrls += it })

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        assertTrue(openedUrls.isEmpty())

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retries)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(TranslationService.TranslationState.Idle, translationService.currentState(post.uri.value))
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun `root post omits google translate for restricted author label and keeps retry and dismiss`() {
        val post = testPost("root-author-label", "Hola mundo", authorLabels = listOf(noUnauthLabel(did)))
        val translationService = translationServiceWithError(post.uri.value, "Hola mundo")
        val openedUrls = mutableListOf<String>()
        var retries = 0

        setThreadItemContent(post, isAnchor = true, translationService, { retries += 1 }, { openedUrls += it })

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        assertTrue(openedUrls.isEmpty())

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retries)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(TranslationService.TranslationState.Idle, translationService.currentState(post.uri.value))
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun `reply omits google translate for restricted post label and keeps retry and dismiss`() {
        val postUri = "at://$did/app.bsky.feed.post/reply-post-label"
        val post = testPost("reply-post-label", "Ciao mondo", postLabels = listOf(noUnauthLabel(postUri)))
        val translationService = translationServiceWithError(post.uri.value, "Ciao mondo")
        val openedUrls = mutableListOf<String>()
        var retries = 0

        setThreadItemContent(post, isAnchor = false, translationService, { retries += 1 }, { openedUrls += it })

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        assertTrue(openedUrls.isEmpty())

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retries)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(TranslationService.TranslationState.Idle, translationService.currentState(post.uri.value))
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun `reply omits google translate for restricted author label and keeps retry and dismiss`() {
        val post = testPost("reply-author-label", "Ciao mondo", authorLabels = listOf(noUnauthLabel(did)))
        val translationService = translationServiceWithError(post.uri.value, "Ciao mondo")
        val openedUrls = mutableListOf<String>()
        var retries = 0

        setThreadItemContent(post, isAnchor = false, translationService, { retries += 1 }, { openedUrls += it })

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        assertTrue(openedUrls.isEmpty())

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retries)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(TranslationService.TranslationState.Idle, translationService.currentState(post.uri.value))
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun `public root post fires browser callback only after tapping Try Google Translate`() {
        val text = "Hallo Welt"
        val post = testPost("root-public", text)
        val translationService = translationServiceWithError(post.uri.value, text)
        val openedUrls = mutableListOf<String>()

        setThreadItemContent(post, isAnchor = true, translationService, {}, { openedUrls += it })

        val action = composeTestRule.onNodeWithText("Try Google Translate").assertIsDisplayed()
        assertTrue("Browser callback must not fire before tapping action", openedUrls.isEmpty())

        action.performClick()
        assertEquals(listOf(translationService.googleTranslateUrl(text)), openedUrls)
    }

    @Test
    fun `public reply fires browser callback only after tapping Try Google Translate`() {
        val text = "Olá mundo"
        val post = testPost("reply-public", text)
        val translationService = translationServiceWithError(post.uri.value, text)
        val openedUrls = mutableListOf<String>()

        setThreadItemContent(post, isAnchor = false, translationService, {}, { openedUrls += it })

        val action = composeTestRule.onNodeWithText("Try Google Translate").assertIsDisplayed()
        assertTrue("Browser callback must not fire before tapping action", openedUrls.isEmpty())

        action.performClick()
        assertEquals(listOf(translationService.googleTranslateUrl(text)), openedUrls)
    }

    @Test
    fun `public root post uses caption fallback when record decode fails and fires callback only on tap`() {
        val captionText = "Caption fallback text"
        val post = testPost("root-caption", captionText, includeCreatedAt = false)
        assertNull("Expected decodePostRecord to return null so caption fallback is exercised", decodePostRecord(post))

        val translationService = translationServiceWithError(post.uri.value, captionText)
        val openedUrls = mutableListOf<String>()

        setThreadItemContent(post, isAnchor = true, translationService, {}, { openedUrls += it })

        val action = composeTestRule.onNodeWithText("Try Google Translate").assertIsDisplayed()
        assertTrue("Browser callback must not fire before tapping action", openedUrls.isEmpty())

        action.performClick()
        assertEquals(listOf(translationService.googleTranslateUrl(captionText)), openedUrls)
    }

    @Test
    fun `public reply uses caption fallback when record decode fails and fires callback only on tap`() {
        val captionText = "Reply caption fallback"
        val post = testPost("reply-caption", captionText, includeCreatedAt = false)
        assertNull("Expected decodePostRecord to return null so caption fallback is exercised", decodePostRecord(post))

        val translationService = translationServiceWithError(post.uri.value, captionText)
        val openedUrls = mutableListOf<String>()

        setThreadItemContent(post, isAnchor = false, translationService, {}, { openedUrls += it })

        val action = composeTestRule.onNodeWithText("Try Google Translate").assertIsDisplayed()
        assertTrue("Browser callback must not fire before tapping action", openedUrls.isEmpty())

        action.performClick()
        assertEquals(listOf(translationService.googleTranslateUrl(captionText)), openedUrls)
    }

    @Test
    fun `restricted caption fallback omits google translate`() {
        val captionText = "Private caption fallback"
        val post =
            testPost(
                key = "reply-caption-private",
                text = captionText,
                includeCreatedAt = false,
                authorLabels = listOf(noUnauthLabel(did)),
            )
        assertNull(decodePostRecord(post))

        val translationService = translationServiceWithError(post.uri.value, captionText)
        val openedUrls = mutableListOf<String>()

        setThreadItemContent(post, isAnchor = false, translationService, {}, { openedUrls += it })

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        assertTrue(openedUrls.isEmpty())
    }
}
