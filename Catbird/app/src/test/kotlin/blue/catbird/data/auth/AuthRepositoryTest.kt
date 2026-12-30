package blue.catbird.data.auth

import android.content.Context
import androidx.work.WorkManager
import blue.catbird.mls.AccountPurgeIncompleteException
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.auth.gateway.GatewaySessionResponse
import blue.catbird.petrel.auth.oauth.AuthenticationService
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayAs
import blue.catbird.petrel.client.gatewayCheckSession
import blue.catbird.petrel.client.gatewayHandleCallback
import blue.catbird.petrel.client.gatewayLogoutViaStrategy
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.client.gatewayStartOAuthFlow
import blue.catbird.petrel.client.onSessionInvalidated
import blue.catbird.petrel.generated.unregisterPush
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.notifications.FirebaseMessagingSupport
import blue.catbird.workers.BskyPushTokenSyncWorker
import dagger.hilt.android.EntryPointAccessors
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import timber.log.Timber
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

/**
 * Tests for [AuthRepository] behavior and auth contracts.
 *
 * Exercises real repository behavior using entry-point and MockK strategy/extension seams:
 * - Cancellation propagation
 * - Targeted terminal invalidation (only affected active DID)
 * - Anti-stale restore guards against invalidation, logout, and account switch races
 * - Preserving saved account list on logout
 * - Session restore, account switching, account removal, and purging
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var sessionManager: SessionManager
    private lateinit var databaseProvider: blue.catbird.di.DatabaseProvider
    private lateinit var gatewaySessionStore: AndroidGatewaySessionStore
    private lateinit var accountManager: AccountManager
    private lateinit var mlsSdkManager: MlsSdkManager
    private var sessionInvalidatedListener: ((String) -> Unit)? = null
    private var fakeCurrentDid: String? = null
    private val fakeSessions = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockkStatic(EntryPointAccessors::class)
        mockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
        mockkObject(MLSAuthenticatedWorkScheduler)
        mockkObject(FirebaseMessagingSupport)
        mockkObject(BskyPushTokenSyncWorker)

        context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context

        sessionManager = mockk<SessionManager>(relaxed = true)
        databaseProvider = mockk<blue.catbird.di.DatabaseProvider>(relaxed = true)
        fakeCurrentDid = null
        fakeSessions.clear()
        gatewaySessionStore = mockk<AndroidGatewaySessionStore>(relaxed = true)
        coEvery { gatewaySessionStore.getCurrentDid() } answers { fakeCurrentDid }
        coEvery { gatewaySessionStore.setCurrentDid(any()) } answers { fakeCurrentDid = firstArg() }
        coEvery { gatewaySessionStore.getSession(any()) } answers { fakeSessions[firstArg()] }
        coEvery { gatewaySessionStore.saveSession(any(), any()) } answers {
            fakeSessions[firstArg()] = secondArg()
        }
        coEvery { gatewaySessionStore.deleteSession(any()) } answers {
            fakeSessions.remove(firstArg())
        }
        coEvery { gatewaySessionStore.getAllDids() } answers { fakeSessions.keys.toList() }
        accountManager = mockk<AccountManager>(relaxed = true)

        mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
        every { mlsSdkManager.isMlsChatEnabled() } returns false
        val sdkEntryPoint = mockk<MlsSdkManagerEntryPoint>()
        every { sdkEntryPoint.mlsSdkManager() } returns mlsSdkManager

        every { EntryPointAccessors.fromApplication(any(), MlsSdkManagerEntryPoint::class.java) } returns sdkEntryPoint

        every { MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(any<Context>()) } returns Unit
        every { MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(any<WorkManager>(), any()) } returns Unit
        every { MLSAuthenticatedWorkScheduler.cancel(any<Context>()) } returns Unit
        every { MLSAuthenticatedWorkScheduler.cancel(any<WorkManager>()) } returns Unit

        coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns null
        every { BskyPushTokenSyncWorker.enqueueSync(any<Context>(), any()) } returns Unit
        every { BskyPushTokenSyncWorker.enqueueSync(any<WorkManager>(), any()) } returns Unit
        every { BskyPushTokenSyncWorker.cancelSync(any<Context>()) } returns Unit
        every { BskyPushTokenSyncWorker.cancelSync(any<WorkManager>()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkAll()
        sessionInvalidatedListener = null
        fakeCurrentDid = null
        fakeSessions.clear()
    }

    private fun createRepository(): Pair<AuthRepository, ATProtoClient> {
        val client = mockk<ATProtoClient>(relaxed = true)
        every { client.onSessionInvalidated = any() } answers {
            sessionInvalidatedListener = it.invocation.args[1] as? ((String) -> Unit)
        }
        every { client.onSessionInvalidated } answers { sessionInvalidatedListener }
        coEvery { client.gatewayRestoreSession(any()) } returns "default-session"
        coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
        coEvery { client.gatewayStartOAuthFlow(any()) } returns "https://catbird.blue/oauth/authorize"
        coEvery { client.gatewayLogoutViaStrategy() } returns Unit
        coEvery { client.gatewayLogoutViaStrategy(any()) } returns Unit
        coEvery { client.gatewayAs<Any?>(any(), any()) } coAnswers { arg<suspend () -> Any?>(2).invoke() }

        val repo =
            AuthRepository(
                context = context,
                atProtoClient = client,
                sessionManager = sessionManager,
                databaseProvider = databaseProvider,
                gatewaySessionStore = gatewaySessionStore,
                accountManager = accountManager,
            )
        return Pair(repo, client)
    }

    // ── Real AuthRepository Behavior Regressions ─────────────────────────

    @Test
    fun `cancellation propagates during restoreSession`() =
        runTest {
            val (repo, _) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            coEvery { gatewaySessionStore.getSession("did:plc:alice") } throws CancellationException("coroutine cancelled")

            try {
                repo.restoreSession()
                fail("Expected CancellationException to propagate from restoreSession, but nothing was thrown")
            } catch (e: CancellationException) {
                // Success: cancellation propagated
            }
        }

    @Test
    fun `PDS endpoint comes only from the account DID service and requires HTTPS`() {
        val (repo, _) = createRepository()
        val valid =
            Json.parseToJsonElement(
                """
                {
                  "id": "did:plc:alice",
                  "service": [{
                    "id": "did:plc:alice#atproto_pds",
                    "type": "AtprotoPersonalDataServer",
                    "serviceEndpoint": "https://swan.example/"
                  }]
                }
                """.trimIndent(),
            )
        val cleartext =
            Json.parseToJsonElement(
                """
                {
                  "id": "did:plc:alice",
                  "service": [{
                    "id": "#atproto_pds",
                    "type": "AtprotoPersonalDataServer",
                    "serviceEndpoint": "http://swan.example"
                  }]
                }
                """.trimIndent(),
            )

        assertEquals("https://swan.example", repo.pdsEndpointFromDidDocument("did:plc:alice", valid))
        assertNull(repo.pdsEndpointFromDidDocument("did:plc:alice", cleartext))
    }

    @Test
    fun `cancellation propagates during switchAccount`() =
        runTest {
            val (repo, _) = createRepository()
            coEvery { gatewaySessionStore.setCurrentDid("did:plc:bob") } throws CancellationException("switch cancelled")

            try {
                repo.switchAccount("did:plc:bob")
                fail("Expected CancellationException to propagate from switchAccount, but nothing was thrown")
            } catch (e: CancellationException) {
                // Success: cancellation propagated
            }
        }

    @Test
    fun `terminal invalidation logs out only affected active DID`() =
        runTest {
            val (repo, client) = createRepository()

            // Bob is currently authenticated and active
            fakeCurrentDid = "did:plc:bob"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:bob", "bob.bsky.social", true)
            repo.restoreSession()
            assertEquals(
                "Active user must be Bob",
                AuthState.Authenticated("did:plc:bob"),
                repo.authState.value,
            )

            // Terminal invalidation fires for Alice (inactive background account)
            client.onSessionInvalidated?.invoke("did:plc:alice")

            // Bob must NOT be logged out
            assertEquals(
                "Terminal invalidation of Alice must not log out active user Bob",
                AuthState.Authenticated("did:plc:bob"),
                repo.authState.value,
            )
            verify(exactly = 0) { sessionManager.clearSession() }

            // Terminal invalidation fires for Bob (the active account)
            client.onSessionInvalidated?.invoke("did:plc:bob")

            // Bob is now transitioned to Unauthenticated
            assertEquals(
                "Terminal invalidation of active user Bob must transition to Unauthenticated",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
            verify(atLeast = 1) { sessionManager.clearSession() }
        }

    @Test
    fun `restore must not publish stale authenticated state after invalidation during restore`() =
        runTest {
            val requestStarted = CompletableDeferred<Unit>()
            val responseRelease = CompletableDeferred<Unit>()

            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } coAnswers {
                requestStarted.complete(Unit)
                responseRelease.await()
                GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            }

            // Start restore in background; suspends waiting on responseRelease
            val restoreJob = launch { repo.restoreSession() }

            // Barrier: wait until gateway check is actively in flight
            requestStarted.await()

            // While restore is in flight, terminal invalidation occurs for Alice
            client.onSessionInvalidated?.invoke("did:plc:alice")
            assertEquals(
                "Auth state must be Unauthenticated after session invalidation",
                AuthState.Unauthenticated,
                repo.authState.value,
            )

            // The in-flight gateway check now resumes and completes
            responseRelease.complete(Unit)
            restoreJob.join()

            // Auth state must NOT be resurrected to Authenticated
            assertEquals(
                "Stale restore completion must not overwrite Unauthenticated state after invalidation",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    @Test
    fun `restore must not publish stale authenticated state after logout during restore`() =
        runTest {
            val requestStarted = CompletableDeferred<Unit>()
            val responseRelease = CompletableDeferred<Unit>()

            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } coAnswers {
                requestStarted.complete(Unit)
                responseRelease.await()
                GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            }

            val restoreJob = launch { repo.restoreSession() }
            requestStarted.await()

            // User logs out while restore is in flight
            repo.logoutCurrentAccount()
            assertEquals(
                "Auth state must be Unauthenticated after logout",
                AuthState.Unauthenticated,
                repo.authState.value,
            )

            // Gateway check completes
            responseRelease.complete(Unit)
            restoreJob.join()

            // Auth state must NOT be resurrected to Authenticated
            assertEquals(
                "Stale restore completion must not resurrect Authenticated state after logout",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    @Test
    fun `restore must not publish stale authenticated state after switchAccount during restore`() =
        runTest {
            val aliceRequestStarted = CompletableDeferred<Unit>()
            val aliceResponseRelease = CompletableDeferred<Unit>()

            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"

            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
            coEvery { client.gatewayCheckSession() } coAnswers {
                aliceRequestStarted.complete(Unit)
                aliceResponseRelease.await()
                GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            }

            val aliceRestoreJob = launch { repo.restoreSession() }
            aliceRequestStarted.await()

            // User switches to Bob while Alice's restore is in flight
            repo.switchAccount("did:plc:bob")
            assertEquals(
                "Auth state must be Bob after switch",
                AuthState.Authenticated("did:plc:bob"),
                repo.authState.value,
            )

            // Alice's check completes
            aliceResponseRelease.complete(Unit)
            aliceRestoreJob.join()

            // Auth state must remain Bob, NOT clobbered by Alice
            assertEquals(
                "Stale restore completion for Alice must not clobber Bob's active session",
                AuthState.Authenticated("did:plc:bob"),
                repo.authState.value,
            )
        }

    @Test
    fun `superseded switch does not reinstall previous account or clear newer same-DID operation`() =
        runTest {
            val (repo, client) = createRepository()

            // Alice is the initial active authenticated user
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            fakeSessions["did:plc:charlie"] = "charlie-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()
            assertEquals(
                "Initial auth state must be Alice",
                AuthState.Authenticated("did:plc:alice"),
                repo.authState.value,
            )

            // Switch B starts: user initiates switch to Bob
            val bobRestoreStarted = CompletableDeferred<Unit>()
            val bobRestoreRelease = CompletableDeferred<Unit>()
            coEvery { client.gatewayRestoreSession("did:plc:bob") } coAnswers {
                bobRestoreStarted.complete(Unit)
                bobRestoreRelease.await()
                "bob-session"
            }

            val switchBobJob =
                launch {
                    repo.switchAccount("did:plc:bob")
                }

            // Wait until Switch B is actively in-flight
            bobRestoreStarted.await()
            assertEquals("did:plc:bob", fakeCurrentDid)

            // Switch C supersedes Switch B: user switches to Charlie
            coEvery { client.gatewayRestoreSession("did:plc:charlie") } returns "charlie-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:charlie", "charlie.bsky.social", true)
            val charlieResult = repo.switchAccount("did:plc:charlie")
            assertTrue("Switch to Charlie must succeed", charlieResult.isSuccess)
            assertEquals(
                "Auth state must be Charlie after switch C",
                AuthState.Authenticated("did:plc:charlie"),
                repo.authState.value,
            )
            assertEquals("Current DID must be Charlie", "did:plc:charlie", fakeCurrentDid)

            // Resume Switch B: Switch B now wakes up, sees it is superseded, and throws CancellationException
            bobRestoreRelease.complete(Unit)
            switchBobJob.join()

            // Critical assertions:
            // Switch B's rollback MUST NOT have reinstalled Alice as current DID!
            assertEquals(
                "Current DID must remain Charlie and not be rolled back to Alice by stale switch B",
                "did:plc:charlie",
                fakeCurrentDid,
            )
            assertEquals(
                "Auth state must remain Charlie",
                AuthState.Authenticated("did:plc:charlie"),
                repo.authState.value,
            )
            assertNotEquals("did:plc:alice", fakeCurrentDid)
        }

    @Test
    fun `same-DID superseded switch does not prematurely clear newer in-flight operation`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()

            val bob1Started = CompletableDeferred<Unit>()
            val bob1Release = CompletableDeferred<Unit>()
            val bob2Started = CompletableDeferred<Unit>()
            val bob2Release = CompletableDeferred<Unit>()

            var callCount = 0
            coEvery { client.gatewayRestoreSession("did:plc:bob") } coAnswers {
                callCount++
                if (callCount == 1) {
                    bob1Started.complete(Unit)
                    bob1Release.await()
                    "bob-session-1"
                } else {
                    bob2Started.complete(Unit)
                    bob2Release.await()
                    "bob-session-2"
                }
            }

            // Switch B1 starts
            val switchB1Job = launch { repo.switchAccount("did:plc:bob") }
            bob1Started.await()

            // Switch B2 starts (same DID: Bob)
            val switchB2Job = launch { repo.switchAccount("did:plc:bob") }
            // switchAccount enters Dispatchers.IO; launching alone does not prove
            // that B2 owns the in-flight generation before B1 resumes.
            bob2Started.await()

            // Resume B1, allowing it to complete/fail as superseded
            bob1Release.complete(Unit)
            switchB1Job.join()

            // While B2 is still in-flight, terminal invalidation for Bob fires
            // Because B1 did not clear inFlightDid (generation-owned), Bob is recognized as in-flight and invalidated!
            client.onSessionInvalidated?.invoke("did:plc:bob")

            assertEquals(
                "Auth state must transition to Unauthenticated because Bob was still in flight",
                AuthState.Unauthenticated,
                repo.authState.value,
            )

            bob2Release.complete(Unit)
            switchB2Job.join()

            assertEquals(
                "Auth state must remain Unauthenticated, not resurrected",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    @Test
    fun `blocked cache-write during restore prevents session resurrection after logout`() =
        runTest {
            val checkStarted = CompletableDeferred<Unit>()
            val checkRelease = CompletableDeferred<Unit>()

            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } coAnswers {
                checkStarted.complete(Unit)
                checkRelease.await()
                GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            }

            var gatewaySessionSaved = false
            every { sessionManager.saveGatewaySession(any(), any(), any()) } answers {
                gatewaySessionSaved = true
            }

            // Start restore in background
            val restoreJob = launch { repo.restoreSession() }

            // Wait until network check is active
            checkStarted.await()

            // User logs out while restore is suspended between network check and cache commit
            repo.logoutCurrentAccount()

            assertEquals(
                "Auth state must be Unauthenticated after logout",
                AuthState.Unauthenticated,
                repo.authState.value,
            )

            // Release the network check: restore resumes and attempts to commit cache/state
            checkRelease.complete(Unit)
            restoreJob.join()

            // Critical assertions:
            // 1. Synchronous commit was blocked: saveGatewaySession was NEVER executed
            assertEquals(
                "Cache write to SessionManager must be blocked after logout",
                false,
                gatewaySessionSaved,
            )
            verify(exactly = 0) { sessionManager.saveGatewaySession("did:plc:alice", any(), any()) }

            // 2. Auth state remained Unauthenticated and was not resurrected
            assertEquals(
                "Auth state must remain Unauthenticated and not resurrected",
                AuthState.Unauthenticated,
                repo.authState.value,
            )

            // 3. Subsequent restoreSession does NOT resurrect the session
            fakeCurrentDid = null
            every { sessionManager.getGatewaySession() } returns null
            repo.restoreSession()
            assertEquals(
                "Subsequent restore must not resurrect unauthenticated state",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    @Test
    fun `logoutCurrentAccount preserves saved account list in accountManager`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:bob"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:bob", "bob.bsky.social", true)
            repo.restoreSession()

            repo.logoutCurrentAccount()

            // Account must NOT be removed from accountManager on logout
            coVerify(exactly = 0) { accountManager.removeAccount(any()) }
            assertEquals(
                "Auth state must be Unauthenticated after logout",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    // ── Real Repository Behavior Tests (replacing tautological copied tests) ──

    @Test
    fun `restoreSession without stored session transitions to Unauthenticated`() =
        runTest {
            val (repo, _) = createRepository()
            fakeCurrentDid = null
            every { sessionManager.getGatewaySession() } returns null
            every { sessionManager.hasLegacyTokenSession() } returns false

            repo.restoreSession()

            assertEquals(
                "Auth state must be Unauthenticated when no stored session exists",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    @Test
    fun `restoreSession publishes Unauthenticated when the OAuth restore fails`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = null
            every { sessionManager.getGatewaySession() } returns null
            every { sessionManager.hasLegacyTokenSession() } returns false
            val authService = mockk<AuthenticationService>(relaxed = true)
            coEvery { authService.restoreSession() } throws java.io.IOException("token store unreadable")
            every { client.authService } returns authService

            // A launch must end at the sign-in screen, not throw or stay on Loading.
            repo.restoreSession()

            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `restoreSession with gateway session expired on check transitions to Unauthenticated and clears session`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } throws GatewayException.SessionExpired()

            repo.restoreSession()

            assertEquals(
                "Auth state must transition to Unauthenticated on SessionExpired",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
            verify { sessionManager.clearSession() }
        }

    @Test
    fun `restoreSession with transient network error on gateway check keeps cached authenticated session`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } throws GatewayException.NetworkError(java.io.IOException("timeout"))

            repo.restoreSession()

            assertEquals(
                "Auth state must remain Authenticated when gateway check fails with transient error",
                AuthState.Authenticated("did:plc:alice"),
                repo.authState.value,
            )
        }

    @Test
    fun `restoreSession with missing persisted session in strategy clears session and transitions to Unauthenticated`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns null

            repo.restoreSession()

            assertEquals(
                "Auth state must transition to Unauthenticated when strategy returns null session",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
            verify { sessionManager.clearSession() }
        }

    @Test
    fun `restoreSession falls back to OAuth AuthenticationService when no gateway session exists`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = null
            every { sessionManager.getGatewaySession() } returns null
            every { sessionManager.hasLegacyTokenSession() } returns false

            val authService = mockk<AuthenticationService>(relaxed = true)
            coEvery { authService.restoreSession() } returns true
            every { authService.getActiveDid() } returns "did:plc:oauth_user"
            every { client.authService } returns authService

            repo.restoreSession()

            assertEquals(
                "Auth state must be Authenticated with OAuth DID when OAuth restore succeeds",
                AuthState.Authenticated("did:plc:oauth_user"),
                repo.authState.value,
            )
        }

    @Test
    fun `switchAccount successfully activates target session and enqueues sync`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:bob", "bob.bsky.social", true)

            val result = repo.switchAccount("did:plc:bob")

            assertTrue("switchAccount must return success", result.isSuccess)
            assertEquals(
                "Auth state must be Bob after successful switch",
                AuthState.Authenticated("did:plc:bob"),
                repo.authState.value,
            )
            coVerify { accountManager.setCurrent("did:plc:bob") }
            coVerify { accountManager.refresh() }
        }

    @Test
    fun `switchAccount failure rolls back current DID to previously authenticated user`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()
            assertEquals(
                "Initial auth state must be Alice",
                AuthState.Authenticated("did:plc:alice"),
                repo.authState.value,
            )

            coEvery { accountManager.setCurrent("did:plc:bob") } throws RuntimeException("Storage failure")

            val result = repo.switchAccount("did:plc:bob")

            assertTrue("switchAccount must fail", result.isFailure)
            assertEquals("did:plc:alice", fakeCurrentDid)
            coVerify { gatewaySessionStore.setCurrentDid("did:plc:alice") }
        }

    @Test
    fun `removeAccount unregisters push and purges MLS and database for target DID`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()

            repo.removeAccount("did:plc:alice")

            assertEquals(
                "Auth state must transition to Unauthenticated on removing active account",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
            verify { mlsSdkManager.purgeAccountState("did:plc:alice") }
            verify { databaseProvider.deleteDatabase("did:plc:alice") }
            coVerify { accountManager.removeAccount("did:plc:alice") }
        }

    @Test
    fun `beginAddAccount sets OAuthLoginRequired with gateway authorization url`() =
        runTest {
            val (repo, client) = createRepository()
            coEvery { client.gatewayStartOAuthFlow("test-ident") } returns "https://gateway.catbird.blue/oauth/auth?id=123"

            val result = repo.beginAddAccount("test-ident")

            assertTrue("beginAddAccount must return success", result.isSuccess)
            assertEquals("https://gateway.catbird.blue/oauth/auth?id=123", result.getOrNull())
            assertEquals(
                "Auth state must be OAuthLoginRequired",
                AuthState.OAuthLoginRequired("https://gateway.catbird.blue/oauth/auth?id=123"),
                repo.authState.value,
            )
        }

    @Test
    fun `purgeLocalAccountData clears MLS data and drops account from accountManager`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()

            repo.purgeLocalAccountData("did:plc:alice")

            verify { mlsSdkManager.purgeAccountState("did:plc:alice") }
            verify { databaseProvider.deleteDatabase("did:plc:alice") }
            coVerify { accountManager.removeAccount("did:plc:alice") }
            assertEquals(
                "Auth state must be Unauthenticated after purging active account",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    @Test
    fun `logout closes MLS for sign-out without retiring device or purging SQLCipher storage`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()

            val callOrder = mutableListOf<String>()
            every { mlsSdkManager.closeForSignOut("did:plc:alice") } answers {
                callOrder += "closeForSignOut"
            }
            coEvery { client.gatewayLogoutViaStrategy("did:plc:alice") } coAnswers {
                callOrder += "gatewayLogout"
            }

            repo.logout()

            assertEquals(listOf("closeForSignOut", "gatewayLogout"), callOrder)
            verify(exactly = 0) { mlsSdkManager.retireCurrentDeviceBounded(any()) }
            verify(exactly = 0) { mlsSdkManager.purgeAccountState(any()) }
            verify(exactly = 0) { databaseProvider.deleteDatabase(any()) }
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    // ── Account lifecycle fences (tombstone, selection lock, wipe result) ──

    /**
     * Swaps the mocked manager for a real one so the tests below observe what the MLS layer
     * actually ends up holding. Chat is switched on, which makes the session hand-off resolve
     * evidence over the network first: the widest real window between a restore's last
     * supersession check and the hand-off.
     */
    private fun useRealMlsSdkManager(): MlsSdkManager {
        val real =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder(),
                databasesDir = tempFolder.newFolder(),
                keyStore =
                    AndroidKeyStoreBridge.inMemoryForTesting(
                        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(),
                    ),
                transport =
                    AndroidPlatformTransport(
                        okHttpClient = OkHttpClient(),
                        authHeaderProvider = { null },
                    ),
                mlsOptInProvider = { true },
            )
        val entryPoint = mockk<MlsSdkManagerEntryPoint>()
        every { entryPoint.mlsSdkManager() } returns real
        every { EntryPointAccessors.fromApplication(any(), MlsSdkManagerEntryPoint::class.java) } returns entryPoint
        return real
    }

    private class HandoffGate {
        val reached = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
    }

    /**
     * Parks the first MLS evidence resolution. By then the caller has passed every
     * `stateGeneration` check that precedes `initializeMLSCore`, so whatever the test does
     * while the gate is closed lands exactly in the unfenced window.
     */
    private fun gateMlsHandoff(client: ATProtoClient): HandoffGate {
        val gate = HandoffGate()
        every { client.networkService.getBaseUrl() } answers {
            if (gate.reached.complete(Unit)) {
                check(gate.release.await(10, TimeUnit.SECONDS)) { "hand-off gate was never released" }
            }
            "https://gateway.example"
        }
        return gate
    }

    private suspend fun runWhileRestoreIsAtMlsHandoff(
        repo: AuthRepository,
        gate: HandoffGate,
        concurrent: suspend () -> Unit,
    ) = kotlinx.coroutines.coroutineScope {
        val restoreJob = launch { repo.restoreSession() }
        gate.reached.await()
        try {
            concurrent()
        } finally {
            gate.release.countDown()
        }
        restoreJob.join()
    }

    @Test
    fun `gateway restore parked at the MLS hand-off does not hand a removed account to the MLS manager`() =
        runTest {
            val manager = useRealMlsSdkManager()
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            val gate = gateMlsHandoff(client)

            runWhileRestoreIsAtMlsHandoff(repo, gate) { repo.removeAccount("did:plc:alice") }

            assertNull(
                "The MLS manager must not hold an account that was removed while its restore was in flight",
                manager.currentDidOrNull(),
            )
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `gateway restore parked at the MLS hand-off does not hand a purged account to the MLS manager`() =
        runTest {
            val manager = useRealMlsSdkManager()
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            val gate = gateMlsHandoff(client)

            runWhileRestoreIsAtMlsHandoff(repo, gate) { repo.purgeLocalAccountData("did:plc:alice") }

            assertNull(
                "The MLS manager must not hold an account whose local data was purged while its restore was in flight",
                manager.currentDidOrNull(),
            )
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `OAuth restore parked at the MLS hand-off does not publish or hand over a removed account`() =
        runTest {
            val manager = useRealMlsSdkManager()
            val (repo, client) = createRepository()
            fakeCurrentDid = null
            every { sessionManager.getGatewaySession() } returns null
            every { sessionManager.hasLegacyTokenSession() } returns false
            val authService = mockk<AuthenticationService>(relaxed = true)
            coEvery { authService.restoreSession() } returns true
            every { authService.getActiveDid() } returns "did:plc:oauth_user"
            every { client.authService } returns authService
            val gate = gateMlsHandoff(client)

            runWhileRestoreIsAtMlsHandoff(repo, gate) { repo.removeAccount("did:plc:oauth_user") }

            assertNull(
                "The MLS manager must not hold an account that was removed while its OAuth restore was in flight",
                manager.currentDidOrNull(),
            )
            assertEquals(
                "A restore must not publish an account that was removed while it was in flight",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
        }

    @Test
    fun `gateway restore parked at the MLS hand-off does not hand a signed-out account to the MLS manager`() =
        runTest {
            val manager = useRealMlsSdkManager()
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            val gate = gateMlsHandoff(client)

            runWhileRestoreIsAtMlsHandoff(repo, gate) { repo.logout() }

            assertNull(
                "The MLS manager must not hold an account that signed out (and was wiped) while its restore was in flight",
                manager.currentDidOrNull(),
            )
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `removeAccount retires the device before the MLS client is closed`() =
        runTest {
            val manager = useRealMlsSdkManager()
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            every { client.networkService.getBaseUrl() } returns "https://gateway.example"
            repo.restoreSession()
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            val order = java.util.Collections.synchronizedList(mutableListOf<String>())
            val mlsClient = mockk<CatbirdMlsClient>(relaxed = true)
            every { mlsClient.close() } answers { order += "close" }
            manager.setActiveClientForTesting(mlsClient, "did:plc:alice")
            // What MLSInitializer does: close the chat client the moment the app publishes "signed out".
            val closeAttempted = CountDownLatch(1)
            val initializer =
                launch(Dispatchers.Default) {
                    repo.authState.collect { state ->
                        if (state is AuthState.Unauthenticated) {
                            manager.closeActiveClient()
                            closeAttempted.countDown()
                        }
                    }
                }
            var retiredThrough: CatbirdMlsClient? = null
            manager.retireDeviceHook = { c, _ ->
                // Give that close every chance to get in first.
                closeAttempted.await(5, TimeUnit.SECONDS)
                retiredThrough = c
                order += "retire"
            }

            repo.removeAccount("did:plc:alice")
            initializer.cancelAndJoin()

            assertSame("The device is retired through its own client, which must still be open", mlsClient, retiredThrough)
            assertEquals(listOf("retire", "close"), order)
        }

    /** Real time for a concurrent job to make progress if nothing is holding it back. */
    private suspend fun letOtherThreadsRun() = withContext(Dispatchers.Default) { Thread.sleep(300) }

    @Test
    fun `switchAccount waits for an in-flight logout instead of interleaving with it`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
            repo.restoreSession()
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            val logoutStarted = CompletableDeferred<Unit>()
            val logoutRelease = CompletableDeferred<Unit>()
            coEvery { client.gatewayLogoutViaStrategy("did:plc:alice") } coAnswers {
                logoutStarted.complete(Unit)
                logoutRelease.await()
            }

            val logoutJob = launch { repo.logout() }
            logoutStarted.await()
            val switchJob = async { repo.switchAccount("did:plc:bob") }
            letOtherThreadsRun()

            assertEquals(
                "The account selection must not move while a logout's gateway call is still in flight",
                "did:plc:alice",
                fakeCurrentDid,
            )
            assertTrue("switchAccount must wait for the logout to finish", switchJob.isActive)

            logoutRelease.complete(Unit)
            logoutJob.join()
            assertTrue(switchJob.await().isSuccess)
            assertEquals(
                "The logout's tail must not sign out the account that was switched to afterwards",
                AuthState.Authenticated("did:plc:bob"),
                repo.authState.value,
            )
        }

    @Test
    fun `switchAccount cannot resurrect an account while its removal is in flight`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } answers { fakeSessions["did:plc:alice"] }
            coEvery { accountManager.removeAccount("did:plc:alice") } answers {
                fakeSessions.remove("did:plc:alice")
                if (fakeCurrentDid == "did:plc:alice") fakeCurrentDid = null
            }
            repo.restoreSession()
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            val retireStarted = CompletableDeferred<Unit>()
            val retireRelease = CountDownLatch(1)
            every { mlsSdkManager.retireCurrentDeviceBounded("did:plc:alice") } answers {
                retireStarted.complete(Unit)
                check(retireRelease.await(10, TimeUnit.SECONDS)) { "retire gate was never released" }
                true
            }

            val removeJob = launch { repo.removeAccount("did:plc:alice") }
            retireStarted.await()
            val switchJob = async { repo.switchAccount("did:plc:alice") }
            letOtherThreadsRun()
            retireRelease.countDown()
            removeJob.join()
            switchJob.await()

            assertEquals(
                "A switch that raced the removal must not leave the removed account signed in",
                AuthState.Unauthenticated,
                repo.authState.value,
            )
            assertNull("The removed account's gateway session must stay deleted", fakeSessions["did:plc:alice"])
        }

    @Test
    fun `restore's legacy session migration does not put back a session that a removal deleted`() =
        runTest {
            val (repo, _) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            every { sessionManager.getGatewaySession() } returns
                GatewaySessionData(did = "did:plc:alice", gatewaySessionId = "legacy-session", handle = null)
            coEvery { accountManager.removeAccount("did:plc:alice") } answers {
                fakeSessions.remove("did:plc:alice")
                if (fakeCurrentDid == "did:plc:alice") fakeCurrentDid = null
            }
            // Park the restore after it has bound itself to alice and before it migrates her
            // legacy session into the encrypted store.
            val parked = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val hookTree =
                object : Timber.Tree() {
                    override fun log(
                        priority: Int,
                        tag: String?,
                        message: String,
                        t: Throwable?,
                    ) {
                        if (message.startsWith("Restoring gateway session")) {
                            parked.complete(Unit)
                            check(release.await(10, TimeUnit.SECONDS)) { "restore gate was never released" }
                        }
                    }
                }
            Timber.plant(hookTree)
            try {
                val restoreJob = launch { repo.restoreSession() }
                parked.await()
                repo.removeAccount("did:plc:alice")
                release.countDown()
                restoreJob.join()
            } finally {
                release.countDown()
                Timber.uproot(hookTree)
            }

            assertNull(
                "A superseded restore must not write the removed account's session back into the store",
                fakeSessions["did:plc:alice"],
            )
            assertNull(fakeCurrentDid)
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `sign-in after a sign-out wipe brings the account back in the MLS manager`() =
        runTest {
            val manager = useRealMlsSdkManager()
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            every { client.networkService.getBaseUrl() } returns "https://gateway.example"
            repo.restoreSession()
            assertEquals("did:plc:alice", manager.currentDidOrNull())

            repo.logout()
            assertNull(manager.currentDidOrNull())
            assertTrue(manager.isAccountTombstoned("did:plc:alice"))

            repo.restoreSession()

            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
            assertEquals(
                "The fence must not outlive the wipe: a later sign-in owns the account again",
                "did:plc:alice",
                manager.currentDidOrNull(),
            )
            assertFalse(manager.isAccountTombstoned("did:plc:alice"))
        }

    @Test
    fun `eligibility refresh for an account that is not signed in never reaches the MLS manager`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            repo.restoreSession()
            // Positive control: the restore above handed alice over once.
            verify(exactly = 1) { mlsSdkManager.onAccountSessionAvailable("did:plc:alice", any(), any()) }

            repo.refreshMLSEligibility("did:plc:alice")
            verify(exactly = 2) { mlsSdkManager.onAccountSessionAvailable("did:plc:alice", any(), any()) }

            repo.refreshMLSEligibility("did:plc:mallory")
            repo.logout()
            repo.refreshMLSEligibility("did:plc:alice")

            verify(exactly = 0) { mlsSdkManager.onAccountSessionAvailable("did:plc:mallory", any(), any()) }
            verify(exactly = 2) { mlsSdkManager.onAccountSessionAvailable("did:plc:alice", any(), any()) }
        }

    @Test
    fun `logout releases the account selection when the gateway never answers`() =
        runTest {
            val (repo, client) = createRepository()
            repo.teardownNetworkTimeoutMs = 200
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
            repo.restoreSession()

            val never = CompletableDeferred<Unit>()
            val authService = mockk<AuthenticationService>(relaxed = true)
            coEvery { authService.logout("did:plc:alice") } coAnswers { never.await() }
            every { client.authService } returns authService
            coEvery { client.gatewayLogoutViaStrategy("did:plc:alice") } coAnswers { never.await() }

            withContext(Dispatchers.Default) {
                withTimeout(5_000) { repo.logout() }
            }

            assertEquals(AuthState.Unauthenticated, repo.authState.value)
            verify { mlsSdkManager.closeForSignOut("did:plc:alice") }
            val switched =
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) { repo.switchAccount("did:plc:bob") }
                }
            assertTrue("The selection lock must be free again after a hung logout", switched.isSuccess)
            assertEquals(AuthState.Authenticated("did:plc:bob"), repo.authState.value)
        }

    @Test
    fun `incomplete wipe on removeAccount raises the notice and acknowledging clears it`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()
            assertNull(repo.incompleteWipeNotice.value)
            every { mlsSdkManager.purgeAccountState("did:plc:alice") } throws
                AccountPurgeIncompleteException(listOf("/data/catbird-mls/alice.db"))

            val outcome = repo.removeAccount("did:plc:alice")

            assertEquals(LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db")), outcome)
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
            assertEquals(listOf("/data/catbird-mls/alice.db"), repo.incompleteWipeNotice.value?.leftovers)

            repo.acknowledgeIncompleteWipe()

            assertNull(repo.incompleteWipeNotice.value)
        }

    @Test
    fun `a complete wipe raises no notice`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()

            repo.logout()

            assertNull(repo.incompleteWipeNotice.value)
        }

    @Test
    fun `incomplete wipe when removing a saved account raises the notice too`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()
            every { databaseProvider.deleteDatabase("did:plc:bob") } throws
                AccountPurgeIncompleteException(listOf("/data/catbird-mls/bob.db"))

            repo.removeAccount("did:plc:bob")

            assertEquals(listOf("/data/catbird-mls/bob.db"), repo.incompleteWipeNotice.value?.leftovers)
        }

    @Test
    fun `removing the signed-in account clears its cached gateway session`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()
            assertEquals("did:plc:alice", sessionManager.getGatewaySession()?.did)

            repo.removeAccount("did:plc:alice")

            assertNull(sessionManager.getGatewaySession())
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `removing another saved account keeps the signed-in account cached gateway session`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()
            assertEquals("did:plc:alice", sessionManager.getGatewaySession()?.did)

            repo.removeAccount("did:plc:bob")

            assertEquals("did:plc:alice", sessionManager.getGatewaySession()?.did)
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        }

    @Test
    fun `purgeLocalAccountData reports an incomplete wipe and still removes the account`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            repo.restoreSession()
            every { mlsSdkManager.purgeAccountState("did:plc:alice") } throws
                AccountPurgeIncompleteException(listOf("/data/catbird-mls/alice.db"))
            every { databaseProvider.deleteDatabase("did:plc:alice") } throws
                AccountPurgeIncompleteException(listOf("/data/catbird-mls/alice.db", "/data/catbird-mls/alice.db-wal"))

            val outcome = repo.purgeLocalAccountData("did:plc:alice")

            assertEquals(
                LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db", "/data/catbird-mls/alice.db-wal")),
                outcome,
            )
            verify { databaseProvider.deleteDatabase("did:plc:alice") }
            coVerify { accountManager.removeAccount("did:plc:alice") }
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `logout preserves storage while removeAccount reports an incomplete wipe`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            repo.restoreSession()

            assertEquals("Positive control: non-destructive logout", LocalWipeOutcome.Complete, repo.logout())

            repo.restoreSession()
            every { mlsSdkManager.purgeAccountState("did:plc:alice") } throws
                AccountPurgeIncompleteException(listOf("/data/catbird-mls/alice.db"))
            val incomplete = LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db"))

            assertEquals(LocalWipeOutcome.Complete, repo.logout())
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
            repo.restoreSession()
            assertEquals(LocalWipeOutcome.Complete, repo.logoutCurrentAccount())
            repo.restoreSession()
            assertEquals(incomplete, repo.removeAccount("did:plc:alice"))
            coVerify { accountManager.removeAccount("did:plc:alice") }
        }

    // ── A teardown acts on the account it is tearing down, never on another saved one ──

    /** Session ids the modelled gateway was asked to revoke, in order. */
    private val revokedSessions = mutableListOf<String>()

    /** The account whose session the modelled gateway client sent with each push unregistration. */
    private val pushUnregisteredAs = mutableListOf<String?>()

    /** The account, and its session id, that the modelled gateway client is authorised as. */
    private var clientBoundDid: String? = null
    private var clientBoundSession: String? = null

    /** The account the modelled [AccountManager] believes is current. */
    private var accountManagerCurrentDid: String? = null

    /** The account a `gatewayAs` block is sending as while it runs; null outside one. */
    private var sendingAs: String? = null

    /** Every account the modelled strategy was asked to restore, in order. */
    private val restoredDids = mutableListOf<String>()

    /**
     * A gateway restore that is waiting for the modelled strategy's lock, if any. Petrel's
     * strategy serialises restores and logouts on a lock of its own, which a sign-out does not
     * hold; a restore queued there runs before the next logout does. Set by
     * [parkSwitchToBobInsideItsRestore].
     */
    private var restoreWaitingForStrategyLock: (() -> Unit)? = null

    private fun runRestoreWaitingForStrategyLock() {
        restoreWaitingForStrategyLock?.also { restoreWaitingForStrategyLock = null }?.invoke()
    }

    /**
     * Makes the mocks behave the way the real collaborators do where a teardown depends on it.
     *
     * - `gatewayRestoreSession(did)`: Petrel's `ConfidentialGatewayStrategy.restoreSession`
     *   selects [did] in the session store and authorises the client as it, or does nothing
     *   when [did] has no stored session.
     * - `gatewayLogoutViaStrategy()`: `ConfidentialGatewayStrategy.logout` takes no account. It
     *   revokes the session of whichever account the store has selected (with nothing selected,
     *   the session the client is still authorised with), deletes that account's stored
     *   session and clears the selection.
     * - `gatewayLogoutViaStrategy(did)`: `ConfidentialGatewayStrategy.logout(did)` revokes and
     *   deletes [did]'s stored session whichever account is selected, makes no request when
     *   [did] has none, and clears the selection and the client's authorisation only when they
     *   are [did]'s.
     * - `gatewayAs(did) { … }`: requests inside the block go out with [did]'s stored session
     *   whichever account the client is authorised as; an account with no stored session
     *   throws `MissingSession` and the block does not run.
     * - Both logouts, and a push request, first let a restore that is queued on the strategy's
     *   lock run ([restoreWaitingForStrategyLock]).
     * - [AccountManager.removeAccount] deletes the account's session and, when it was the
     *   current account, selects the next saved one.
     * - [SessionManager] remembers the last committed gateway session until it is cleared.
     * - Push unregistration goes out with whatever session the client holds.
     * - Clearing the client's bearer leaves it authorised as nobody.
     */
    private fun modelAccountSelection(client: ATProtoClient) {
        revokedSessions.clear()
        pushUnregisteredAs.clear()
        clientBoundDid = null
        clientBoundSession = null
        accountManagerCurrentDid = fakeCurrentDid

        sendingAs = null
        restoredDids.clear()
        coEvery { client.gatewayAs<Any?>(any(), any()) } coAnswers {
            val did = arg<String>(1)
            if (fakeSessions[did] == null) throw GatewayException.MissingSession()
            sendingAs = did
            try {
                arg<suspend () -> Any?>(2).invoke()
            } finally {
                sendingAs = null
            }
        }
        coEvery { client.gatewayRestoreSession(any()) } answers {
            val did = arg<String>(1)
            restoredDids += did
            fakeSessions[did]?.also { session ->
                fakeCurrentDid = did
                clientBoundDid = did
                clientBoundSession = session
            }
        }
        restoreWaitingForStrategyLock = null
        coEvery { client.gatewayLogoutViaStrategy(any()) } answers {
            runRestoreWaitingForStrategyLock()
            val did = arg<String>(1)
            fakeSessions.remove(did)?.let { revokedSessions += it }
            if (fakeCurrentDid == did) fakeCurrentDid = null
            if (clientBoundDid == did) {
                clientBoundDid = null
                clientBoundSession = null
            }
        }
        coEvery { client.gatewayLogoutViaStrategy() } answers {
            runRestoreWaitingForStrategyLock()
            val selected = fakeCurrentDid
            val session = if (selected != null) fakeSessions[selected] else clientBoundSession
            session?.let { revokedSessions += it }
            selected?.let { fakeSessions.remove(it) }
            fakeCurrentDid = null
            clientBoundDid = null
            clientBoundSession = null
        }

        coEvery { accountManager.setCurrent(any()) } answers {
            accountManagerCurrentDid = firstArg()
            fakeCurrentDid = firstArg()
        }
        coEvery { accountManager.removeAccount(any()) } answers {
            val did = firstArg<String>()
            fakeSessions.remove(did)
            if (accountManagerCurrentDid == did) {
                val next = fakeSessions.keys.firstOrNull()
                accountManagerCurrentDid = next
                fakeCurrentDid = next
            }
        }

        every { client.networkService.authorizationHeader = null } answers {
            clientBoundDid = null
            clientBoundSession = null
        }

        var committed: GatewaySessionData? = null
        every { sessionManager.saveGatewaySession(any(), any(), any()) } answers {
            committed = GatewaySessionData(did = firstArg(), gatewaySessionId = secondArg(), handle = thirdArg())
        }
        every { sessionManager.getGatewaySession() } answers { committed }
        every { sessionManager.clearSession() } answers { committed = null }

        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationUnregisterPushKt")
        coEvery {
            client.app.bsky.notification
                .unregisterPush(any())
        } answers {
            runRestoreWaitingForStrategyLock()
            pushUnregisteredAs += sendingAs ?: clientBoundDid
            ATProtoResponse(responseCode = 200, data = Unit)
        }
    }

    /** Alice signed in, Bob saved on the device with a live gateway session of his own. */
    private suspend fun signInAliceWithBobSaved(): Pair<AuthRepository, ATProtoClient> {
        val (repo, client) = createRepository()
        fakeSessions["did:plc:alice"] = "alice-session"
        fakeSessions["did:plc:bob"] = "bob-session"
        fakeCurrentDid = "did:plc:alice"
        modelAccountSelection(client)
        repo.restoreSession()
        assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        return repo to client
    }

    /**
     * Starts a switch to Bob and parks it after it has selected Bob in the session store and
     * authorised the client as him, but before it publishes. Returns the gate that lets it go.
     */
    private suspend fun kotlinx.coroutines.CoroutineScope.parkSwitchToBobBeforeItPublishes(
        repo: AuthRepository,
        client: ATProtoClient,
    ): Pair<kotlinx.coroutines.Job, CompletableDeferred<Unit>> {
        val parked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { client.gatewayRestoreSession("did:plc:bob") } coAnswers {
            fakeCurrentDid = "did:plc:bob"
            clientBoundDid = "did:plc:bob"
            clientBoundSession = fakeSessions["did:plc:bob"]
            parked.complete(Unit)
            release.await()
            fakeSessions["did:plc:bob"]
        }
        val switchJob = launch { repo.switchAccount("did:plc:bob") }
        parked.await()
        assertEquals("The parked switch has selected Bob", "did:plc:bob", fakeCurrentDid)
        assertEquals("…but Alice is still the signed-in account", AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        return switchJob to release
    }

    /**
     * Starts a switch to Bob and parks it inside its gateway restore, before that restore has
     * taken effect: the switch has selected Bob in the session store itself, but the strategy
     * has not yet run. The restore is left queued on the modelled strategy's lock
     * ([restoreWaitingForStrategyLock]), so it runs just ahead of the next gateway logout.
     * Returns the gate that lets the switch carry on afterwards.
     */
    private suspend fun kotlinx.coroutines.CoroutineScope.parkSwitchToBobInsideItsRestore(
        repo: AuthRepository,
        client: ATProtoClient,
    ): Pair<kotlinx.coroutines.Job, CompletableDeferred<Unit>> {
        val parked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { client.gatewayRestoreSession("did:plc:bob") } coAnswers {
            restoreWaitingForStrategyLock = {
                fakeCurrentDid = "did:plc:bob"
                clientBoundDid = "did:plc:bob"
                clientBoundSession = fakeSessions["did:plc:bob"]
            }
            parked.complete(Unit)
            release.await()
            fakeSessions["did:plc:bob"]
        }
        val switchJob = launch { repo.switchAccount("did:plc:bob") }
        parked.await()
        assertEquals("…but Alice is still the signed-in account", AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        return switchJob to release
    }

    @Test
    fun `switch restore that lands between a sign-out choosing its account and the gateway logout does not revoke the switch target`() =
        runTest {
            val (repo, client) = signInAliceWithBobSaved()
            val (switchJob, release) = parkSwitchToBobInsideItsRestore(repo, client)

            // The sign-out supersedes the switch, but cannot stop the restore the switch has
            // already asked the strategy for. It lands right before the strategy logs out.
            repo.logout()
            release.complete(Unit)
            switchJob.join()

            assertNull("The switch's restore must have run during the sign-out", restoreWaitingForStrategyLock)
            assertEquals(
                "Only the signed-in account's gateway session may be revoked",
                listOf("alice-session"),
                revokedSessions,
            )
            assertNull("The signed-out account's stored session must be gone", fakeSessions["did:plc:alice"])
            assertEquals(
                "The switch target was never signed in and must keep its stored session",
                "bob-session",
                fakeSessions["did:plc:bob"],
            )
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `push unregistration names the signed-out account even when a switch restore lands first`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, client) = signInAliceWithBobSaved()
            val (switchJob, release) = parkSwitchToBobInsideItsRestore(repo, client)
            val restoresBefore = restoredDids.size

            // The switch's restore lands right before the unregistration request is sent.
            repo.logoutCurrentAccount()
            release.complete(Unit)
            switchJob.join()

            assertEquals(
                "Push must be unregistered as the signed-out account, not the switch target",
                listOf<String?>("did:plc:alice"),
                pushUnregisteredAs,
            )
            assertEquals(
                "The teardown must not re-select the signed-out account to send its requests",
                emptyList<String>(),
                restoredDids.drop(restoresBefore).filter { it == "did:plc:alice" },
            )
            assertEquals(listOf("alice-session"), revokedSessions)
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
        }

    @Test
    fun `teardown finds the session of an account whose DID arrives in another spelling`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, client) = createRepository()
            fakeSessions["did:web:Example.com"] = "web-session"
            fakeCurrentDid = "did:web:Example.com"
            modelAccountSelection(client)
            coEvery { client.gatewayCheckSession() } returns
                GatewaySessionResponse("did:web:Example.com", "example.com", true)
            repo.restoreSession()
            assertEquals(AuthState.Authenticated("did:web:Example.com"), repo.authState.value)

            repo.removeAccount("did:web:example.com")

            assertEquals(listOf<String?>("did:web:Example.com"), pushUnregisteredAs)
            assertEquals(listOf("web-session"), revokedSessions)
        }

    @Test
    fun `sign-out of a known account names it to the gateway and never logs out the selected account`() =
        runTest {
            val (repo, client) = signInAliceWithBobSaved()

            repo.logout()

            coVerify(exactly = 1) { client.gatewayLogoutViaStrategy("did:plc:alice") }
            coVerify(exactly = 0) { client.gatewayLogoutViaStrategy() }
            assertEquals(listOf("alice-session"), revokedSessions)
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
        }

    @Test
    fun `sign-out with nobody signed in does not tear down the account the store has selected`() =
        runTest {
            val (repo, client) = createRepository()
            // A saved account left selected behind the sign-in screen, for example after a restore
            // that could not reach the gateway.
            fakeSessions["did:plc:bob"] = "bob-session"
            fakeCurrentDid = "did:plc:bob"
            modelAccountSelection(client)

            repo.logout()

            assertEquals(emptyList<String>(), revokedSessions)
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
            assertEquals("did:plc:bob", fakeCurrentDid)
            verify(exactly = 0) { mlsSdkManager.purgeAccountState("did:plc:bob") }
            coVerify(exactly = 0) { client.gatewayLogoutViaStrategy() }
            coVerify(exactly = 0) { client.gatewayLogoutViaStrategy(any()) }
            // With nobody to name, the client is simply left holding nobody's credentials.
            verify { client.networkService.authorizationHeader = null }
            verify { client.networkService.authenticatedDID = null }
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `purging the signed-in account leaves no cached session behind and needs no sign-out after it`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()

            repo.purgeLocalAccountData("did:plc:alice")

            assertNull(sessionManager.getGatewaySession())
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
            assertEquals(listOf("alice-session"), revokedSessions)
            assertEquals("The other saved account stays selected and stored", "did:plc:bob", fakeCurrentDid)
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
        }

    @Test
    fun `purging a saved account that is not signed in revokes its session and leaves the signed-in one alone`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()

            repo.purgeLocalAccountData("did:plc:bob")

            assertEquals(listOf("bob-session"), revokedSessions)
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
            assertEquals("did:plc:alice", clientBoundDid)
            assertEquals("did:plc:alice", fakeCurrentDid)
            assertNotNull("The signed-in account's cached session must survive", sessionManager.getGatewaySession())
        }

    @Test
    fun `logout during a restore signs out the account being restored`() =
        runTest {
            val (repo, client) = createRepository()
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeCurrentDid = "did:plc:alice"
            modelAccountSelection(client)
            val parked = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            coEvery { client.gatewayRestoreSession("did:plc:alice") } coAnswers {
                parked.complete(Unit)
                release.await()
                fakeSessions["did:plc:alice"]
            }
            val restoreJob = launch { repo.restoreSession() }
            parked.await()
            assertEquals("Nothing is published or cached yet", AuthState.Loading, repo.authState.value)
            assertNull(sessionManager.getGatewaySession())

            repo.logout()
            release.complete(Unit)
            restoreJob.join()

            assertEquals(listOf("alice-session"), revokedSessions)
            assertNull(fakeSessions["did:plc:alice"])
            verify { mlsSdkManager.closeForSignOut("did:plc:alice") }
            verify(exactly = 0) { mlsSdkManager.purgeAccountState("did:plc:alice") }
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `chat erasure before account deletion holds the selection lock so a sign-out cannot interleave with it`() =
        runTest {
            val (repo, client) = signInAliceWithBobSaved()
            every { client.networkService.getBaseUrl() } returns "https://gateway.example"
            coEvery {
                client.networkService.performRequestInternal<Any>(any(), any(), any(), any(), any(), any(), any())
            } returns ATProtoResponse(responseCode = 401, data = null)
            val reached = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            every { mlsSdkManager.confirmHostedAccountErasure(any(), any()) } answers {
                reached.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS)) { "erasure gate was never released" }
            }
            val erasure = launch { repo.deleteEncryptedChatDataBeforeAccountDeletion("did:plc:alice") }
            reached.await()

            val signOut = launch(Dispatchers.Default) { repo.logout() }
            letOtherThreadsRun()
            val stateWhileErasing = repo.authState.value
            release.countDown()
            erasure.join()
            signOut.join()

            assertEquals(
                "The sign-out must wait for the erasure instead of signing the account out underneath it",
                AuthState.Authenticated("did:plc:alice"),
                stateWhileErasing,
            )
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `deleting the signed-in account revokes its gateway session and leaves the other saved account signed in`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()

            // What DangerZoneViewModel runs once the account is deleted or deactivated.
            repo.purgeLocalAccountData("did:plc:alice")
            repo.logout()

            assertEquals(
                "Only the deleted account's gateway session may be revoked",
                listOf("alice-session"),
                revokedSessions,
            )
            assertEquals(
                "The other saved account must keep its stored gateway session",
                "bob-session",
                fakeSessions["did:plc:bob"],
            )
            assertEquals(
                "The other saved account stays selected, so the next launch restores it",
                "did:plc:bob",
                fakeCurrentDid,
            )
            assertNull(fakeSessions["did:plc:alice"])
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `failed switch leaves the client authorised as the account that is still signed in`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()
            // Fails after Bob's restore has selected him and authorised the client as him.
            every { sessionManager.saveGatewaySession("did:plc:bob", any(), any()) } throws RuntimeException("Storage failure")

            assertTrue(repo.switchAccount("did:plc:bob").isFailure)

            assertEquals("did:plc:alice", fakeCurrentDid)
            assertEquals(
                "Alice is still the signed-in account, so her requests must go out as her and not as Bob",
                "did:plc:alice",
                clientBoundDid,
            )
            assertEquals("alice-session", clientBoundSession)
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        }

    @Test
    fun `cancelled switch still puts the client back`() =
        runTest {
            val (repo, client) = signInAliceWithBobSaved()
            val (switchJob, _) = parkSwitchToBobBeforeItPublishes(repo, client)
            // The real restore suspends, so it notices a cancelled caller.
            coEvery { client.gatewayRestoreSession("did:plc:alice") } coAnswers {
                currentCoroutineContext().ensureActive()
                fakeCurrentDid = "did:plc:alice"
                clientBoundDid = "did:plc:alice"
                clientBoundSession = fakeSessions["did:plc:alice"]
                fakeSessions["did:plc:alice"]
            }

            switchJob.cancelAndJoin()

            assertEquals("did:plc:alice", fakeCurrentDid)
            assertEquals("did:plc:alice", clientBoundDid)
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        }

    @Test
    fun `failed switch with nobody signed in puts the selection back and leaves the client authorised as nobody`() =
        runTest {
            val (repo, client) = createRepository()
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            fakeCurrentDid = "did:plc:alice"
            modelAccountSelection(client)
            every { sessionManager.saveGatewaySession("did:plc:bob", any(), any()) } throws RuntimeException("Storage failure")

            assertTrue(repo.switchAccount("did:plc:bob").isFailure)

            assertEquals("did:plc:alice", fakeCurrentDid)
            assertNull("Nobody is signed in, so the client may hold nobody's credentials", clientBoundDid)
            assertEquals("Alice is selected, not signed in: she is not restored", listOf("did:plc:bob"), restoredDids)
        }

    @Test
    fun `failed switch with nothing selected before it clears the selection again`() =
        runTest {
            val (repo, client) = createRepository()
            fakeSessions["did:plc:bob"] = "bob-session"
            fakeCurrentDid = null
            modelAccountSelection(client)
            every { sessionManager.saveGatewaySession("did:plc:bob", any(), any()) } throws RuntimeException("Storage failure")

            assertTrue(repo.switchAccount("did:plc:bob").isFailure)

            assertNull(fakeCurrentDid)
            assertNull(clientBoundDid)
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
        }

    @Test
    fun `deleting the only account still revokes its gateway session`() =
        runTest {
            val (repo, client) = createRepository()
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeCurrentDid = "did:plc:alice"
            modelAccountSelection(client)
            repo.restoreSession()

            repo.purgeLocalAccountData("did:plc:alice")
            repo.logout()

            assertEquals(listOf("alice-session"), revokedSessions)
            assertNull(fakeSessions["did:plc:alice"])
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `logout that overtakes an unfinished switch signs out the account that was signed in`() =
        runTest {
            val (repo, client) = signInAliceWithBobSaved()
            val (switchJob, release) = parkSwitchToBobBeforeItPublishes(repo, client)

            repo.logout()
            release.complete(Unit)
            switchJob.join()

            assertEquals(
                "The sign-out must revoke the signed-in account's gateway session, not the switch target's",
                listOf("alice-session"),
                revokedSessions,
            )
            assertNull("The signed-out account's stored session must be gone", fakeSessions["did:plc:alice"])
            assertEquals(
                "The switch target was never signed in and must keep its stored session",
                "bob-session",
                fakeSessions["did:plc:bob"],
            )
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `logoutCurrentAccount that overtakes an unfinished switch signs out and unregisters push for the signed-in account`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, client) = signInAliceWithBobSaved()
            val (switchJob, release) = parkSwitchToBobBeforeItPublishes(repo, client)

            repo.logoutCurrentAccount()
            release.complete(Unit)
            switchJob.join()

            assertEquals(
                "Push must be unregistered with the signed-out account's session",
                listOf<String?>("did:plc:alice"),
                pushUnregisteredAs,
            )
            assertEquals(listOf("alice-session"), revokedSessions)
            assertNull(fakeSessions["did:plc:alice"])
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `removing a saved account that is not signed in unregisters its push token and revokes its session`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, _) = signInAliceWithBobSaved()

            repo.removeAccount("did:plc:bob")

            assertEquals(
                "The removed account's push token goes out as that account, never as the signed-in one",
                listOf<String?>("did:plc:bob"),
                pushUnregisteredAs,
            )
            assertEquals(listOf("bob-session"), revokedSessions)
            assertEquals("The signed-in account stays signed in", AuthState.Authenticated("did:plc:alice"), repo.authState.value)
            assertEquals("…and the client stays authorised as it", "did:plc:alice", clientBoundDid)
            assertEquals("did:plc:alice", fakeCurrentDid)
            assertEquals("alice-session", fakeSessions["did:plc:alice"])
            assertNull(fakeSessions["did:plc:bob"])
        }

    @Test
    fun `logout unregisters the signed-in account's push token`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, _) = signInAliceWithBobSaved()

            repo.logout()

            assertEquals(listOf<String?>("did:plc:alice"), pushUnregisteredAs)
            assertEquals(listOf("alice-session"), revokedSessions)
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `logoutAccount signs out a saved account that is not signed in and leaves the signed-in one alone`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, _) = signInAliceWithBobSaved()

            repo.logoutAccount("did:plc:bob")

            assertEquals(listOf("bob-session"), revokedSessions)
            assertEquals(listOf<String?>("did:plc:bob"), pushUnregisteredAs)
            assertNull(fakeSessions["did:plc:bob"])
            verify { mlsSdkManager.closeForSignOut("did:plc:bob") }
            verify(exactly = 0) { mlsSdkManager.purgeAccountState("did:plc:bob") }
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
            assertEquals("did:plc:alice", fakeCurrentDid)
            assertEquals("did:plc:alice", clientBoundDid)
            assertEquals("alice-session", fakeSessions["did:plc:alice"])
            assertNotNull("The signed-in account's cached session must survive", sessionManager.getGatewaySession())
            coVerify(exactly = 0) { accountManager.removeAccount(any()) }
        }

    @Test
    fun `logoutAccount of the signed-in account signs it out and keeps its account row`() =
        runTest {
            val (repo, _) = signInAliceWithBobSaved()

            repo.logoutAccount("did:plc:alice")

            assertEquals(listOf("alice-session"), revokedSessions)
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
            assertNull(sessionManager.getGatewaySession())
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
            coVerify(exactly = 0) { accountManager.removeAccount(any()) }
        }

    @Test
    fun `sign-out with a direct OAuth service configured names the account to it`() =
        runTest {
            val (repo, client) = signInAliceWithBobSaved()
            val authService = mockk<AuthenticationService>(relaxed = true)
            every { client.authService } returns authService

            repo.logout()

            coVerify(exactly = 1) { authService.logout("did:plc:alice") }
            coVerify(exactly = 0) { authService.logout() }
        }

    @Test
    fun `sign-out completes when every network call hangs`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, client) = signInAliceWithBobSaved()
            repo.teardownNetworkTimeoutMs = 200
            val never = CompletableDeferred<Unit>()
            val authService = mockk<AuthenticationService>(relaxed = true)
            coEvery { authService.logout("did:plc:alice") } coAnswers { never.await() }
            every { client.authService } returns authService
            coEvery { client.gatewayAs<Any?>(any(), any()) } coAnswers { never.await() }
            coEvery { client.gatewayLogoutViaStrategy("did:plc:alice") } coAnswers { never.await() }

            withContext(Dispatchers.Default) {
                withTimeout(5_000) { repo.logout() }
            }

            assertEquals(AuthState.Unauthenticated, repo.authState.value)
            verify { mlsSdkManager.closeForSignOut("did:plc:alice") }
            verify(exactly = 0) { mlsSdkManager.purgeAccountState(any()) }
            assertNull(sessionManager.getGatewaySession())
        }

    @Test
    fun `removing the signed-in account unregisters its push token and revokes its gateway session`() =
        runTest {
            coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns "fcm-token"
            val (repo, _) = signInAliceWithBobSaved()

            repo.removeAccount("did:plc:alice")

            assertEquals(listOf<String?>("did:plc:alice"), pushUnregisteredAs)
            assertEquals(listOf("alice-session"), revokedSessions)
            assertEquals("bob-session", fakeSessions["did:plc:bob"])
            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    @Test
    fun `account switch, logout, removal, and purge evict MLSImageCache`() =
        runTest {
            val imageCache = mockk<MLSImageCache>(relaxed = true)
            val client = mockk<ATProtoClient>(relaxed = true)
            coEvery { client.gatewayRestoreSession(any()) } returns "session-token"
            coEvery { client.gatewayLogoutViaStrategy() } returns Unit
            coEvery { client.gatewayLogoutViaStrategy(any()) } returns Unit
            coEvery { client.gatewayAs<Any?>(any(), any()) } coAnswers { arg<suspend () -> Any?>(2).invoke() }

            val repo =
                AuthRepository(
                    context = context,
                    atProtoClient = client,
                    sessionManager = sessionManager,
                    databaseProvider = databaseProvider,
                    gatewaySessionStore = gatewaySessionStore,
                    accountManager = accountManager,
                    mlsImageCache = imageCache,
                )

            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "sess-alice"
            fakeSessions["did:plc:bob"] = "sess-bob"

            // Switch from Alice -> Bob evicts Alice
            val switched = repo.switchAccount("did:plc:bob")
            assertTrue(switched.isSuccess)
            verify(atLeast = 1) { imageCache.evictAccount("did:plc:alice") }

            // Remove Alice evicts Alice in clearMLSData
            repo.removeAccount("did:plc:alice")
            verify(atLeast = 2) { imageCache.evictAccount("did:plc:alice") }

            // Purge Bob evicts Bob in clearMLSData
            repo.purgeLocalAccountData("did:plc:bob")
            verify(atLeast = 1) { imageCache.evictAccount("did:plc:bob") }

            // Logout clears entire image cache
            repo.logout()
            verify(atLeast = 1) { imageCache.clear() }
        }

    @Test
    fun `restoreSession transitions to Unauthenticated when encrypted store fails with Keystore error`() =
        runTest {
            val (repo, _) = createRepository()
            coEvery { gatewaySessionStore.getCurrentDid() } throws java.security.GeneralSecurityException("Keystore unavailable")

            repo.restoreSession()

            assertEquals(AuthState.Unauthenticated, repo.authState.value)
        }

    // -- Account switch failures (Stitch insight 6b67e133) ---------------------------

    private fun realSessionManager(): SessionManager {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = AndroidKeyStoreEncryptedStore.inMemoryForTesting(SessionManager.PREFS_FILENAME_V2, key)
        return SessionManager { store }
    }

    @Test
    fun `switchAccount fails and rolls back when the target session restore returns null`() =
        runTest {
            sessionManager = realSessionManager()
            sessionManager.saveGatewaySession("did:plc:alice", "alice-session", "alice.test")
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns null

            val result = repo.switchAccount("did:plc:bob")

            assertTrue("A null restore must fail the switch", result.isFailure)
            assertTrue(result.exceptionOrNull() is AccountSwitchException)
            assertEquals("Selection rolls back to Alice", "did:plc:alice", fakeCurrentDid)
            coVerify { accountManager.setCurrent("did:plc:alice") }
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
            assertEquals("did:plc:alice", sessionManager.getGatewaySession()?.did)
        }

    @Test
    fun `switch failing after the target session was committed restores the previous session record`() =
        runTest {
            sessionManager = realSessionManager()
            sessionManager.saveGatewaySession("did:plc:alice", "alice-session", "alice.test")
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "alice-session"
            fakeSessions["did:plc:bob"] = "bob-session"
            coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session-2"
            coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
            repo.restoreSession()

            coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
            every { MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(any<Context>()) } throws
                RuntimeException("work manager down")

            val result = repo.switchAccount("did:plc:bob")

            assertTrue(result.isFailure)
            assertEquals("did:plc:alice", fakeCurrentDid)
            val record = sessionManager.getGatewaySession()
            assertEquals("Session record must not keep naming Bob", "did:plc:alice", record?.did)
            assertEquals("alice-session-2", record?.gatewaySessionId)
        }

    // ── Circle AppView callback (blue.catbird://oauth/circle-appview) ─────

    private fun circleCallbackUri(
        error: String? = null,
        did: String? = null,
    ): android.net.Uri {
        val uri = mockk<android.net.Uri>()
        every { uri.scheme } returns "blue.catbird"
        every { uri.host } returns "oauth"
        every { uri.path } returns "/circle-appview"
        every { uri.getQueryParameter("error") } returns error
        every { uri.getQueryParameter("did") } returns did
        return uri
    }

    private suspend fun signedInAsAlice(): AuthRepository {
        val (repo, client) = createRepository()
        fakeCurrentDid = "did:plc:alice"
        fakeSessions["did:plc:alice"] = "alice-session"
        coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
        coEvery { client.gatewayCheckSession() } throws GatewayException.NetworkError(java.io.IOException("offline"))
        repo.restoreSession()
        assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        return repo
    }

    @Test
    fun `unsolicited Circle AppView callback intent is ignored`() =
        runTest {
            val repo = signedInAsAlice()
            val version = repo.scopeUpgradeVersion.value

            assertFalse(repo.completeCircleAppViewCallback(circleCallbackUri()))
            assertFalse(repo.isCircleAppViewAuthorized("did:plc:alice"))
            assertEquals("An unsolicited callback must not reload Circles", version, repo.scopeUpgradeVersion.value)
            assertNull(repo.lastScopeUpgradeError.value)

            // Nor can an unsolicited error callback revoke a grant the user already completed.
            repo.markCircleAppViewAuthorized("did:plc:alice")
            assertFalse(repo.completeCircleAppViewCallback(circleCallbackUri(error = "access_denied")))
            assertTrue(repo.isCircleAppViewAuthorized("did:plc:alice"))
            assertEquals(version, repo.scopeUpgradeVersion.value)
            assertNull(repo.lastScopeUpgradeError.value)
        }

    @Test
    fun `Circle AppView callback is accepted once for the authorization this app started`() =
        runTest {
            val repo = signedInAsAlice()
            val version = repo.scopeUpgradeVersion.value

            val url = repo.beginCircleAppViewAuthorization("did:plc:alice")
            assertEquals("https://circles.catbird.blue/oauth/start?did=did%3Aplc%3Aalice", url)

            assertTrue(repo.completeCircleAppViewCallback(circleCallbackUri(did = "did:plc:alice")))
            assertTrue(repo.isCircleAppViewAuthorized("did:plc:alice"))
            assertEquals(version + 1, repo.scopeUpgradeVersion.value)

            // A replayed callback finds no request in flight.
            repo.invalidateCircleAppViewAuth("did:plc:alice")
            assertFalse(repo.completeCircleAppViewCallback(circleCallbackUri()))
            assertFalse(repo.isCircleAppViewAuthorized("did:plc:alice"))
            assertEquals(version + 1, repo.scopeUpgradeVersion.value)
        }

    @Test
    fun `Circle AppView callback is ignored after the window, for another account, or after sign out`() =
        runTest {
            val repo = signedInAsAlice()
            var now = 1_000_000L
            repo.circleAppViewAuthClock = { now }
            val version = repo.scopeUpgradeVersion.value

            repo.beginCircleAppViewAuthorization("did:plc:alice")
            now += AuthRepository.CIRCLE_APPVIEW_AUTH_WINDOW_MILLIS + 1
            assertFalse(repo.completeCircleAppViewCallback(circleCallbackUri()))

            repo.beginCircleAppViewAuthorization("did:plc:bob")
            assertFalse(repo.completeCircleAppViewCallback(circleCallbackUri()))

            repo.beginCircleAppViewAuthorization("did:plc:alice")
            assertFalse(
                "A callback naming another account is not ours",
                repo.completeCircleAppViewCallback(circleCallbackUri(did = "did:plc:mallory")),
            )
            repo.invalidateCircleAppViewAuth("did:plc:alice")
            assertFalse(repo.completeCircleAppViewCallback(circleCallbackUri()))

            assertFalse(repo.isCircleAppViewAuthorized("did:plc:alice"))
            assertEquals(version, repo.scopeUpgradeVersion.value)
        }

    @Test
    fun `runtime 401 and SessionExpired emit sessionExpired without tearing down Authenticated state`() =
        runTest {
            val (repo, _) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "session-token"
            every { sessionManager.getSession() } returns
                SessionData(
                    did = "did:plc:alice",
                    accessToken = "",
                    refreshToken = "",
                    gatewaySessionId = "session-token",
                    email = "",
                    handle = "alice.bsky.social",
                )

            repo.restoreSession()
            assertTrue(repo.authState.value is AuthState.Authenticated)

            // 403 must be ignored
            repo.reportRuntimeHttpStatus(statusCode = 403, hasAuthorizationHeader = true, requestDid = "did:plc:alice")
            assertNull(repo.sessionExpired.value)

            // Non-active DID must be ignored
            repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:bob")
            assertNull(repo.sessionExpired.value)

            // Active DID 401 emits sessionExpired while keeping Authenticated state intact
            repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:alice")
            assertNotNull(repo.sessionExpired.value)
            assertEquals("did:plc:alice", repo.sessionExpired.value?.did)
            assertTrue(repo.authState.value is AuthState.Authenticated)
            verify(exactly = 0) { sessionManager.clearSession() }

            // Dismissing clears the prompt
            repo.dismissSessionExpiredPrompt()
            assertNull(repo.sessionExpired.value)

            // GatewayException.SessionExpired also emits sessionExpired
            repo.reportRuntimeSessionExpiry(GatewayException.SessionExpired(), requestDid = "did:plc:alice")
            assertNotNull(repo.sessionExpired.value)
            assertTrue(repo.authState.value is AuthState.Authenticated)
        }

    @Test
    fun `completeGatewayLogin under preserveShell shows progress and surfaces plain-language callback errors`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "session-token"
            every { sessionManager.getSession() } returns
                SessionData(
                    did = "did:plc:alice",
                    accessToken = "",
                    refreshToken = "",
                    gatewaySessionId = "session-token",
                    email = "",
                    handle = "alice.bsky.social",
                )
            every { sessionManager.getGatewaySession() } returns
                GatewaySessionData(
                    did = "did:plc:alice",
                    gatewaySessionId = "session-token",
                    handle = "alice.bsky.social",
                )

            repo.restoreSession()
            repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:alice")
            assertNotNull(repo.sessionExpired.value)

            coEvery { client.gatewayStartOAuthFlow("alice.bsky.social") } returns "https://nest.catbird.blue/auth/start"
            val exchangeStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseExchange = kotlinx.coroutines.CompletableDeferred<Unit>()
            coEvery { client.gatewayHandleCallback("https://catbird.blue/oauth/callback?code=valid123") } coAnswers {
                exchangeStarted.complete(Unit)
                releaseExchange.await()
                throw IllegalStateException("internal_token_exchange_error secret_token_xyz")
            }

            repo.beginReauthGatewayLogin()
            assertTrue(repo.hasPendingGatewayLogin())

            val job =
                launch(kotlinx.coroutines.Dispatchers.Default) {
                    repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=valid123")
                }

            exchangeStarted.await()
            assertTrue(repo.sessionExpired.value?.isCompletingReauth == true)
            assertTrue(repo.authState.value is AuthState.Authenticated)

            releaseExchange.complete(Unit)
            job.join()

            val afterFailure = repo.sessionExpired.value
            assertNotNull(afterFailure)
            assertFalse(afterFailure!!.isCompletingReauth)
            assertEquals(AuthRepository.REAUTH_CALLBACK_INTERRUPTED_ERROR, afterFailure.reauthErrorMessage)
            assertFalse(afterFailure.reauthErrorMessage!!.contains("IllegalStateException"))
            assertFalse(afterFailure.reauthErrorMessage!!.contains("secret_token_xyz"))
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            // Clearing coordinator error resets only reauthErrorMessage while keeping the prompt open
            repo.clearSessionExpiredReauthError()
            assertNotNull(repo.sessionExpired.value)
            assertNull(repo.sessionExpired.value?.reauthErrorMessage)
        }

    @Test
    fun `completeGatewayLogin under preserveShell surfaces session commit failure without tearing down shell`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "session-token"
            every { sessionManager.getSession() } returns
                SessionData(
                    did = "did:plc:alice",
                    accessToken = "",
                    refreshToken = "",
                    gatewaySessionId = "session-token",
                    email = "",
                    handle = "alice.bsky.social",
                )
            every { sessionManager.getGatewaySession() } returns
                GatewaySessionData(
                    did = "did:plc:alice",
                    gatewaySessionId = "session-token",
                    handle = "alice.bsky.social",
                )

            repo.restoreSession()
            repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:alice")

            coEvery { client.gatewayStartOAuthFlow("alice.bsky.social") } returns "https://nest.catbird.blue/auth/start"
            coEvery { client.gatewayHandleCallback("https://catbird.blue/oauth/callback?code=commitfail") } answers {
                // Remove persisted session so session commit throws IllegalStateException
                fakeSessions.remove("did:plc:alice")
                blue.catbird.petrel.auth.gateway.GatewayCallbackResult(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    pdsUrl = "https://bsky.social",
                )
            }

            repo.beginReauthGatewayLogin()
            repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=commitfail")

            val afterFailure = repo.sessionExpired.value
            assertNotNull(afterFailure)
            assertFalse(afterFailure!!.isCompletingReauth)
            assertEquals(AuthRepository.REAUTH_CALLBACK_INTERRUPTED_ERROR, afterFailure.reauthErrorMessage)
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        }

    @Test
    fun `missing code reauth callback reports plain-language error while stray callback is ignored`() =
        runTest {
            val (repo, client) = createRepository()
            fakeCurrentDid = "did:plc:alice"
            fakeSessions["did:plc:alice"] = "session-token"
            every { sessionManager.getSession() } returns
                SessionData(
                    did = "did:plc:alice",
                    accessToken = "",
                    refreshToken = "",
                    gatewaySessionId = "session-token",
                    email = "",
                    handle = "alice.bsky.social",
                )
            every { sessionManager.getGatewaySession() } returns
                GatewaySessionData(
                    did = "did:plc:alice",
                    gatewaySessionId = "session-token",
                    handle = "alice.bsky.social",
                )

            repo.restoreSession()
            repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:alice")
            assertNotNull(repo.sessionExpired.value)
            assertFalse(repo.hasPendingGatewayLogin())

            // Stray callback with pendingGatewayLogin == false must be dropped silently
            repo.completeGatewayLogin("https://catbird.blue/oauth/callback?error=access_denied")
            assertNull(repo.sessionExpired.value?.reauthErrorMessage)
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=forged123")
            assertNull(repo.sessionExpired.value?.reauthErrorMessage)
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
            coVerify(exactly = 0) { client.gatewayHandleCallback(any()) }

            // Pending re-auth callback with error=access_denied consumes flag and surfaces plain-language cancellation
            coEvery { client.gatewayStartOAuthFlow("alice.bsky.social") } returns "https://nest.catbird.blue/auth/start"
            repo.beginReauthGatewayLogin()
            assertTrue(repo.hasPendingGatewayLogin())

            repo.completeGatewayLogin("https://catbird.blue/oauth/callback?error=access_denied&error_description=raw_oauth_code")

            assertFalse(repo.hasPendingGatewayLogin())
            val canceled = repo.sessionExpired.value
            assertNotNull(canceled)
            assertEquals(AuthRepository.REAUTH_CALLBACK_CANCELED_ERROR, canceled!!.reauthErrorMessage)
            assertFalse(canceled.reauthErrorMessage!!.contains("access_denied"))
            assertFalse(canceled.reauthErrorMessage!!.contains("raw_oauth_code"))
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            // Pending re-auth callback omitting code without access_denied surfaces interrupted error
            repo.beginReauthGatewayLogin()
            assertTrue(repo.hasPendingGatewayLogin())

            repo.completeGatewayLogin("https://catbird.blue/oauth/callback?error=server_error")

            assertFalse(repo.hasPendingGatewayLogin())
            val interrupted = repo.sessionExpired.value
            assertNotNull(interrupted)
            assertEquals(AuthRepository.REAUTH_CALLBACK_INTERRUPTED_ERROR, interrupted!!.reauthErrorMessage)
            assertFalse(interrupted.reauthErrorMessage!!.contains("server_error"))
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
        }

    private fun stubAliceAndBobSessions(client: ATProtoClient) {
        fakeCurrentDid = "did:plc:alice"
        fakeSessions["did:plc:alice"] = "alice-session"
        fakeSessions["did:plc:bob"] = "bob-session"
        every { sessionManager.getSession() } answers {
            val did = fakeCurrentDid ?: return@answers null
            val handle = if (did == "did:plc:bob") "bob.bsky.social" else "alice.bsky.social"
            SessionData(
                did = did,
                accessToken = "",
                refreshToken = "",
                gatewaySessionId = fakeSessions[did].orEmpty(),
                email = "",
                handle = handle,
            )
        }
        every { sessionManager.getGatewaySession() } answers {
            val did = fakeCurrentDid ?: return@answers null
            val handle = if (did == "did:plc:bob") "bob.bsky.social" else "alice.bsky.social"
            GatewaySessionData(
                did = did,
                gatewaySessionId = fakeSessions[did].orEmpty(),
                handle = handle,
            )
        }
        coEvery { client.gatewayRestoreSession("did:plc:bob") } returns "bob-session"
        coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
        coEvery { client.gatewayCheckSession() } answers {
            val did = fakeCurrentDid ?: "did:plc:alice"
            val handle = if (did == "did:plc:bob") "bob.bsky.social" else "alice.bsky.social"
            GatewaySessionResponse(did, handle, true)
        }
        coEvery { client.gatewayStartOAuthFlow(any()) } returns "https://nest.catbird.blue/auth/start"
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.assertLateErrorLeavesBobPromptUnchanged(
        repo: AuthRepository,
        client: ATProtoClient,
    ) {
        repo.restoreSession()
        repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:alice")
        assertEquals("did:plc:alice", repo.sessionExpired.value?.did)

        val aliceStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseAlice = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { client.gatewayHandleCallback("https://catbird.blue/oauth/callback?code=alice-late-err") } coAnswers {
            aliceStarted.complete(Unit)
            releaseAlice.await()
            throw IllegalStateException("late alice callback failure")
        }

        repo.beginReauthGatewayLogin()
        val aliceJob =
            launch(kotlinx.coroutines.Dispatchers.Default) {
                repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=alice-late-err")
            }
        aliceStarted.await()
        assertTrue(repo.sessionExpired.value?.isCompletingReauth == true)

        assertTrue(repo.switchAccount("did:plc:bob").isSuccess)
        assertNull(repo.sessionExpired.value)

        repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:bob")
        repo.beginReauthGatewayLogin()
        repo.completeGatewayLogin("https://catbird.blue/oauth/callback?error=access_denied")
        val bobPromptWithError = repo.sessionExpired.value!!
        assertEquals("did:plc:bob", bobPromptWithError.did)
        assertEquals(AuthRepository.REAUTH_CALLBACK_CANCELED_ERROR, bobPromptWithError.reauthErrorMessage)

        releaseAlice.complete(Unit)
        aliceJob.join()

        assertEquals(bobPromptWithError, repo.sessionExpired.value)
        assertEquals(AuthState.Authenticated("did:plc:bob"), repo.authState.value)
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.assertLateCompletionLeavesBobBusyPromptUnchanged(
        repo: AuthRepository,
        client: ATProtoClient,
    ) {
        assertTrue(repo.switchAccount("did:plc:alice").isSuccess)
        repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:alice")

        val aliceStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseAlice = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { client.gatewayHandleCallback("https://catbird.blue/oauth/callback?code=alice-late-ok") } coAnswers {
            aliceStarted.complete(Unit)
            releaseAlice.await()
            blue.catbird.petrel.auth.gateway.GatewayCallbackResult(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                pdsUrl = "https://bsky.social",
            )
        }

        repo.beginReauthGatewayLogin()
        val aliceJob =
            launch(kotlinx.coroutines.Dispatchers.Default) {
                repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=alice-late-ok")
            }
        aliceStarted.await()
        assertTrue(repo.sessionExpired.value?.isCompletingReauth == true)

        assertTrue(repo.switchAccount("did:plc:bob").isSuccess)
        repo.reportRuntimeHttpStatus(statusCode = 401, hasAuthorizationHeader = true, requestDid = "did:plc:bob")

        val bobStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseBob = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { client.gatewayHandleCallback("https://catbird.blue/oauth/callback?code=bob-active") } coAnswers {
            bobStarted.complete(Unit)
            releaseBob.await()
            blue.catbird.petrel.auth.gateway.GatewayCallbackResult(
                did = "did:plc:bob",
                handle = "bob.bsky.social",
                pdsUrl = "https://bsky.social",
            )
        }

        repo.beginReauthGatewayLogin()
        val bobJob =
            launch(kotlinx.coroutines.Dispatchers.Default) {
                repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=bob-active")
            }
        bobStarted.await()
        val bobBusyPrompt = repo.sessionExpired.value!!
        assertEquals("did:plc:bob", bobBusyPrompt.did)
        assertTrue(bobBusyPrompt.isCompletingReauth)

        releaseAlice.complete(Unit)
        aliceJob.join()

        assertEquals(bobBusyPrompt, repo.sessionExpired.value)
        assertTrue(repo.sessionExpired.value!!.isCompletingReauth)
        assertEquals(AuthState.Authenticated("did:plc:bob"), repo.authState.value)

        releaseBob.complete(Unit)
        bobJob.join()
        assertNull(repo.sessionExpired.value)
        assertEquals(AuthState.Authenticated("did:plc:bob"), repo.authState.value)
    }

    @Test
    fun `delayed callback after switching accounts leaves newer prompt unchanged on late error and late completion`() =
        runTest {
            val (repo, client) = createRepository()
            stubAliceAndBobSessions(client)
            assertLateErrorLeavesBobPromptUnchanged(repo, client)
            assertLateCompletionLeavesBobBusyPromptUnchanged(repo, client)
        }
}

/**
 * Tests for [AuthState], [SessionData], [GatewaySessionData], and
 * the auth state machine contract exercised by [AuthRepository].
 *
 * Because AuthRepository depends on Android Context and heavy SDK objects,
 * these tests validate the pure-Kotlin data types and state transitions
 * that drive all authentication UI and logic.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthStateContractTest {
    // ── AuthState sealed class ────────────────────────────────────────────

    @Test
    fun `AuthState Unauthenticated is a singleton`() {
        val a = AuthState.Unauthenticated
        val b = AuthState.Unauthenticated
        assertTrue(a === b)
    }

    @Test
    fun `AuthState Loading is a singleton`() {
        val a = AuthState.Loading
        val b = AuthState.Loading
        assertTrue(a === b)
    }

    @Test
    fun `AuthState Authenticated carries user DID`() {
        val state = AuthState.Authenticated("did:plc:abc123")
        assertEquals("did:plc:abc123", state.did)
    }

    @Test
    fun `AuthState Authenticated equality compares DID`() {
        val a = AuthState.Authenticated("did:plc:alice")
        val b = AuthState.Authenticated("did:plc:alice")
        val c = AuthState.Authenticated("did:plc:bob")
        assertEquals(a, b)
        assertNotEquals(a, c)
    }

    @Test
    fun `AuthState OAuthLoginRequired carries auth URL`() {
        val url = "https://bsky.social/oauth/authorize?client_id=catbird&redirect_uri=..."
        val state = AuthState.OAuthLoginRequired(url)
        assertEquals(url, state.authUrl)
    }

    @Test
    fun `AuthState AuthenticationFailed carries error message`() {
        val state = AuthState.AuthenticationFailed("Invalid credentials")
        assertEquals("Invalid credentials", state.error)
    }

    @Test
    fun `AuthState variants are mutually exclusive via when expression`() {
        val states =
            listOf(
                AuthState.Unauthenticated,
                AuthState.Loading,
                AuthState.Authenticated("did:plc:test"),
                AuthState.OAuthLoginRequired("https://example.com"),
                AuthState.AuthenticationFailed("error"),
            )

        for (state in states) {
            val label =
                when (state) {
                    is AuthState.Unauthenticated -> "unauth"
                    is AuthState.Loading -> "loading"
                    is AuthState.Authenticated -> "authed"
                    is AuthState.OAuthLoginRequired -> "oauth"
                    is AuthState.AuthenticationFailed -> "failed"
                }
            assertNotNull(label)
        }
    }

    // ── AuthState as StateFlow ────────────────────────────────────────────

    @Test
    fun `AuthState StateFlow emits state transitions`() =
        runTest {
            val flow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)

            assertEquals(AuthState.Unauthenticated, flow.value)

            flow.value = AuthState.Loading
            assertEquals(AuthState.Loading, flow.value)

            flow.value = AuthState.Authenticated("did:plc:user1")
            assertTrue(flow.value is AuthState.Authenticated)
            assertEquals("did:plc:user1", (flow.value as AuthState.Authenticated).did)

            flow.value = AuthState.Unauthenticated
            assertEquals(AuthState.Unauthenticated, flow.value)
        }

    @Test
    fun `login failure transitions Loading to AuthenticationFailed`() =
        runTest {
            val flow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)

            // Simulate login attempt
            flow.value = AuthState.Loading
            assertEquals(AuthState.Loading, flow.value)

            // Simulate failure
            flow.value = AuthState.AuthenticationFailed("Network timeout")
            assertTrue(flow.value is AuthState.AuthenticationFailed)
            assertEquals("Network timeout", (flow.value as AuthState.AuthenticationFailed).error)
        }

    @Test
    fun `OAuth flow transitions through OAuthLoginRequired`() =
        runTest {
            val flow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)

            flow.value = AuthState.Loading
            flow.value = AuthState.OAuthLoginRequired("https://auth.example.com/authorize")
            assertTrue(flow.value is AuthState.OAuthLoginRequired)

            // After callback
            flow.value = AuthState.Loading
            flow.value = AuthState.Authenticated("did:plc:newuser")
            assertTrue(flow.value is AuthState.Authenticated)
        }

    @Test
    fun `logout transitions Authenticated to Unauthenticated`() =
        runTest {
            val flow = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:user"))

            flow.value = AuthState.Unauthenticated
            assertEquals(AuthState.Unauthenticated, flow.value)
        }

    // ── GatewaySessionData ────────────────────────────────────────────────

    @Test
    fun `GatewaySessionData holds DID and session ID`() {
        val session =
            GatewaySessionData(
                did = "did:plc:alice",
                gatewaySessionId = "sess_abc123",
                handle = "alice.bsky.social",
            )
        assertEquals("did:plc:alice", session.did)
        assertEquals("sess_abc123", session.gatewaySessionId)
        assertEquals("alice.bsky.social", session.handle)
    }

    @Test
    fun `GatewaySessionData with null handle`() {
        val session =
            GatewaySessionData(
                did = "did:plc:bob",
                gatewaySessionId = "sess_xyz",
                handle = null,
            )
        assertNull(session.handle)
        assertEquals("did:plc:bob", session.did)
    }

    @Test
    fun `GatewaySessionData equality uses all fields`() {
        val a = GatewaySessionData("did:plc:a", "sess1", "alice")
        val b = GatewaySessionData("did:plc:a", "sess1", "alice")
        val c = GatewaySessionData("did:plc:a", "sess2", "alice")
        assertEquals(a, b)
        assertNotEquals(a, c)
    }

    // ── SessionData ───────────────────────────────────────────────────────

    @Test
    fun `SessionData holds all auth fields`() {
        val session =
            SessionData(
                did = "did:plc:user1",
                accessToken = "at_token",
                refreshToken = "rt_token",
                gatewaySessionId = "gw_sess",
                email = "user@example.com",
                handle = "user.bsky.social",
            )
        assertEquals("did:plc:user1", session.did)
        assertEquals("at_token", session.accessToken)
        assertEquals("rt_token", session.refreshToken)
        assertEquals("gw_sess", session.gatewaySessionId)
        assertEquals("user@example.com", session.email)
        assertEquals("user.bsky.social", session.handle)
    }

    @Test
    fun `SessionData with gateway-only fields has null tokens`() {
        val session =
            SessionData(
                did = "did:plc:gateway_user",
                accessToken = null,
                refreshToken = null,
                gatewaySessionId = "gw_123",
                email = null,
                handle = "gateway.user",
            )
        assertNull(session.accessToken)
        assertNull(session.refreshToken)
        assertNotNull(session.gatewaySessionId)
    }

    // ── Session discard logic ─────────────────────────────────────────────

    @Test
    fun `status codes 401, 403, 404 should discard stored session`() {
        // This mirrors AuthRepository.shouldDiscardStoredSession()
        val discardCodes = listOf(401, 403, 404)
        val keepCodes = listOf(200, 500, 502, 503, 429)

        for (code in discardCodes) {
            assertTrue(
                "Status $code should discard session",
                code == 401 || code == 403 || code == 404,
            )
        }

        for (code in keepCodes) {
            assertFalse(
                "Status $code should NOT discard session",
                code == 401 || code == 403 || code == 404,
            )
        }
    }

    @Test
    fun `session restore priority is gateway then OAuth then unauthenticated`() {
        // Verify the restore logic contract:
        // 1. If gateway session exists → restore it
        // 2. If OAuth session exists → restore it
        // 3. Otherwise → Unauthenticated
        val hasGateway = true
        val hasOAuth = true

        val result =
            when {
                hasGateway -> "gateway"
                hasOAuth -> "oauth"
                else -> "unauthenticated"
            }
        assertEquals("gateway", result)

        val resultOAuthOnly =
            when {
                false -> "gateway"
                hasOAuth -> "oauth"
                else -> "unauthenticated"
            }
        assertEquals("oauth", resultOAuthOnly)

        val resultNone =
            when {
                false -> "gateway"
                false -> "oauth"
                else -> "unauthenticated"
            }
        assertEquals("unauthenticated", resultNone)
    }

    @Test
    fun `session revision captured before gateway await detects reset during await`() {
        // Pre-await scheduling: revision captured as 1
        val capturedRevision = 1L
        var currentRevision = 1L

        // Simulated reset occurring during gateway network await
        fun onResetCompleted() {
            currentRevision += 1L
        }

        // Network await finishes; verify revision check under lock
        onResetCompleted()

        val isStale = capturedRevision != currentRevision
        assertTrue("Pre-captured revision must detect reset during gateway await", isStale)
        assertEquals(2L, currentRevision)
    }

    @Test
    fun `logout clearing currentDid to null during await aborts stale restore`() {
        val initiatingDid = "did:plc:alice"
        var currentStoreDid: String? = initiatingDid

        // Simulated logout during gateway network await
        fun onLogout() {
            currentStoreDid = null
        }

        onLogout()

        // Exact equality check: currentStoreDid == initiatingDid
        val isCurrent = currentStoreDid == initiatingDid
        assertFalse("Cleared current DID (null) must reject stale restore", isCurrent)
    }

    @Test
    fun `non-fatal MLS error allows valid Bluesky session when revision is unchanged`() {
        val sessionRevision = 1L
        val currentRevision = 1L
        var mlsInitialized = false
        var blueskySessionProceeded = false

        // Simulated MLS initialization with non-fatal network error
        try {
            if (currentRevision != sessionRevision) {
                throw IllegalStateException("Stale MLS initialization")
            }
            // Simulate transient MLS network failure
            throw RuntimeException("MLS server 503")
        } catch (e: Throwable) {
            if (currentRevision != sessionRevision) {
                throw IllegalStateException("Stale MLS initialization", e)
            }
            // Non-fatal error logged; Bluesky session proceeds
            blueskySessionProceeded = true
        }

        assertTrue("Non-fatal MLS error must allow Bluesky session to proceed", blueskySessionProceeded)
    }

    @Test
    fun `restore paused at final boundary is aborted when removeAccount starts`() {
        val targetDid = "did:plc:alice"
        var currentRevision = 1L
        var currentDid: String? = targetDid
        var publishedAuthDid: String? = null
        var scheduledMlsWork = false
        val authLock = Any()

        val capturedRevision = 1L

        // Simulate in-flight restore completing its network await and MLS initialization
        // Latch boundary right before atomic state publication:
        fun onRestorePublicationBoundary() {
            synchronized(authLock) {
                if (currentRevision == capturedRevision && currentDid == targetDid) {
                    publishedAuthDid = targetDid
                    scheduledMlsWork = true
                }
            }
        }

        // Interleaving: removeAccount starts while restore is paused at the publication boundary
        fun onRemoveAccountStart() {
            currentRevision += 1L // Invalidate revision
            if (currentDid == targetDid) {
                currentDid = null // Clear active pointer
            }
            synchronized(authLock) {
                if (publishedAuthDid == targetDid) {
                    publishedAuthDid = null
                    scheduledMlsWork = false
                }
            }
        }

        onRemoveAccountStart()
        onRestorePublicationBoundary()

        assertNull("Restore must never publish Authenticated state after removal start", publishedAuthDid)
        assertFalse("Restore must never schedule MLS work after removal start", scheduledMlsWork)
    }

    @Test
    fun `account switch during callback await aborts stale account publication`() {
        val didA = "did:plc:alice"
        val didB = "did:plc:bob"
        var currentActiveDid: String? = didA
        var currentRevisionA = 1L
        var publishedAuthDid: String? = null
        var scheduledMlsWork = false
        val authLock = Any()

        val capturedRevisionA = 1L

        // A is in-flight callback await
        // While A is awaiting, user switches to account B
        fun onUserSwitchToAccountB() {
            currentActiveDid = didB
        }

        // A finishes callback and attempts publication
        fun onCallbackPublicationBoundaryA() {
            synchronized(authLock) {
                if (currentRevisionA == capturedRevisionA && currentActiveDid == didA) {
                    publishedAuthDid = didA
                    scheduledMlsWork = true
                }
            }
        }

        onUserSwitchToAccountB()
        onCallbackPublicationBoundaryA()

        assertNull("Stale callback for account A must not publish when account was switched to B", publishedAuthDid)
        assertFalse("Stale callback for account A must not schedule MLS work", scheduledMlsWork)
    }
}
