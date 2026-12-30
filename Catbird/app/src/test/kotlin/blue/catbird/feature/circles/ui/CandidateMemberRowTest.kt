package blue.catbird.feature.circles.ui

import android.content.Context
import android.os.Build
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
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
import blue.catbird.theme.CatbirdTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class CandidateMemberRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val dispatcher = StandardTestDispatcher()
    private val ownerDid = "did:plc:ownercircle111111111"
    private val peerDid = "did:plc:peercircle2222222222"
    private val spaceUri = "space://$ownerDid/blue.catbird.circle.encrypted/3l7circle1111aa"
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun preliminarySuccessThenFinalFailureUpdatesLabelAndRejectsSelection() {
        val pdsGate = CompletableDeferred<Unit>()
        val vm = buildViewModel(pdsGate, CircleRecipientCheck(canReceiveKey = false, reason = "Missing key package"))
        val selected = mutableStateListOf<CircleMemberProfile>()
        setCandidateRowContent(vm, selected)

        dispatcher.scheduler.runCurrent()
        vm.searchCandidates("peer", requireEncrypted = true)
        dispatcher.scheduler.advanceTimeBy(300L)
        dispatcher.scheduler.runCurrent()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.misc_checking_encrypted_keys)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertDoesNotExist()
        compose.onNode(hasClickAction()).assertIsNotEnabled()

        pdsGate.complete(Unit)
        dispatcher.scheduler.runCurrent()
        compose.waitForIdle()

        val preliminaryResults = vm.state.value.candidateResults
        assertEquals(CircleEligibilityStatus.Preliminary, preliminaryResults.single().eligibilityStatus)
        compose.onNodeWithText(context.getString(R.string.misc_select_to_verify_encrypted_keys)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertDoesNotExist()
        compose.onNode(hasClickAction()).assertIsEnabled().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.misc_verifying_encrypted_keys)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertDoesNotExist()
        compose.onNode(hasClickAction()).assertIsNotEnabled()
        assertTrue(selected.isEmpty())

        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()

        val failedResults = vm.state.value.candidateResults
        assertEquals(CircleEligibilityStatus.Ineligible, failedResults.single().eligibilityStatus)
        compose.onNodeWithText("Encrypted key check: Missing key package").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertDoesNotExist()
        compose.onNode(hasClickAction()).assertIsNotEnabled()
        assertTrue(selected.isEmpty())
    }

    @Test
    fun verifiedLabelAppearsAndCandidateSelectsOnlyAfterConfirmationSucceeds() {
        val pdsGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        val vm = buildViewModel(pdsGate, CircleRecipientCheck(canReceiveKey = true, reason = null))
        val selected = mutableStateListOf<CircleMemberProfile>()
        setCandidateRowContent(vm, selected)

        dispatcher.scheduler.runCurrent()
        vm.searchCandidates("peer", requireEncrypted = true)
        dispatcher.scheduler.advanceTimeBy(300L)
        dispatcher.scheduler.runCurrent()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.misc_select_to_verify_encrypted_keys)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertDoesNotExist()
        assertTrue(selected.isEmpty())

        compose.onNode(hasClickAction()).assertIsEnabled().performClick()
        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()

        val verifiedResults = vm.state.value.candidateResults
        assertEquals(CircleEligibilityStatus.Verified, verifiedResults.single().eligibilityStatus)
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertIsDisplayed()
        assertEquals(listOf(peerDid), selected.map { it.did })
    }

    @Test
    fun reselectingDeselectedCandidateReverifiesAndRejectsWhenNowUnavailable() {
        val pdsGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        val vm =
            buildViewModel(
                pdsGate = pdsGate,
                recipientChecks =
                    listOf(
                        CircleRecipientCheck(canReceiveKey = true, reason = null),
                        CircleRecipientCheck(canReceiveKey = false, reason = "Device keys rotated"),
                    ),
            )
        val selected = mutableStateListOf<CircleMemberProfile>()
        setCandidateRowContent(vm, selected)

        dispatcher.scheduler.runCurrent()
        vm.searchCandidates("peer", requireEncrypted = true)
        dispatcher.scheduler.advanceTimeBy(300L)
        dispatcher.scheduler.runCurrent()
        compose.waitForIdle()

        compose.onNode(hasClickAction()).assertIsEnabled().performClick()
        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()
        assertEquals(listOf(peerDid), selected.map { it.did })
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertIsDisplayed()

        compose.onNode(hasClickAction()).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertTrue(selected.isEmpty())

        compose.onNode(hasClickAction()).assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.misc_verifying_encrypted_keys)).assertIsDisplayed()
        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()

        val afterReselect = vm.state.value.candidateResults
        assertEquals(CircleEligibilityStatus.Ineligible, afterReselect.single().eligibilityStatus)
        compose.onNodeWithText("Encrypted key check: Device keys rotated").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.misc_encrypted_keys_verified)).assertDoesNotExist()
        compose.onNode(hasClickAction()).assertIsNotEnabled()
        assertTrue(selected.isEmpty())
    }

    private fun setCandidateRowContent(
        vm: CirclesViewModel,
        selected: MutableList<CircleMemberProfile>,
    ) {
        compose.setContent {
            CatbirdTheme {
                val state by vm.state.collectAsState()
                val candidate = state.candidateResults.firstOrNull()
                if (candidate != null) {
                    val isPicked = selected.any { it.did == candidate.did }
                    CandidateMemberRow(
                        candidate = candidate,
                        isSelected = isPicked,
                        isVerifying = candidate.did in state.verifyingCandidateDids,
                        requireEncrypted = true,
                        onToggle = {
                            toggleCandidateSelection(
                                selected = selected,
                                candidate = candidate,
                                isPicked = isPicked,
                                requireEncrypted = true,
                                maxSelection = 150,
                                onVerifyCandidate = vm.verifyCandidate,
                            )
                        },
                    )
                }
            }
        }
    }

    private fun buildViewModel(
        pdsGate: CompletableDeferred<Unit>,
        recipientCheck: CircleRecipientCheck,
    ): CirclesViewModel = buildViewModel(pdsGate, listOf(recipientCheck))

    private fun buildViewModel(
        pdsGate: CompletableDeferred<Unit>,
        recipientChecks: List<CircleRecipientCheck>,
    ): CirclesViewModel {
        val pds = "https://pds.example".toHttpUrl()
        val transport = mockk<CircleReadTransport>(relaxed = true)
        coEvery { transport.authorPds(peerDid) } returns pds
        coEvery { transport.mailboxRecord(peerDid, pds, "self") } coAnswers {
            pdsGate.await()
            CircleRawJson.parse("""{"ok":true}""".encodeToByteArray())
        }
        coEvery { transport.hasPublishedCollectionRecords(peerDid, pds, "blue.catbird.chat.device") } returns true

        val client = mockk<CatbirdMlsClient>(relaxed = true)
        every { client.checkCircleKeyRecipient(peerDid) } returnsMany recipientChecks
        val mls = mockk<MlsSdkManager>(relaxed = true)
        every { mls.activeCircleClient(ownerDid) } returns client

        val search = mockk<SearchRepository>()
        coEvery { search.searchActorsTypeahead("peer", 15) } returns
            Result.success(listOf(TypeaheadProfile(peerDid, "peer.bsky.social", "Peer", null)))

        val auth = mockk<AuthRepository>(relaxed = true)
        every { auth.authState } returns MutableStateFlow(AuthState.Authenticated(ownerDid))
        every { auth.scopeUpgradeVersion } returns MutableStateFlow(0L)

        val readRepo = mockk<CircleReadRepository>(relaxed = true)
        coEvery { readRepo.capabilities(ownerDid) } returns CircleAvailability.Available
        coEvery { readRepo.capabilitiesDetail(ownerDid) } returns CircleCapabilitiesInfo(CircleAvailability.Available)
        coEvery { readRepo.list(ownerDid, any()) } returns
            CirclePage(listOf(CircleInfo(spaceUri, "Close Friends", true, "circle1", ownerDid, 1)), null)
        coEvery { readRepo.feed(ownerDid, spaceUri, any()) } returns
            CirclePage(listOf(CirclePostItem("at://$ownerDid/blue.catbird.circle.post/3l7post", null, null)), null)

        val writeRepo = CircleWriteRepository(transport, mls, search, dispatcher)
        return CirclesViewModel(
            repository = readRepo,
            auth = auth,
            handle = SavedStateHandle(mapOf("space" to spaceUri)),
            writeRepository = writeRepo,
            moderationRepository = mockk(relaxed = true),
            blockCoordinator = mockk(relaxed = true),
            mlsSdkManager = mls,
        )
    }
}
