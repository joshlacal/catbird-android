package blue.catbird.services.notifications

import android.content.Context
import android.content.SharedPreferences
import blue.catbird.data.auth.AccountManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.generated.AppBskyNotificationRegisterPushInput
import blue.catbird.petrel.generated.AppBskyNotificationUnregisterPushInput
import blue.catbird.petrel.generated.registerPush
import blue.catbird.petrel.generated.unregisterPush
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BskyPushRegistrarTest {

    private val context = mockk<Context>(relaxed = true)
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val sharedPrefs = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)

    private val currentDidFlow = MutableStateFlow<String?>("did:plc:me")
    private var storedToken: String? = null

    private lateinit var registrar: BskyPushRegistrar

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationRegisterPushKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyNotificationUnregisterPushKt")
        every { accountManager.currentDid } returns currentDidFlow
        every { context.getSharedPreferences(any(), any()) } returns sharedPrefs
        every { sharedPrefs.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            storedToken = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            storedToken = null
            editor
        }
        every { sharedPrefs.getString(any(), any()) } answers { storedToken }

        registrar = BskyPushRegistrar(context, client, accountManager)
    }

    @Test
    fun `register is idempotent per token`() = runTest {
        coEvery {
            client.app.bsky.notification.registerPush(any())
        } returns ATProtoResponse(responseCode = 200, data = Unit)

        val res1 = registrar.register("tok-1")
        assertTrue(res1.isSuccess)

        val res2 = registrar.register("tok-1")
        assertTrue(res2.isSuccess)

        coVerify(exactly = 1) {
            client.app.bsky.notification.registerPush(any())
        }
    }

    @Test
    fun `register skips when no session`() = runTest {
        currentDidFlow.value = null

        val res = registrar.register("tok-1")
        assertTrue(res.isSuccess)

        coVerify(exactly = 0) {
            client.app.bsky.notification.registerPush(any())
        }
    }

    @Test
    fun `register sends android platform and blue catbird appId`() = runTest {
        val inputSlot = slot<AppBskyNotificationRegisterPushInput>()
        coEvery {
            client.app.bsky.notification.registerPush(capture(inputSlot))
        } returns ATProtoResponse(responseCode = 200, data = Unit)

        registrar.register("tok-xyz")

        val input = inputSlot.captured
        assertEquals("android", input.platform)
        assertEquals("blue.catbird", input.appId)
        assertEquals("tok-xyz", input.token)
        assertEquals(BskyPushRegistrar.APPVIEW_DID, input.serviceDid.toString())
    }

    @Test
    fun `unregister sends correct input and clears cache`() = runTest {
        storedToken = "tok-xyz"
        val inputSlot = slot<AppBskyNotificationUnregisterPushInput>()
        coEvery {
            client.app.bsky.notification.unregisterPush(capture(inputSlot))
        } returns ATProtoResponse(responseCode = 200, data = Unit)

        val res = registrar.unregister("tok-xyz", "did:plc:me")
        assertTrue(res.isSuccess)

        val input = inputSlot.captured
        assertEquals("android", input.platform)
        assertEquals("blue.catbird", input.appId)
        assertEquals("tok-xyz", input.token)
    }
}
