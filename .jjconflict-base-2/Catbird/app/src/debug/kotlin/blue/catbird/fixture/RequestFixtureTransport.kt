package blue.catbird.fixture

import android.content.Context
import blue.catbird.BuildConfig
import blue.catbird.mls.DeviceRecordHttpTransport
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Compiled only into debug. No OS trust changes, public DNS, redirects, or public fallback. */
object RequestFixtureTransport {
    fun onApplicationCreate(context: Context) {
        if (!BuildConfig.REQUEST_FIXTURE_ENABLED) return
        check(BuildConfig.APPLICATION_ID == "blue.catbird.requestst10") {
            "Request fixture is restricted to blue.catbird.requestst10"
        }
        val file = File(context.filesDir, "request-fixture/transport.json")
        check(file.isFile && file.length() in 1..1_048_576) {
            "Explicit request fixture manifest configuration is required"
        }
        FixtureTransportConfig.parse(file.readText())
        val sessionsFile = File(context.filesDir, "request-fixture/sessions.json")
        check(sessionsFile.isFile && sessionsFile.length() in 1..1_048_576) {
            "Explicit request fixture sessions configuration is required"
        }
        kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            val store = blue.catbird.data.auth.AndroidGatewaySessionStore(context)
            val accounts = Json.parseToJsonElement(sessionsFile.readText()).jsonObject.getValue("accounts").jsonArray.map { it.jsonObject }
            var primaryDid: String? = null
            for (acc in accounts) {
                val did = acc.getValue("did").jsonPrimitive.content
                val session = acc.getValue("session").jsonPrimitive.content
                val label = acc["label"]?.jsonPrimitive?.content
                store.saveSession(did, session)
                if (label == "alice" || primaryDid == null) {
                    primaryDid = did
                }
            }
            if (primaryDid != null && store.getCurrentDid() == null) {
                store.setCurrentDid(primaryDid)
            }
        }
    }

    private fun load(context: Context): FixtureTransportConfig? {
        if (!BuildConfig.REQUEST_FIXTURE_ENABLED) return null
        check(BuildConfig.APPLICATION_ID == "blue.catbird.requestst10")
        val file = File(context.filesDir, "request-fixture/transport.json")
        check(file.isFile && file.length() in 1..1_048_576) { "Explicit request fixture configuration is required" }
        return FixtureTransportConfig.parse(file.readText())
    }

    fun origin(context: Context, fallback: String): String = load(context)?.origin ?: fallback
    fun okHttpClient(context: Context): OkHttpClient? = load(context)?.client()
    fun httpClient(context: Context): HttpClient? = load(context)?.let { config ->
        HttpClient(OkHttp) {
            engine { preconfigured = config.client() }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; encodeDefaults = true }) }
            install(WebSockets)
            install(HttpTimeout) { requestTimeoutMillis = 60_000 }
            followRedirects = false
            expectSuccess = false
        }
    }

    fun deviceRecords(context: Context, fallback: DeviceRecordHttpTransport): DeviceRecordHttpTransport {
        val client = okHttpClient(context) ?: return fallback
        return object : DeviceRecordHttpTransport {
            override suspend fun get(url: okhttp3.HttpUrl, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
                require(maxBytes in 1..8_388_608)
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    check(response.isSuccessful) { "Fixture document HTTP ${response.code}" }
                    val body = requireNotNull(response.body)
                    check(body.contentLength() <= maxBytes || body.contentLength() == -1L)
                    val bytes = body.byteStream().use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        var total = 0
                        var r: Int
                        while (stream.read(buf).also { r = it } != -1) {
                            out.write(buf, 0, r)
                            total += r
                            if (total > maxBytes) break
                        }
                        out.toByteArray()
                    }
                    check(bytes.size <= maxBytes) { "Fixture document exceeds bound" }
                    bytes
                }
            }
        }
    }
}

internal data class FixtureTransportConfig(val origin: String, val ports: Map<String, Int>, val caPem: String, val connectAddress: String) {
    companion object {
        fun parse(text: String): FixtureTransportConfig {
            val root = Json.parseToJsonElement(text).jsonObject
            val manifest = root.getValue("manifest").jsonObject
            require(manifest.getValue("fixtureOnly").jsonPrimitive.boolean)
            val url = manifest.getValue("origin").jsonPrimitive.content.toHttpUrl()
            require(url.scheme == "https" && url.port == 443 && url.encodedPath == "/" && url.query == null && url.fragment == null && url.username.isEmpty() && url.password.isEmpty())
            require(url.host.endsWith(".request-fixture.catbird.blue"))
            val ports = manifest.getValue("hosts").jsonObject.entries
                .filter { (host, _) -> host.endsWith(".request-fixture.catbird.blue") || host == "chat.catbird.blue" }
                .associate { (host, value) ->
                    require(host == host.lowercase())
                    require(host.toHttpUrlHost() == host)
                    val target = value.jsonPrimitive.content
                    require(target.matches(Regex("127\\.0\\.0\\.1:[0-9]{1,5}")))
                    host to target.substringAfter(':').toInt().also { require(it in 1..65535) }
                }
            require(ports.containsKey(url.host) && ports.containsKey("chat.catbird.blue") && ports.size in 2..32)
            val connect = root.getValue("connectAddress").jsonPrimitive.content
            require(connect in setOf("10.0.2.2", "127.0.0.1"))
            return FixtureTransportConfig(url.toString().removeSuffix("/"), ports, root.getValue("caPem").jsonPrimitive.content, connect)
        }
        private fun String.toHttpUrlHost() = "https://$this/".toHttpUrl().host
    }

    fun client(): OkHttpClient {
        val certificates = CertificateFactory.getInstance("X.509").generateCertificates(caPem.byteInputStream())
        require(certificates.size == 1) { "Exactly one fixture CA required" }
        val ca = certificates.single() as X509Certificate
        require(ca.basicConstraints >= 0)
        try {
            ca.checkValidity()
        } catch (_: java.security.cert.CertificateNotYetValidException) {
            ca.checkValidity(java.util.Date(System.currentTimeMillis() + 15_000L))
        }
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("fixture", ca) }
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val trust = managers.trustManagers.filterIsInstance<X509TrustManager>().single()
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trust)
            // Default OkHttp hostname verification remains enabled.
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (!ports.containsKey(hostname)) throw UnknownHostException("Host outside request fixture: $hostname")
                    return listOf(InetAddress.getByAddress(connectAddress.split('.').map { it.toInt().toByte() }.toByteArray()))
                }
            })
            .proxy(java.net.Proxy.NO_PROXY)
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                val url = request.url
                check(url.scheme == "https" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()) { "Fixture requires original HTTPS origin" }
                val port = ports[url.host] ?: throw UnknownHostException("Host outside request fixture: ${url.host}")
                chain.proceed(request.newBuilder().url(url.newBuilder().port(port).build()).build())
            }.build()
    }
}
