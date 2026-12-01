package blue.catbird.petrel

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.petrel.jetstream.JetstreamClient
import blue.catbird.petrel.jetstream.JetstreamConfig
import blue.catbird.petrel.runtime.subscription.ReconnectPolicy
import blue.catbird.petrel.runtime.subscription.StreamOptions
import blue.catbird.petrel.runtime.subscription.WebSocketHandshakeException
import java.security.Security
import java.security.cert.CertificateException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Negative TLS on device: the default stream socket (platform SSLSocketFactory) must reject bad certificates, notably a
 * valid chain for the wrong hostname, under the app domain-config network security policy. badssl.com is the positive
 * control: TLS succeeds and the server answers the upgrade with a non-101 HTTP response.
 */
@RunWith(AndroidJUnit4::class)
class PetrelStreamTlsDeviceTest {
    private val tag = "PetrelStreamTls"

    private fun chain(t: Throwable): List<Throwable> =
        generateSequence(t) { it.cause?.takeIf { c -> c !== it } }.take(16).toList()

    private fun failureFor(host: String): Throwable = runBlocking {
        val config = JetstreamConfig(
            endpoint = "wss://$host/subscribe",
            stream = StreamOptions(reconnect = ReconnectPolicy(maxConsecutiveFailures = 0)),
        )
        try {
            withTimeout(45_000) { JetstreamClient(config).subscribe().events.first() }
            throw AssertionError("$host: stream unexpectedly delivered an event")
        } catch (e: AssertionError) {
            throw e
        } catch (e: Throwable) {
            Log.i(tag, "host=$host chain=" + chain(e).joinToString(" <- ") { it.javaClass.name + ": " + it.message })
            e
        }
    }

    private fun assertTlsRejected(host: String) {
        val c = chain(failureFor(host))
        assertTrue(
            "$host: no SSLException/CertificateException in chain: " + c.map { it.javaClass.name },
            c.any { it is SSLException || it is CertificateException },
        )
        assertTrue("$host: reached HTTP handshake", c.none { it is WebSocketHandshakeException })
    }

    @Test
    fun logPlatform() {
        val ctx = SSLContext.getDefault()
        Log.i(tag, "provider=" + ctx.provider.name + " protocol=" + ctx.protocol + " sdk=" + android.os.Build.VERSION.SDK_INT)
        Log.i(tag, "providers=" + Security.getProviders().joinToString { it.name })
        val s = ctx.socketFactory.createSocket() as SSLSocket
        Log.i(tag, "enabledProtocols=" + s.enabledProtocols.joinToString())
        s.close()
    }

    @Test fun wrongHostRejected() = assertTlsRejected("wrong.host.badssl.com")

    @Test fun expiredRejected() = assertTlsRejected("expired.badssl.com")

    @Test fun selfSignedRejected() = assertTlsRejected("self-signed.badssl.com")

    @Test fun untrustedRootRejected() = assertTlsRejected("untrusted-root.badssl.com")

    @Test
    fun positiveControlReachesHttpHandshake() {
        val c = chain(failureFor("badssl.com"))
        assertNotNull(c.firstOrNull { it is WebSocketHandshakeException })
        assertTrue(
            "TLS error on positive control: " + c.map { it.javaClass.name },
            c.none { it is SSLException || it is CertificateException },
        )
    }
}
