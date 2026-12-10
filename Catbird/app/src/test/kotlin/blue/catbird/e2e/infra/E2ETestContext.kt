package blue.catbird.e2e.infra

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.dao.*
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.db.dao.*
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.outbox.OutboxManagerImpl
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.network.NetworkMonitor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.posting.PostingService
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.Json
import javax.crypto.spec.SecretKeySpec

/**
 * Shared E2E test harness for deterministic, opaque-box testing across all Tiers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class E2ETestContext(
    val testDispatcher: TestDispatcher = StandardTestDispatcher(),
) {
    val testScope = TestScope(testDispatcher)
    val context: Context = ApplicationProvider.getApplicationContext()

    // In-memory Room AppDatabase
    val appDatabase: AppDatabase = AppDatabase.buildInMemoryDatabase(context)
    val outboxDao: OutboxDao = appDatabase.outboxDao()
    val cachedPostDao: CachedPostDao = appDatabase.cachedPostDao()
    val feedCursorDao: FeedCursorDao = appDatabase.feedCursorDao()
    val preferencesCacheDao: PreferencesCacheDao = appDatabase.preferencesCacheDao()
    val labelerDefsCacheDao: LabelerDefsCacheDao = appDatabase.labelerDefsCacheDao()
    val searchHistoryDao: SearchHistoryDao = appDatabase.searchHistoryDao()
    val blueskyConversationDao: BlueskyConversationDao = appDatabase.blueskyConversationDao()

    // Controllable Network Monitor
    val networkMonitor = FakeNetworkMonitor(initialOnline = true)

    // Auth & Session state
    val currentDidFlow = MutableStateFlow<String?>("did:plc:alice")
    val accountManager: AccountManager =
        mockk(relaxed = true) {
            every { currentDid } returns currentDidFlow
        }

    val sessionManager: SessionManager =
        mockk(relaxed = true) {
            every { getSession() } answers {
                val did = currentDidFlow.value ?: "did:plc:alice"
                SessionData(
                    did = did,
                    accessToken = "test_access_token_$did",
                    refreshToken = "test_refresh_token_$did",
                    gatewaySessionId = "gw_$did",
                    email = "$did@example.com",
                    handle = if (did.contains("alice")) "alice.bsky.social" else "bob.bsky.social",
                )
            }
        }

    // Tenant-isolated storage & keystore bridges for clean-slate MLS + AppDatabase
    val databaseProvider = DatabaseProvider(context)
    val keyStoreBridge: AndroidKeyStoreBridge =
        AndroidKeyStoreBridge.inMemoryForTesting(
            wrappingKey = SecretKeySpec(ByteArray(32) { (it + 7).toByte() }, "AES"),
        )

    fun activeTenantDidHash(): String = MlsSdkManager.accountDidHashHex(currentDidFlow.value ?: "anonymous")

    // Service Mocks
    val postingService: PostingService = mockk(relaxed = true)
    val postInteractionService: PostInteractionService = mockk(relaxed = true)
    val mlsMessageProcessor: MLSMessageProcessor = mockk(relaxed = true)
    val blueskyConversationRepository: BlueskyConversationRepository = mockk(relaxed = true)
    val mlsClient: MLSClient = mockk(relaxed = true)
    val atProtoClient: ATProtoClient = mockk(relaxed = true)

    val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
        }

    val appScope = CoroutineScope(SupervisorJob() + testDispatcher)

    // Outbox Manager
    val outboxManager: OutboxManager =
        OutboxManagerImpl(
            outboxDao = outboxDao,
            networkMonitor = networkMonitor,
            sessionManager = sessionManager,
            postingService = { postingService },
            postInteractionService = { postInteractionService },
            mlsMessageProcessor = { mlsMessageProcessor },
            blueskyRepository = { blueskyConversationRepository },
            json = json,
            ioDispatcher = testDispatcher,
            applicationScope = appScope,
        )

    fun switchAccount(newDid: String?) {
        currentDidFlow.value = newDid
    }

    /**
     * Waits out the drain [OutboxManagerImpl] starts from its network observer as soon as it is
     * built (the fake monitor starts online). That drain holds the drain mutex while it reads
     * Room on Room's own executor threads, so on a slow machine it can read rows a test inserts
     * afterwards and send them itself, and the test's own drainQueue then reports 0 succeeded.
     * runCurrent lets the observer take the mutex; the drain below queues behind it, so on
     * return the startup drain is over. Call it first in any test that inserts rows and then
     * asserts on its own drainQueue result.
     */
    suspend fun awaitStartupOutboxDrain() {
        testDispatcher.scheduler.runCurrent()
        outboxManager.drainQueue(currentDidFlow.value)
    }

    fun tearDown() {
        appScope.cancel()
        appDatabase.close()
        io.mockk.clearAllMocks()
    }

    class FakeNetworkMonitor(
        initialOnline: Boolean = true,
    ) : NetworkMonitor {
        private val _isOnline = MutableStateFlow(initialOnline)
        override val isOnline: Flow<Boolean> = _isOnline.asStateFlow()
        private var onlineState: Boolean = initialOnline

        fun setOnline(online: Boolean) {
            onlineState = online
            _isOnline.value = online
        }

        override fun isCurrentlyOnline(): Boolean = onlineState
    }
}
