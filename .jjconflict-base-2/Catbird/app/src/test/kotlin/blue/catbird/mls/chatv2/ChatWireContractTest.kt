package blue.catbird.mls.chatv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireContractTest {

    @Test
    fun `the endpoint set includes request publication key lookup and signed push registration`() {
        assertEquals(39, ChatWireContract.ENDPOINTS.size)
    }

    @Test
    fun `the v1 and v2 namespaces do not overlap`() {
        for (v1 in listOf(
            "blue.catbird.mlsChat.getConvos",
            "blue.catbird.mlsChat.sendMessage",
            "blue.catbird.mlsChat.registerDevice",
        )) {
            assertFalse("$v1 must not be treated as clean chat", ChatWireContract.isChatLexicon(v1))
        }
        assertTrue(ChatWireContract.isChatLexicon("blue.catbird.chat.sendMessage"))
    }

    @Test
    fun `only the two bootstrap endpoints carry a non-ordinary token class`() {
        val byClass = ChatWireContract.ENDPOINTS.values.groupBy { it.authClass }
        assertEquals(
            listOf("blue.catbird.chat.enrollDevice"),
            byClass[ChatWireContract.AuthClass.ENROLLMENT]?.map { it.nsid },
        )
        assertEquals(
            listOf("blue.catbird.chat.rebindDeviceAuthentication"),
            byClass[ChatWireContract.AuthClass.REBIND]?.map { it.nsid },
        )
        assertEquals(
            listOf("blue.catbird.chat.subscribeEvents"),
            byClass[ChatWireContract.AuthClass.TICKET_ONLY]?.map { it.nsid },
        )
    }

    @Test
    fun `only the ticket-only endpoint lacks a canonical method`() {
        val methodless = ChatWireContract.ENDPOINTS.values.filter { it.method == null }
        assertEquals(listOf("blue.catbird.chat.subscribeEvents"), methodless.map { it.nsid })
        assertTrue(
            ChatWireContract.ENDPOINTS.values.all { it.method == null || it.method in setOf("GET", "POST") }
        )
    }

    @Test
    fun `getSubscriptionTicket is a DPoP-carrying POST, unlike the socket it authorizes`() {
        val ticket = ChatWireContract.endpoint("blue.catbird.chat.getSubscriptionTicket")
        assertEquals("POST", ticket?.method)
        assertEquals(ChatWireContract.AuthClass.SUBSCRIPTION_TICKET, ticket?.authClass)
    }

    @Test
    fun `eleven endpoints are GET including exact historical key and request outcome reads`() {
        // Pinned across platforms: nest enforces the method profile at its own edge, so
        // this list disagreeing with the gateway's is a 400 the delivery service never sees.
        val gets = ChatWireContract.ENDPOINTS.values
            .filter { it.method == "GET" }
            .map { it.nsid }
            .sorted()
        assertEquals(
            listOf(
                "blue.catbird.chat.getBlob",
                "blue.catbird.chat.getBlobUsage",
                "blue.catbird.chat.getConversationState",
                "blue.catbird.chat.getConversations",
                "blue.catbird.chat.getDeviceKey",
                "blue.catbird.chat.getDevices",
                "blue.catbird.chat.getDirectRequestOutcome",
                "blue.catbird.chat.getEntries",
                "blue.catbird.chat.getLeafRecoveryInbox",
                "blue.catbird.chat.getOwnDevices",
                "blue.catbird.chat.getPendingWelcomes",
            ),
            gets,
        )
    }

    @Test
    fun `namespace membership is broader than endpoint membership`() {
        // Matches nest's is_chat_lexicon: an unrecognized chat method is still a chat
        // method, and is refused rather than forwarded to the user's PDS.
        val unknown = "blue.catbird.chat.notARealMethod"
        assertTrue(ChatWireContract.isChatLexicon(unknown))
        assertFalse(ChatWireContract.isKnownEndpoint(unknown))
        assertNull(ChatWireContract.endpoint(unknown))
    }

    @Test
    fun `the bare prefix and near-misses are outside the namespace`() {
        for (outside in listOf(
            "blue.catbird.chat",       // the prefix itself is not a method
            "blue.catbird.chatty.x",   // must be a dot boundary, not any suffix
            "blue.catbird.mlsChat.getConvos",
            "",
        )) {
            assertFalse("'$outside' must be outside the namespace", ChatWireContract.isChatLexicon(outside))
        }
    }

    @Test
    fun `every endpoint sits under the chat namespace`() {
        for (nsid in ChatWireContract.ENDPOINTS.keys) {
            assertTrue(nsid, nsid.startsWith("${ChatWireContract.NSID_PREFIX}."))
        }
    }
}

class CanonicalUuidTest {

    @Test
    fun `generated ids are canonical`() {
        repeat(200) {
            val value = CanonicalUuid.generate()
            assertTrue(value, CanonicalUuid.isValid(value))
        }
    }

    @Test
    fun `generated ids are distinct`() {
        val minted = List(500) { CanonicalUuid.generate() }
        assertEquals(minted.size, minted.toSet().size)
    }

    @Test
    fun `non-canonical spellings are rejected`() {
        val rejected = listOf(
            "",
            "e9a27f41d4a645078687b921733ec41a",                 // unhyphenated
            "E9A27F41-D4A6-4507-8687-B921733EC41A",             // uppercase
            "e9a27f41-d4a6-1507-8687-b921733ec41a",             // version 1
            "e9a27f41-d4a6-4507-7687-b921733ec41a",             // bad variant nibble
            "e9a27f41-d4a6-4507-8687-b921733ec41",              // short
            "e9a27f41-d4a6-4507-8687-b921733ec41ab",            // long
            " e9a27f41-d4a6-4507-8687-b921733ec41a",            // leading space
            "e9a27f41-d4a6-4507-8687-b921733ec41g",             // non-hex
        )
        for (value in rejected) {
            assertFalse("'$value' must be rejected", CanonicalUuid.isValid(value))
            assertNull(CanonicalUuid.canonicalOrNull(value))
        }
    }

    @Test
    fun `the locked chat instance id is canonical`() {
        // Frozen in the nest token brief; a change to the grammar that rejected it
        // would be a change to the deployed contract.
        assertTrue(CanonicalUuid.isValid("e9a27f41-d4a6-4507-8687-b921733ec41a"))
    }
}
