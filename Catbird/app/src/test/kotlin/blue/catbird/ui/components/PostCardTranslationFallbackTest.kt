package blue.catbird.ui.components

import android.app.Application
import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.repository.toFeedPost
import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelValue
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = Application::class)
class PostCardTranslationFallbackTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val postUri = "at://did:plc:alice/app.bsky.feed.post/1"
    private val postText = "Bonjour le monde"

    private fun noUnauthLabel(
        uri: String = postUri,
        neg: Boolean = false,
    ): LabelValue =
        LabelValue(
            value = NO_UNAUTHENTICATED_LABEL,
            src = "did:plc:alice",
            uri = uri,
            cts = "2026-12-30T12:00:00Z",
            neg = neg,
        )

    private fun sampleFeedPost(
        postLabels: List<LabelValue> = emptyList(),
        authorLabels: List<LabelValue> = emptyList(),
    ): FeedPost =
        FeedPost(
            uri = postUri,
            cid = "bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi",
            author =
                FeedAuthor(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                ),
            text = postText,
            indexedAt = "2026-12-30T12:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = null,
            labels = postLabels,
            authorModeration = AuthorModerationState(labels = authorLabels),
            reason = null,
            reply = null,
        )

    private fun translationServiceWithError(): TranslationService {
        val service = TranslationService(ApplicationProvider.getApplicationContext())
        runBlocking {
            service.translate(key = postUri, text = postText, targetLang = "xx")
        }
        assertTrue(service.currentState(postUri) is TranslationService.TranslationState.Error)
        return service
    }

    private fun postActionController(
        translationService: TranslationService,
        onTranslate: (PostMenuTarget) -> Unit,
    ): PostActionController =
        PostActionController(
            translationService = translationService,
            onOpenMenu = {},
            onOpenShare = {},
            onOpenReport = {},
            onTranslateTarget = onTranslate,
        )

    @Test
    fun `toPostCardData carries visibility from post and author labels and defaults missing visibility to null`() {
        assertEquals(true, sampleFeedPost().toPostCardData().isPubliclyVisible)
        assertEquals(false, sampleFeedPost(postLabels = listOf(noUnauthLabel())).toPostCardData().isPubliclyVisible)
        assertEquals(
            false,
            sampleFeedPost(authorLabels = listOf(noUnauthLabel(uri = "did:plc:alice"))).toPostCardData().isPubliclyVisible,
        )
        assertEquals(true, sampleFeedPost(postLabels = listOf(noUnauthLabel(neg = true))).toPostCardData().isPubliclyVisible)

        val directCard =
            PostCardData(
                authorName = "Alice",
                authorHandle = "alice.bsky.social",
                authorAvatarUrl = null,
                authorDid = "did:plc:alice",
                text = postText,
                postUri = postUri,
            )
        assertNull(directCard.isPubliclyVisible)
    }

    @Test
    fun `PostView toFeedPost preserves author no-unauthenticated label even when includeAuthorModeration is false`() {
        val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
        val date = "2026-12-30T12:00:00Z"
        val postView =
            AppBskyFeedDefsPostView(
                uri = ATProtocolURI("at://$did/app.bsky.feed.post/1"),
                cid = CID("bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi"),
                author =
                    AppBskyActorDefsProfileViewBasic(
                        did = DID.parse(did),
                        handle = Handle("alice.example"),
                        displayName = "Alice",
                        labels =
                            listOf(
                                ComAtprotoLabelDefsLabel(
                                    src = DID.parse(did),
                                    uri = URI.parse(did),
                                    `val` = NO_UNAUTHENTICATED_LABEL,
                                    cts = ATProtocolDate(date),
                                ),
                            ),
                    ),
                indexedAt = ATProtocolDate(date),
                record =
                    buildJsonObject {
                        put("text", postText)
                        put("createdAt", date)
                    },
            )

        val card = requireNotNull(postView.toFeedPost()).toPostCardData()
        assertEquals(false, card.isPubliclyVisible)
    }

    @Test
    fun `post card omits google translate for restricted post label but keeps retry and dismiss`() {
        val translationService = translationServiceWithError()
        val openedUrls = mutableListOf<String>()
        var retriedTargets = 0
        val card = sampleFeedPost(postLabels = listOf(noUnauthLabel())).toPostCardData()

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalPostActionController provides postActionController(translationService) { retriedTargets += 1 },
                    LocalExternalUrlOpener provides { url -> openedUrls += url },
                ) {
                    PostCard(post = card)
                }
            }
        }

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        assertTrue(openedUrls.isEmpty())

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retriedTargets)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(TranslationService.TranslationState.Idle, translationService.currentState(postUri))
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun `post card omits google translate for restricted author label but keeps retry and dismiss`() {
        val translationService = translationServiceWithError()
        val openedUrls = mutableListOf<String>()
        var retriedTargets = 0
        val card = sampleFeedPost(authorLabels = listOf(noUnauthLabel(uri = "did:plc:alice"))).toPostCardData()

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalPostActionController provides postActionController(translationService) { retriedTargets += 1 },
                    LocalExternalUrlOpener provides { url -> openedUrls += url },
                ) {
                    PostCard(post = card)
                }
            }
        }

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        assertTrue(openedUrls.isEmpty())

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retriedTargets)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(TranslationService.TranslationState.Idle, translationService.currentState(postUri))
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun `post card omits google translate when visibility is missing but keeps retry and dismiss`() {
        val translationService = translationServiceWithError()
        val openedUrls = mutableListOf<String>()
        var retriedTargets = 0
        val cardWithUnknownVisibility =
            PostCardData(
                authorName = "Alice",
                authorHandle = "alice.bsky.social",
                authorAvatarUrl = null,
                authorDid = "did:plc:alice",
                text = postText,
                postUri = postUri,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalPostActionController provides postActionController(translationService) { retriedTargets += 1 },
                    LocalExternalUrlOpener provides { url -> openedUrls += url },
                ) {
                    PostCard(post = cardWithUnknownVisibility)
                }
            }
        }

        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        assertTrue(openedUrls.isEmpty())

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retriedTargets)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertEquals(TranslationService.TranslationState.Idle, translationService.currentState(postUri))
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun `public post card fires browser callback only after tapping Try Google Translate`() {
        val translationService = translationServiceWithError()
        val openedUrls = mutableListOf<String>()
        var retriedTargets = 0
        val card = sampleFeedPost().toPostCardData()

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalPostActionController provides postActionController(translationService) { retriedTargets += 1 },
                    LocalExternalUrlOpener provides { url -> openedUrls += url },
                ) {
                    PostCard(post = card)
                }
            }
        }

        val googleTranslateButton = composeTestRule.onNodeWithText("Try Google Translate").assertIsDisplayed()
        assertTrue("Browser callback must not fire before tapping action", openedUrls.isEmpty())

        googleTranslateButton.performClick()
        assertEquals(listOf(translationService.googleTranslateUrl(postText)), openedUrls)

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retriedTargets)

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertFalse(translationService.currentState(postUri) is TranslationService.TranslationState.Error)
    }
}
