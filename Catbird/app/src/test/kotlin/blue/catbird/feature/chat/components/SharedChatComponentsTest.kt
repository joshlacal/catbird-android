package blue.catbird.feature.chat.components

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.SentBubble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class SharedChatComponentsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `senderColorForDid is deterministic and handles negative hash codes safely`() {
        val dids =
            listOf(
                "did:plc:alice123",
                "did:plc:bob456",
                "did:plc:zzzzzzzzzzzzzzzzzz",
                "",
                "negative_hash_probe_9999999999",
            )
        dids.forEach { did ->
            val first = senderColorForDid(did)
            val second = senderColorForDid(did)
            assertEquals(first, second)
            assertTrue(first in ChatSenderColors)
        }
    }

    @Test
    fun `formatMessageTimestamp formats same-day, within-week, and older ranges`() {
        val nowMs = 1_760_000_000_000L // deterministic fixed anchor
        val oneHourAgo = nowMs - 3_600_000L
        val threeDaysAgo = nowMs - 3 * 86_400_000L
        val twentyDaysAgo = nowMs - 20 * 86_400_000L

        val recent = formatMessageTimestamp(oneHourAgo, nowMs = nowMs, locale = Locale.US)
        val midWeek = formatMessageTimestamp(threeDaysAgo, nowMs = nowMs, locale = Locale.US)
        val older = formatMessageTimestamp(twentyDaysAgo, nowMs = nowMs, locale = Locale.US)

        assertTrue("Same-day timestamp should be time-only: $recent", !recent.contains(","))
        assertTrue("Within-week timestamp should include weekday prefix: $midWeek", midWeek.matches(Regex("^[A-Z][a-z]{2} .+")))
        assertTrue("Older timestamp should include month/day with comma: $older", older.contains(","))
    }

    @Test
    fun `a day label starts the transcript and each new day, and nothing in between`() {
        val zone = ZoneId.of("America/New_York")

        fun at(
            day: Int,
            hour: Int,
            minute: Int,
        ) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

        assertTrue(startsNewMessageDay(null, at(30, 9, 0), zone))
        assertFalse(startsNewMessageDay(at(30, 9, 0), at(30, 9, 4), zone))
        assertFalse(startsNewMessageDay(at(30, 9, 0), at(30, 18, 0), zone))
        assertTrue(startsNewMessageDay(at(30, 23, 59), at(31, 0, 1), zone))
    }

    @Test
    fun `day labels never carry a time`() {
        val today = LocalDate.of(2026, 12, 31)

        fun label(
            day: LocalDate,
            locale: Locale = Locale.US,
        ) = formatMessageDay(day, today, "Today", "Yesterday", locale)

        assertEquals("Today", label(today))
        assertEquals("Today", label(today.plusDays(1)))
        assertEquals("Yesterday", label(today.minusDays(1)))
        assertEquals("Tuesday", label(today.minusDays(2)))
        assertEquals("Friday", label(today.minusDays(6)))
        assertEquals("Dec 24", label(today.minusDays(7)))
        assertEquals("Dec 24, 2025", label(LocalDate.of(2025, 12, 24)))
        assertEquals("12月24日", label(today.minusDays(7), Locale.JAPAN))
    }

    @Test
    fun `QuotedParentChip exposes button semantics when available and disables clicks when unavailable`() {
        var clicked = 0
        composeTestRule.setContent {
            MaterialTheme {
                QuotedParentChip(
                    senderName = "Alice",
                    preview = "See you soon",
                    isUnavailable = false,
                    maxWidth = 240.dp,
                    onClick = { clicked++ },
                )
            }
        }

        val node = composeTestRule.onNodeWithContentDescription("Replying to Alice: See you soon")
        node.assertExists()
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        node.performClick()
        assertEquals(1, clicked)
    }

    @Test
    fun `QuotedParentChip renders unavailable state without button role`() {
        composeTestRule.setContent {
            MaterialTheme {
                QuotedParentChip(
                    senderName = null,
                    preview = null,
                    isUnavailable = true,
                    maxWidth = 240.dp,
                    onClick = {},
                )
            }
        }

        val node = composeTestRule.onNodeWithText("Original message unavailable")
        node.assertIsDisplayed()
        node.assertIsNotEnabled()
    }

    @Test
    fun `ChatMessageBubbleShell exposes a single 48dp retry tap target for FAILED_RETRYABLE`() {
        var retried = 0
        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageBubbleShell(
                    isOwn = true,
                    maxWidth = 280.dp,
                    bubbleBackgroundColor = Color(0xFFFFE4E6),
                    showSenderName = false,
                    deliveryStatus = MessageDeliveryStatus.FAILED_RETRYABLE,
                    timestampMs = 1_760_000_000_000L,
                    onRetrySend = { retried++ },
                    onLongClick = {},
                    reactions = { Text("👍 2") },
                ) {
                    Text("Hello shared shell")
                }
            }
        }

        composeTestRule.onNodeWithText("Hello shared shell").assertIsDisplayed()
        composeTestRule.onNodeWithText("👍 2").assertIsDisplayed()
        // Tapping the bubble body itself must not trigger retry.
        composeTestRule.onNodeWithText("Hello shared shell").performClick()
        assertEquals(0, retried)
        // Single 48dp retry target in footer triggers retry.
        val retryNode = composeTestRule.onNodeWithTag("delivery_retry_button")
        retryNode.assertIsDisplayed()
        retryNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val touchBounds = retryNode.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Retry touch height ${touchBounds.height} >= $minTargetPx", touchBounds.height >= minTargetPx)
        assertTrue("Retry touch width ${touchBounds.width} >= $minTargetPx", touchBounds.width >= minTargetPx)
        retryNode.performClick()
        assertEquals(1, retried)
    }

    @Test
    fun `ChatMessageBubbleShell renders FAILED_TERMINAL as non-retryable with zero retry targets`() {
        var retried = 0
        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageBubbleShell(
                    isOwn = true,
                    maxWidth = 280.dp,
                    bubbleBackgroundColor = Color(0xFFFFE4E6),
                    showSenderName = false,
                    deliveryStatus = MessageDeliveryStatus.FAILED_TERMINAL,
                    timestampMs = 1_760_000_000_000L,
                    onRetrySend = { retried++ },
                    onLongClick = {},
                ) {
                    Text("Terminal failure message")
                }
            }
        }

        composeTestRule.onNodeWithText("Could not send").assertIsDisplayed()
        composeTestRule.onNodeWithTag("delivery_retry_button").assertDoesNotExist()
        composeTestRule.onNodeWithText("Terminal failure message").performClick()
        composeTestRule.onNodeWithText("Could not send").performClick()
        assertEquals(0, retried)
    }

    @Test
    fun `MessageDeliveryFooter renders static PENDING indicator when Reduce Motion is enabled`() {
        composeTestRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
                ) {
                    MessageDeliveryFooter(
                        timestampMs = 1_760_000_000_000L,
                        deliveryStatus = MessageDeliveryStatus.PENDING,
                        isOwn = true,
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("delivery_pending_static_indicator").assertIsDisplayed()
        composeTestRule.onNodeWithTag("delivery_pending_spinner").assertDoesNotExist()
    }

    @Test
    fun `ChatRequestActionRow dismisses reject menu before invoking callbacks and disables null report`() {
        val events = mutableListOf<String>()
        composeTestRule.setContent {
            MaterialTheme {
                ChatRequestActionRow(
                    onAccept = { events.add("accept") },
                    onReject = { events.add("reject") },
                    onBlock = { events.add("block") },
                    onReport = { events.add("report") },
                )
            }
        }

        composeTestRule.onNodeWithText("Accept").performClick()
        assertEquals(listOf("accept"), events)

        composeTestRule.onNodeWithText("Reject").performClick()
        composeTestRule.onNodeWithText("Delete for me").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Delete for me").assertDoesNotExist()
        assertEquals(listOf("accept", "reject"), events)

        composeTestRule.onNodeWithText("Reject").performClick()
        composeTestRule.onNodeWithText("Block account").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Block account").assertDoesNotExist()
        assertEquals(listOf("accept", "reject", "block"), events)

        composeTestRule.onNodeWithText("Reject").performClick()
        composeTestRule.onNodeWithText("Report").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Report").assertDoesNotExist()
        assertEquals(listOf("accept", "reject", "block", "report"), events)
    }

    @Test
    fun `ChatRequestActionRow disables Report menu item when onReport is null`() {
        composeTestRule.setContent {
            MaterialTheme {
                ChatRequestActionRow(
                    onAccept = {},
                    onReject = {},
                    onBlock = {},
                    onReport = null,
                )
            }
        }

        composeTestRule.onNodeWithText("Reject").performClick()
        composeTestRule.onNodeWithText("Report").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun `LeaveConversationDialog invokes onDismiss before onConfirmLeave and renders group title`() {
        val events = mutableListOf<String>()
        composeTestRule.setContent {
            MaterialTheme {
                LeaveConversationDialog(
                    isGroup = true,
                    bodyText = "Custom group leave body",
                    onDismiss = { events.add("dismiss") },
                    onConfirmLeave = { events.add("confirm") },
                )
            }
        }

        composeTestRule.onNodeWithText("Leave Group?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Custom group leave body").assertIsDisplayed()
        composeTestRule.onNodeWithText("Leave").performClick()
        assertEquals(listOf("dismiss", "confirm"), events)
    }

    @Test
    fun `LeaveConversationDialog renders DM title and Cancel invokes only onDismiss`() {
        val events = mutableListOf<String>()
        composeTestRule.setContent {
            MaterialTheme {
                LeaveConversationDialog(
                    isGroup = false,
                    bodyText = "Custom DM leave body",
                    onDismiss = { events.add("dismiss") },
                    onConfirmLeave = { events.add("confirm") },
                )
            }
        }

        composeTestRule.onNodeWithText("Leave Conversation?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Custom DM leave body").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("dismiss"), events)
    }

    @Test
    fun `rememberChatBubbleStyle resolves explicit SentBubble fallback, default gradient fallback, failed, and received colors`() {
        var mlsOwnStyle: ChatBubbleStyle? = null
        var bskyOwnStyle: ChatBubbleStyle? = null
        var failedStyle: ChatBubbleStyle? = null
        var receivedStyle: ChatBubbleStyle? = null
        var expectedGradientFirst: Color? = null
        var expectedFailedBg: Color? = null
        var expectedReceivedBg: Color? = null

        composeTestRule.setContent {
            MaterialTheme {
                val accent = LocalAccentColor.current
                val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                expectedGradientFirst = CatbirdGradients.sentBubbleColors(accentColor = accent, darkTheme = isDark).first()
                expectedFailedBg = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                expectedReceivedBg = MaterialTheme.colorScheme.surfaceContainerHigh

                mlsOwnStyle =
                    rememberChatBubbleStyle(
                        senderDid = "did:plc:alice",
                        isOwn = true,
                        isFailed = false,
                        ownFallbackColor = SentBubble,
                    )
                bskyOwnStyle =
                    rememberChatBubbleStyle(
                        senderDid = "did:plc:alice",
                        isOwn = true,
                        isFailed = false,
                    )
                failedStyle =
                    rememberChatBubbleStyle(
                        senderDid = "did:plc:alice",
                        isOwn = true,
                        isFailed = true,
                        ownFallbackColor = SentBubble,
                    )
                receivedStyle =
                    rememberChatBubbleStyle(
                        senderDid = "did:plc:bob",
                        isOwn = false,
                        isFailed = false,
                        ownFallbackColor = SentBubble,
                    )
            }
        }

        composeTestRule.waitForIdle()
        assertNotNull(mlsOwnStyle)
        assertNotNull(bskyOwnStyle)
        assertEquals(SentBubble, mlsOwnStyle!!.normalBackgroundColor)
        assertEquals(expectedGradientFirst, bskyOwnStyle!!.normalBackgroundColor)
        assertEquals(expectedFailedBg, failedStyle!!.normalBackgroundColor)
        assertEquals(expectedReceivedBg, receivedStyle!!.normalBackgroundColor)
        assertEquals(senderColorForDid("did:plc:alice"), mlsOwnStyle!!.senderColor)
        assertEquals(senderColorForDid("did:plc:bob"), receivedStyle!!.senderColor)
    }
}
