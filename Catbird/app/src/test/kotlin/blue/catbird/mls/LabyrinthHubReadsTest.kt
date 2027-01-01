package blue.catbird.mls

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LabyrinthHubReadsTest {
    @Test
    fun `tab rows clear on failures cancellation or a new client and ignore superseded responses`() =
        runTest {
            val manager = mockk<MlsSdkManager>()
            val revision = MutableStateFlow(1L)
            val bundle = mockk<PasskeyBundleView>()
            val pairing = mockk<PendingOtcSessionInfo>()
            every { manager.deviceSessionRevision } returns revision
            every { manager.clientOrNull() } returns mockk<CatbirdMlsClient>()
            every { manager.listPasskeyBundlesForRpId(any()) } returns listOf(bundle)
            every { manager.listPendingOtcSessions() } returns listOf(pairing)
            val reads = LabyrinthHubReads(manager, backgroundScope, StandardTestDispatcher(testScheduler))

            fun refresh() {
                reads.refreshPasskeyBundles()
                reads.refreshPendingOtcSessions()
                runCurrent()
            }
            refresh()
            assertEquals(listOf(bundle), reads.compatiblePasskeyBundles.value)
            assertEquals(listOf(pairing), reads.pendingOtcSessions.value)
            revision.value++
            runCurrent()
            assertNull(reads.compatiblePasskeyBundles.value)
            assertTrue(reads.pendingOtcSessions.value.isEmpty())
            refresh()
            every { manager.listPasskeyBundlesForRpId(any()) } throws IllegalStateException("offline")
            every { manager.listPendingOtcSessions() } throws CancellationException()
            refresh()
            assertNull(reads.compatiblePasskeyBundles.value)
            assertTrue(reads.pendingOtcSessions.value.isEmpty())
            every { manager.listPendingOtcSessions() } answers {
                revision.value++
                listOf(pairing)
            }
            reads.refreshPendingOtcSessions()
            runCurrent()
            assertTrue(reads.pendingOtcSessions.value.isEmpty())
        }
}
