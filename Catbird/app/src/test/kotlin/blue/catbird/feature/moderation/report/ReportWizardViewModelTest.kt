package blue.catbird.feature.moderation.report

import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.LabelerSubscriptionService
import blue.catbird.services.moderation.LabelerView
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReportWizardViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val moderationRepository = mockk<ModerationRepository>(relaxed = true)
    private val labelerSubscriptionService = mockk<LabelerSubscriptionService>()
    private val labelersFlow = MutableStateFlow<List<LabelerView>>(emptyList())

    private fun sampleLabeler(
        did: String = BSKY_MODERATION_DID,
        handle: String = "bsky.app",
        reasonTypes: List<ComAtprotoModerationDefsReasonType>? = null,
    ) = LabelerView(
        uri = "at://$did/app.bsky.labeler.service/self",
        did = did,
        handle = handle,
        displayName = "Service",
        description = null,
        avatarUrl = null,
        likeCount = 0,
        likeUri = null,
        labelValues = emptyList(),
        definitions = emptyList(),
        reasonTypes = reasonTypes,
        subjectTypes = null,
        subjectCollections = null,
        isAppLabeler = did == BSKY_MODERATION_DID,
        isRegionallyMandated = false,
    )

    private lateinit var viewModel: ReportWizardViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { labelerSubscriptionService.myLabelers } returns labelersFlow
        labelersFlow.value =
            listOf(
                sampleLabeler(BSKY_MODERATION_DID, "bsky.app"),
                sampleLabeler("did:plc:thirdparty", "thirdparty.mod"),
            )
        viewModel = ReportWizardViewModel(moderationRepository, labelerSubscriptionService)
        viewModel.setSubject(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `csam reason restricts labeler choice to bluesky`() =
        runTest {
            viewModel.selectCategory("childSafety")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYCSAM)

            val s = viewModel.state.value
            assertEquals(listOf(true), s.eligibleLabelers.map { it.isAppLabeler })
            assertNotNull(s.labeler)
            assertEquals(BSKY_MODERATION_DID, s.labeler?.did)
        }

    @Test
    fun `selecting other category auto selects option and opens details`() =
        runTest {
            viewModel.selectCategory("other")

            val s = viewModel.state.value
            assertEquals("other", s.category?.key)
            assertEquals(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONOTHER, s.option?.reason)
            assertTrue(s.detailsOpen)
        }

    @Test
    fun `submit calls repository with mapped reason and subject`() =
        runTest {
            coEvery { moderationRepository.createReport(any(), any(), any(), any(), any()) } returns Result.success(Unit)

            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            viewModel.selectLabeler(sampleLabeler(BSKY_MODERATION_DID, "bsky.app"))
            viewModel.setDetails("Spam post")
            viewModel.submit()
            testDispatcher.scheduler.advanceUntilIdle()

            coVerify {
                moderationRepository.createReport(
                    reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                    subject = any(),
                    reason = "Spam post",
                    labelerDid = null,
                    modToolMeta = any(),
                )
            }
            assertTrue(viewModel.state.value.done)
        }

    @Test
    fun `resetForSession clears completed report state across consecutive reports`() =
        runTest {
            coEvery { moderationRepository.createReport(any(), any(), any(), any(), any()) } returns Result.success(Unit)
            val firstSubject = ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123")
            val secondSubject = ReportSubject.Post("at://did:plc:456/app.bsky.feed.post/2", "cid456")

            viewModel.resetForSession(firstSubject, videoTimestampSeconds = 42)
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            viewModel.selectLabeler(sampleLabeler(BSKY_MODERATION_DID, "bsky.app"))
            viewModel.setDetails("First spam post")
            viewModel.setIncludeVideoTimestamp(true)
            viewModel.submit()
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue(viewModel.state.value.done)

            // Dismiss and reopen for the same subject
            viewModel.reset()
            viewModel.resetForSession(firstSubject, videoTimestampSeconds = null)
            val sameSubjectState = viewModel.state.value
            assertEquals(1, sameSubjectState.step)
            assertFalse(sameSubjectState.done)
            assertEquals(firstSubject, sameSubjectState.subject)
            assertNull(sameSubjectState.category)
            assertNull(sameSubjectState.option)
            assertNull(sameSubjectState.nciiIsDepicted)
            assertTrue(sameSubjectState.eligibleLabelers.isEmpty())
            assertNull(sameSubjectState.labeler)
            assertEquals("", sameSubjectState.details)
            assertFalse(sameSubjectState.detailsOpen)
            assertFalse(sameSubjectState.includeVideoTimestamp)
            assertNull(sameSubjectState.videoTimestampSeconds)
            assertFalse(sameSubjectState.isSubmitting)
            assertNull(sameSubjectState.error)
            assertFalse(sameSubjectState.isLoadingLabelers)
            assertNull(sameSubjectState.labelerLoadError)

            // Reopen for a different subject
            viewModel.resetForSession(secondSubject, videoTimestampSeconds = 10)
            val secondSubjectState = viewModel.state.value
            assertEquals(1, secondSubjectState.step)
            assertFalse(secondSubjectState.done)
            assertEquals(secondSubject, secondSubjectState.subject)
            assertEquals(10, secondSubjectState.videoTimestampSeconds)
        }

    @Test
    fun `entering step 3 with empty labelers triggers refresh and hydrates reactively`() =
        runTest {
            val refreshGate = CompletableDeferred<Result<Unit>>()
            labelersFlow.value = emptyList()
            coEvery { labelerSubscriptionService.refreshLabelers() } coAnswers { refreshGate.await() }

            viewModel.resetForSession(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)

            val loadingState = viewModel.state.value
            assertEquals(3, loadingState.step)
            assertTrue(loadingState.isLoadingLabelers)
            assertNull(loadingState.labelerLoadError)

            // Simulate reactive hydration completing
            val hydrated =
                listOf(
                    sampleLabeler(BSKY_MODERATION_DID, "moderation.bsky.app"),
                    sampleLabeler("did:plc:community", "community.mod"),
                )
            labelersFlow.value = hydrated
            refreshGate.complete(Result.success(Unit))
            testDispatcher.scheduler.advanceUntilIdle()

            val readyState = viewModel.state.value
            assertEquals(3, readyState.step)
            assertFalse(readyState.isLoadingLabelers)
            assertNull(readyState.labelerLoadError)
            assertEquals(2, readyState.eligibleLabelers.size)
            coVerify(exactly = 1) { labelerSubscriptionService.refreshLabelers() }
        }

    @Test
    fun `failed labeler refresh falls back to Bluesky Moderation Service and supports retry and submit`() =
        runTest {
            labelersFlow.value = emptyList()
            coEvery { labelerSubscriptionService.refreshLabelers() } returns Result.failure(RuntimeException("Offline"))
            coEvery { moderationRepository.createReport(any(), any(), any(), any(), any()) } returns Result.success(Unit)

            viewModel.resetForSession(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            testDispatcher.scheduler.advanceUntilIdle()

            val failedState = viewModel.state.value
            assertEquals(3, failedState.step)
            assertFalse(failedState.isLoadingLabelers)
            assertNotNull(failedState.labelerLoadError)
            assertEquals(1, failedState.eligibleLabelers.size)
            val fallback = failedState.eligibleLabelers.first()
            assertEquals(BSKY_MODERATION_DID, fallback.did)
            assertEquals("moderation.bsky.app", fallback.handle)
            assertEquals("Bluesky Moderation Service", fallback.displayName)
            assertTrue(fallback.isAppLabeler)

            // User can select fallback and submit with labelerDid = null
            viewModel.selectLabeler(fallback)
            assertEquals(4, viewModel.state.value.step)
            viewModel.submit()
            testDispatcher.scheduler.advanceUntilIdle()

            coVerify {
                moderationRepository.createReport(
                    reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                    subject = any(),
                    reason = null,
                    labelerDid = null,
                    modToolMeta = null,
                )
            }
            assertTrue(viewModel.state.value.done)
        }

    @Test
    fun `retryLoadLabelers recovers after initial refresh failure`() =
        runTest {
            labelersFlow.value = emptyList()
            coEvery { labelerSubscriptionService.refreshLabelers() } returns Result.failure(RuntimeException("Offline"))

            viewModel.resetForSession(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            testDispatcher.scheduler.advanceUntilIdle()
            assertNotNull(viewModel.state.value.labelerLoadError)

            val hydrated =
                listOf(
                    sampleLabeler(BSKY_MODERATION_DID, "moderation.bsky.app"),
                    sampleLabeler("did:plc:community", "community.mod"),
                )
            coEvery { labelerSubscriptionService.refreshLabelers() } coAnswers {
                labelersFlow.value = hydrated
                Result.success(Unit)
            }

            viewModel.retryLoadLabelers()
            testDispatcher.scheduler.advanceUntilIdle()

            val recovered = viewModel.state.value
            assertEquals(3, recovered.step)
            assertFalse(recovered.isLoadingLabelers)
            assertNull(recovered.labelerLoadError)
            assertEquals(2, recovered.eligibleLabelers.size)
        }

    @Test
    fun `zero eligible labelers after filtering falls back to Bluesky Moderation Service`() =
        runTest {
            labelersFlow.value = listOf(sampleLabeler("did:plc:thirdparty", "thirdparty.mod"))

            viewModel.resetForSession(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
            viewModel.selectCategory("childSafety")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYCSAM)

            val state = viewModel.state.value
            assertEquals(3, state.step)
            assertNull(state.labelerLoadError)
            assertEquals(1, state.eligibleLabelers.size)
            assertEquals(BSKY_MODERATION_DID, state.eligibleLabelers.first().did)
            assertTrue(state.eligibleLabelers.first().isAppLabeler)
        }

    @Test
    fun `goBack from step 4 returns to step 1 for single-labeler other reports and step 2 for non-other reports`() =
        runTest {
            labelersFlow.value = listOf(sampleLabeler(BSKY_MODERATION_DID, "moderation.bsky.app"))

            // Other category: skips Step 2 and auto-advances to Step 4 -> goBack returns to Step 1
            viewModel.resetForSession(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
            viewModel.selectCategory("other")
            assertEquals(4, viewModel.state.value.step)
            assertEquals(1, viewModel.state.value.eligibleLabelers.size)

            viewModel.goBack()
            val afterOtherBack = viewModel.state.value
            assertEquals(1, afterOtherBack.step)
            assertNull(afterOtherBack.category)
            assertNull(afterOtherBack.option)

            // Non-other category: Step 1 -> Step 2 -> auto-advances to Step 4 -> goBack returns to Step 2
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            assertEquals(4, viewModel.state.value.step)
            assertEquals(1, viewModel.state.value.eligibleLabelers.size)

            viewModel.goBack()
            val afterNonOtherBack = viewModel.state.value
            assertEquals(2, afterNonOtherBack.step)
            assertEquals("misleading", afterNonOtherBack.category?.key)
        }

    @Test
    fun `reset cancels in-flight labeler refresh so stale failure does not overwrite new session`() =
        runTest {
            val refreshGate = CompletableDeferred<Result<Unit>>()
            labelersFlow.value = emptyList()
            coEvery { labelerSubscriptionService.refreshLabelers() } coAnswers { refreshGate.await() }

            viewModel.resetForSession(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            assertTrue(viewModel.state.value.isLoadingLabelers)

            // Dismiss and open a new session before the first refresh finishes
            val secondSubject = ReportSubject.Post("at://did:plc:456/app.bsky.feed.post/2", "cid456")
            viewModel.resetForSession(secondSubject)
            refreshGate.complete(Result.failure(RuntimeException("Stale network failure")))
            testDispatcher.scheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(1, state.step)
            assertEquals(secondSubject, state.subject)
            assertFalse(state.isLoadingLabelers)
            assertNull(state.labelerLoadError)
        }

    @Test
    fun `duplicate submit only calls createReport once and stale completion after resetForSession leaves new session untouched`() =
        runTest {
            val firstSubmitGate = CompletableDeferred<Result<Unit>>()
            val secondSubmitGate = CompletableDeferred<Result<Unit>>()
            var submitCount = 0
            coEvery { moderationRepository.createReport(any(), any(), any(), any(), any()) } coAnswers {
                submitCount++
                if (submitCount == 1) firstSubmitGate.await() else secondSubmitGate.await()
            }

            val firstSubject = ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123")
            val secondSubject = ReportSubject.Post("at://did:plc:456/app.bsky.feed.post/2", "cid456")
            val thirdSubject = ReportSubject.Post("at://did:plc:789/app.bsky.feed.post/3", "cid789")

            // Rapid double-tap on submit() while in-flight only fires createReport once
            viewModel.resetForSession(firstSubject)
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            viewModel.selectLabeler(sampleLabeler(BSKY_MODERATION_DID, "bsky.app"))

            viewModel.submit()
            assertTrue(viewModel.state.value.isSubmitting)
            viewModel.submit()
            testDispatcher.scheduler.runCurrent()

            coVerify(exactly = 1) {
                moderationRepository.createReport(any(), any(), any(), any(), any())
            }

            // Reset to a new session before the first submission succeeds
            viewModel.resetForSession(secondSubject)
            firstSubmitGate.complete(Result.success(Unit))
            testDispatcher.scheduler.advanceUntilIdle()

            val afterStaleSuccess = viewModel.state.value
            assertEquals(1, afterStaleSuccess.step)
            assertEquals(secondSubject, afterStaleSuccess.subject)
            assertFalse(afterStaleSuccess.done)
            assertFalse(afterStaleSuccess.isSubmitting)
            assertNull(afterStaleSuccess.error)

            // Reset to a third session before a second in-flight submission fails
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            viewModel.selectLabeler(sampleLabeler(BSKY_MODERATION_DID, "bsky.app"))
            viewModel.submit()
            testDispatcher.scheduler.runCurrent()

            viewModel.resetForSession(thirdSubject)
            secondSubmitGate.complete(Result.failure(RuntimeException("Stale submit failure")))
            testDispatcher.scheduler.advanceUntilIdle()

            val afterStaleFailure = viewModel.state.value
            assertEquals(1, afterStaleFailure.step)
            assertEquals(thirdSubject, afterStaleFailure.subject)
            assertFalse(afterStaleFailure.done)
            assertFalse(afterStaleFailure.isSubmitting)
            assertNull(afterStaleFailure.error)
        }

    @Test
    fun `submit after done does not invoke createReport again`() =
        runTest {
            coEvery { moderationRepository.createReport(any(), any(), any(), any(), any()) } returns Result.success(Unit)

            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            viewModel.selectLabeler(sampleLabeler(BSKY_MODERATION_DID, "bsky.app"))

            viewModel.submit()
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue(viewModel.state.value.done)

            viewModel.submit()
            testDispatcher.scheduler.advanceUntilIdle()

            coVerify(exactly = 1) {
                moderationRepository.createReport(any(), any(), any(), any(), any())
            }
        }

    @Test
    fun `convoMessage subject restricts eligible labelers to app labeler and auto-advances to step 4`() =
        runTest {
            val convoSubject =
                ReportSubject.ConvoMessage(
                    convoId = "convo-1",
                    messageId = "msg-1",
                    senderDid = "did:plc:sender",
                )
            viewModel.resetForSession(convoSubject)
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)

            val state = viewModel.state.value
            assertEquals(4, state.step)
            assertEquals(1, state.eligibleLabelers.size)
            assertTrue(state.eligibleLabelers.first().isAppLabeler)
            assertEquals(BSKY_MODERATION_DID, state.labeler?.did)
        }

    @Test
    fun `submit failure stays on step 4 with inline error, preserves details, and succeeds on retry`() =
        runTest {
            val convoSubject =
                ReportSubject.ConvoMessage(
                    convoId = "convo-1",
                    messageId = "msg-1",
                    senderDid = "did:plc:sender",
                )
            coEvery {
                moderationRepository.createReport(any(), any(), any(), any(), any())
            } returns Result.failure(RuntimeException("Network timeout"))

            viewModel.resetForSession(convoSubject)
            viewModel.selectCategory("misleading")
            viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM)
            viewModel.setDetails("Repeated unsolicited links")

            viewModel.submit()
            testDispatcher.scheduler.advanceUntilIdle()

            val failedState = viewModel.state.value
            assertEquals(4, failedState.step)
            assertFalse(failedState.isSubmitting)
            assertFalse(failedState.done)
            assertNotNull(failedState.error)
            assertEquals("Repeated unsolicited links", failedState.details)

            coEvery {
                moderationRepository.createReport(any(), any(), any(), any(), any())
            } returns Result.success(Unit)

            viewModel.submit()
            testDispatcher.scheduler.advanceUntilIdle()

            val succeededState = viewModel.state.value
            assertTrue(succeededState.done)
            assertFalse(succeededState.isSubmitting)
            assertNull(succeededState.error)
            coVerify(exactly = 2) {
                moderationRepository.createReport(
                    reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONMISLEADINGSPAM,
                    subject = convoSubject,
                    reason = "Repeated unsolicited links",
                    labelerDid = null,
                    modToolMeta = null,
                )
            }
        }
}
