package blue.catbird.fixture

import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class RequestFixtureTransportTest {
    private val host = "gateway-test.request-fixture.catbird.blue"
    private val ca = HeldCertificate.Builder().certificateAuthority(1).commonName("Fixture CA").build()
    private fun configuration(port: Int, pem: String = ca.certificatePem(), targetHost: String = host): String = buildJsonObject {
        put("manifest", buildJsonObject {
            put("fixtureOnly", true)
            put("origin", "https://$targetHost")
            put("hosts", buildJsonObject {
                put(targetHost, "127.0.0.1:$port")
                put("chat.catbird.blue", "127.0.0.1:$port")
            })
        })
        put("caPem", pem)
        put("connectAddress", "127.0.0.1")
    }.toString()

    private fun server(certHost: String = host, authority: HeldCertificate = ca): MockWebServer {
        val cert = HeldCertificate.Builder().commonName(certHost).addSubjectAlternativeName(certHost).signedBy(authority).build()
        val server = MockWebServer()
        val certificates = HandshakeCertificates.Builder().heldCertificate(cert, authority.certificate).build()
        server.useHttps(certificates.sslSocketFactory(), false)
        server.start()
        return server
    }

    @Test fun trustedMappedHostPreservesLogicalHostAndRejectsRedirectFollowing() {
        server().use { server ->
            val client = FixtureTransportConfig.parse(configuration(server.port)).client()
            server.enqueue(MockResponse().setBody("fixture"))
            client.newCall(Request.Builder().url("https://$host/auth/session").build()).execute().use {
                assertEquals("fixture", it.body!!.string())
                assertEquals(host, it.request.url.host)
            }
            assertEquals("GET /auth/session HTTP/1.1", server.takeRequest().requestLine)
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.org/"))
            client.newCall(Request.Builder().url("https://$host/redirect").build()).execute().use { assertEquals(302, it.code) }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun wrongCaCannotAuthenticateFixture() {
        val other = HeldCertificate.Builder().certificateAuthority(1).commonName("Wrong CA").build()
        server(authority = other).use { server ->
            val client = FixtureTransportConfig.parse(configuration(server.port)).client()
            assertThrows(IOException::class.java) { client.newCall(Request.Builder().url("https://$host/").build()).execute().close() }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun trustedCaWithWrongHostnameStillFails() {
        server(certHost = "other.request-fixture.catbird.blue").use { server ->
            val client = FixtureTransportConfig.parse(configuration(server.port)).client()
            assertThrows(IOException::class.java) { client.newCall(Request.Builder().url("https://$host/").build()).execute().close() }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun unlistedHostAndCleartextAndNonLogicalPortFailBeforeNetwork() {
        val client = FixtureTransportConfig.parse(configuration(12345)).client()
        listOf("https://example.org/", "http://$host/", "https://$host:444/").forEach { url ->
            assertThrows(Exception::class.java) { client.newCall(Request.Builder().url(url).build()).execute().close() }
        }
    }

    @Test fun manifestCannotRouteToPublicNetworkOrArbitraryDomain() {
        assertThrows(IllegalArgumentException::class.java) { FixtureTransportConfig.parse(configuration(12345).replace("127.0.0.1:12345", "8.8.8.8:443")) }
        assertThrows(IllegalArgumentException::class.java) { FixtureTransportConfig.parse(configuration(12345, targetHost = "example.org")) }
        assertThrows(IllegalArgumentException::class.java) { FixtureTransportConfig.parse(configuration(12345).replace("\"fixtureOnly\":true", "\"fixtureOnly\":false")) }
    }

    @Test fun unknownHostsAndPublicApiFailDnsLookup() {
        val client = FixtureTransportConfig.parse(configuration(12345)).client()
        val dns = client.dns
        listOf("example.org", "public.api.bsky.app", "google.com", "other.request-fixture.catbird.blue").forEach { unlisted ->
            assertThrows(java.net.UnknownHostException::class.java) {
                dns.lookup(unlisted)
            }
        }
        assertEquals(1, dns.lookup(host).size)
        assertEquals(1, dns.lookup("chat.catbird.blue").size)
    }

    @Test fun releaseConfigExcludesFixtureTransport() {
        val releaseFile = java.io.File("src/release/kotlin/blue/catbird/fixture/RequestFixtureTransport.kt")
        assertTrue("Release source file must exist", releaseFile.exists())
        val text = releaseFile.readText()
        assertFalse("Release must not contain FixtureTransportConfig", text.contains("FixtureTransportConfig"))
        assertFalse("Release must not contain custom SSLContext", text.contains("SSLContext"))
        assertFalse("Release must not contain custom TrustManager", text.contains("TrustManager"))
        assertFalse("Release must not contain caPem", text.contains("caPem"))
        assertFalse("Release must not contain connectAddress", text.contains("connectAddress"))
        assertFalse("Release must not parse JSON manifests", text.contains("Json.parseToJsonElement"))
    }
}
