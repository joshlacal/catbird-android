package blue.catbird.mls

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MlsSdkSecurityFixesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createManager(): Pair<MlsSdkManager, AndroidKeyStoreBridge> {
        val keyStore = mockk<AndroidKeyStoreBridge>(relaxed = true)
        val cachedTokens = mutableMapOf<String, String>()
        every { keyStore.storeCachedChatDpopToken(any(), any(), any()) } answers {
            cachedTokens[firstArg()] = secondArg()
        }
        every { keyStore.loadCachedChatDpopToken(any()) } answers {
            cachedTokens[firstArg()]
        }
        every { keyStore.consumePushReadToken(any(), any()) } answers {
            val hash = firstArg<String>()
            val expected = secondArg<String>()
            if (cachedTokens[hash] == expected) {
                cachedTokens.remove(hash)
                true
            } else {
                false
            }
        }
        val filesDir = File(tempFolder.root, "files").apply { mkdirs() }
        val dbDir = File(tempFolder.root, "databases").apply { mkdirs() }
        val transport = mockk<AndroidPlatformTransport>(relaxed = true)
        val mgr =
            MlsSdkManager.forTesting(
                filesDir = filesDir,
                databasesDir = dbDir,
                keyStore = keyStore,
                transport = transport,
                mlsOptInProvider = { true },
            )
        return mgr to keyStore
    }

    @Test
    fun `witness status reports not checked when endpoint is unset and configured when set`() {
        val (mgr, _) = createManager()
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        mgr.setActiveClientForTesting(client, "did:plc:alice")

        assertEquals(WitnessVerificationStatus.NOT_CONFIGURED, mgr.witnessStatusFlow.value)
        assertEquals("not checked", mgr.witnessStatusFlow.value.label)

        mgr.setWitnessEndpoint("https://witness.example.invalid")
        assertEquals(WitnessVerificationStatus.CONFIGURED, mgr.witnessStatusFlow.value)
        verify { client.setWitnessEndpoint("https://witness.example.invalid") }

        mgr.setWitnessEndpoint(null)
        assertEquals(WitnessVerificationStatus.NOT_CONFIGURED, mgr.witnessStatusFlow.value)
        verify { client.setWitnessEndpoint(null) }
    }

    @Test
    fun `deactivatePushForSignOut deletes push wake key and cached read token`() {
        val (mgr, keyStore) = createManager()
        val did = "did:plc:alice"
        val hash = MlsSdkManager.accountDidHashHex(did)
        keyStore.storeCachedChatDpopToken(hash, "jwt-read-token", Long.MAX_VALUE)

        mgr.deactivatePushForSignOut(did)

        verify { keyStore.deletePushWakeKey(hash) }
        assertNull(keyStore.loadCachedChatDpopToken(hash))
    }

    @Test
    fun `security notices persist across closeForSignOut and clear only on acknowledge`() {
        val (mgr, _) = createManager()
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        every { client.listMembers("convo-1") } returns listOf("did:plc:alice", "did:plc:bob")
        mgr.setActiveClientForTesting(client, "did:plc:alice")
        mgr.getMembersSnapshot("convo-1")

        mgr.dispatchChangeEventForTesting(
            PlatformChangeEvent.PeerDeviceAdded(
                conversationId = "convo-1",
                peerDid = "did:plc:bob",
                deviceId = "dev-99",
            ),
        )
        mgr.dispatchChangeEventForTesting(
            PlatformChangeEvent.PeerIdentityKeyChanged(
                peerDid = "did:plc:bob",
            ),
        )

        val beforeClose = mgr.conversationSecurityNoticesFlow.value["convo-1"].orEmpty()
        assertEquals(2, beforeClose.size)

        mgr.closeForSignOut("did:plc:alice")
        assertTrue(mgr.conversationSecurityNoticesFlow.value.isEmpty())

        mgr.loadPersistedSecurityNotices("did:plc:alice")
        val afterReload = mgr.conversationSecurityNoticesFlow.value["convo-1"].orEmpty()
        assertEquals(2, afterReload.size)

        // Materializes onto newly loaded conversations containing the flagged peer.
        every { client.listMembers("convo-2") } returns listOf("did:plc:alice", "did:plc:bob")
        mgr.setActiveClientForTesting(client, "did:plc:alice")
        mgr.getMembersSnapshot("convo-2")
        assertTrue(
            mgr.conversationSecurityNoticesFlow.value["convo-2"].orEmpty().any {
                it.systemMessageType == MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED
            },
        )

        val keyNotice = afterReload.first { it.systemMessageType == MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED }
        mgr.acknowledgeConversationSecurityNotice("convo-1", keyNotice.id)
        assertEquals(
            1,
            mgr.conversationSecurityNoticesFlow.value["convo-1"]
                .orEmpty()
                .size,
        )

        mgr.acknowledgeAllConversationSecurityNotices("convo-1")
        assertTrue(mgr.conversationSecurityNoticesFlow.value["convo-1"].isNullOrEmpty())
    }

    @Test(expected = UnsupportedOperationException::class)
    fun `updateMemberRoleLocal refuses to fabricate admin roles`() {
        val (mgr, _) = createManager()
        mgr.updateMemberRoleLocal(
            conversationId = "convo-1",
            memberDid = "did:plc:bob",
            role = "admin",
            actorDid = "did:plc:alice",
            eventType = "promoted",
        )
    }

    @Test
    fun `isLastAdminLeaveError classifies engine last-admin errors`() {
        assertTrue(MlsSdkManager.isLastAdminLeaveError(IllegalStateException("LastAdminCannotLeave")))
        assertTrue(MlsSdkManager.isLastAdminLeaveError(IllegalStateException("LastAdminRequired: cannot leave")))
        assertTrue(MlsSdkManager.isLastAdminLeaveError(IllegalStateException("Cannot remove last admin from group")))
        assertFalse(MlsSdkManager.isLastAdminLeaveError(IllegalStateException("Network timeout")))
    }
}
