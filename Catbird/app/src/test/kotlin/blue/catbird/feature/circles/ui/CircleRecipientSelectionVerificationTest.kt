package blue.catbird.feature.circles.ui

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleCapabilitiesInfo
import blue.catbird.feature.circles.data.CircleEligibilityStatus
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CircleMemberProfile
import blue.catbird.feature.circles.data.CirclePage
import blue.catbird.feature.circles.data.CirclePostItem
import blue.catbird.feature.circles.data.CircleRawJson
import blue.catbird.feature.circles.data.CircleReadRepository
import blue.catbird.feature.circles.data.CircleReadTransport
import blue.catbird.feature.circles.data.CircleWriteRepository
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleRecipientCheck
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class CircleRecipientSelectionVerificationTest {
    private val dispatcher = StandardTestDispatcher()
    private val ownerDid = "did:plc:owner1111111111111111111"
    private val otherAccountDid = "did:plc:other9999999999999999999"
    private val peerDid = "did:plc:peer22222222222222222222"
    private val spaceUri = "at:space/$ownerDid/blue.catbird.circle.encrypted/3l7circ2222aa"
    private val circleId = "3kcircleid22a"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun secondSelectionRunsFreshRecipientCheckWhenReadyChangesToUnavailable() =
        runTest(dispatcher) {
            val transport = buildEligibleTransport(peerDid)
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            every { client.checkCircleKeyRecipient(peerDid) } returnsMany
                listOf(
                    CircleRecipientCheck(canReceiveKey = true, reason = null),
                    CircleRecipientCheck(canReceiveKey = false, reason = "Device keys rotated"),
                )
            val vm = buildViewModelWithClient(transport, client)
            runCurrent()

            vm.searchCandidates("peer", requireEncrypted = true)
            advanceTimeBy(300L)
            runCurrent()
            val preliminaryResults = vm.state.value.candidateResults
            val preliminary = preliminaryResults.single()
            assertEquals(CircleEligibilityStatus.Preliminary, preliminary.eligibilityStatus)

            val selected = mutableListOf<CircleMemberProfile>()
            vm.verifyCandidate(preliminary) { selected += it }
            runCurrent()
            assertEquals(listOf(peerDid), selected.map { it.did })
            val verifiedResults = vm.state.value.candidateResults
            val verified = verifiedResults.single()
            assertEquals(CircleEligibilityStatus.Verified, verified.eligibilityStatus)
            assertTrue(verified.isEncryptedEligible)

            selected.clear()
            vm.verifyCandidate(verified) { selected += it }
            runCurrent()
            assertTrue(selected.isEmpty())
            val afterReselectResults = vm.state.value.candidateResults
            val afterReselect = afterReselectResults.single()
            assertEquals(CircleEligibilityStatus.Ineligible, afterReselect.eligibilityStatus)
            assertEquals("Encrypted key check: Device keys rotated", afterReselect.eligibilityNote)
            assertFalse(afterReselect.isEncryptedEligible)

            verify(exactly = 2) { client.checkCircleKeyRecipient(peerDid) }
            coVerify(exactly = 1) { transport.authorPds(peerDid) }
            coVerify(exactly = 1) { transport.mailboxRecord(peerDid, any(), "self") }
            coVerify(exactly = 1) { transport.hasPublishedCollectionRecords(peerDid, any(), "blue.catbird.chat.device") }
        }

    @Test
    fun secondSelectionRunsFreshRecipientCheckWhenUnavailableChangesToReady() =
        runTest(dispatcher) {
            val transport = buildEligibleTransport(peerDid)
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            every { client.checkCircleKeyRecipient(peerDid) } returnsMany
                listOf(
                    CircleRecipientCheck(canReceiveKey = false, reason = "Missing key package"),
                    CircleRecipientCheck(canReceiveKey = true, reason = null),
                )
            val vm = buildViewModelWithClient(transport, client)
            runCurrent()

            vm.searchCandidates("peer", requireEncrypted = true)
            advanceTimeBy(300L)
            runCurrent()
            val firstPreliminaryResults = vm.state.value.candidateResults
            val firstPreliminary = firstPreliminaryResults.single()

            val selected = mutableListOf<CircleMemberProfile>()
            vm.verifyCandidate(firstPreliminary) { selected += it }
            runCurrent()
            assertTrue(selected.isEmpty())
            val failedResults = vm.state.value.candidateResults
            assertEquals(CircleEligibilityStatus.Ineligible, failedResults.single().eligibilityStatus)

            vm.searchCandidates("peer", requireEncrypted = true)
            advanceTimeBy(300L)
            runCurrent()
            val secondPreliminaryResults = vm.state.value.candidateResults
            val secondPreliminary = secondPreliminaryResults.single()
            assertEquals(CircleEligibilityStatus.Preliminary, secondPreliminary.eligibilityStatus)

            vm.verifyCandidate(secondPreliminary) { selected += it }
            runCurrent()
            assertEquals(listOf(peerDid), selected.map { it.did })
            val verifiedResults = vm.state.value.candidateResults
            val verified = verifiedResults.single()
            assertEquals(CircleEligibilityStatus.Verified, verified.eligibilityStatus)
            assertNull(verified.eligibilityNote)

            verify(exactly = 2) { client.checkCircleKeyRecipient(peerDid) }
            coVerify(exactly = 1) { transport.authorPds(peerDid) }
            coVerify(exactly = 1) { transport.mailboxRecord(peerDid, any(), "self") }
            coVerify(exactly = 1) { transport.hasPublishedCollectionRecords(peerDid, any(), "blue.catbird.chat.device") }
        }

    @Test
    fun simultaneousWrapChecksCoalesceWhileInFlightThenRunAfreshAfterCompletion() =
        runTest(dispatcher) {
            val repo =
                CircleWriteRepository(
                    transport = buildEligibleTransport(peerDid),
                    mls = mockk(relaxed = true),
                    searchRepository = mockk(relaxed = true),
                    io = dispatcher,
                )
            val invocations = AtomicInteger(0)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val key = ownerDid to peerDid

            val first =
                async {
                    repo.caches.coalesceWrapCheck(key) {
                        invocations.incrementAndGet()
                        started.complete(Unit)
                        release.await()
                        null
                    }
                }
            started.await()
            val second =
                async {
                    repo.caches.coalesceWrapCheck(key) {
                        invocations.incrementAndGet()
                        "should not run concurrently"
                    }
                }
            runCurrent()
            release.complete(Unit)
            assertNull(first.await())
            assertNull(second.await())
            assertEquals(1, invocations.get())

            val third =
                repo.caches.coalesceWrapCheck(key) {
                    invocations.incrementAndGet()
                    "Key rotated"
                }
            assertEquals("Key rotated", third)
            assertEquals(2, invocations.get())
        }

    @Test
    fun staleVerificationCallbackAfterAccountChangeCannotAddCandidate() =
        runTest(dispatcher) {
            val authState = MutableStateFlow<AuthState>(AuthState.Authenticated(ownerDid))
            val auth = mockk<AuthRepository>(relaxed = true)
            every { auth.authState } returns authState
            every { auth.scopeUpgradeVersion } returns MutableStateFlow(0L)

            val candidate = CircleMemberProfile(peerDid, "peer.bsky.social", eligibilityStatus = CircleEligibilityStatus.Preliminary)
            val verifyGate = CompletableDeferred<Unit>()
            val writer = mockk<CircleWriteRepository>(relaxed = true)
            coEvery { writer.searchCandidates(ownerDid, "peer", emptySet()) } returns listOf(candidate)
            coEvery { writer.checkPeerEligibility(ownerDid, any(), false) } returns candidate
            coEvery { writer.checkPeerEligibility(ownerDid, any(), true) } coAnswers {
                verifyGate.await()
                candidate.copy(eligibilityStatus = CircleEligibilityStatus.Verified, eligibilityNote = null)
            }
            val vm = buildViewModelWithWriter(auth, writer)
            runCurrent()

            vm.searchCandidates("peer", requireEncrypted = true)
            advanceTimeBy(300L)
            runCurrent()

            val selected = mutableListOf<CircleMemberProfile>()
            val initialResults = vm.state.value.candidateResults
            vm.verifyCandidate(initialResults.single()) { selected += it }
            runCurrent()

            authState.value = AuthState.Authenticated(otherAccountDid)
            runCurrent()
            verifyGate.complete(Unit)
            runCurrent()

            val finalState = vm.state.value
            assertTrue("Stale verification after account change must not add candidate", selected.isEmpty())
            assertTrue(finalState.candidateResults.isEmpty())
            assertTrue(finalState.verifyingCandidateDids.isEmpty())
        }

    @Test
    fun staleVerificationReturningSynchronouslyAfterAccountChangeCannotAddCandidate() =
        runTest(dispatcher) {
            val authState = MutableStateFlow<AuthState>(AuthState.Authenticated(ownerDid))
            val auth = mockk<AuthRepository>(relaxed = true)
            every { auth.authState } returns authState
            every { auth.scopeUpgradeVersion } returns MutableStateFlow(0L)

            val candidate = CircleMemberProfile(peerDid, "peer.bsky.social", eligibilityStatus = CircleEligibilityStatus.Preliminary)
            val writer = mockk<CircleWriteRepository>(relaxed = true)
            coEvery { writer.searchCandidates(ownerDid, "peer", emptySet()) } returns listOf(candidate)
            coEvery { writer.checkPeerEligibility(ownerDid, any(), false) } returns candidate
            coEvery { writer.checkPeerEligibility(ownerDid, any(), true) } coAnswers {
                authState.value = AuthState.Authenticated(otherAccountDid)
                candidate.copy(eligibilityStatus = CircleEligibilityStatus.Verified, eligibilityNote = null)
            }
            val vm = buildViewModelWithWriter(auth, writer)
            runCurrent()

            vm.searchCandidates("peer", requireEncrypted = true)
            advanceTimeBy(300L)
            runCurrent()

            val selected = mutableListOf<CircleMemberProfile>()
            val initialResults = vm.state.value.candidateResults
            vm.verifyCandidate(initialResults.single()) { selected += it }
            runCurrent()

            assertTrue("Callback after account change before cancellation must not add candidate", selected.isEmpty())
            assertEquals(otherAccountDid, vm.state.value.ownerDid)
        }

    private fun buildEligibleTransport(targetDid: String): CircleReadTransport {
        val pds = "https://pds.example".toHttpUrl()
        val transport = mockk<CircleReadTransport>(relaxed = true)
        coEvery { transport.authorPds(targetDid) } returns pds
        coEvery { transport.mailboxRecord(targetDid, pds, "self") } returns CircleRawJson.parse("""{"ok":true}""".encodeToByteArray())
        coEvery { transport.hasPublishedCollectionRecords(targetDid, pds, "blue.catbird.chat.device") } returns true
        return transport
    }

    private fun buildViewModelWithClient(
        transport: CircleReadTransport,
        client: CatbirdMlsClient,
    ): CirclesViewModel {
        val mls = mockk<MlsSdkManager>(relaxed = true)
        every { mls.activeCircleClient(ownerDid) } returns client
        val search = mockk<SearchRepository>()
        coEvery { search.searchActorsTypeahead("peer", 15) } returns
            Result.success(listOf(TypeaheadProfile(peerDid, "peer.bsky.social", "Peer", null)))
        val repo = CircleWriteRepository(transport, mls, search, dispatcher)
        val auth = mockk<AuthRepository>(relaxed = true)
        every { auth.authState } returns MutableStateFlow<AuthState>(AuthState.Authenticated(ownerDid))
        every { auth.scopeUpgradeVersion } returns MutableStateFlow(0L)
        return buildViewModelWithWriter(auth, repo)
    }

    private fun buildViewModelWithWriter(
        auth: AuthRepository,
        writer: CircleWriteRepository,
    ): CirclesViewModel {
        val readRepo = mockk<CircleReadRepository>(relaxed = true)
        coEvery { readRepo.capabilitiesDetail(any()) } returns
            CircleCapabilitiesInfo(CircleAvailability.Available, supportsImages = false)
        coEvery { readRepo.list(any(), any()) } returns
            CirclePage(listOf(CircleInfo(spaceUri, "Close Friends", true, circleId, ownerDid)), null)
        coEvery { readRepo.feed(any(), any(), any()) } returns
            CirclePage(listOf(CirclePostItem("at://$ownerDid/blue.catbird.circle.post/3l7post", null, null)), null)
        return CirclesViewModel(
            repository = readRepo,
            auth = auth,
            handle = SavedStateHandle(mapOf("space" to spaceUri)),
            writeRepository = writer,
            moderationRepository = mockk(relaxed = true),
            blockCoordinator = mockk(relaxed = true),
            mlsSdkManager = mockk(relaxed = true),
        )
    }
}
