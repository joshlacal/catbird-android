package blue.catbird.data.auth

import android.content.Context
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.auth.gateway.GatewaySessionResponse
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayCheckSession
import blue.catbird.petrel.client.gatewayHandleCallback
import blue.catbird.petrel.client.gatewayLogoutViaStrategy
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.client.gatewayStartOAuthFlow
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
import io.mockk.verifyOrder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthRepositorySecurityTest {
    private lateinit var context: Context
    private lateinit var client: ATProtoClient
    private lateinit var sessionManager: SessionManager
    private lateinit var databaseProvider: blue.catbird.di.DatabaseProvider
    private lateinit var gatewaySessionStore: AndroidGatewaySessionStore
    private lateinit var accountManager: AccountManager
    private lateinit var mlsSdkManager: MlsSdkManager
    private lateinit var repo: AuthRepository

    @Before
    fun setUp() {
        mockkStatic(EntryPointAccessors::class)
        mockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
        mockkObject(MLSAuthenticatedWorkScheduler)
        mockkObject(FirebaseMessagingSupport)
        mockkObject(BskyPushTokenSyncWorker)

        context = mockk(relaxed = true)
        every { context.applicationContext } returns context
        client = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
        databaseProvider = mockk(relaxed = true)
        gatewaySessionStore = mockk(relaxed = true)
        accountManager = mockk(relaxed = true)
        mlsSdkManager = mockk(relaxed = true)

        every { mlsSdkManager.isMlsChatEnabled() } returns false
        val sdkEntryPoint = mockk<MlsSdkManagerEntryPoint>()
        every { sdkEntryPoint.mlsSdkManager() } returns mlsSdkManager
        every { EntryPointAccessors.fromApplication(any(), MlsSdkManagerEntryPoint::class.java) } returns sdkEntryPoint

        every { MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(any<Context>()) } returns Unit
        every { MLSAuthenticatedWorkScheduler.cancel(any<Context>()) } returns Unit
        coEvery { FirebaseMessagingSupport.currentTokenOrNull(any()) } returns null
        every { BskyPushTokenSyncWorker.enqueueSync(any<Context>(), any()) } returns Unit

        coEvery { gatewaySessionStore.getCurrentDid() } returns "did:plc:alice"
        coEvery { gatewaySessionStore.getSession("did:plc:alice") } returns "gw-session"
        coEvery { gatewaySessionStore.getAllDids() } returns listOf("did:plc:alice")
        coEvery { client.gatewayRestoreSession("did:plc:alice") } returns "gw-session"
        coEvery { client.gatewayCheckSession() } returns GatewaySessionResponse("did:plc:alice", "alice.bsky.social", true)
        coEvery { client.gatewayStartOAuthFlow(any()) } returns "https://api.catbird.blue/auth/login"
        coEvery { client.gatewayLogoutViaStrategy(any()) } returns Unit

        repo =
            AuthRepository(
                context = context,
                atProtoClient = client,
                sessionManager = sessionManager,
                databaseProvider = databaseProvider,
                gatewaySessionStore = gatewaySessionStore,
                accountManager = accountManager,
            )
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `stray oauth callback link is ignored while user is signed in`() =
        runTest {
            repo.restoreSession()
            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)

            repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=forged123")

            assertEquals(AuthState.Authenticated("did:plc:alice"), repo.authState.value)
            coVerify(exactly = 0) { client.gatewayHandleCallback(any()) }
        }

    @Test
    fun `blank code callback does not consume pending gateway login`() =
        runTest {
            repo.beginGatewayLogin("alice.bsky.social")
            assertTrue(repo.hasPendingGatewayLogin())

            repo.completeGatewayLogin("https://catbird.blue/oauth/callback?code=")

            assertTrue(repo.hasPendingGatewayLogin())
            coVerify(exactly = 0) { client.gatewayHandleCallback(any()) }
        }

    @Test
    fun `non-destructive sign-out deactivates push before closing client and retries failed gateway logout`() =
        runTest {
            repo.restoreSession()
            var attempts = 0
            coEvery { client.gatewayLogoutViaStrategy("did:plc:alice") } answers {
                attempts++
                if (attempts == 1) throw java.io.IOException("transient network error")
            }

            repo.logoutCurrentAccount()

            assertEquals(2, attempts)
            assertFalse(repo.authState.value is AuthState.Authenticated)
            verifyOrder {
                mlsSdkManager.deactivatePushForSignOut("did:plc:alice")
                mlsSdkManager.closeForSignOut("did:plc:alice")
            }
        }
}
