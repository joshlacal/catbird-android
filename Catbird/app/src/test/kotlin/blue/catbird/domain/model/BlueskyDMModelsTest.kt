package blue.catbird.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlueskyDMModelsTest {
    private val viewer =
        BlueskyProfile(
            did = "did:plc:viewer",
            handle = "viewer.bsky.social",
            displayName = "Viewer",
            avatarUrl = "https://example.com/viewer.png",
        )

    private val alice =
        BlueskyProfile(
            did = "did:plc:alice",
            handle = "alice.bsky.social",
            displayName = "Alice",
            avatarUrl = "https://example.com/alice.png",
        )

    private val bob =
        BlueskyProfile(
            did = "did:plc:bob",
            handle = "bob.bsky.social",
            displayName = "Bob",
            avatarUrl = "https://example.com/bob.png",
        )

    private fun convoWith(members: List<BlueskyProfile>): BlueskyConvo =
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
    fun `primaryPartner resolves partner when viewer is first in members`() {
        val convo = convoWith(listOf(viewer, alice))

        assertEquals(listOf(alice), convo.otherMembers(viewer.did))
        assertEquals(alice, convo.primaryPartner(viewer.did))
        assertEquals("Alice", convo.displayName(viewer.did))
        assertEquals(listOf(alice.avatarUrl), convo.otherAvatars(viewer.did))
    }

    @Test
    fun `primaryPartner resolves partner when partner is first in members`() {
        val convo = convoWith(listOf(alice, viewer))

        assertEquals(listOf(alice), convo.otherMembers(viewer.did))
        assertEquals(alice, convo.primaryPartner(viewer.did))
        assertEquals("Alice", convo.displayName(viewer.did))
        assertEquals(listOf(alice.avatarUrl), convo.otherAvatars(viewer.did))
    }

    @Test
    fun `primaryPartner returns null instead of falling back to viewer when only viewer is present`() {
        val convo = convoWith(listOf(viewer))

        assertTrue(convo.otherMembers(viewer.did).isEmpty())
        assertNull(convo.primaryPartner(viewer.did))
        assertEquals("You", convo.displayName(viewer.did))
        assertTrue(convo.otherAvatars(viewer.did).isEmpty())
    }

    @Test
    fun `otherMembers and primaryPartner return empty and null when currentUserDid is null or blank`() {
        val convo = convoWith(listOf(viewer, alice))

        assertTrue(convo.otherMembers(null).isEmpty())
        assertNull(convo.primaryPartner(null))
        assertTrue(convo.otherMembers("").isEmpty())
        assertNull(convo.primaryPartner(""))
        assertTrue(convo.otherMembers("   ").isEmpty())
        assertNull(convo.primaryPartner("   "))
    }

    @Test
    fun `group conversation excludes viewer and preserves order of other members`() {
        val convo = convoWith(listOf(viewer, alice, bob))

        assertEquals(listOf(alice, bob), convo.otherMembers(viewer.did))
        assertEquals(alice, convo.primaryPartner(viewer.did))
        assertEquals("Alice, Bob", convo.displayName(viewer.did))
        assertEquals(listOf(alice.avatarUrl, bob.avatarUrl), convo.otherAvatars(viewer.did))
    }
}
