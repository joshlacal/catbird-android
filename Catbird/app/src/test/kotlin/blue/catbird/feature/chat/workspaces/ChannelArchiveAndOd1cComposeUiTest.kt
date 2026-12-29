package blue.catbird.feature.chat.workspaces

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelAuthOutageState
import blue.catbird.mls.ChannelEraStateDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.ChannelScrollbackSource
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsOd1cBridge
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceSummary
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChannelArchiveAndOd1cComposeUiTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleWorkspace(
        withLegacySecret: Boolean = true,
        inviteMode: String? = null,
    ): WorkspaceSummary {
        val groupDid = "did:plc:teamuiw3400000000000001"
        val spaceUri = "at:space/$groupDid/blue.catbird.chat.channels/default"
        return WorkspaceSummary(
            groupDid = groupDid,
            handle = "eng.groups.catbird.blue",
            displayName = "Catbird Engineering",
            description = null,
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            memberCount = 90uL,
            viewerRoles = listOf("admin"),
            viewerMlsRole = MemberRole.ADMIN,
            config =
                WorkspaceConfigDto(
                    defaultSequencerDid = "did:web:chat.catbird.blue",
                    archiveIndexerDid = "did:web:archive.catbird.blue",
                    defaultChannelSpace = spaceUri,
                    defaultChannelId = "convo-eng",
                    defaultHistoryVisibility = "shared",
                    createdAt = "2026-12-28T00:00:00Z",
                ),
            categories = listOf(CategoryRecordDto("cat-1", "Core", 100L, false, "2026-12-28T00:00:00Z")),
            channels =
                listOf(
                    ChannelRecordDto(
                        rkey = "ch-eng",
                        spaceUri = spaceUri,
                        channelMode = "mls",
                        conversationId = "convo-eng",
                        sequencerDid = "did:web:chat.catbird.blue",
                        categoryRkey = "cat-1",
                        name = "engineering",
                        topic = "Wave 3 & 4",
                        order = 100L,
                        historyPolicy = ChannelHistoryPolicy.SHARED,
                        rollingDays = null,
                        postPolicy = ChannelPostPolicy.ALL_MEMBERS,
                        inviteLinkId = if (withLegacySecret) "link-legacy" else null,
                        inviteSecret = if (withLegacySecret) "secret-legacy" else null,
                        inviteMode = inviteMode,
                        archived = false,
                        createdAt = "2026-12-28T00:00:00Z",
                        bindingStatus = WorkspaceBindingStatus.Verified,
                    ),
                ),
        )
    }

    @Test
    fun channelCreationSettingsExposesHistoryVisibilityPickerRollingDaysAndOd1cAdminControls() {
        var createdForm: CreateChannelForm? = null
        var toggledOd1c: Boolean? = null
        var boundChannel: ChannelRecordDto? = null
        var strippedChannel: ChannelRecordDto? = null
        val workspace = sampleWorkspace(withLegacySecret = true)

        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                WorkspaceSettingsSheetContent(
                    workspace = workspace,
                    driftReportsByConversationId = emptyMap(),
                    reconcilingConversationIds = emptySet(),
                    isMutating = false,
                    errorMessage = null,
                    onCreateCategory = {},
                    onCreateChannel = { createdForm = it },
                    onUpdateChannelCategory = { _, _ -> },
                    onInspectChannelDrift = {},
                    onReconcileChannel = {},
                    od1cEnforcementEnabled = false,
                    onToggleOd1cEnforcement = { toggledOd1c = it },
                    onSetChannelWorkspaceBinding = { boundChannel = it },
                    onStripChannelInviteSecret = { strippedChannel = it },
                )
            }
        }

        // Toggle global OD-1C enforcement
        composeTestRule.onNodeWithTag("workspace_od1c_enforcement_toggle").performScrollTo().performClick()
        assertEquals(true, toggledOd1c)

        // Create channel with RollingDays(45) via picker
        composeTestRule.onNodeWithTag("settings_new_channel_input").performScrollTo().performTextInput("ops-log")
        composeTestRule.onNodeWithTag("channel_history_option_rolling").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("channel_history_option_rolling").assertIsSelected()
        composeTestRule.onNodeWithTag("channel_history_rolling_days_chip_14").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("channel_history_rolling_days_input").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("channel_history_rolling_days_input").performTextInput("45")
        composeTestRule.onNodeWithTag("settings_create_channel_cta").performScrollTo().performClick()

        assertEquals("ops-log", createdForm?.name)
        assertEquals(ChannelHistoryVisibilityDto.RollingDays(45u), createdForm?.historyVisibility)

        // Admin per-channel bind + legacy secret strip
        composeTestRule.onNodeWithTag("settings_bind_channel_ch-eng").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("settings_strip_secret_ch-eng").performScrollTo().performClick()
        assertEquals("convo-eng", boundChannel?.conversationId)
        assertEquals("convo-eng", strippedChannel?.conversationId)
    }

    @Test
    fun channelMemberDrawerExposesHistoryVisibilitySettingsEraRollAndWorkspaceBinding() {
        var appliedVisibility: ChannelHistoryVisibilityDto? = null
        var eraRolled = false
        var bindingRequested = false

        val unavailableEra =
            ChannelEraStateDto(
                conversationId = "convo-eng",
                generation = 1uL,
                eraId = 2uL,
                openingEpoch = 5uL,
                historyVisibility = ChannelHistoryVisibilityDto.Shared,
                knownEraCount = 3u,
                knownModeAEpochCount = 0u,
                eraArchiveUnavailable = true,
            )

        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                ChannelMemberDrawerContent(
                    channelName = "engineering",
                    canManageRoster = true,
                    rosterState = ChannelMemberDrawerState(conversationId = "convo-eng", memberCount = 12, leafCount = 15),
                    d1Progress = null,
                    d1QuarantinedEntries = emptyList(),
                    isAdvancingD1 = false,
                    notificationMode = ChannelNotificationMode.ALL,
                    isUpdatingNotificationMode = false,
                    onRefreshRoster = {},
                    onLoadMoreRoster = {},
                    onAdvanceD1Verification = {},
                    onSelectNotificationMode = {},
                    onCleanupDormantLeaves = {},
                    historyVisibility = ChannelHistoryVisibilityDto.Shared,
                    eraState = unavailableEra,
                    onSelectHistoryVisibility = { appliedVisibility = it },
                    onRequestEraRoll = { eraRolled = true },
                    onSetWorkspaceBinding = { bindingRequested = true },
                )
            }
        }

        composeTestRule.onNodeWithTag("channel_member_drawer").performScrollToNode(hasTestTag("channel_history_visibility_picker"))
        composeTestRule.onNodeWithTag("channel_history_option_from_join").performClick()
        composeTestRule.onNodeWithTag("channel_history_option_from_join").assertIsSelected()
        composeTestRule.onNodeWithTag("channel_history_visibility_apply_cta").performClick()
        assertEquals(ChannelHistoryVisibilityDto.FromJoin, appliedVisibility)

        composeTestRule.onNodeWithTag("channel_member_drawer").performScrollToNode(hasTestTag("channel_era_roll_cta"))
        composeTestRule.onNodeWithTag("channel_era_roll_cta").performClick()
        assertTrue(eraRolled)

        composeTestRule.onNodeWithTag("channel_member_drawer").performScrollToNode(hasTestTag("drawer_bind_channel_cta"))
        composeTestRule.onNodeWithTag("drawer_bind_channel_cta").performClick()
        assertTrue(bindingRequested)
    }

    @Test
    fun archiveScrollbackBarRendersAllThreeSourcesWitnessNoteAndLoadOlderCta() {
        var sourceState by mutableStateOf(ChannelScrollbackSource.ARCHIVE_INDEXER)
        var hasMoreState by mutableStateOf(true)
        var loadClicked = 0

        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                ChannelArchiveScrollbackBar(
                    scrollbackState =
                        ChannelArchiveScrollbackState(
                            conversationId = "convo-eng",
                            eraState =
                                ChannelEraStateDto(
                                    conversationId = "convo-eng",
                                    generation = 1uL,
                                    eraId = 1uL,
                                    openingEpoch = 4uL,
                                    historyVisibility = ChannelHistoryVisibilityDto.Shared,
                                    knownEraCount = 2u,
                                    knownModeAEpochCount = 0u,
                                    eraArchiveUnavailable = false,
                                ),
                            lastSource = sourceState,
                            hasMore = hasMoreState,
                            hasFetchedAnyPage = true,
                            witnessRecoveredCount = 2,
                        ),
                    canRollEra = true,
                    onLoadOlderArchive = { loadClicked += 1 },
                    onRequestEraRoll = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("channel_scrollback_source_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_scrollback_witness_note").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_scrollback_load_older_cta").performClick()
        assertEquals(1, loadClicked)

        sourceState = ChannelScrollbackSource.INDEXER_WITH_SHARD_FALLBACK
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("channel_scrollback_source_badge").assertIsDisplayed()

        sourceState = ChannelScrollbackSource.PER_ERA_OWNER_SHARDS
        hasMoreState = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("channel_scrollback_source_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_scrollback_end_label").assertIsDisplayed()
    }

    private fun sampleBaseChannelContext(): ChannelTranscriptContext =
        ChannelTranscriptContext(
            conversationId = "convo-eng",
            workspaceGroupDid = "did:plc:teamuiw3400000000000001",
            workspaceHandle = "eng.groups.catbird.blue",
            workspaceDisplayName = "Catbird Engineering",
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            channelName = "engineering",
            channelTopic = null,
            channelSpaceUri = "at:space/did:plc:teamuiw3400000000000001/blue.catbird.chat.channels/default",
            channelRkey = "ch-eng",
            postPolicy = ChannelPostPolicy.ALL_MEMBERS,
            viewerMlsRole = MemberRole.MEMBER,
            bindingStatus = WorkspaceBindingStatus.Verified,
        )

    @Test
    fun transcriptBannersRenderNonBlockingOutageBannerAutoClearAndHandle429AndSpacesUnsupported() {
        val baseContext = sampleBaseChannelContext()
        var outageState by mutableStateOf<ChannelAuthOutageState?>(
            ChannelAuthOutageState(
                active = true,
                groupDid = baseContext.workspaceGroupDid,
                channelSpaceUri = baseContext.channelSpaceUri,
                staleGraceExpiresAt = System.currentTimeMillis() + 600_000L,
                retryAfterSeconds = null,
                message = MlsOd1cBridge.CHANNEL_AUTH_OUTAGE_BANNER_DEFAULT_MESSAGE,
            ),
        )
        var spacesError by mutableStateOf<String?>(null)
        var refreshClicked = false

        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                val ctx = baseContext.copy(authOutageState = outageState, spacesUnsupportedError = spacesError)
                assertTrue("Policy B outage must never disable canViewerPost", ctx.canViewerPost)
                Column {
                    ChannelTranscriptBanners(
                        context = ctx,
                        onRetryHostSync = {},
                        onReconcileDrift = {},
                        onRefreshAuthOutage = { refreshClicked = true },
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("channel_auth_outage_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_auth_outage_grace_label").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_auth_outage_refresh_cta").performClick()
        assertTrue(refreshClicked)

        outageState =
            ChannelAuthOutageState(
                active = false,
                groupDid = baseContext.workspaceGroupDid,
                channelSpaceUri = baseContext.channelSpaceUri,
                staleGraceExpiresAt = null,
                retryAfterSeconds = 25uL,
                message = null,
            )
        spacesError = MlsOd1cBridge.SPACES_UNSUPPORTED_BY_PDS_MESSAGE
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("channel_auth_outage_banner").assertDoesNotExist()
        composeTestRule.onNodeWithTag("channel_auth_rate_limited_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("channel_spaces_unsupported_banner").assertIsDisplayed()
    }

    @Test
    fun channelListShowsLinklessOd1cRequestChipAndRequestedBadge() {
        val knockWorkspace = sampleWorkspace(withLegacySecret = false, inviteMode = "approvalRequired")
        var pendingRequests by mutableStateOf(emptySet<String>())
        var clicked = false

        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                WorkspaceChannelListScreen(
                    workspace = knockWorkspace,
                    unenabledGroup = null,
                    sessionState = WorkspaceSessionState.Personal("did:plc:alice", "alice.bsky.social"),
                    collapsedCategoryRkeys = emptySet(),
                    unreadCountByConversationId = emptyMap(),
                    joinedConversationIds = emptySet(),
                    selectedConversationId = null,
                    hostErrorMessage = null,
                    isRefreshing = false,
                    isEnablingChannels = false,
                    onRefresh = {},
                    onToggleCategory = {},
                    onChannelClick = { _, _ -> clicked = true },
                    onOpenSettings = {},
                    onEnableChannelsForGroup = {},
                    od1cEnforcementEnabled = true,
                    pendingJoinRequestConversationIds = pendingRequests,
                )
            }
        }

        composeTestRule.onNodeWithTag("workspace_channel_request_join_ch-eng").assertIsDisplayed().performClick()
        assertTrue(clicked)

        pendingRequests = setOf("convo-eng")
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithTag("workspace_channel_requested_badge_ch-eng", useUnmergedTree = true)
            .assertIsDisplayed()
    }
}
