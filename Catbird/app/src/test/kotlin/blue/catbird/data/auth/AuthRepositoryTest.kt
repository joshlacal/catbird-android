package blue.catbird.data.auth

import android.content.Context
import androidx.work.WorkManager
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.auth.gateway.GatewaySessionResponse
import blue.catbird.petrel.auth.oauth.AuthenticationService
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayCheckSession
import blue.catbird.petrel.client.gatewayLogoutViaStrategy
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.client.gatewayStartOAuthFlow
import blue.catbird.petrel.client.onSessionInvalidated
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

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

        val repo = AuthRepository(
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
    fun `cancellation propagates during restoreSession`() = runTest {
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
        val valid = Json.parseToJsonElement(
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
        val cleartext = Json.parseToJsonElement(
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
    fun `cancellation propagates during switchAccount`() = runTest {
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
    fun `terminal invalidation logs out only affected active DID`() = runTest {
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
    fun `restore must not publish stale authenticated state after invalidation during restore`() = runTest {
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
    fun `restore must not publish stale authenticated state after logout during restore`() = runTest {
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
    fun `restore must not publish stale authenticated state after switchAccount during restore`() = runTest {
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
    fun `superseded switch does not reinstall previous account or clear newer same-DID operation`() = runTest {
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

        val switchBobJob = launch {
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
    fun `same-DID superseded switch does not prematurely clear newer in-flight operation`() = runTest {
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
    fun `blocked cache-write during restore prevents session resurrection after logout`() = runTest {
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
    fun `logoutCurrentAccount preserves saved account list in accountManager`() = runTest {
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
    fun `restoreSession without stored session transitions to Unauthenticated`() = runTest {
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
    fun `restoreSession with gateway session expired on check transitions to Unauthenticated and clears session`() = runTest {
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
    fun `restoreSession with transient network error on gateway check keeps cached authenticated session`() = runTest {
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
    fun `restoreSession with missing persisted session in strategy clears session and transitions to Unauthenticated`() = runTest {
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
    fun `restoreSession falls back to OAuth AuthenticationService when no gateway session exists`() = runTest {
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
    fun `switchAccount successfully activates target session and enqueues sync`() = runTest {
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
    fun `switchAccount failure rolls back current DID to previously authenticated user`() = runTest {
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
    fun `removeAccount unregisters push and purges MLS and database for target DID`() = runTest {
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
    fun `beginAddAccount sets OAuthLoginRequired with gateway authorization url`() = runTest {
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
    fun `purgeLocalAccountData clears MLS data and drops account from accountManager`() = runTest {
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
    fun `logout retires current MLS device while session is live before clearing gateway session and purges state`() = runTest {
        val (repo, client) = createRepository()
        fakeCurrentDid = "did:plc:alice"
        fakeSessions["did:plc:alice"] = "alice-session"
        coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "alice-session"
        coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
        repo.restoreSession()

        val callOrder = mutableListOf<String>()
        coEvery { mlsSdkManager.retireCurrentDeviceBounded("did:plc:alice") } coAnswers {
            callOrder += "retireDevice"
            true
        }
        coEvery { client.gatewayLogoutViaStrategy() } coAnswers {
            callOrder += "gatewayLogout"
        }
        every { mlsSdkManager.purgeAccountState("did:plc:alice") } answers {
            callOrder += "purgeAccountState"
        }

        repo.logout()

        assertEquals(listOf("retireDevice", "gatewayLogout", "purgeAccountState"), callOrder)
        assertEquals(AuthState.Unauthenticated, repo.authState.value)
    }
}
