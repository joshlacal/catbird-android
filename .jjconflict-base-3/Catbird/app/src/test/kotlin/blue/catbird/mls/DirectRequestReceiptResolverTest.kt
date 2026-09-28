package blue.catbird.mls

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.*
import org.junit.Test

class DirectRequestReceiptResolverTest {
    @Test fun `authority resolution uses expected DID and byte bound`() = runTest {
        var requested: HttpUrl? = null
        var maximum = 0
        val bytes = """{"id":"did:web:chat.catbird.blue","verificationMethod":[]}""".encodeToByteArray()
        val resolver = DirectRequestReceiptResolver(object : DeviceRecordHttpTransport {
            override suspend fun get(url: HttpUrl, maxBytes: Int): ByteArray {
                requested = url; maximum = maxBytes; return bytes
            }
        })
        assertArrayEquals(bytes, resolver.document("did:web:chat.catbird.blue"))
        assertEquals("https://chat.catbird.blue/.well-known/did.json", requested.toString())
        assertEquals(1024 * 1024, maximum)
    }
    @Test fun `foreign owner document is rejected before crypto sees it`() = runTest {
        val resolver = DirectRequestReceiptResolver(object : DeviceRecordHttpTransport {
            override suspend fun get(url: HttpUrl, maxBytes: Int) = """{"id":"did:web:attacker.invalid"}""".encodeToByteArray()
        })
        assertTrue(runCatching { resolver.document("did:web:chat.catbird.blue") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun `foreign coordinator resolves its own authenticated DID document`() = runTest {
        var requested: HttpUrl? = null
        val did = "did:web:peer.example:chat"
        val bytes = """{"id":"$did","verificationMethod":[]}""".encodeToByteArray()
        val resolver = DirectRequestReceiptResolver(object : DeviceRecordHttpTransport {
            override suspend fun get(url: HttpUrl, maxBytes: Int): ByteArray {
                requested = url
                return bytes
            }
        })
        assertArrayEquals(bytes, resolver.document(did))
        assertEquals("https://peer.example/chat/did.json", requested.toString())
        assertTrue(runCatching { resolver.document("did:web:other.example") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { resolver.document("did:plc:abcdefghijklmnopqrstuvwx") }.exceptionOrNull() is IllegalArgumentException)
    }
}
