package blue.catbird.data.account

import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayAs
import blue.catbird.petrel.generated.deactivateAccount
import blue.catbird.petrel.generated.requestAccountDelete
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AccountRepositoryTest {
    private val client = mockk<ATProtoClient>(relaxed = true)

    /** The account each request was sent as: a DID for a named send, "shared-client" otherwise. */
    private val sentAs = mutableListOf<String>()
    private var sendingAs: String? = null

    /** Accounts with a stored gateway session in the modelled client. */
    private val gatewayAccounts = mutableSetOf("did:plc:alice", "did:plc:bob")

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoServerDeactivateAccountKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoServerRequestAccountDeleteKt")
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
            client.com.atproto.server
                .deactivateAccount(any())
        } answers {
            sentAs += sendingAs ?: "shared-client"
            ATProtoResponse(responseCode = 200, data = Unit)
        }
        coEvery {
            client.com.atproto.server
                .requestAccountDelete()
        } answers {
            sentAs += sendingAs ?: "shared-client"
            ATProtoResponse(responseCode = 200, data = Unit)
        }
        // The shared client is authorised as Bob throughout.
        every { client.networkService.getDid() } returns "did:plc:bob"
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `deactivate is sent as the named account, whichever account the client is authorised as`() =
        runTest {
            val result = AccountRepository(client).deactivateAccount("did:plc:alice")

            assertTrue(result is AccountResult.Success)
            assertEquals(listOf("did:plc:alice"), sentAs)
        }

    @Test
    fun `deactivate for an account the client cannot send as sends nothing`() =
        runTest {
            gatewayAccounts -= "did:plc:alice"

            val result = AccountRepository(client).deactivateAccount("did:plc:alice")

            assertTrue(result is AccountResult.Failure)
            assertTrue("Nothing may be sent as another account", sentAs.isEmpty())
        }

    @Test
    fun `deactivate for a directly signed-in account uses the shared client when it is that account`() =
        runTest {
            gatewayAccounts -= "did:plc:bob"

            val result = AccountRepository(client).deactivateAccount("did:plc:bob")

            assertTrue(result is AccountResult.Success)
            assertEquals(listOf("shared-client"), sentAs)
        }

    @Test
    fun `deletion code belongs to the dialog account when the shared client has switched`() =
        runTest {
            val result = AccountRepository(client).requestAccountDelete("did:plc:alice")
            assertTrue(result is AccountResult.Success)
            assertEquals(listOf("did:plc:alice"), sentAs)
        }

    @Test
    fun `deletion code is never requested from a different account after sign out`() =
        runTest {
            gatewayAccounts -= "did:plc:alice"
            val result = AccountRepository(client).requestAccountDelete("did:plc:alice")
            assertTrue(result is AccountResult.Failure)
            assertTrue(sentAs.isEmpty())
        }

    @Test
    fun `directly signed in account can request its own deletion code`() =
        runTest {
            gatewayAccounts -= "did:plc:bob"
            val result = AccountRepository(client).requestAccountDelete("did:plc:bob")
            assertTrue(result is AccountResult.Success)
            assertEquals(listOf("shared-client"), sentAs)
        }
}
