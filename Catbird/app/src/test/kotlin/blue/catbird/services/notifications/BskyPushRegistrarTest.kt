package blue.catbird.services.notifications

import android.content.Context
import android.content.SharedPreferences
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayAs
import blue.catbird.petrel.generated.AppBskyNotificationRegisterPushInput
import blue.catbird.petrel.generated.AppBskyNotificationUnregisterPushInput
import blue.catbird.petrel.generated.registerPush
import blue.catbird.petrel.generated.unregisterPush
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BskyPushRegistrarTest {
    private val context = mockk<Context>(relaxed = true)
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val gatewaySessionStore = mockk<AndroidGatewaySessionStore>(relaxed = true)
    private val sharedPrefs = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)

    private val did = "did:plc:me"
    private val storedTokens = mutableMapOf<String, String>()

    /** The account each request was sent as: a DID for a named send, "shared-client" otherwise. */
    private val sentAs = mutableListOf<String>()
    private var sendingAs: String? = null

    /** Accounts with a stored gateway session in the modelled client. */
    private val gatewayAccounts = mutableSetOf("did:plc:me")

    private lateinit var registrar: BskyPushRegistrar

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationRegisterPushKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationUnregisterPushKt")
        mockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
        every { context.getSharedPreferences(any(), any()) } returns sharedPrefs
        every { sharedPrefs.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            storedTokens[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            storedTokens.remove(firstArg<String>())
            editor
        }
        every { sharedPrefs.getString(any(), any()) } answers { storedTokens[firstArg()] }

        coEvery { client.gatewayAs<Any?>(any(), any()) } coAnswers {
            val account = arg<String>(1)
            if (account !in gatewayAccounts) throw GatewayException.MissingSession()
            sendingAs = account
            try {
                arg<suspend () -> Any?>(2).invoke()
            } finally {
                sendingAs = null
            }
        }
        coEvery {
            client.app.bsky.notification
                .registerPush(any())
        } answers {
            sentAs += sendingAs ?: "shared-client"
            ATProtoResponse(responseCode = 200, data = Unit)
        }
        coEvery {
            client.app.bsky.notification
                .unregisterPush(any())
        } answers {
            sentAs += sendingAs ?: "shared-client"
            ATProtoResponse(responseCode = 200, data = Unit)
        }
        every { client.networkService.getDid() } returns "did:plc:someone-else"
        every { gatewaySessionStore.peekSession(any()) } answers {
            val account = firstArg<String?>()
            if (account != null && account in gatewayAccounts) "session-$account" else null
        }

        registrar = BskyPushRegistrar(context, client, gatewaySessionStore)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `register is idempotent per token`() =
        runTest {
            assertTrue(registrar.register("tok-1", did).isSuccess)
            assertTrue(registrar.register("tok-1", did).isSuccess)

            coVerify(exactly = 1) {
                client.app.bsky.notification
                    .registerPush(any())
            }
        }

    @Test
    fun `register sends as the named account and caches under nest serviceDid`() =
        runTest {
            gatewayAccounts += "did:plc:other"

            assertTrue(registrar.register("tok-1", "did:plc:other").isSuccess)

            assertEquals(listOf("did:plc:other"), sentAs)
            assertEquals("tok-1", storedTokens["last_token_did:web:api.catbird.blue_did:plc:other"])
            assertNull(
                "Nothing may be cached for an account that was not registered",
                storedTokens["last_token_did:web:api.catbird.blue_$did"],
            )
        }

    @Test
    fun `token registered for one account is still sent for another`() =
        runTest {
            gatewayAccounts += "did:plc:other"

            registrar.register("tok-1", did)
            registrar.register("tok-1", "did:plc:other")

            assertEquals(listOf(did, "did:plc:other"), sentAs)
        }

    @Test
    fun `register for an account with no gateway session and a client authorised as someone else sends nothing`() =
        runTest {
            val result = registrar.register("tok-1", "did:plc:no-session")

            assertTrue(result.isFailure)
            assertTrue(sentAs.isEmpty())
            assertNull(storedTokens["last_token_did:plc:no-session"])
        }

    @Test
    fun `register for an account with no gateway session uses the shared client and appview serviceDid`() =
        runTest {
            every { client.networkService.getDid() } returns "did:plc:oauth"
            val networkService = client.networkService
            val inputSlot = slot<AppBskyNotificationRegisterPushInput>()
            coEvery {
                client.app.bsky.notification
                    .registerPush(capture(inputSlot))
            } answers {
                sentAs += sendingAs ?: "shared-client"
                ATProtoResponse(responseCode = 200, data = Unit)
            }

            val result = registrar.register("tok-1", "did:plc:oauth")

            assertTrue(result.isSuccess)
            assertEquals(listOf("shared-client"), sentAs)
            assertEquals(BskyPushRegistrar.APPVIEW_DID, inputSlot.captured.serviceDid.toString())
            assertEquals("tok-1", storedTokens["last_token_${BskyPushRegistrar.APPVIEW_DID}_did:plc:oauth"])
            io.mockk.verify {
                networkService.setServiceDID(BskyPushRegistrar.NOTIF_PROXY, "app.bsky.notification.registerPush")
            }
        }

    @Test
    fun `register sends android platform, blue catbird appId, and nest serviceDid for gateway account`() =
        runTest {
            val networkService = client.networkService
            val inputSlot = slot<AppBskyNotificationRegisterPushInput>()
            coEvery {
                client.app.bsky.notification
                    .registerPush(capture(inputSlot))
            } returns ATProtoResponse(responseCode = 200, data = Unit)

            registrar.register("tok-xyz", did)

            val input = inputSlot.captured
            assertEquals("android", input.platform)
            assertEquals("blue.catbird", input.appId)
            assertEquals("tok-xyz", input.token)
            assertEquals("did:web:api.catbird.blue", input.serviceDid.toString())
            io.mockk.verify(exactly = 1) {
                networkService.setServiceDID("did:web:api.catbird.blue", "app.bsky.notification.registerPush")
            }
            io.mockk.verify(exactly = 0) {
                networkService.setServiceDID(BskyPushRegistrar.NOTIF_PROXY, "app.bsky.notification.registerPush")
            }
        }

    @Test
    fun `upgrading gateway account unregisters legacy AppView token once and clears legacy key`() =
        runTest {
            storedTokens["last_token_$did"] = "tok-1"
            val networkService = client.networkService
            val registerSlot = slot<AppBskyNotificationRegisterPushInput>()
            val unregisterSlot = slot<AppBskyNotificationUnregisterPushInput>()
            coEvery {
                client.app.bsky.notification
                    .registerPush(capture(registerSlot))
            } answers {
                sentAs += sendingAs ?: "shared-client"
                ATProtoResponse(responseCode = 200, data = Unit)
            }
            coEvery {
                client.app.bsky.notification
                    .unregisterPush(capture(unregisterSlot))
            } answers {
                sentAs += sendingAs ?: "shared-client"
                ATProtoResponse(responseCode = 200, data = Unit)
            }

            val res = registrar.register("tok-1", did)
            assertTrue(res.isSuccess)
            assertEquals("did:web:api.catbird.blue", registerSlot.captured.serviceDid.toString())
            assertEquals(BskyPushRegistrar.APPVIEW_DID, unregisterSlot.captured.serviceDid.toString())
            assertEquals("tok-1", unregisterSlot.captured.token)
            assertEquals("tok-1", storedTokens["last_token_did:web:api.catbird.blue_$did"])
            assertNull(storedTokens["last_token_$did"])
            io.mockk.verify {
                networkService.setServiceDID(BskyPushRegistrar.NOTIF_PROXY, "app.bsky.notification.unregisterPush")
            }
            io.mockk.verify {
                networkService.setServiceDID("did:web:api.catbird.blue", "app.bsky.notification.unregisterPush")
            }
        }

    @Test
    fun `upgrading gateway account keeps Nest registration success if legacy AppView unregister fails transiently`() =
        runTest {
            storedTokens["last_token_$did"] = "tok-legacy"
            coEvery {
                client.app.bsky.notification
                    .unregisterPush(any())
            } returns ATProtoResponse(responseCode = 503, data = Unit)

            val res = registrar.register("tok-new", did)
            assertTrue(res.isSuccess)
            assertEquals("tok-new", storedTokens["last_token_did:web:api.catbird.blue_$did"])
            assertEquals("tok-legacy", storedTokens["last_token_$did"])
        }

    @Test
    fun `gatewayServiceDid derives did web from gateway URL`() {
        assertEquals("did:web:api.catbird.blue", BskyPushRegistrar.gatewayServiceDid("https://api.catbird.blue"))
        assertEquals("did:web:staging.catbird.blue", BskyPushRegistrar.gatewayServiceDid("https://staging.catbird.blue:8443/xrpc"))
    }

    @Test
    fun `unregister sends as the named account`() =
        runTest {
            gatewayAccounts += "did:plc:other"

            assertTrue(registrar.unregister("tok-1", "did:plc:other").isSuccess)

            assertEquals(listOf("did:plc:other"), sentAs)
        }

    @Test
    fun `unregister for an account the client cannot send as sends nothing`() =
        runTest {
            val result = registrar.unregister("tok-1", "did:plc:no-session")

            assertTrue(result.isFailure)
            assertTrue(sentAs.isEmpty())
        }

    @Test
    fun `unregister sends correct input and clears cache`() =
        runTest {
            storedTokens["last_token_did:web:api.catbird.blue_$did"] = "tok-xyz"
            val inputSlot = slot<AppBskyNotificationUnregisterPushInput>()
            coEvery {
                client.app.bsky.notification
                    .unregisterPush(capture(inputSlot))
            } returns ATProtoResponse(responseCode = 200, data = Unit)

            val res = registrar.unregister("tok-xyz", did)
            assertTrue(res.isSuccess)

            val input = inputSlot.captured
            assertEquals("android", input.platform)
            assertEquals("blue.catbird", input.appId)
            assertEquals("tok-xyz", input.token)
            assertEquals("did:web:api.catbird.blue", input.serviceDid.toString())
            assertNull(storedTokens["last_token_did:web:api.catbird.blue_$did"])
        }
}
