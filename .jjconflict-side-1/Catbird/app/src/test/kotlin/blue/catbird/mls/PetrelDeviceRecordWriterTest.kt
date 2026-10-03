package blue.catbird.mls

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordOutput
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.putRecord
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PetrelDeviceRecordWriterTest {
    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoPutRecordKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")
    }

    @After
    fun tearDown() {
        unmockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoPutRecordKt")
        unmockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")
    }

    @Test
    fun `put passes validate equals false for custom lexicon compatibility`() = runTest {
        val atProtoClient = mockk<ATProtoClient>(relaxed = true)
        val inputSlot = slot<ComAtprotoRepoPutRecordInput>()

        coEvery {
            atProtoClient.com.atproto.repo.putRecord(capture(inputSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoPutRecordOutput(
                uri = ATProtocolURI("at://$REPO_DID/$DEVICE_RECORD_COLLECTION/$RKEY"),
                cid = CID("bafytestcid"),
            ),
        )

        val writer = PetrelDeviceRecordWriter(atProtoClient)
        val payload = """{"${'$'}type":"$DEVICE_RECORD_COLLECTION","algorithm":"ed25519"}"""
        writer.put(DeviceRecordWrite(REPO_DID, RKEY, payload))

        assertTrue(inputSlot.isCaptured)
        val captured = inputSlot.captured
        assertEquals(REPO_DID, captured.repo.toString())
        assertEquals(DEVICE_RECORD_COLLECTION, captured.collection.toString())
        assertEquals(RKEY, captured.rkey)
        assertEquals(false, captured.validate)
    }

    @Test
    fun `put throws DeviceRecordSecurityException on non-2xx HTTP response`() = runTest {
        val atProtoClient = mockk<ATProtoClient>(relaxed = true)
        coEvery {
            atProtoClient.com.atproto.repo.putRecord(any())
        } returns ATProtoResponse(
            responseCode = 400,
            data = null,
        )

        val writer = PetrelDeviceRecordWriter(atProtoClient)
        val error = assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking {
                writer.put(DeviceRecordWrite(REPO_DID, RKEY, "{}"))
            }
        }
        assertEquals(DeviceRecordFailure.PUBLICATION_FAILED, error.failure)
    }

    @Test
    fun `delete throws DeviceRecordSecurityException on non-2xx HTTP response`() = runTest {
        val atProtoClient = mockk<ATProtoClient>(relaxed = true)
        val inputSlot = slot<ComAtprotoRepoDeleteRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.deleteRecord(capture(inputSlot))
        } returns ATProtoResponse(
            responseCode = 500,
            data = null,
        )

        val writer = PetrelDeviceRecordWriter(atProtoClient)
        val error = assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking {
                writer.delete(REPO_DID, RKEY)
            }
        }
        assertEquals(DeviceRecordFailure.REVOCATION_FAILED, error.failure)
        assertEquals(REPO_DID, inputSlot.captured.repo.toString())
        assertEquals(DEVICE_RECORD_COLLECTION, inputSlot.captured.collection.toString())
        assertEquals(RKEY, inputSlot.captured.rkey)
    }

    private companion object {
        const val REPO_DID = "did:plc:7nmnou7umkr46rp7u2hbd3nb"
        const val RKEY = "3testrecordkey"
    }
}
