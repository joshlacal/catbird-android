package blue.catbird.feature.chat.workspaces

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import blue.catbird.mls.ChannelD1QuarantineRecord
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRosterLeaf
import blue.catbird.mls.ChannelRosterParticipant
import blue.catbird.mls.ChannelVerificationProgress
import blue.catbird.mls.MemberRole
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChannelScalingComposeUiTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleLargeChannelRoster(): ChannelMemberDrawerState =
        ChannelMemberDrawerState(
            conversationId = "convo-eng",
            rosterVersion = 14L,
            memberCount = 420,
            leafCount = 612,
            participants =
                listOf(
                    ChannelRosterParticipant("did:plc:alice", "admin", "active", 2u, null, null, null),
                    ChannelRosterParticipant("did:plc:bob", "moderator", "active", 2u, null, null, null),
                ),
            leaves =
                listOf(
                    ChannelRosterLeaf("did:plc:alice", "dev-1", "member", "k1", "active", false),
                    ChannelRosterLeaf("did:plc:bob", "dev-old", "member", "k2", "dormant", true),
                ),
            nextCursor = "cursor-2",
            restartedFromSnapshotChange = true,
        )

    private fun samplePendingProgress(): ChannelVerificationProgress =
        ChannelVerificationProgress(
            conversationId = "convo-eng",
            totalLeaves = 612u,
            verifiedLeaves = 480u,
            pendingLeaves = 132u,
            failedLeaves = 0u,
            fullyVerified = false,
            quarantinedLeafIdentities = emptyList(),
        )

    private fun sampleQuarantinedChannelContext(): ChannelTranscriptContext {
        val failedProgress =
            ChannelVerificationProgress(
                conversationId = "convo-eng",
                totalLeaves = 200u,
                verifiedLeaves = 198u,
                pendingLeaves = 0u,
                failedLeaves = 2u,
                fullyVerified = false,
                quarantinedLeafIdentities = listOf("did:plc:mallory#dev-1"),
            )
        val quarantine =
            ChannelD1QuarantineRecord(
                conversationId = "convo-eng",
                seq = 17L,
                entryId = "entry-17",
                claimedSenderDid = "did:plc:mallory",
                claimedDeviceId = "dev-1",
                reason = "O12 key mismatch",
                recordedAtMs = 1_700_000_000_000L,
            )
        return ChannelTranscriptContext(
            conversationId = "convo-eng",
            workspaceGroupDid = "did:plc:team00000000000000000001",
            workspaceHandle = "eng.groups.catbird.blue",
            workspaceDisplayName = "Engineering",
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            channelName = "engineering",
            channelTopic = null,
            channelSpaceUri = "at:space/did:plc:team00000000000000000001/blue.catbird.chat.channels/default",
            channelRkey = "ch-eng",
            postPolicy = ChannelPostPolicy.ALL_MEMBERS,
            viewerMlsRole = MemberRole.MEMBER,
            bindingStatus = WorkspaceBindingStatus.Verified,
            channelMemberCount = 120,
            d1Progress = failedProgress,
            d1QuarantinedEntries = listOf(quarantine),
            notificationMode = ChannelNotificationMode.MENTIONS,
        )
    }

    @Test
    fun memberDrawerRendersPaginationDormantBadgesD1ProgressAndNotificationModePicker() {
        var loadMoreClicked = false
        var refreshClicked = false
        var verifyMoreClicked = false
        var cleanupClicked = false
        var selectedMode: ChannelNotificationMode? = null

        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                ChannelMemberDrawerContent(
                    channelName = "engineering",
                    canManageRoster = true,
                    rosterState = sampleLargeChannelRoster(),
                    d1Progress = samplePendingProgress(),
                    d1QuarantinedEntries = emptyList(),
                    isAdvancingD1 = false,
                    notificationMode = ChannelNotificationMode.MENTIONS,
                    isUpdatingNotificationMode = false,
                    onRefreshRoster = { refreshClicked = true },
                    onLoadMoreRoster = { loadMoreClicked = true },
                    onAdvanceD1Verification = { verifyMoreClicked = true },
                    onSelectNotificationMode = { selectedMode = it },
                    onCleanupDormantLeaves = { cleanupClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithTag("channel_member_drawer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_roster_count_summary").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_d1_verify_more_cta").assertIsDisplayed().performClick()
        assertTrue(verifyMoreClicked)

        composeTestRule.onNodeWithTag("channel_notif_large_default_hint").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_notif_option_mentions").assertIsSelected()
        composeTestRule.onNodeWithTag("channel_notif_option_all").performClick()
        assertEquals(ChannelNotificationMode.ALL, selectedMode)

        composeTestRule.onNodeWithTag("channel_member_drawer").performScrollToNode(hasTestTag("channel_dormant_cleanup_cta"))
        composeTestRule.onNodeWithTag("channel_dormant_cleanup_cta").performClick()
        assertTrue(cleanupClicked)

        composeTestRule.onNodeWithTag("channel_member_drawer").performScrollToNode(hasTestTag("channel_roster_load_more_cta"))
        composeTestRule.onNodeWithTag("channel_roster_restarted_notice").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_member_dormant_badge_did:plc:bob").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_roster_load_more_cta").performClick()
        composeTestRule.onNodeWithTag("channel_roster_refresh_cta").performClick()
        assertTrue(loadMoreClicked && refreshClicked)
    }

    @Test
    fun transcriptHeaderAndBannersSurfaceD1StatusAndQuarantineWarning() {
        var openedMembers = false
        val ctx = sampleQuarantinedChannelContext()

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                Column {
                    ChannelHeaderBadgesRow(context = ctx)
                    ChannelTranscriptBanners(
                        context = ctx,
                        onRetryHostSync = {},
                        onReconcileDrift = {},
                        onOpenChannelMembers = { openedMembers = true },
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("channel_d1_status_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_notif_mode_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_d1_quarantine_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_d1_inspect_cta").performClick()
        assertTrue(openedMembers)
    }
}
