package blue.catbird.mls

import android.app.Application
import androidx.room.Room
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.di.DatabaseProvider
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class DirectRequestRepositoryTest {
    @Test fun `account switch during publish preserves frozen old intent and never writes into new owner`() = runTest {
        val account = MutableStateFlow<String?>("did:plc:alice")
        val accounts = mockk<AccountManager> { every { currentDid } returns account }
        val first = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
        val second = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
        val databases = mockk<DatabaseProvider> {
            every { getDatabase("did:plc:alice") } returns first
            every { getDatabase("did:plc:bob") } returns second
        }
        val bridge = mockk<CatbirdClientBridge>()
        val client = mockk<MLSClient> { every { requestBridgeFor("did:plc:alice") } returns bridge }
        every { bridge.startDirectRequest(any()) } answers {
            account.value = "did:plc:bob"
            DirectRequestOutcome.RequestSent("conversation", "first-message", "request")
        }
        val repository = DirectRequestRepository(accounts, databases, client, UnconfinedTestDispatcher(testScheduler))
        try {
            repository.createDraft("did:plc:recipient", "draft")
            repository.editDraft("draft", "Keep exactly this content")
            assertTrue(runCatching { repository.send("draft") }.exceptionOrNull() is IllegalStateException)
            val old = first.directRequestDao().draft("did:plc:alice", "draft")!!
            assertEquals("unknown", old.phase)
            assertEquals("Keep exactly this content", old.text)
            assertNull(second.directRequestDao().draft("did:plc:bob", "draft"))
            assertNull(second.directRequestDao().view("did:plc:bob", "conversation"))
        } finally { first.close(); second.close() }
    }
}
