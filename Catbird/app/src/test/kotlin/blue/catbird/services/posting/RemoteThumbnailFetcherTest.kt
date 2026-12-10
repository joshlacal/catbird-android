package blue.catbird.services.posting

import blue.catbird.services.media.MediaSizeLimitExceededException
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

class RemoteThumbnailFetcherTest {
    private val pngBytes = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)
    private val publicIp: InetAddress = InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))

    /** Requests the interceptor did not short-circuit, i.e. ones that reached DNS. */
    private val reachedNetwork = mutableListOf<String>()

    private fun response(
        chain: Interceptor.Chain,
        code: Int = 200,
        contentType: String? = "image/png",
        body: ResponseBody = pngBytes.toResponseBody(),
        location: String? = null,
    ): Response {
        val builder =
            Response
                .Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("x")
                .body(body)
        contentType?.let { builder.header("Content-Type", it) }
        location?.let { builder.header("Location", it) }
        return builder.build()
    }

    private fun fetcher(
        dns: Map<String, List<InetAddress>> = emptyMap(),
        maxBytes: Long = RemoteThumbnailFetcher.MAX_THUMBNAIL_BYTES,
        handler: (Interceptor.Chain) -> Response?,
    ): RemoteThumbnailFetcher {
        val base =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    handler(chain) ?: run {
                        reachedNetwork += chain.request().url.host
                        chain.proceed(chain.request())
                    }
                }.dns(Dns { host -> dns[host] ?: listOf(publicIp) })
                .build()
        return RemoteThumbnailFetcher(base, maxBytes = maxBytes)
    }

    @Test
    fun `validate rejects non-https, ip literals, local names and odd ports`() {
        val denied =
            listOf(
                "http://cdn.example.com/a.png",
                "ftp://cdn.example.com/a.png",
                "https://127.0.0.1/a.png",
                "https://10.0.0.1/a.png",
                "https://192.168.1.1/a.png",
                "https://169.254.169.254/latest/meta-data/",
                "https://100.64.0.1/a.png",
                "https://[::1]/a.png",
                "https://[fc00::1]/a.png",
                "https://[::ffff:10.0.0.1]/a.png",
                "https://2130706433/a.png",
                "https://localhost/a.png",
                "https://printer.local/a.png",
                "https://svc.internal/a.png",
                "https://cdn.example.com:8443/a.png",
                " https://cdn.example.com/a.png",
                "",
            )
        for (url in denied) {
            assertFalse("must reject $url", RemoteThumbnailFetcher.isAcceptableUrl(url))
        }
        assertTrue(RemoteThumbnailFetcher.isAcceptableUrl("https://cdn.example.com/a.png"))
        assertFalse(RemoteThumbnailFetcher.isAcceptableUrl(null))
    }

    @Test
    fun `public hostname resolving to a private address is refused before connecting`() {
        val privateAnswers =
            listOf(
                InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
                InetAddress.getByAddress(byteArrayOf(10, 1, 2, 3)),
                InetAddress.getByAddress(byteArrayOf(172.toByte(), 16, 0, 1)),
                InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1)),
                InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte())),
                InetAddress.getByAddress(byteArrayOf(100, 64, 0, 1)),
                InetAddress.getByName("::1"),
                InetAddress.getByName("fc00::1"),
                InetAddress.getByName("fe80::1"),
                Inet6Address.getByAddress(
                    null,
                    ByteArray(16).also {
                        it[10] = -1
                        it[11] = -1
                        it[12] = 10
                        it[15] = 1
                    },
                    -1,
                ),
            )
        for (addr in privateAnswers) {
            val f = fetcher(dns = mapOf("rebind.example.com" to listOf(addr))) { null }
            try {
                f.fetch("https://rebind.example.com/a.png")
                fail("must refuse DNS answer $addr")
            } catch (expected: UnknownHostException) {
                // PublicIpOnlyDns refused the private answer
            }
        }
    }

    @Test
    fun `redirect to an ip literal, http, or privately resolving host is refused`() {
        val targets =
            listOf(
                "https://169.254.169.254/latest/meta-data/",
                "http://cdn2.example.com/a.png",
                "https://internal.example.com/a.png",
            )
        for (target in targets) {
            reachedNetwork.clear()
            val f =
                fetcher(
                    dns = mapOf("internal.example.com" to listOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5)))),
                ) { chain ->
                    if (chain.request().url.host == "cdn.example.com") {
                        response(chain, code = 302, contentType = null, body = ByteArray(0).toResponseBody(), location = target)
                    } else {
                        null
                    }
                }
            try {
                f.fetch("https://cdn.example.com/a.png")
                fail("redirect to $target must be refused")
            } catch (expected: IOException) {
                // RemoteThumbnailRejectedException (URL check) or UnknownHostException (DNS check)
            }
            if (!target.contains("internal")) {
                assertTrue("no request may be issued to $target", reachedNetwork.isEmpty())
            }
        }
    }

    @Test
    fun `public redirect is followed and redirect chains are capped`() {
        val ok =
            fetcher { chain ->
                when (chain.request().url.host) {
                    "cdn.example.com" ->
                        response(
                            chain,
                            code = 301,
                            contentType = null,
                            body = ByteArray(0).toResponseBody(),
                            location = "https://img.example.net/b.png",
                        )
                    "img.example.net" -> response(chain)
                    else -> error("unexpected host")
                }
            }
        assertArrayEquals(pngBytes, ok.fetch("https://cdn.example.com/a.png"))

        var hops = 0
        val loop =
            fetcher { chain ->
                hops++
                response(
                    chain,
                    code = 302,
                    contentType = null,
                    body = ByteArray(0).toResponseBody(),
                    location = "https://cdn.example.com/$hops.png",
                )
            }
        try {
            loop.fetch("https://cdn.example.com/0.png")
            fail("redirect loop must stop")
        } catch (expected: RemoteThumbnailRejectedException) {
            assertEquals(RemoteThumbnailFetcher.MAX_REDIRECTS + 1, hops)
        }
    }

    @Test
    fun `oversize responses abort with or without content-length`() {
        val big = ByteArray(4096) { 1 }
        val declared = fetcher(maxBytes = 1024) { chain -> response(chain, body = big.toResponseBody()) }
        try {
            declared.fetch("https://cdn.example.com/a.png")
            fail("declared oversize must abort")
        } catch (expected: RemoteThumbnailRejectedException) {
        }

        val chunked =
            object : ResponseBody() {
                override fun contentType(): MediaType = "image/png".toMediaType()

                override fun contentLength(): Long = -1L

                override fun source(): BufferedSource = Buffer().write(big)
            }
        val streamed = fetcher(maxBytes = 1024) { chain -> response(chain, body = chunked) }
        try {
            streamed.fetch("https://cdn.example.com/a.png")
            fail("streamed oversize must abort")
        } catch (expected: MediaSizeLimitExceededException) {
        }
    }

    @Test
    fun `non-image content types and error statuses are rejected`() {
        for (type in listOf("text/html", "application/json", null)) {
            val f = fetcher { chain -> response(chain, contentType = type) }
            try {
                f.fetch("https://cdn.example.com/a.png")
                fail("content type $type must be rejected")
            } catch (expected: RemoteThumbnailRejectedException) {
            }
        }
        val notFound = fetcher { chain -> response(chain, code = 404) }
        try {
            notFound.fetch("https://cdn.example.com/a.png")
            fail("404 must be rejected")
        } catch (expected: RemoteThumbnailRejectedException) {
        }
        val ok = fetcher { chain -> response(chain, contentType = "image/jpeg; charset=binary") }
        assertArrayEquals(pngBytes, ok.fetch("https://cdn.example.com/a.png"))
    }
}
