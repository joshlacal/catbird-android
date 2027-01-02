package blue.catbird.workers

import android.content.Context
import android.os.Build
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.MLSInitializer
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MLSForegroundWorkerLifecycleTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSdkManagerAndClient(): Pair<MlsSdkManager, CatbirdMlsClient> {
        val handleClosed = AtomicBoolean(false)
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        every { client.isHandleClosed() } answers { handleClosed.get() }
        every { client.prepareForBackground() } answers {
            handleClosed.set(true)
            mockk(relaxed = true)
        }
        every { client.resumeFromBackground() } answers {
            handleClosed.set(false)
        }
        every { client.listConversations(null, 200u) } returns emptyList()
        every { client.listRequests("incomingPending") } returns emptyList()

        val wrappingKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sdkManager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder(),
                databasesDir = tempFolder.newFolder(),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(wrappingKey),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer tok" }),
                mlsOptInProvider = { true },
            )
        sdkManager.setActiveClientForTesting(client, "did:plc:alice", eligible = true)
        return sdkManager to client
    }

    @Test
    fun `MLSSyncWorker and MLSKeyPackageRefreshWorker never close SQLCipher while app is foregrounded`() =
        runTest {
            val (sdkManager, client) = createSdkManagerAndClient()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val authRepo = mockk<AuthRepository>(relaxed = true)
            every { authRepo.authState } returns MutableStateFlow(AuthState.Loading)
            val context = ApplicationProvider.getApplicationContext<Context>()
            val owner = mockk<LifecycleOwner>(relaxed = true)

            val initializer = MLSInitializer(authRepo, sdkManager, context, dispatcher)
            initializer.onStart(owner)
            testScheduler.advanceUntilIdle()
            assertTrue(sdkManager.isAppForegroundedForTesting())
            assertFalse(client.isHandleClosed())

            val params = mockk<WorkerParameters>(relaxed = true)
            val syncResult = MLSSyncWorker(context, params, sdkManager).doWork()
            val kpResult = MLSKeyPackageRefreshWorker(context, params, sdkManager).doWork()

            assertEquals(ListenableWorker.Result.success(), syncResult)
            assertEquals(ListenableWorker.Result.success(), kpResult)
            assertFalse("SQLCipher handle must stay open while foregrounded", client.isHandleClosed())
            verify(exactly = 0) { client.prepareForBackground() }

            // Backgrounding after workers finish closes SQLCipher cleanly once.
            initializer.onStop(owner)
            testScheduler.advanceUntilIdle()
            assertTrue(client.isHandleClosed())
            verify(exactly = 1) { client.prepareForBackground() }
        }

    @Test
    fun `worker started in background does not close SQLCipher if app foregrounds before worker finishes`() =
        runTest {
            val (sdkManager, client) = createSdkManagerAndClient()
            // Start in background with closed handle.
            sdkManager.prepareForBackground()
            assertTrue(client.isHandleClosed())

            val syncEntered = CountDownLatch(1)
            val releaseSync = CountDownLatch(1)
            every { client.sync() } answers {
                syncEntered.countDown()
                check(releaseSync.await(5, TimeUnit.SECONDS)) { "Timed out waiting for foreground transition" }
                1u
            }

            val dispatcher = StandardTestDispatcher(testScheduler)
            val authRepo = mockk<AuthRepository>(relaxed = true)
            every { authRepo.authState } returns MutableStateFlow(AuthState.Loading)
            val context = ApplicationProvider.getApplicationContext<Context>()
            val owner = mockk<LifecycleOwner>(relaxed = true)
            val initializer = MLSInitializer(authRepo, sdkManager, context, dispatcher)

            var workerResult: ListenableWorker.Result? = null
            val workerThread =
                thread {
                    val worker = MLSSyncWorker(context, mockk(relaxed = true), sdkManager)
                    workerResult = kotlinx.coroutines.runBlocking { worker.doWork() }
                }

            assertTrue(syncEntered.await(5, TimeUnit.SECONDS))
            // App enters foreground on main thread BEFORE ioDispatcher even runs transitionJob!
            initializer.onStart(owner)
            releaseSync.countDown()
            workerThread.join(5_000L)

            assertEquals(ListenableWorker.Result.success(), workerResult)
            // Even before transitionJob finishes, finishing worker saw foreground=true and kept DB open!
            assertFalse("Finishing worker must not close newly foregrounded DB", client.isHandleClosed())
            // Only the initial setup prepareForBackground ran; worker teardown skipped it.
            verify(exactly = 1) { client.prepareForBackground() }

            testScheduler.advanceUntilIdle()
            assertFalse(client.isHandleClosed())
        }

    @Test
    fun `overlapping background workers keep SQLCipher open until last worker finishes`() =
        runTest {
            val (sdkManager, client) = createSdkManagerAndClient()
            sdkManager.prepareForBackground()
            assertTrue(client.isHandleClosed())

            val syncEntered = CountDownLatch(1)
            val allowSyncFinish = CountDownLatch(1)
            every { client.sync() } answers {
                syncEntered.countDown()
                check(allowSyncFinish.await(5, TimeUnit.SECONDS))
                1u
            }

            val context = ApplicationProvider.getApplicationContext<Context>()
            val syncThread =
                thread {
                    val worker = MLSSyncWorker(context, mockk(relaxed = true), sdkManager)
                    kotlinx.coroutines.runBlocking { worker.doWork() }
                }

            assertTrue(syncEntered.await(5, TimeUnit.SECONDS))
            assertEquals(1, sdkManager.activeBackgroundLeaseCountForTesting())

            // Second worker runs and completes while MLSSyncWorker is still inside sync().
            val kpResult = MLSKeyPackageRefreshWorker(context, mockk(relaxed = true), sdkManager).doWork()
            assertEquals(ListenableWorker.Result.success(), kpResult)
            assertFalse(
                "Finishing sibling worker must not close SQLCipher while MLSSyncWorker still holds a lease",
                client.isHandleClosed(),
            )

            allowSyncFinish.countDown()
            syncThread.join(5_000L)
            assertEquals(0, sdkManager.activeBackgroundLeaseCountForTesting())
            assertTrue("Last background worker releasing its lease must close SQLCipher", client.isHandleClosed())
        }

    @Test
    fun `onStop while worker is active defers prepareForBackground until worker finishes and awaits auth job`() =
        runTest {
            val (sdkManager, client) = createSdkManagerAndClient()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val authGate = CompletableDeferred<Unit>()
            val authState = MutableStateFlow<AuthState>(AuthState.Authenticated(did = "did:plc:alice"))
            val authRepo = mockk<AuthRepository>(relaxed = true)
            every { authRepo.authState } returns authState
            coEvery { authRepo.refreshMLSEligibility("did:plc:alice") } coAnswers {
                authGate.await()
            }

            val context = ApplicationProvider.getApplicationContext<Context>()
            val owner = mockk<LifecycleOwner>(relaxed = true)
            val initializer = MLSInitializer(authRepo, sdkManager, context, dispatcher)

            initializer.onStart(owner)
            testScheduler.advanceUntilIdle()
            assertFalse(client.isHandleClosed())

            // Hold an active background worker lease when onStop arrives.
            val lease = checkNotNull(sdkManager.acquireBackgroundWorkLease(refreshStateOnResume = false))
            initializer.onStop(owner)
            testScheduler.runCurrent()

            // Auth eligibility job hasn't completed yet -> prepareForBackground has not closed handle.
            assertFalse(client.isHandleClosed())
            authGate.complete(Unit)
            testScheduler.advanceUntilIdle()

            // Foreground is now false, but activeBackgroundLease == 1 still holds DB open for worker!
            assertFalse(sdkManager.isAppForegroundedForTesting())
            assertFalse("SQLCipher must remain open until in-flight worker lease closes", client.isHandleClosed())

            // Worker finishes -> closes handle cleanly.
            val closeDeferred = async { lease.close() }
            closeDeferred.await()
            assertTrue(client.isHandleClosed())
        }

    @Test
    fun `concurrent worker release racing foreground resume never leaves SQLCipher closed`() {
        repeat(150) { round ->
            val (sdkManager, client) = createSdkManagerAndClient()
            sdkManager.prepareForBackground()
            val lease = checkNotNull(sdkManager.acquireBackgroundWorkLease(refreshStateOnResume = false))
            assertFalse(client.isHandleClosed())

            val barrier = CyclicBarrier(2)
            val workerFinish =
                thread {
                    barrier.await()
                    lease.close()
                }
            val appForeground =
                thread {
                    barrier.await()
                    sdkManager.onAppForegroundChanged(true)
                    sdkManager.resumeFromBackground(refreshState = false)
                }
            workerFinish.join()
            appForeground.join()

            assertFalse(
                "Round $round: SQLCipher handle must always end OPEN after concurrent worker finish + foreground resume",
                client.isHandleClosed(),
            )
        }
    }
}
