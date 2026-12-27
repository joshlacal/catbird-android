package blue.catbird.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlueskyConvoOtherMemberTest {
    private val viewer =
        BlueskyProfile(
            did = "did:plc:viewer",
            handle = "viewer.bsky.social",
            displayName = "Viewer",
            avatarUrl = "https://example.com/viewer.jpg",
        )

    private val partner =
        BlueskyProfile(
            did = "did:plc:partner",
            handle = "partner.bsky.social",
            displayName = "Partner",
            avatarUrl = "https://example.com/partner.jpg",
        )

    private fun convoWith(members: List<BlueskyProfile>) =
        BlueskyConvo(
            id = "convo-1",
            rev = "1",
            members = members,
            lastMessage = null,
            unreadCount = 0,
            muted = false,
            status = "accepted",
        )

    @Test
    fun `otherMember returns partner when viewer is first in members`() {
        val convo = convoWith(listOf(viewer, partner))
        assertEquals(partner, convo.otherMember("did:plc:viewer"))
    }

    @Test
    fun `otherMember returns partner when viewer is second in members`() {
        val convo = convoWith(listOf(partner, viewer))
        assertEquals(partner, convo.otherMember("did:plc:viewer"))
    }

    @Test
    fun `otherMember returns null when only viewer is present`() {
        val convo = convoWith(listOf(viewer))
        assertNull(convo.otherMember("did:plc:viewer"))
    }

    @Test
    fun `otherMember returns null when currentUserDid is blank`() {
        val convo = convoWith(listOf(viewer, partner))
        assertNull(convo.otherMember(""))
        assertNull(convo.otherMember("   "))
    }
}
