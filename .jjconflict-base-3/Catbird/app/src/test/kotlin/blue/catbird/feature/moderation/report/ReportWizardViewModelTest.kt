package blue.catbird.feature.moderation.report

import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.LabelerSubscriptionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
        reasonTypes: List<ComAtprotoModerationDefsReasonType>? = null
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
        isRegionallyMandated = false
    )

    private lateinit var viewModel: ReportWizardViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { labelerSubscriptionService.myLabelers } returns labelersFlow
        labelersFlow.value = listOf(
            sampleLabeler(BSKY_MODERATION_DID, "bsky.app"),
            sampleLabeler("did:plc:thirdparty", "thirdparty.mod")
        )
        viewModel = ReportWizardViewModel(moderationRepository, labelerSubscriptionService)
        viewModel.setSubject(ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/1", "cid123"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `csam reason restricts labeler choice to bluesky`() = runTest {
        viewModel.selectCategory("childSafety")
        viewModel.selectOption(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYCSAM)

        val s = viewModel.state.value
        assertEquals(listOf(true), s.eligibleLabelers.map { it.isAppLabeler })
        assertNotNull(s.labeler)
        assertEquals(BSKY_MODERATION_DID, s.labeler?.did)
    }

    @Test
    fun `selecting other category auto selects option and opens details`() = runTest {
        viewModel.selectCategory("other")

        val s = viewModel.state.value
        assertEquals("other", s.category?.key)
        assertEquals(ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONOTHER, s.option?.reason)
        assertTrue(s.detailsOpen)
    }

    @Test
    fun `submit calls repository with mapped reason and subject`() = runTest {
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
                modToolMeta = any()
            )
        }
        assertTrue(viewModel.state.value.done)
    }
}
