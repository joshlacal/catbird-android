package blue.catbird.workers

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.ConversationRow
import blue.catbird.mls.MlsSdkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MLSSyncWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `periodic sync constants stay inside WorkManager bounds`() {
        assertEquals("mls_sync_work", MLSSyncWorker.WORK_NAME)
        assertEquals(30L, MLSSyncWorker.REPEAT_INTERVAL_MINUTES)
        assertEquals(15L, MLSSyncWorker.FLEX_INTERVAL_MINUTES)
    }

    @Test
    fun `periodic sync requires network connectivity`() {
        assertEquals(
            NetworkType.CONNECTED,
            MLSSyncWorker.periodicConstraints().requiredNetworkType,
        )
    }

    @Test
    fun `cancel periodic sync cancels unique work name`() {
        val workManager = mockk<WorkManager>(relaxed = true)

        MLSSyncWorker.cancelPeriodicSync(workManager)

        verify(exactly = 1) {
            workManager.cancelUniqueWork(MLSSyncWorker.WORK_NAME)
        }
    }

    @Test
    fun `enqueue periodic sync schedules unique update work`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        val request = slot<PeriodicWorkRequest>()

        MLSSyncWorker.enqueuePeriodicSync(workManager)

        verify(exactly = 1) {
            workManager.enqueueUniquePeriodicWork(
                MLSSyncWorker.WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                capture(request),
            )
        }
        assertEquals(
            NetworkType.CONNECTED,
            request.captured.workSpec.constraints.requiredNetworkType,
        )
    }

    @Test
    fun `doWork refreshes conversations and requests at most once per run with zero getGroupMetadata calls`() = runTest {
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        val did = "did:plc:worker50"
        val rows = (1..50).map { idx ->
            ConversationRow(
                conversationId = "convo-$idx",
                groupId = byteArrayOf(idx.toByte()),
                generation = 1L,
                epoch = 1L,
                lastSeq = 1L,
                sequencerDid = "did:web:chat.catbird.blue",
                spaceUri = null,
                title = "Chat $idx",
                unreadCount = 0L,
                updatedAtMs = 1_760_000_000_000L + idx,
            )
        }
        every { client.listConversations(null, 200u) } returns rows
        every { client.listRequests("incomingPending") } returns emptyList()
        every { client.sync() } returns 2u

        val wrappingKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sdkManager = MlsSdkManager.forTesting(
            filesDir = tempFolder.newFolder("worker-files"),
            databasesDir = tempFolder.newFolder("worker-dbs"),
            keyStore = AndroidKeyStoreBridge.inMemoryForTesting(wrappingKey),
            transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer tok" }),
            mlsOptInProvider = { true },
        )
        sdkManager.setActiveClientForTesting(client, did, eligible = true)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val params = mockk<WorkerParameters>(relaxed = true)
        val worker = MLSSyncWorker(context, params, sdkManager)

        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        verify(exactly = 1) { client.resumeFromBackground() }
        verify(exactly = 1) { client.sync() }
        verify(exactly = 1) { client.listConversations(null, 200u) }
        verify(exactly = 1) { client.listRequests("incomingPending") }
        verify(exactly = 0) { client.getGroupMetadata(any()) }
        verify(exactly = 1) { client.prepareForBackground() }
    }

    @Test
    fun `doWork still refreshes once when sync fails`() = runTest {
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        val did = "did:plc:workerfail"
        every { client.listConversations(null, 200u) } returns emptyList()
        every { client.listRequests("incomingPending") } returns emptyList()
        every { client.sync() } throws IllegalStateException("offline")

        val wrappingKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sdkManager = MlsSdkManager.forTesting(
            filesDir = tempFolder.newFolder("worker-fail-files"),
            databasesDir = tempFolder.newFolder("worker-fail-dbs"),
            keyStore = AndroidKeyStoreBridge.inMemoryForTesting(wrappingKey),
            transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer tok" }),
            mlsOptInProvider = { true },
        )
        sdkManager.setActiveClientForTesting(client, did, eligible = true)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val params = mockk<WorkerParameters>(relaxed = true)
        val worker = MLSSyncWorker(context, params, sdkManager)

        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        verify(exactly = 1) { client.listConversations(null, 200u) }
        verify(exactly = 1) { client.listRequests("incomingPending") }
        verify(exactly = 0) { client.getGroupMetadata(any()) }
    }
}
