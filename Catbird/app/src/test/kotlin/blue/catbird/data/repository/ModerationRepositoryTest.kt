package blue.catbird.data.repository

import blue.catbird.util.recordFixtureCid
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyGraphGetMutesOutput
import blue.catbird.petrel.generated.ComAtprotoModerationCreateReportOutput
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.petrel.generated.getMutes
import blue.catbird.petrel.network.NetworkService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModerationRepositoryTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val networkService = mockk<NetworkService>(relaxed = true)

    private lateinit var repo: ModerationRepository

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyGraphGetMutesKt")
        every { atProtoClient.networkService } returns networkService
        every { authRepository.authState } returns MutableStateFlow(AuthState.Authenticated("did:plc:me"))
        every { accountManager.currentDid } returns MutableStateFlow("did:plc:me")
        repo = ModerationRepositoryImpl(atProtoClient, authRepository, accountManager)
    }

    @Test
    fun `createReport to labeler sets atproto-proxy header`() = runTest {
        val capturedHeaders = io.mockk.slot<Map<String, String>>()
        coEvery {
            networkService.performRequestInternal<ComAtprotoModerationCreateReportOutput>(
                typeInfo = any(),
                method = "POST",
                endpoint = "com.atproto.moderation.createReport",
                queryParams = any(),
                headers = capture(capturedHeaders),
                body = any(),
                queryItems = any()
            )
        } returns ATProtoResponse(
            responseCode = 200,
            data = mockk<ComAtprotoModerationCreateReportOutput>(relaxed = true)
        )

        val result = repo.createReport(
            reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL,
            subject = ReportSubject.Post("at://did:plc:a/app.bsky.feed.post/1", recordFixtureCid("reported post")),
            reason = null,
            labelerDid = "did:plc:labeler",
            modToolMeta = null
        )
        if (result.isFailure) {
            org.junit.Assert.fail("createReport failed: ${result.exceptionOrNull()?.stackTraceToString()}")
        }
        assertTrue(result.isSuccess)
        assertEquals("did:plc:labeler#atproto_labeler", capturedHeaders.captured["atproto-proxy"])
    }

    @Test
    fun `getMutedAccounts maps typed profile views`() = runTest {
        coEvery { atProtoClient.app.bsky.graph.getMutes(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyGraphGetMutesOutput(
                mutes = listOf(
                    mockk<AppBskyActorDefsProfileView>(relaxed = true) {
                        every { did } returns blue.catbird.petrel.core.types.DID.parse("did:plc:muted1")
                        every { handle } returns blue.catbird.petrel.core.types.Handle("muted1.bsky.social")
                        every { displayName } returns "Muted User"
                        every { avatar } returns null
                    }
                ),
                cursor = "cursor123"
            )
        )

        val res = repo.getMutedAccounts().getOrThrow()
        assertEquals(1, res.profiles.size)
        assertEquals("did:plc:muted1", res.profiles[0].did)
        assertEquals("cursor123", res.cursor)
    }
}
