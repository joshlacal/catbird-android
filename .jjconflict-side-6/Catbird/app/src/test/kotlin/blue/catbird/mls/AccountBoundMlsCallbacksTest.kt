package blue.catbird.mls

import android.app.Application
import androidx.room.Room
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.di.CurrentMlsDatabase
import blue.catbird.di.DatabaseProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class AccountBoundMlsCallbacksTest {
    @Test fun delayedGeneratedStorageCallbackCannotWriteAfterAccountOrRuntimeGenerationChanges() {
        for (change in listOf("account", "runtime", "session", "refresh")) for (pauseAfterWrite in listOf(false, true)) {
            val oldOwner = "did:plc:old"
            val newOwner = "did:plc:new"
            val owner = MutableStateFlow<String?>(oldOwner)
            val generation = AtomicLong(1)
            val sessions = blue.catbird.data.auth.AndroidGatewaySessionStore {
                RuntimeEnvironment.getApplication().getSharedPreferences("callback-session-$change-$pauseAfterWrite", 0)
            }
            runBlocking { sessions.saveSession(oldOwner, "original-confidential-session"); sessions.setCurrentDid(oldOwner) }
            val strategy = Any()
            val authorityCheck = captureGatewayRuntimeAuthority(oldOwner, sessions, { strategy }) { check(owner.value == oldOwner) }
            val first = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
            val second = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
            val provider = mockk<DatabaseProvider> {
                every { getDatabase(oldOwner) } returns first
                every { getDatabase(newOwner) } returns second
            }
            val accounts = mockk<AccountManager> { every { currentDid } returns owner }
            val current = CurrentMlsDatabase(provider, accounts)
            val projections = NativeConversationProjectionStore(provider)
            val entered = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val delegate = object : OrchestratorStorageCallback by mockk(relaxed = true) {
                override fun ensureConversationExists(userDid: String, conversationId: String, groupId: String) =
                    runBlocking(MlsCallbackAccountContext.coroutineContext()) {
                        val captured = requireNotNull(MlsCallbackAccountContext.capture())
                        projections.withCallbackTransaction(captured.owner, { captured.check() }) {
                            if (!pauseAfterWrite) {
                                entered.countDown()
                                check(resume.await(5, TimeUnit.SECONDS))
                            }
                            current.require().conversationDao().insertConversationAbort(ConversationEntity(conversationId,
                                userDid, ByteArray(32), 0, createdAt = Date(0), updatedAt = Date(0)))
                            if (pauseAfterWrite) {
                                entered.countDown()
                                check(resume.await(5, TimeUnit.SECONDS))
                            }
                        }
                    }
            }
            val fence = MlsCallbackAccountFence(oldOwner) {
                check(owner.value == oldOwner && generation.get() == 1L) { "Runtime changed" }
                authorityCheck()
            }
            val callback = accountBoundMlsCallback(OrchestratorStorageCallback::class.java, delegate, fence)
            val task = FutureTask { callback.ensureConversationExists(oldOwner, "11111111-1111-4111-9111-111111111111", "00".repeat(32)) }
            val thread = Thread(task, "delayed-mls-callback")
            try {
                thread.start()
                if (!entered.await(5, TimeUnit.SECONDS)) {
                    val cause = if (task.isDone) runCatching { task.get() }.exceptionOrNull() else null
                    throw AssertionError("Callback did not reach pause (afterWrite=$pauseAfterWrite)", cause)
                }
                when (change) {
                    "account" -> owner.value = newOwner
                    "runtime" -> generation.incrementAndGet()
                    "session" -> runBlocking { sessions.saveSession(oldOwner, "replacement-confidential-session") }
                    "refresh" -> runBlocking { sessions.saveSession(oldOwner, "original-confidential-session"); sessions.setCurrentDid(oldOwner) }
                }
                resume.countDown()
                val failure = runCatching { task.get(5, TimeUnit.SECONDS) }.exceptionOrNull()
                if (change == "refresh") assertNull(failure) else {
                    assertTrue(failure is java.util.concurrent.ExecutionException)
                    assertTrue(failure?.cause is OrchestratorBridgeException.NotAuthenticated)
                }
                runBlocking {
                    assertEquals(if (change == "refresh") 1 else 0, first.conversationDao().getAllConversationsList(oldOwner).size)
                    assertTrue(second.conversationDao().getAllConversationsList(newOwner).isEmpty())
                }
            } finally { resume.countDown(); thread.join(5_000); first.close(); second.close() }
        }
    }
}
