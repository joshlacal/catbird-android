package blue.catbird.di

import blue.catbird.network.RequestThrottle
import blue.catbird.petrel.client.configureGateway
import blue.catbird.petrel.network.NetworkService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.header
import io.ktor.client.utils.HttpResponseReceived
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Singleton

/**
 * Hilt module providing network-related dependencies
 *
 * This module is installed in the SingletonComponent, meaning all provided
 * dependencies will be singletons scoped to the application lifecycle.
 *
 * Provides:
 * - Ktor HttpClient configured for Android with logging and JSON serialization
 * - JSON serializer for kotlinx.serialization
 * - ATProtoClient for Bluesky API interactions (via Petrel)
 *
 * The HttpClient is configured with:
 * - Android engine optimized for mobile
 * - Response status diagnostics in debug builds
 * - Content negotiation for JSON serialization/deserialization
 * - Appropriate timeouts for mobile networks
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    const val GATEWAY_OAUTH_CALLBACK_URL = "https://catbird.blue/oauth/callback"

    /**
     * Provides JSON serializer for kotlinx.serialization
     *
     * Configuration:
     * - Ignores unknown keys for forward compatibility with API changes
     * - Pretty prints in debug builds for easier debugging
     * - Encodes defaults to reduce payload size
     * - Lenient mode for more forgiving parsing
     *
     * @return Configured JSON instance
     */
    @Provides
    @Singleton
    fun provideJson(): Json =
        Json {
            ignoreUnknownKeys = true // Don't fail on unknown fields from server
            isLenient = true // Be more forgiving with JSON parsing
            encodeDefaults = true // Include default values in serialization
            prettyPrint = false // Compact JSON for smaller payloads (set true for debugging)
            coerceInputValues = true // Try to coerce invalid values instead of failing
        }

    /**
     * Provides Ktor HttpClient configured for Android
     *
     * Configuration:
     * - Android engine for optimal mobile performance
     * - Method and response status diagnostics in debug builds
     * - Content negotiation for automatic JSON serialization
     * - Default timeouts appropriate for mobile networks
     * - User agent header identifying the app
     *
     * The client is thread-safe and can be shared across the application.
     *
     * @param json JSON serializer for request/response bodies
     * @return Configured HttpClient
     */
    @Provides
    @Singleton
    fun provideHttpClient(
        json: Json,
        sessionExpiryCoordinator: blue.catbird.data.auth.SessionExpiryCoordinator,
    ): HttpClient {
        return HttpClient(Android) {
            // Install content negotiation for JSON
            install(ContentNegotiation) {
                json(json)
            }

            // Install websocket support for MLS typing event stream
            install(WebSockets)

            // Bound concurrency with separate interactive/bulk pools and reactive 429 backoff
            install(RequestThrottle) {
                interactiveMaxConcurrent = 8
                bulkMaxConcurrent = 2
            }

            // Configure default request settings
            install(DefaultRequest) {
                // Add user agent header
                header("User-Agent", "Catbird/${blue.catbird.BuildConfig.VERSION_NAME} (Android)")
            }

            // Configure HTTP client settings
            engine {
                connectTimeout = 30_000 // 30 seconds
                socketTimeout = 30_000 // 30 seconds

                // Configure HTTP/2 and connection pooling
                proxy = null // Use system proxy settings
            }

            // Configure timeout plugin
            install(HttpTimeout) {
                requestTimeoutMillis = 60_000 // 60 seconds for entire request
                connectTimeoutMillis = 30_000 // 30 seconds to establish connection
                socketTimeoutMillis = 30_000 // 30 seconds for socket read/write
            }

            // Handle redirects automatically
            followRedirects = true

            // Expect success by default (throw on 4xx/5xx)
            expectSuccess = false // We'll handle errors manually for better control
        }.also { client ->
            client.monitor.subscribe(HttpResponseReceived) { response ->
                val statusCode = response.status.value
                if (blue.catbird.BuildConfig.DEBUG) {
                    // Query strings, headers and bodies can carry OAuth and private Spaces data.
                    Timber.tag("HTTP").d("%s %d", response.call.request.method.value, statusCode)
                }
                if (statusCode == 401) {
                    val requestHeaders = response.call.request.headers
                    val hasAuthHeader = requestHeaders.contains("Authorization")
                    sessionExpiryCoordinator.observeHttpStatus(
                        statusCode = statusCode,
                        hasAuthorizationHeader = hasAuthHeader,
                    )
                }
            }
        }
    }

    /**
     * Provides the Petrel Kotlin NetworkService configured for Catbird's
     * confidential gateway base URL.
     */
    @Provides
    @Singleton
    fun provideNetworkService(
        httpClient: HttpClient,
        json: Json,
    ): NetworkService {
        return NetworkService(
            baseUrl = blue.catbird.BuildConfig.CATBIRD_GATEWAY_URL,
            client = httpClient,
            json = json,
        )
    }

    /**
     * Provides the Petrel Kotlin ATProtoClient configured for Catbird's
     * confidential gateway surface, with a fully-installed
     * [blue.catbird.petrel.auth.gateway.ConfidentialGatewayStrategy] so auth flows,
     * session persistence, and 401 classification go through the same code
     * path iOS uses.
     */
    @Provides
    @Singleton
    fun provideATProtoClient(
        networkService: NetworkService,
        gatewayStore: blue.catbird.data.auth.AndroidGatewaySessionStore,
    ): blue.catbird.petrel.client.ATProtoClient {
        val client =
            blue.catbird.petrel.client
                .ATProtoClient(networkService)
        client.configureGateway(
            gatewayBaseUrl = blue.catbird.BuildConfig.CATBIRD_GATEWAY_URL,
            callbackUrl = GATEWAY_OAUTH_CALLBACK_URL,
            storage = gatewayStore,
            currentAccount = gatewayStore,
            httpClient = createGatewayAuthHttpClient(),
        )
        return client
    }

    /**
     * Single Android Keystore AES-256-GCM-backed store that implements both
     * [blue.catbird.petrel.auth.gateway.GatewaySessionStorage] and
     * [blue.catbird.petrel.auth.gateway.CurrentAccount]. Used to persist the gateway
     * session UUID per DID plus the current-account selection.
     */
    @Provides
    @Singleton
    fun provideGatewaySessionStore(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    ): blue.catbird.data.auth.AndroidGatewaySessionStore {
        return blue.catbird.data.auth
            .AndroidGatewaySessionStore(context)
    }

    @Provides
    @Singleton
    fun provideNetworkMonitor(networkMonitor: blue.catbird.network.NetworkMonitorImpl): blue.catbird.network.NetworkMonitor {
        return networkMonitor
    }

    @Provides
    @Singleton
    fun provideOutboxManager(outboxManager: blue.catbird.data.outbox.OutboxManagerImpl): blue.catbird.data.outbox.OutboxManager {
        return outboxManager
    }

    @Provides
    @Singleton
    fun provideOutboxRetryScheduler(
        scheduler: blue.catbird.data.outbox.WorkManagerOutboxRetryScheduler,
    ): blue.catbird.data.outbox.OutboxRetryScheduler {
        return scheduler
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): okhttp3.OkHttpClient {
        return okhttp3.OkHttpClient
            .Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    /**
     * Dedicated client for the gateway's auth endpoints (login/exchange/session/logout), owned (and closed)
     * by ConfidentialGatewayStrategy. Must use the Android engine: Petrel's
     * default Ktor CIO engine calls the platform trust manager without a
     * hostname, which Android rejects whenever network_security_config has
     * `domain-config` entries ("Domain specific configurations require that
     * hostname aware checkServerTrusted ... is used"). That broke session
     * validation and the OAuth code exchange (sign-in) on devices.
     * Deliberately no Logging plugin — these requests carry the session bearer.
     */
    private fun createGatewayAuthHttpClient(): HttpClient =
        HttpClient(Android) {
            engine {
                connectTimeout = 15_000
                socketTimeout = 15_000
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 30_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 15_000
            }
            install(DefaultRequest) {
                header("User-Agent", "Catbird/${blue.catbird.BuildConfig.VERSION_NAME} (Android)")
            }
            followRedirects = false
            expectSuccess = false
        }
}
