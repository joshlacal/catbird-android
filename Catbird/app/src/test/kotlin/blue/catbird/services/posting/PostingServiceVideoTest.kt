package blue.catbird.services.posting

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.QuoteRef
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtoLink
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.AppBskyEmbedRecordWithMediaMediaUnion
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyFeedPostEmbedUnion
import blue.catbird.petrel.generated.AppBskyVideoDefsJobStatus
import blue.catbird.petrel.generated.AppBskyVideoGetJobStatusOutput
import blue.catbird.petrel.generated.AppBskyVideoGetJobStatusParameters
import blue.catbird.petrel.generated.AppBskyVideoGetUploadLimitsOutput
import blue.catbird.petrel.generated.AppBskyVideoUploadVideoOutput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.getJobStatus
import blue.catbird.petrel.generated.getUploadLimits
import blue.catbird.petrel.generated.uploadVideo
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class PostingServiceVideoTest {
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val facetDetector = mockk<FacetDetector>(relaxed = true)
    private val sessionManager = mockk<SessionManager>()
    private val context = mockk<Context>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var postingService: PostingService

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyVideoGetUploadLimitsKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyVideoUploadVideoKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyVideoGetJobStatusKt")

        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice",
                accessToken = "access",
                refreshToken = "refresh",
                email = "alice@example.com",
                handle = "alice.bsky.social",
            )
        every { context.contentResolver } returns contentResolver

        postingService =
            PostingService(
                atProtoClient = atProtoClient,
                facetDetector = facetDetector,
                sessionManager = sessionManager,
                json = json,
                httpClient = mockk(relaxed = true),
                context = context,
            )
    }

    @Test
    fun `uploadVideo throws when upload limits prevent uploading`() =
        runTest {
            coEvery {
                atProtoClient.app.bsky.video
                    .getUploadLimits()
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyVideoGetUploadLimitsOutput(
                            canUpload = false,
                            message = "Daily video quota exceeded",
                        ),
                )

            val video =
                PostVideo(
                    uri = mockk(),
                    durationMs = 10_000L,
                    width = 1280,
                    height = 720,
                )

            try {
                postingService.uploadVideo(video)
                fail("Expected uploadVideo to throw")
            } catch (e: Exception) {
                assertTrue(e.message?.contains("Daily video quota exceeded") == true)
            }
        }

    @Test
    fun `uploadVideo successfully polls job status and returns blob with progress reports`() =
        runTest {
            val videoBytes = "sample video payload".toByteArray()
            val videoUri = mockk<Uri>()
            every { contentResolver.openInputStream(videoUri) } answers { ByteArrayInputStream(videoBytes) }

            val targetBlob =
                Blob(
                    ref = ATProtoLink("bafkreivideo123"),
                    mimeType = "video/mp4",
                    size = videoBytes.size,
                )

            // 1. Upload limits allow
            coEvery {
                atProtoClient.app.bsky.video
                    .getUploadLimits()
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyVideoGetUploadLimitsOutput(canUpload = true),
                )

            // 2. Initial upload returns jobId with state "processing"
            coEvery {
                atProtoClient.app.bsky.video
                    .uploadVideo(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyVideoUploadVideoOutput(
                            jobStatus =
                                AppBskyVideoDefsJobStatus(
                                    jobId = "job-xyz-123",
                                    did = DID.parse("did:plc:alice"),
                                    state = "processing",
                                    progress = 10,
                                ),
                        ),
                )

            // 3. Polling returns completed on second check
            var pollCount = 0
            coEvery {
                atProtoClient.app.bsky.video
                    .getJobStatus(AppBskyVideoGetJobStatusParameters(jobId = "job-xyz-123"))
            } answers {
                pollCount++
                if (pollCount == 1) {
                    ATProtoResponse(
                        responseCode = 200,
                        data =
                            AppBskyVideoGetJobStatusOutput(
                                jobStatus =
                                    AppBskyVideoDefsJobStatus(
                                        jobId = "job-xyz-123",
                                        did = DID.parse("did:plc:alice"),
                                        state = "processing",
                                        progress = 60,
                                    ),
                            ),
                    )
                } else {
                    ATProtoResponse(
                        responseCode = 200,
                        data =
                            AppBskyVideoGetJobStatusOutput(
                                jobStatus =
                                    AppBskyVideoDefsJobStatus(
                                        jobId = "job-xyz-123",
                                        did = DID.parse("did:plc:alice"),
                                        state = "completed",
                                        progress = 100,
                                        blob = targetBlob,
                                    ),
                            ),
                    )
                }
            }

            val progressUpdates = mutableListOf<Float>()
            val video =
                PostVideo(
                    uri = videoUri,
                    durationMs = 25_000L,
                    width = 1920,
                    height = 1080,
                    sizeBytes = videoBytes.size.toLong(),
                )

            val resultBlob = postingService.uploadVideo(video, onProgress = { progressUpdates.add(it) })

            assertEquals(targetBlob, resultBlob)
            assertTrue(progressUpdates.isNotEmpty())
            assertEquals(1.0f, progressUpdates.last(), 0.001f)
        }

    @Test
    fun `uploadVideo throws when job status fails`() =
        runTest {
            val videoBytes = "sample video payload".toByteArray()
            val videoUri = mockk<Uri>()
            every { contentResolver.openInputStream(videoUri) } answers { ByteArrayInputStream(videoBytes) }

            coEvery {
                atProtoClient.app.bsky.video
                    .getUploadLimits()
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyVideoGetUploadLimitsOutput(canUpload = true),
                )

            coEvery {
                atProtoClient.app.bsky.video
                    .uploadVideo(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyVideoUploadVideoOutput(
                            jobStatus =
                                AppBskyVideoDefsJobStatus(
                                    jobId = "job-failed-123",
                                    did = DID.parse("did:plc:alice"),
                                    state = "processing",
                                ),
                        ),
                )

            coEvery {
                atProtoClient.app.bsky.video
                    .getJobStatus(AppBskyVideoGetJobStatusParameters(jobId = "job-failed-123"))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyVideoGetJobStatusOutput(
                            jobStatus =
                                AppBskyVideoDefsJobStatus(
                                    jobId = "job-failed-123",
                                    did = DID.parse("did:plc:alice"),
                                    state = "failed",
                                    error = "InvalidCodec",
                                ),
                        ),
                )

            val video =
                PostVideo(
                    uri = videoUri,
                    durationMs = 15_000L,
                    width = 1280,
                    height = 720,
                )

            try {
                postingService.uploadVideo(video)
                fail("Expected uploadVideo to throw on failed job status")
            } catch (e: Exception) {
                assertTrue(e.message?.contains("InvalidCodec") == true)
            }
        }

    @Test
    fun `createPost with video builds AppBskyEmbedVideo embed`() =
        runTest {
            val videoBytes = "video content".toByteArray()
            val videoUri = mockk<Uri>()
            every { contentResolver.openInputStream(videoUri) } answers { ByteArrayInputStream(videoBytes) }

            val targetBlob =
                Blob(
                    ref = ATProtoLink("bafkreiblobvideo"),
                    mimeType = "video/mp4",
                    size = videoBytes.size,
                )

            coEvery {
                atProtoClient.app.bsky.video
                    .getUploadLimits()
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyVideoGetUploadLimitsOutput(canUpload = true),
                )

            coEvery {
                atProtoClient.app.bsky.video
                    .uploadVideo(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyVideoUploadVideoOutput(
                            jobStatus =
                                AppBskyVideoDefsJobStatus(
                                    jobId = "job-completed",
                                    did = DID.parse("did:plc:alice"),
                                    state = "completed",
                                    blob = targetBlob,
                                ),
                        ),
                )

            val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
            coEvery {
                atProtoClient.com.atproto.repo
                    .createRecord(capture(capturedInputs))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/video-rkey"),
                            cid = CID("bafyrevideopost"),
                        ),
                )

            val draft =
                DraftPost(
                    text = "Video post",
                    video =
                        PostVideo(
                            uri = videoUri,
                            durationMs = 30_000L,
                            width = 1920,
                            height = 1080,
                            altText = "Video caption",
                        ),
                )

            val result = postingService.createPost(draft)
            assertTrue(result.isSuccess)
            assertEquals("at://did:plc:alice/app.bsky.feed.post/video-rkey", result.getOrNull())

            assertEquals(1, capturedInputs.size)
            val postRecord = json.decodeFromJsonElement<AppBskyFeedPost>(capturedInputs[0].record)
            assertNotNull(postRecord.embed)
            assertTrue(postRecord.embed is AppBskyFeedPostEmbedUnion.Video)

            val videoEmbed = (postRecord.embed as AppBskyFeedPostEmbedUnion.Video).value
            assertEquals(targetBlob, videoEmbed.video)
            assertEquals("Video caption", videoEmbed.alt)
            assertEquals(1920L, videoEmbed.aspectRatio?.width)
            assertEquals(1080L, videoEmbed.aspectRatio?.height)
        }

    @Test
    fun `createPost with video and quote builds RecordWithMedia containing Video media embed`() =
        runTest {
            val videoBytes = "video content".toByteArray()
            val videoUri = mockk<Uri>()
            every { contentResolver.openInputStream(videoUri) } answers { ByteArrayInputStream(videoBytes) }

            val targetBlob =
                Blob(
                    ref = ATProtoLink("bafkreiblobvideoquote"),
                    mimeType = "video/mp4",
                    size = videoBytes.size,
                )

            coEvery {
                atProtoClient.app.bsky.video
                    .getUploadLimits()
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyVideoGetUploadLimitsOutput(canUpload = true),
                )

            coEvery {
                atProtoClient.app.bsky.video
                    .uploadVideo(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyVideoUploadVideoOutput(
                            jobStatus =
                                AppBskyVideoDefsJobStatus(
                                    jobId = "job-quote-completed",
                                    did = DID.parse("did:plc:alice"),
                                    state = "completed",
                                    blob = targetBlob,
                                ),
                        ),
                )

            val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
            coEvery {
                atProtoClient.com.atproto.repo
                    .createRecord(capture(capturedInputs))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/video-quote-rkey"),
                            cid = CID("bafyrevidequotepost"),
                        ),
                )

            val draft =
                DraftPost(
                    text = "Video quote post",
                    quoteTo =
                        QuoteRef(
                            uri = "at://did:plc:bob/app.bsky.feed.post/quoted-post",
                            cid = "bafyrequotedpost",
                            authorHandle = "bob.bsky.social",
                        ),
                    video =
                        PostVideo(
                            uri = videoUri,
                            durationMs = 20_000L,
                            width = 1280,
                            height = 720,
                            altText = "Video quote caption",
                        ),
                )

            val result = postingService.createPost(draft)
            assertTrue(result.isSuccess)

            assertEquals(1, capturedInputs.size)
            val postRecord = json.decodeFromJsonElement<AppBskyFeedPost>(capturedInputs[0].record)
            assertNotNull(postRecord.embed)
            assertTrue(postRecord.embed is AppBskyFeedPostEmbedUnion.RecordWithMedia)

            val recordWithMedia = (postRecord.embed as AppBskyFeedPostEmbedUnion.RecordWithMedia).value
            assertEquals(
                "at://did:plc:bob/app.bsky.feed.post/quoted-post",
                recordWithMedia.record.record.uri
                    .toString(),
            )
            assertTrue(recordWithMedia.media is AppBskyEmbedRecordWithMediaMediaUnion.Video)

            val videoEmbed = (recordWithMedia.media as AppBskyEmbedRecordWithMediaMediaUnion.Video).value
            assertEquals(targetBlob, videoEmbed.video)
            assertEquals("Video quote caption", videoEmbed.alt)
        }

    @Test
    fun `createPost reuses the composer pre-uploaded video blob without uploading again`() =
        runTest {
            val preUploaded = Blob(ref = ATProtoLink("bafkreipreuploaded"), mimeType = "video/mp4", size = 4096)
            val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
            coEvery {
                atProtoClient.com.atproto.repo
                    .createRecord(capture(capturedInputs))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoRepoCreateRecordOutput(
                            uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/reuse"),
                            cid = CID("bafyrereuse"),
                        ),
                )

            val draft =
                DraftPost(
                    text = "Reused",
                    video =
                        PostVideo(
                            uri = mockk(),
                            durationMs = 10_000L,
                            width = 1080,
                            height = 1920,
                            preUploadedBlob = preUploaded,
                        ),
                )

            assertTrue(postingService.createPost(draft).isSuccess)
            io.mockk.coVerify(exactly = 0) {
                atProtoClient.app.bsky.video
                    .uploadVideo(any())
            }
            io.mockk.coVerify(exactly = 0) {
                atProtoClient.app.bsky.video
                    .getUploadLimits()
            }
            val postRecord = json.decodeFromJsonElement<AppBskyFeedPost>(capturedInputs.single().record)
            assertEquals(preUploaded, (postRecord.embed as AppBskyFeedPostEmbedUnion.Video).value.video)
        }

    @Test
    fun `video blob codec round trips full blobs and rejects legacy cid strings`() {
        val blob = Blob(ref = ATProtoLink("bafkreiround"), mimeType = "video/mp4", size = 77)
        assertEquals(blob, VideoBlobCodec.decode(VideoBlobCodec.encode(blob)))
        org.junit.Assert.assertNull(VideoBlobCodec.decode("bafyblobcid"))
        org.junit.Assert.assertNull(VideoBlobCodec.decode("null"))
        org.junit.Assert.assertNull(VideoBlobCodec.decode(""))
        org.junit.Assert.assertNull(VideoBlobCodec.decode("{\"mimeType\":\"video/mp4\",\"size\":0}"))
    }
}
