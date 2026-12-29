package blue.catbird

import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleBoundSession
import blue.catbird.feature.circles.data.CircleImage
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.ui.CirclesContent
import blue.catbird.feature.circles.ui.CirclesState
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CirclesReadTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun deniedAccessHasAnAccountSpecificExplanation() {
        ui.setContent {
            CatbirdTheme {
                CirclesContent(
                    CirclesState(loading = false, availability = CircleAvailability.AccessRequired),
                    snackbarHostState = remember { SnackbarHostState() },
                    onOpenEncryptedSetup = null,
                    onEnableCircles = {},
                    onSearchCandidates = { _, _ -> },
                    onCreateCircle = { _, _, _, _ -> },
                    onManageMembers = { _, _ -> },
                    onConfirmRoster = {},
                    onPublishPost = { _, _, _, _ -> },
                    onModerate = { _, _, _ -> },
                    onBack = {},
                    onOpenCircle = {},
                    onOpenThread = null,
                    onRefresh = {},
                    onNextPage = {},
                    onToggleLike = {},
                    loadImage = { error("No access") },
                )
            }
        }
        ui.onNodeWithText("Approving Circle permissions updates your account session", substring = true).assertExists()
        ui.onNodeWithText("Enable Circles").assertHeightIsAtLeast(48.dp)
        ui.onNodeWithText("You haven’t joined or created any Circles yet.").assertDoesNotExist()
    }

    @Test
    fun privatePhotoRendersAltAndShowsUnavailableAttachmentInPlace() {
        val author = FeedAuthor("did:example:member", "member.example", "Member", null)
        val post =
            FeedPost(
                uri = "at://did:example:member/app.bsky.feed.post/fixture",
                cid = "fixture",
                author = author,
                text = "Field notes",
                indexedAt = "2026-12-11T04:00:00Z",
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
                reason = null,
                reply = null,
            )
        val session = CircleBoundSession(author.did, {}) { _, _ -> error("No network is needed") }

        fun image(label: String) =
            CircleImage(
                label,
                160,
                80,
                "fixture-space",
                author.did,
                "fixture",
                session,
                null,
                null,
                null,
            )
        val photo = image("Mountain ridge at dusk")
        val unavailable = image("Overlook")
        val bitmap = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.DKGRAY) }
        val state =
            CirclesState(
                ownerDid = author.did,
                posts = listOf(CirclePostItem(post.uri, post, null, images = listOf(photo, unavailable))),
                availability = CircleAvailability.Available,
                loading = false,
            )
        ui.setContent {
            CatbirdTheme {
                CirclesContent(
                    state,
                    snackbarHostState = remember { SnackbarHostState() },
                    onOpenEncryptedSetup = null,
                    onEnableCircles = {},
                    onSearchCandidates = { _, _ -> },
                    onCreateCircle = { _, _, _, _ -> },
                    onManageMembers = { _, _ -> },
                    onConfirmRoster = {},
                    onPublishPost = { _, _, _, _ -> },
                    onModerate = { _, _, _ -> },
                    onBack = {},
                    onOpenCircle = null,
                    onOpenThread = null,
                    onRefresh = {},
                    onNextPage = {},
                    onToggleLike = {},
                    loadImage = { if (it === photo) bitmap else error("fixture download failed") },
                )
            }
        }
        ui.onNodeWithContentDescription("Mountain ridge at dusk").assertExists()
        ui.onNodeWithText("This Circle photo is unavailable.").performScrollTo().assertExists()
        captureExpressiveScreen("circle-private-photos", ui.onRoot())
    }

    @Test
    fun memberOpensPrivateCircleAndCanContinueListing() {
        var opened: String? = null
        var pages = 0
        ui.setContent {
            CatbirdTheme {
                CirclesContent(
                    CirclesState(
                        circles = listOf(CircleInfo("fixture-space", "Field notes", true)),
                        availability = CircleAvailability.Available,
                        loading = false,
                        nextCursor = "next",
                    ),
                    snackbarHostState = remember { SnackbarHostState() },
                    onOpenEncryptedSetup = null,
                    onEnableCircles = {},
                    onSearchCandidates = { _, _ -> },
                    onCreateCircle = { _, _, _, _ -> },
                    onManageMembers = { _, _ -> },
                    onConfirmRoster = {},
                    onPublishPost = { _, _, _, _ -> },
                    onModerate = { _, _, _ -> },
                    onBack = {},
                    onOpenCircle = { opened = it },
                    onOpenThread = null,
                    onRefresh = {},
                    onToggleLike = {},
                    loadImage = { error("This fixture has no images") },
                    onNextPage = { pages++ },
                )
            }
        }
        ui.onNodeWithText("Field notes").assertHeightIsAtLeast(48.dp).performClick()
        ui.onNodeWithText("Load more").performClick()
        ui.runOnIdle {
            assertEquals("fixture-space", opened)
            assertEquals(1, pages)
        }
    }

    @Test
    fun missingKeyShowsExplicitUnavailableRowWithoutPublicPostActions() {
        ui.setContent {
            CatbirdTheme {
                CirclesContent(
                    CirclesState(
                        posts = listOf(CirclePostItem("at://fixture", null, "This device does not have the Circle key.")),
                        availability = CircleAvailability.Available,
                        loading = false,
                    ),
                    snackbarHostState = remember { SnackbarHostState() },
                    onOpenEncryptedSetup = null,
                    onEnableCircles = {},
                    onSearchCandidates = { _, _ -> },
                    onCreateCircle = { _, _, _, _ -> },
                    onManageMembers = { _, _ -> },
                    onConfirmRoster = {},
                    onPublishPost = { _, _, _, _ -> },
                    onModerate = { _, _, _ -> },
                    onBack = {},
                    onOpenCircle = null,
                    onOpenThread = {},
                    onRefresh = {},
                    onToggleLike = {},
                    loadImage = { error("This fixture has no images") },
                    onNextPage = {},
                )
            }
        }
        ui.onNodeWithText("This device does not have the Circle key.").assertExists()
        ui.onNodeWithText("Share").assertDoesNotExist()
    }
}
