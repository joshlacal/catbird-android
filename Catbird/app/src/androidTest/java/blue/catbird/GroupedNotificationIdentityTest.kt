package blue.catbird

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.feature.notifications.NotificationFeedRow
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroupedNotificationIdentityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun spanishAtLargeText() {
        verifyGroup("es", 1.6f, "Mostrar a 2 personas", "Ocultar a 2 personas")
    }

    @Test
    fun japaneseAtMaximumText() {
        verifyGroup("ja", 2f, "2 人を表示", "2 人を非表示")
    }

    @Test
    fun rightToLeftShowsOnlyHandlesForBlankAndRepeatedNames() {
        verifyGroup("he", 2f, "Show 2 people", "Hide 2 people", handlesOnly = true)
    }

    private fun verifyGroup(
        language: String,
        scale: Float,
        show: String,
        hide: String,
        handlesOnly: Boolean = false,
    ) {
        val first = like("lucia", if (handlesOnly) "   " else "Lucía Martínez Soto", "lucia.migratory-birds.example")
        val secondName = if (handlesOnly) "@Haruka.Migratory-Birds.Example" else "長谷川はるか"
        val second = like("haruka", secondName, "haruka.migratory-birds.example")
        val group = NotificationItem("birds", NotificationType.POST_LIKE, first, listOf(second))
        val opened = mutableListOf<String>()
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 720.dp)) then
                    DeviceConfigurationOverride.FontScale(scale) then
                    DeviceConfigurationOverride.Locales(LocaleList(language)),
            ) {
                CatbirdTheme(dynamicColor = false, darkTheme = language == "ja") {
                    Surface {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("group")) {
                            NotificationFeedRow(group, { opened.add(it) }, { opened.add(it) }, {}, {})
                        }
                    }
                }
            }
        }
        val expand = compose.onNode(hasContentDescription(show) or hasContentDescription("Show 2 people"))
        expand.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        val handles = group.authors.map { "@${it.handle}" }
        val names = group.authors.map { requireNotNull(it.displayName) }
        captureExpressiveScreen("notification-people-$language", compose.onNodeWithTag("group"))
        if (handlesOnly) {
            names.forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertDoesNotExist() }
        } else {
            names.forEach(::assertReadable)
        }
        handles.forEach(::assertReadable)
        val rows = handles.map { compose.onNodeWithText(it) }
        rows.forEachIndexed { index, row ->
            if (handlesOnly) row.assertTextEquals(handles[index]) else row.assertTextEquals(names[index], handles[index])
            assertFalse(SemanticsProperties.ContentDescription in row.fetchSemanticsNode().config)
            row.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        }
        val above = rows.first().fetchSemanticsNode()
        val below = rows.last().fetchSemanticsNode()
        compose.runOnIdle {
            if (language == "he") assertEquals(LayoutDirection.Rtl, above.layoutInfo.layoutDirection)
            val gap = below.touchBoundsInRoot.top - above.touchBoundsInRoot.bottom
            assertTrue(gap >= with(above.layoutInfo.density) { 8.dp.roundToPx() })
            assertEquals(group.authors.map { it.did }, opened)
        }
        compose.onNodeWithContentDescription(hide).performClick()
        compose.onNodeWithText(handles.last()).assertDoesNotExist()
        compose.onNodeWithContentDescription(show).assertIsDisplayed()
    }

    private fun assertReadable(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, useUnmergedTree = true)
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertTrue("No width for $text", layout.size.width > 0)
        if (text.startsWith("@")) {
            assertEquals(ResolvedTextDirection.Ltr, layout.getParagraphDirection(0))
            assertTrue("Misplaced @ for $text", layout.getBoundingBox(0).left < layout.getBoundingBox(1).left)
        }
        // Paragraph dimensions can differ from the integer layout size by a fraction of a pixel.
        val lastLine = layout.lineCount - 1
        assertEquals(text.length, layout.getLineEnd(lastLine, visibleEnd = true))
        assertTrue("Clipped height for $text", layout.getLineBottom(lastLine) <= layout.size.height + 1f)
        for (line in 0..lastLine) {
            assertFalse("Truncated $text", layout.isLineEllipsized(line))
            assertTrue("Clipped start for $text", layout.getLineLeft(line) >= -1f)
            assertTrue("Clipped end for $text", layout.getLineRight(line) <= layout.size.width + 1f)
        }
        node.assertIsDisplayed()
    }

    private fun like(
        id: String,
        name: String,
        handle: String,
    ) = AppNotification(
        uri = "at://did:example:$id/app.bsky.feed.like/1",
        cid = id,
        author = NotificationAuthor("did:example:$id", handle, name, null),
        reason = NotificationReason.LIKE,
        reasonSubject = "at://did:example:birder/app.bsky.feed.post/1",
        record = null,
        isRead = false,
        indexedAt = "2026-12-01T12:00:00Z",
    )
}
