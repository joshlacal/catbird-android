package blue.catbird.mls

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationIdentityTest {
    @Test
    fun `stable ids require lowercase RFC4122 UUID v4 with RFC variant`() {
        assertTrue(
            ConversationIdentity.isCanonicalStableID(
                "11111111-1111-4111-8111-111111111111",
            ),
        )
        assertFalse(
            ConversationIdentity.isCanonicalStableID(
                "11111111-1111-1111-8111-111111111111",
            ),
        )
        assertFalse(
            ConversationIdentity.isCanonicalStableID(
                "11111111-1111-4111-7111-111111111111",
            ),
        )
        assertFalse(
            ConversationIdentity.isCanonicalStableID(
                "11111111-1111-4111-8111-11111111111A",
            ),
        )
        assertFalse(ConversationIdentity.isCanonicalStableID("11111111111141118111111111111111"))
    }

    @Test
    fun `group ids accept only canonical lowercase even hex and reject UUID spellings`() {
        assertArrayEquals(
            byteArrayOf(0x00, 0x7f, 0x80.toByte(), 0xff.toByte()),
            ConversationIdentity.decodeCanonicalGroupID("007f80ff"),
        )
        assertNull(ConversationIdentity.decodeCanonicalGroupID("007F80FF"))
        assertNull(ConversationIdentity.decodeCanonicalGroupID("0"))
        assertNull(ConversationIdentity.decodeCanonicalGroupID("gg"))
        assertNull(
            ConversationIdentity.decodeCanonicalGroupID(
                "11111111-1111-4111-8111-111111111111",
            ),
        )
    }

    @Test
    fun `legacy ASCII group storage canonicalizes without accepting malformed bytes`() {
        val canonical = byteArrayOf(0x01, 0x02, 0x03)
        assertArrayEquals(canonical, ConversationIdentity.canonicalizeStoredGroupID(canonical))
        assertArrayEquals(
            canonical,
            ConversationIdentity.canonicalizeStoredGroupID("010203".toByteArray()),
        )
        assertNull(ConversationIdentity.canonicalizeStoredGroupID("01020G".toByteArray()))
    }
}
