package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CanonicalSubscriptionSocketFactoryTest {
    @Test
    fun `production socket factory receives actual server binary frames over owned loopback`() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5_000
        val worker = Executors.newSingleThreadExecutor()
        val request = worker.submit<String> {
            server.accept().use { socket ->
                socket.soTimeout = 5_000
                val input = socket.getInputStream()
                val headerBytes = ByteArrayOutputStream()
                while (headerBytes.size() < 8_192) {
                    val value = input.read()
                    check(value >= 0) { "Client closed before WebSocket handshake" }
                    headerBytes.write(value)
                    if (headerBytes.toString(Charsets.US_ASCII).endsWith("\r\n\r\n")) break
                }
                val headers = headerBytes.toString(Charsets.US_ASCII)
                check(headers.endsWith("\r\n\r\n")) { "Oversized fixture handshake" }
                val key = headers.lineSequence().first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    .substringAfter(':').trim()
                val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII),
                ))
                val output = socket.getOutputStream()
                output.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.US_ASCII))
                for (name in listOf("event-envelope.cbor", "typing-event.cbor")) {
                    val payload = fixture(name)
                    check(payload.size in 126..65_535)
                    output.write(byteArrayOf(0x82.toByte(), 126, (payload.size ushr 8).toByte(), payload.size.toByte()))
                    output.write(payload)
                }
                output.flush()
                headers.substringBefore("\r\n")
            }
        }
        try {
            val endpoint = "ws://127.0.0.1:${server.localPort}/xrpc/blue.catbird.chat.subscribeEvents?ticket=synthetic-ticket&cursor=synthetic-previous-cursor"
            val messages = withTimeout(5_000) {
                DefaultSubscriptionSocketFactory().open(endpoint).take(2).toList()
            }
            assertEquals("synthetic-current-cursor", (messages[0] as BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope).value.cursor)
            assertTrue(messages[1] is BlueCatbirdChatDefsSubscriptionMessage.TypingEvent)
            assertEquals("GET /xrpc/blue.catbird.chat.subscribeEvents?ticket=synthetic-ticket&cursor=synthetic-previous-cursor HTTP/1.1", request.get(5, TimeUnit.SECONDS))
        } finally {
            server.close()
            request.cancel(true)
            worker.shutdownNow()
            check(worker.awaitTermination(5, TimeUnit.SECONDS)) { "Fixture server did not stop" }
        }
    }
}
