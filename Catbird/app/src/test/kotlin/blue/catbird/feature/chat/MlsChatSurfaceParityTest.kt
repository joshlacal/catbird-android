package blue.catbird.feature.chat

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import blue.catbird.feature.chat.components.ChatReactionDetailItem
import blue.catbird.feature.chat.components.ChatReactionsDetailSheet
import blue.catbird.feature.chat.components.EncryptionTrustSheet
import blue.catbird.feature.chat.components.formatSafetyNumberGroups
import blue.catbird.mls.PeerRepinProposalInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MlsChatSurfaceParityTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `formatSafetyNumberGroups splits raw 60-digit safety number into 12 five-digit groups`() {
        val raw = "482911047288319502149301844120715832940166210384921590482731"
        val groups = formatSafetyNumberGroups(raw)
        assertEquals(12, groups.size)
        assertEquals("48291", groups.first())
        assertEquals("82731", groups.last())
        assertTrue(groups.all { it.length == 5 })
    }

    @Test
    fun `formatSafetyNumberGroups preserves pre-grouped 5-digit blocks and handles blank input`() {
        val grouped = formatSafetyNumberGroups("48291 10472 88319 50214")
        assertEquals(listOf("48291", "10472", "88319", "50214"), grouped)
        assertTrue(formatSafetyNumberGroups("   ").isEmpty())
    }

    @Test
    fun `PendingDeviceAccessBanner exposes 48dp action button that invokes callback`() {
        var opened = 0
        composeRule.setContent {
            MaterialTheme {
                PendingDeviceAccessBanner(onOpenDevices = { opened++ })
            }
        }

        val button = composeRule.onNodeWithTag("pending_device_access_action_button")
        button.assertIsDisplayed()
        button.assertHeightIsAtLeast(48.dp)
        button.performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `WitnessAnomalyThreadBanner exposes 48dp action button that opens inspection`() {
        var inspected = 0
        composeRule.setContent {
            MaterialTheme {
                WitnessAnomalyThreadBanner(onInspect = { inspected++ })
            }
        }

        val button = composeRule.onNodeWithTag("witness_anomaly_inspect_button")
        button.assertIsDisplayed()
        button.assertHeightIsAtLeast(48.dp)
        button.performClick()
        assertEquals(1, inspected)
    }

    @Test
    fun `PeerSafetyKeyChangedBanner exposes 48dp Verify button`() {
        var verified = 0
        composeRule.setContent {
            MaterialTheme {
                PeerSafetyKeyChangedBanner(
                    peerDid = "did:plc:maya",
                    isLoadingProposal = false,
                    onReviewAndVerify = { verified++ },
                )
            }
        }

        val button = composeRule.onNodeWithTag("peer_identity_review_button")
        button.assertIsDisplayed()
        button.assertHeightIsAtLeast(48.dp)
        button.performClick()
        assertEquals(1, verified)
    }

    @Test
    fun `ReactionChip supports tap toggle and long-press detail inspection`() {
        var toggled = 0
        var inspected = 0
        composeRule.setContent {
            MaterialTheme {
                ReactionChip(
                    emoji = "👍",
                    count = 2,
                    hasReacted = true,
                    onClick = { toggled++ },
                    onLongClick = { inspected++ },
                )
            }
        }

        val chip = composeRule.onNodeWithContentDescription("👍 reaction, 2 reactions, reacted")
        chip.assertIsDisplayed()
        chip.performClick()
        assertEquals(1, toggled)
        assertEquals(0, inspected)

        chip.performTouchInput { longClick() }
        assertEquals(1, inspected)
    }

    @Test
    fun `ChatReactionsDetailSheet lists participants and emojis`() {
        composeRule.setContent {
            MaterialTheme {
                ChatReactionsDetailSheet(
                    reactions =
                        listOf(
                            ChatReactionDetailItem(
                                emoji = "👍",
                                senderDid = "did:plc:maya",
                                displayName = "Maya Lin",
                                handle = "maya.bsky.social",
                                avatarUrl = null,
                            ),
                        ),
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Reactions").assertIsDisplayed()
        composeRule.onNodeWithText("Maya Lin").assertIsDisplayed()
        composeRule.onNodeWithText("@maya.bsky.social").assertIsDisplayed()
        composeRule.onNodeWithText("👍").assertIsDisplayed()
    }

    @Test
    fun `EncryptionTrustSheet shows grouped safety numbers, copy confirmation, and enabled Verify button`() {
        var confirmedDid: String? = null
        var confirmedHead: String? = null
        val proposal =
            PeerRepinProposalInfo(
                did = "did:plc:maya",
                previousSeq = 1uL,
                oldSafetyNumber = null,
                offeredSeq = 2uL,
                offeredHeadHex = "aabbccdd",
                safetyNumber = "482911047288319502149301844120715832940166210384921590482731",
                eligibleAtMs = 0L,
                holdRemainingMs = 0L,
            )

        composeRule.setContent {
            MaterialTheme {
                EncryptionTrustSheet(
                    proposal = proposal,
                    witnessAnomaly = "Directory mismatch detected",
                    isLoadingProposal = false,
                    isConfirmingRepin = false,
                    onConfirmRepin = { did, head ->
                        confirmedDid = did
                        confirmedHead = head
                    },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Encryption & Safety Number").assertIsDisplayed()
        composeRule.onNodeWithText("End-to-end encrypted").assertIsDisplayed()
        composeRule.onNodeWithTag("encryption_sheet_witness_warning").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("48291").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("82731").performScrollTo().assertIsDisplayed()

        val copyButton = composeRule.onNodeWithTag("copy_safety_number_button").performScrollTo()
        copyButton.assertHeightIsAtLeast(48.dp)
        copyButton.performClick()
        composeRule.onNodeWithText("Copied").performScrollTo().assertIsDisplayed()

        val verifyButton = composeRule.onNodeWithTag("peer_repin_confirm_button").performScrollTo()
        verifyButton.assertHeightIsAtLeast(48.dp)
        verifyButton.assertIsEnabled()
        verifyButton.performClick()
        assertEquals("did:plc:maya", confirmedDid)
        assertEquals("aabbccdd", confirmedHead)
    }

    @Test
    fun `EncryptionTrustSheet disables Verify button while safety hold timer is active`() {
        val proposal =
            PeerRepinProposalInfo(
                did = "did:plc:maya",
                previousSeq = 1uL,
                oldSafetyNumber = "111112222233333",
                offeredSeq = 2uL,
                offeredHeadHex = "aabbccdd",
                safetyNumber = "48291104728831950214",
                eligibleAtMs = 10_000_000L,
                holdRemainingMs = 7_200_000L,
            )

        composeRule.setContent {
            MaterialTheme {
                EncryptionTrustSheet(
                    proposal = proposal,
                    witnessAnomaly = null,
                    isLoadingProposal = false,
                    isConfirmingRepin = false,
                    onConfirmRepin = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("peer_repin_hold_notice").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("peer_repin_confirm_button").performScrollTo().assertIsNotEnabled()
    }
}
