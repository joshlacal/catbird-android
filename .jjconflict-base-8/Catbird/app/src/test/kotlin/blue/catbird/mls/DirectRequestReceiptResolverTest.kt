package blue.catbird.mls

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.*
import org.junit.Test

class DirectRequestReceiptResolverTest {
    @Test fun `authority resolution uses fixed authenticated URL and byte bound`() = runTest {
        var requested: HttpUrl? = null
        var maximum = 0
        val bytes = """{"id":"did:web:chat.catbird.blue","verificationMethod":[]}""".encodeToByteArray()
        val resolver = DirectRequestReceiptResolver(object : DeviceRecordHttpTransport {
            override suspend fun get(url: HttpUrl, maxBytes: Int): ByteArray {
                requested = url; maximum = maxBytes; return bytes
            }
        })
        assertArrayEquals(bytes, resolver.document())
        assertEquals("https://chat.catbird.blue/.well-known/did.json", requested.toString())
        assertEquals(1024 * 1024, maximum)
    }
    @Test fun `foreign owner document is rejected before crypto sees it`() = runTest {
        val resolver = DirectRequestReceiptResolver(object : DeviceRecordHttpTransport {
            override suspend fun get(url: HttpUrl, maxBytes: Int) = """{"id":"did:web:attacker.invalid"}""".encodeToByteArray()
        })
        assertTrue(runCatching { resolver.document() }.exceptionOrNull() is IllegalArgumentException)
    }
}
