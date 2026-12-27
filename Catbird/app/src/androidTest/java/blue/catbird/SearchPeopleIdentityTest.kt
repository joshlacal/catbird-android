package blue.catbird

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ProfileView
import blue.catbird.feature.search.PeopleResultsList
import blue.catbird.feature.search.TabPage
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SearchPeopleIdentityTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun compactPeople() = checkPeople(LayoutDirection.Ltr)

    @Test
    fun compactPeopleRtl() = checkPeople(LayoutDirection.Rtl)

    private fun checkPeople(direction: LayoutDirection) {
        val person = ProfileView("did:example:park", "park.test", "Park Bird Club", null, "City walks")
        val cases =
            listOf(
                "Follow" to person,
                "Following" to person.copy(isFollowing = true, followUri = "at://did:example:us/app.bsky.graph.follow/park"),
                "Follow back" to person.copy(isFollowedBy = true),
            )
        var result by mutableStateOf(person)
        val opened = mutableListOf<String>()
        val toggled = mutableListOf<ProfileView>()
        ui.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalLayoutDirection provides direction,
            ) {
                CatbirdTheme(darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(Modifier.width(320.dp).testTag("people-results")) {
                        PeopleResultsList(
                            page = TabPage(items = listOf(result), isFetched = true),
                            query = "park",
                            onAuthorClick = { opened += it },
                            onFollowClick = { toggled += it },
                            onLoadMore = {},
                            onRefresh = {},
                            isRefreshing = false,
                        )
                    }
                }
            }
        }
        for ((label, profile) in cases) {
            ui.runOnIdle { result = profile }
            captureExpressiveScreen("people-$direction-${label.replace(' ', '-')}", ui.onNodeWithTag("people-results"))
            checkLayout(label, profile)
            ui.onNodeWithText(label).performTouchInput { click() }
            ui.runOnIdle {
                assertEquals(profile, toggled.single())
                assertTrue(opened.isEmpty())
            }
            ui.onNodeWithText("@${profile.handle}").performClick()
            ui.runOnIdle {
                assertEquals(profile.did, opened.single())
                assertEquals(1, toggled.size)
                opened.clear()
                toggled.clear()
            }
        }
    }

    private fun checkLayout(
        action: String,
        profile: ProfileView,
    ) {
        val name = readableLine(requireNotNull(profile.displayName))
        val handle = readableLine("@${profile.handle}")
        val description = readableLine(requireNotNull(profile.description))
        assertTrue(name.bottom <= handle.top)
        assertTrue(handle.bottom <= description.top)
        readableLine(action)
        if (profile.isFollowedBy) readableLine("Follows you") else ui.onNodeWithText("Follows you").assertDoesNotExist()
        val identity = ui.onNodeWithText("@${profile.handle}")
        val follow = ui.onNodeWithText(action)
        for (node in listOf(identity, follow)) {
            node.assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        val gap = follow.fetchSemanticsNode().touchBoundsInRoot.top - identity.fetchSemanticsNode().touchBoundsInRoot.bottom
        assertTrue("Gap was $gap px", gap >= with(ui.density) { 8.dp.roundToPx() })
    }

    private fun readableLine(text: String): Rect {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = ui.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val result = layouts.single()
        assertEquals(text, 1, result.lineCount)
        assertFalse(text, result.isLineEllipsized(0))
        assertEquals(text, text.length, result.getLineEnd(0, visibleEnd = true))
        if (text.startsWith("@")) assertEquals(ResolvedTextDirection.Ltr, result.getParagraphDirection(0))
        val bounds = node.fetchSemanticsNode().boundsInRoot
        // Layout reports fractional glyph positions while the measured node uses whole pixels.
        val left = result.getLineLeft(0)
        val right = result.getLineRight(0)
        assertTrue("$text line [$left, $right] in $bounds", left >= -1f && right <= bounds.width + 1f)
        assertTrue("$text height in $bounds", result.getLineBottom(0) <= bounds.height + 1f)
        assertTrue(text, bounds.width + 1f >= result.size.width && bounds.height + 1f >= result.size.height)
        return bounds
    }
}
