package blue.catbird

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.drawable.toBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.feature.thread.ThreadDisplayItem
import blue.catbird.feature.thread.ThreadPostItem
import blue.catbird.feature.thread.ThreadViewOption
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.services.translation.TranslationService
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.BluemojiPixels
import blue.catbird.ui.components.BluemojiReader
import blue.catbird.ui.components.LocalBluemojiReader
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ThreadInteractionParityTest {
    @get:Rule val ui = createComposeRule()

    private fun post(
        key: String,
        name: String,
        text: String,
    ): AppBskyFeedDefsPostView {
        val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
        val date = "2026-12-08T12:30:00Z"
        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI("at://$did/app.bsky.feed.post/$key"),
            cid = CID("bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi"),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse(did),
                    handle = Handle("$key.example"),
                    displayName = name,
                ),
            indexedAt = ATProtocolDate(date),
            record =
                buildJsonObject {
                    put("text", text)
                    put("createdAt", date)
                },
        )
    }

    @Test
    fun stickerOnlyRootAndReplyShowArtworkWithoutDuplicatingAliases() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pixels = requireNotNull(context.getDrawable(R.drawable.entry_perched_catbird)).toBitmap().asImageBitmap()
        val reader = BluemojiReader { ref, _ -> BluemojiPixels(pixels, "Art for " + ref.name) }
        val translation = TranslationService(context)

        fun sticker(
            key: String,
            text: String = ":$key:",
        ): AppBskyFeedDefsPostView {
            val base = post(key, "River", text)
            return base.copy(
                record =
                    buildJsonObject {
                        put("text", text)
                        put("createdAt", "2026-12-08T12:30:00Z")
                        putJsonObject("embed") {
                            put("\$type", "blue.moji.embed.sticker")
                            putJsonObject("sticker") {
                                put("name", ":$key:")
                                put("did", "did:plc:ewvi7nxzyoun6zhxrhs64oiz")
                            }
                        }
                    },
            )
        }
        val offline = mutableStateOf(false)
        val missing = BluemojiReader { _, _ -> null }
        val root = sticker("bird")
        val reply = sticker("sunrise")
        ui.setContent {
            CompositionLocalProvider(LocalBluemojiReader provides (if (offline.value) missing else reader)) {
                if (offline.value) {
                    ThreadFixture(sticker("bird", "Hello :bird:"), sticker("sunrise", "Hello :sunrise:"), translation)
                } else {
                    ThreadFixture(root, reply, translation)
                }
            }
        }
        for (alias in listOf(":bird:", ":sunrise:")) {
            ui.onNodeWithContentDescription("Art for $alias", useUnmergedTree = true).assertExists()
            ui.onNodeWithText(alias, useUnmergedTree = true).assertDoesNotExist()
        }
        captureExpressiveScreen("thread-stickers", ui.onRoot())
        ui.runOnIdle { offline.value = true }
        for (alias in listOf(":bird:", ":sunrise:")) {
            ui.onNodeWithContentDescription("Art for $alias", useUnmergedTree = true).assertDoesNotExist()
            ui.onNodeWithText("Hello $alias", useUnmergedTree = true).assertExists()
            ui.onNodeWithText("Sticker · $alias", useUnmergedTree = true).assertExists()
        }
        captureExpressiveScreen("thread-stickers-offline", ui.onRoot())
    }

    @Test
    fun rootReplyGateAndNestedCollapseRemainReachable() {
        val root =
            post("moss", "Moss Journal", "Fresh tracks by the river this morning.").copy(
                likeCount = 127,
                repostCount = 12,
                quoteCount = 3,
                replyCount = 7,
                viewer = AppBskyFeedDefsViewerState(replyDisabled = true),
            )
        val reply = post("river", "River Journal", "I saw them on the far bank too.")
        val translation = TranslationService(InstrumentationRegistry.getInstrumentation().targetContext)
        ui.setContent { ThreadFixture(root, reply, translation) }
        ui.onNodeWithContentDescription("Reply, 7").assertIsNotEnabled()
        captureExpressiveScreen("thread-root-and-reply", ui.onRoot())
        ui.onNodeWithContentDescription("Collapse thread replies").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Expand thread replies").assertExists()
    }

    @Test
    fun nestedRepliesUseAllFiveActionsInOneRowAt320dp() {
        val root = post("moss", "Moss Journal", "Fresh tracks by the river.")
        val reply = post("river", "River Journal", "I saw them too.")
        val translation = TranslationService(InstrumentationRegistry.getInstrumentation().targetContext)
        ui.setContent {
            Box(Modifier.width(320.dp)) {
                ThreadFixture(root, reply, translation, replyDepth = 6)
            }
        }
        ui.onAllNodesWithContentDescription("Share").onLast().performScrollTo()
        val actions =
            listOf("Reply", "Repost", "Like", "Bookmark", "Share").map {
                ui.onAllNodesWithContentDescription(it).onLast().getUnclippedBoundsInRoot()
            }
        for (target in actions) {
            assertTrue("Touch area $target", target.width >= 47.5.dp && target.height >= 47.5.dp)
            assertTrue("Same row $target", target.top == actions.first().top)
        }
        for ((first, second) in actions.zipWithNext()) {
            assertTrue("Adjacent controls", second.left - first.right >= 7.5.dp)
        }
        ui.onNodeWithContentDescription("More").assertExists()
        captureExpressiveScreen("thread-deep-reply", ui.onRoot())
    }

    @Composable
    private fun ThreadFixture(
        root: AppBskyFeedDefsPostView,
        reply: AppBskyFeedDefsPostView,
        translation: TranslationService,
        replyDepth: Int = 1,
    ) {
        var collapsed by remember { mutableStateOf(false) }
        CatbirdTheme(dynamicColor = false) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (post in listOf(root, reply)) {
                        val anchor = post === root
                        val depth = if (anchor) 0 else replyDepth
                        ThreadPostItem(
                            item =
                                ThreadDisplayItem.Post(
                                    key = post.uri.value,
                                    item = ThreadItemV2(post.uri.value, depth, post),
                                    isAnchor = anchor,
                                    depth = depth,
                                    showChildLine = !anchor,
                                    hasChildren = !anchor,
                                    isBranchCollapsed = collapsed,
                                ),
                            viewMode = ThreadViewOption.TREE,
                            translationService = translation,
                            onRetryTranslate = {},
                            onPostClick = {},
                            onToggleCollapse = { collapsed = !collapsed },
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
}
