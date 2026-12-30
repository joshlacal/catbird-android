package blue.catbird.feature.chat.bluesky

import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ReportSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date

class BskyConversationReportTargetTest {
    private val me = BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null)
    private val alice = BlueskyProfile("did:plc:alice", "alice.bsky.social", "Alice", null)
    private val bob = BlueskyProfile("did:plc:bob", "bob.bsky.social", "Bob", null)

    @Test
    fun `resolveConversationReportSubject prefers latest non-deleted message from other member in 1-to-1 chat`() {
        val messages =
            listOf(
                BlueskyMessage("m1", "1", alice.did, "Older from Alice", Date(), isFromMe = false),
                BlueskyMessage("m2", "2", alice.did, "Latest valid from Alice", Date(), isFromMe = false),
                BlueskyMessage("m3", "3", me.did, "From me", Date(), isFromMe = true),
                BlueskyMessage("m4", "4", alice.did, "", Date(), isFromMe = false, isDeleted = true),
            )

        val subject =
            resolveConversationReportSubject(
                convoId = "dm-1",
                myDid = me.did,
                messages = messages,
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
            )

        assertEquals(
            ReportSubject.ConvoMessage(
                convoId = "dm-1",
                messageId = "m2",
                senderDid = alice.did,
            ),
            subject,
        )
    }

    @Test
    fun `resolveConversationReportSubject falls back to convoRef in 1-to-1 chat with only own and deleted messages`() {
        val messages =
            listOf(
                BlueskyMessage("m1", "1", me.did, "My message", Date(), isFromMe = true),
                BlueskyMessage("m2", "2", alice.did, "", Date(), isFromMe = false, isDeleted = true),
            )

        val subject =
            resolveConversationReportSubject(
                convoId = "dm-1",
                myDid = me.did,
                messages = messages,
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
            )

        assertEquals(
            ReportSubject.ConvoMessage(
                convoId = "dm-1",
                messageId = "",
                senderDid = alice.did,
            ),
            subject,
        )
    }

    @Test
    fun `resolveConversationReportSubject returns null for group chat with unrelated latest reply`() {
        val messages =
            listOf(
                BlueskyMessage("m1", "1", alice.did, "Abusive message", Date(), isFromMe = false),
                BlueskyMessage("m2", "2", bob.did, "Unrelated latest reply", Date(), isFromMe = false),
                BlueskyMessage("m3", "3", me.did, "Stop", Date(), isFromMe = true),
            )

        val subject =
            resolveConversationReportSubject(
                convoId = "group-1",
                myDid = me.did,
                messages = messages,
                isGroup = true,
                otherMemberDid = alice.did,
                members = listOf(me, alice, bob),
            )

        assertNull(subject)
    }

    @Test
    fun `resolveConversationReportSubject returns null for group chat regardless of member order`() {
        val subjectAliceFirst =
            resolveConversationReportSubject(
                convoId = "group-1",
                myDid = me.did,
                messages = emptyList(),
                isGroup = true,
                otherMemberDid = alice.did,
                members = listOf(me, alice, bob),
            )
        val subjectBobFirst =
            resolveConversationReportSubject(
                convoId = "group-1",
                myDid = me.did,
                messages = emptyList(),
                isGroup = true,
                otherMemberDid = bob.did,
                members = listOf(me, bob, alice),
            )

        assertNull(subjectAliceFirst)
        assertNull(subjectBobFirst)
    }

    @Test
    fun `resolveConversationReportSubject returns null for group chat with only own and deleted messages`() {
        val messages =
            listOf(
                BlueskyMessage("m1", "1", me.did, "My own message", Date(), isFromMe = true),
                BlueskyMessage("m2", "2", alice.did, "", Date(), isFromMe = false, isDeleted = true),
            )

        val subject =
            resolveConversationReportSubject(
                convoId = "group-1",
                myDid = me.did,
                messages = messages,
                isGroup = true,
                otherMemberDid = alice.did,
                members = listOf(me, alice, bob),
            )

        assertNull(subject)
    }

    @Test
    fun `resolveConversationReportSubject returns null when multiple non-self members exist even if isGroup is false`() {
        val subject =
            resolveConversationReportSubject(
                convoId = "group-1",
                myDid = me.did,
                messages = emptyList(),
                isGroup = false,
                otherMemberDid = bob.did,
                members = listOf(me, bob, alice),
            )

        assertNull(subject)
    }

    @Test
    fun `resolveConversationReportSubject returns null for empty conversation with no reportable target`() {
        val target =
            resolveConversationReportTarget(
                convoId = "empty-1",
                myDid = me.did,
                messages = emptyList(),
                isGroup = false,
                otherMemberDid = null,
                members = listOf(me),
            )

        assertEquals(ConversationReportTarget.NoTarget, target)
        assertNull(
            resolveConversationReportSubject(
                convoId = "empty-1",
                myDid = me.did,
                messages = emptyList(),
                isGroup = false,
                otherMemberDid = null,
                members = listOf(me),
            ),
        )
    }

    @Test
    fun `resolveConversationReportTarget requires explicit message selection when roster is missing with incoming message`() {
        val messages =
            listOf(
                BlueskyMessage("m1", "1", alice.did, "Incoming before metadata", Date(), isFromMe = false),
            )

        val target =
            resolveConversationReportTarget(
                convoId = "loading-1",
                myDid = me.did,
                messages = messages,
                isGroup = false,
                otherMemberDid = null,
                members = emptyList(),
            )

        assertEquals(ConversationReportTarget.SelectMessage, target)
        assertNull(
            resolveConversationReportSubject(
                convoId = "loading-1",
                myDid = me.did,
                messages = messages,
                isGroup = false,
                otherMemberDid = null,
                members = emptyList(),
            ),
        )
    }

    @Test
    fun `resolveConversationReportTarget requires explicit message selection when sender disagrees with confirmed partner`() {
        val messages =
            listOf(
                BlueskyMessage("m1", "1", bob.did, "Unexpected sender", Date(), isFromMe = false),
            )

        val target =
            resolveConversationReportTarget(
                convoId = "dm-1",
                myDid = me.did,
                messages = messages,
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
            )

        assertEquals(ConversationReportTarget.SelectMessage, target)
        assertNull(
            resolveConversationReportSubject(
                convoId = "dm-1",
                myDid = me.did,
                messages = messages,
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
            ),
        )
    }

    @Test
    fun `resolveConversationReportTarget requires explicit message selection when otherMemberDid disagrees with roster`() {
        val target =
            resolveConversationReportTarget(
                convoId = "dm-1",
                myDid = me.did,
                messages = emptyList(),
                isGroup = false,
                otherMemberDid = bob.did,
                members = listOf(me, alice),
            )

        assertEquals(ConversationReportTarget.SelectMessage, target)
    }

    @Test
    fun `resolveBlockableReportedPartnerDid returns partner DID for matching confirmed unblocked direct partner`() {
        val state =
            BskyConversationUiState(
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
                blockedByMe = false,
                blockUri = null,
            )

        val targetDid =
            resolveBlockableReportedPartnerDid(
                reportedSenderDid = alice.did,
                myDid = me.did,
                uiState = state,
            )

        assertEquals(alice.did, targetDid)
    }

    @Test
    fun `resolveBlockableReportedPartnerDid returns null when direct partner is already blocked`() {
        val blockedByFlag =
            BskyConversationUiState(
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
                blockedByMe = true,
                blockUri = "at://did:plc:me/app.bsky.graph.block/existing",
            )
        val blockedByUriOnly =
            BskyConversationUiState(
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
                blockedByMe = false,
                blockUri = "at://did:plc:me/app.bsky.graph.block/existing",
            )

        assertNull(resolveBlockableReportedPartnerDid(alice.did, me.did, blockedByFlag))
        assertNull(resolveBlockableReportedPartnerDid(alice.did, me.did, blockedByUriOnly))
    }

    @Test
    fun `resolveBlockableReportedPartnerDid returns null when reported sender differs from two-member roster`() {
        val state =
            BskyConversationUiState(
                isGroup = false,
                otherMemberDid = alice.did,
                members = listOf(me, alice),
                blockedByMe = false,
                blockUri = null,
            )

        assertNull(resolveBlockableReportedPartnerDid(bob.did, me.did, state))
    }

    @Test
    fun `resolveBlockableReportedPartnerDid returns null for group chat or missing roster`() {
        val groupState =
            BskyConversationUiState(
                isGroup = true,
                otherMemberDid = alice.did,
                members = listOf(me, alice, bob),
                blockedByMe = false,
            )
        val missingRosterState =
            BskyConversationUiState(
                isGroup = false,
                otherMemberDid = alice.did,
                members = emptyList(),
                blockedByMe = false,
            )

        assertNull(resolveBlockableReportedPartnerDid(alice.did, me.did, groupState))
        assertNull(resolveBlockableReportedPartnerDid(alice.did, me.did, missingRosterState))
    }
}
