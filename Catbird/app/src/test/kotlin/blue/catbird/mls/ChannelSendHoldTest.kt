package blue.catbird.mls

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ChannelSendHoldTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val me = "did:plc:alice"
    private val gone = "did:plc:gone"

    private inner class FakeHost(
        role: MemberRole = MemberRole.MEMBER,
    ) : ChannelSendHold.Host {
        var checks = 0
        var removals = 0
        var found = true
        var report: () -> WorkspaceDriftReport = { driftReport() }
        val workspace = mockk<WorkspaceSummary> { every { viewerMlsRole } returns role }
        val channel = mockk<ChannelRecordDto>()

        override fun actorDid() = me

        override fun workspaceChannel(conversationId: String) = (workspace to channel).takeIf { found }

        override fun inspect(
            workspace: WorkspaceSummary,
            channel: ChannelRecordDto,
        ): WorkspaceDriftReport {
            checks++
            return report.invoke()
        }

        override fun removeDeparted(
            workspace: WorkspaceSummary,
            channel: ChannelRecordDto,
        ) {
            removals++
            report = { driftReport() }
        }
    }

    private fun driftReport(
        departed: List<String> = emptyList(),
        status: WorkspaceBindingStatus = WorkspaceBindingStatus.Verified,
    ) = WorkspaceDriftReport(
        groupDid = "did:plc:team",
        conversationId = "c1",
        channelSpaceUri = "at:space/did:plc:team/blue.catbird.chat.channels/default",
        channelRkey = "general",
        bindingStatus = status,
        membersToRemove = departed,
        roleUpdates = emptyList(),
        inviteLinkRotationNeeded = false,
        affectedUnjoinedChannels = emptyList(),
    )

    private fun ChannelSendHold.heldReason(): ChannelSendHeldException.Reason =
        assertThrows(ChannelSendHeldException::class.java) { requireNoDepartedMembers("c1") }.reason

    @Test
    fun `a clean check is reused briefly then repeated`() {
        val host = FakeHost()
        var now = 1_000_000L
        val hold = ChannelSendHold(host) { now }
        hold.requireNoDepartedMembers("c1")
        now += ChannelSendHold.REUSABLE_MS - 1
        hold.requireNoDepartedMembers("c1")
        assertEquals(1, host.checks)

        now += 1
        host.report = { driftReport(departed = listOf(gone)) }
        assertEquals(ChannelSendHeldException.Reason.DEPARTED_MEMBER, hold.heldReason())
        // The earlier clean check no longer covers an outage.
        host.report = { throw IOException("offline") }
        assertEquals(ChannelSendHeldException.Reason.UNCHECKED, hold.heldReason())
    }

    @Test
    fun `an outage is tolerated only after a recent clean check`() {
        val host = FakeHost()
        var now = 1_000_000L
        val hold = ChannelSendHold(host) { now }
        host.report = { throw IOException("offline") }
        assertEquals(ChannelSendHeldException.Reason.UNCHECKED, hold.heldReason())

        host.report = { driftReport() }
        hold.requireNoDepartedMembers("c1")
        host.report = { driftReport(status = WorkspaceBindingStatus.HostUnreachable("timeout")) }
        now += ChannelSendHold.OUTAGE_GRACE_MS - 1
        hold.requireNoDepartedMembers("c1")
        now += 1
        assertEquals(ChannelSendHeldException.Reason.UNCHECKED, hold.heldReason())
    }

    @Test
    fun `a channel that is not verifiably in a workspace is held at once`() {
        val host = FakeHost()
        var now = 1_000_000L
        val hold = ChannelSendHold(host) { now }
        val answers =
            listOf<() -> WorkspaceDriftReport>(
                { driftReport(status = WorkspaceBindingStatus.ChannelUnlinked) },
                { throw IllegalStateException("UnverifiedWorkspaceBinding: mismatch") },
            )
        for (answer in answers) {
            host.report = { driftReport() }
            hold.requireNoDepartedMembers("c1")
            now += ChannelSendHold.REUSABLE_MS
            host.report = answer
            assertEquals(ChannelSendHeldException.Reason.UNCHECKED, hold.heldReason())
        }
        host.found = false
        assertEquals(ChannelSendHeldException.Reason.UNCHECKED, hold.heldReason())
    }

    @Test
    fun `an admin removes departed members and then sends`() {
        val host = FakeHost(MemberRole.ADMIN)
        host.report = { driftReport(departed = listOf(gone)) }
        ChannelSendHold(host).requireNoDepartedMembers("c1")
        assertEquals(1, host.removals)
    }

    @Test
    fun `members never remove anyone and nobody is removed by a list without the admin`() {
        val member = FakeHost()
        member.report = { driftReport(departed = listOf(gone)) }
        assertEquals(ChannelSendHeldException.Reason.DEPARTED_MEMBER, ChannelSendHold(member).heldReason())
        assertEquals(0, member.removals)

        val admin = FakeHost(MemberRole.ADMIN)
        admin.report = { driftReport(departed = listOf(gone, me)) }
        assertEquals(ChannelSendHeldException.Reason.DEPARTED_MEMBER, ChannelSendHold(admin).heldReason())
        assertEquals(0, admin.removals)
    }

    @Test
    fun `the send manager holds messages reactions and uploads before they reach the engine`() {
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        val linked = mockk<GroupMetadataRow> { every { metadataJson } returns """{"workspaceBinding":{"groupDid":"did:plc:team"}}""" }
        every { client.getGroupMetadata("channel") } returns linked
        every { client.getGroupMetadata("dm") } returns null
        val workspaceClient = mockk<WorkspaceClientInterface>(relaxed = true)
        every { workspaceClient.discoverJoinedGroupsPartitioned() } returns WorkspaceDiscoveryResult(emptyList(), emptyList())
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("files"),
                databasesDir = tempFolder.newFolder("dbs"),
                keyStore = mockk(relaxed = true),
                transport = mockk(relaxed = true),
                mlsOptInProvider = { true },
            )
        manager.setActiveClientForTesting(client, me)
        manager.workspaceClientFactoryOverride = { workspaceClient }

        assertThrows(ChannelSendHeldException::class.java) { manager.sendTextMessage("channel", "hi") }
        assertThrows(ChannelSendHeldException::class.java) { manager.sendReaction("channel", "m1", "👍") }
        assertThrows(ChannelSendHeldException::class.java) {
            manager.uploadConversationAttachment("channel", byteArrayOf(1), "image/png")
        }
        verify(exactly = 0) { client.sendMessage("channel", any(), any()) }
        verify(exactly = 0) { client.uploadConversationAttachment(any(), any(), any()) }
        assertTrue(runBlocking { manager.observeReactions("channel").first() }.isEmpty())

        manager.sendReaction("dm", "m1", "👍")
        verify(exactly = 1) { client.sendMessage("dm", any(), any()) }
    }

    @Test
    fun `only group settings with a workspace link mark a channel`() {
        assertTrue(ChannelSendHold.isLinkedToWorkspace("""{"workspace_binding":{}}"""))
        assertFalse(ChannelSendHold.isLinkedToWorkspace("""{"name":"Friends","workspaceBinding":null}"""))
        assertFalse(ChannelSendHold.isLinkedToWorkspace(""))
    }
}
