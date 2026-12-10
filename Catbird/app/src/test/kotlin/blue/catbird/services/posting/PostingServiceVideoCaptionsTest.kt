package blue.catbird.services.posting

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostVideo
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtoLink
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyFeedPostEmbedUnion
import blue.catbird.petrel.generated.AppBskyVideoGetUploadLimitsOutput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.getUploadLimits
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PostingServiceVideoCaptionsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val sessionManager = mockk<SessionManager>()
    private val context = mockk<Context>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>(relaxed = true)
    private val captionUploader = mockk<VideoCaptionUploader>()
    private val videoUploader = mockk<VideoServiceUploader>()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var postingService: PostingService

    private val videoBlob = Blob(ref = ATProtoLink("bafkreivideo"), mimeType = "video/mp4", size = 4096)

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyVideoGetUploadLimitsKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyVideoUploadVideoKt")
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice",
                accessToken = "access",
                refreshToken = "refresh",
                email = "alice@example.com",
                handle = "alice.bsky.social",
            )
        every { context.contentResolver } returns contentResolver
        every { contentResolver.openInputStream(any()) } answers {
            FileInputStream(File(requireNotNull(firstArg<Uri>().path)))
        }
        postingService =
            PostingService(
                atProtoClient = atProtoClient,
                facetDetector = mockk(relaxed = true),
                sessionManager = sessionManager,
                json = json,
                httpClient = mockk(relaxed = true),
                context = context,
                captionUploader = captionUploader,
                videoUploader = videoUploader,
            )
    }

    private fun vttFile(
        name: String,
        body: String,
    ): String {
        val file = tmp.newFile(name)
        file.writeText(body)
        return Uri.fromFile(file).toString()
    }

    private fun captureCreateRecord(): MutableList<ComAtprotoRepoCreateRecordInput> {
        val captured = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo
                .createRecord(capture(captured))
        } returns
            ATProtoResponse(
                responseCode = 200,
                data =
                    ComAtprotoRepoCreateRecordOutput(
                        uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/cc"),
                        cid = CID("bafyrecc"),
                    ),
            )
        return captured
    }

    @Test
    fun `createPost uploads each caption once and embeds its blob under its language`() =
        runTest {
            val enBody =
                """
                WEBVTT

                00:00.000 --> 00:01.000
                Hello

                """.trimIndent()
            val esBody =
                """
                WEBVTT

                00:00.000 --> 00:01.000
                Hola

                """.trimIndent()
            val enBlob = Blob(ref = ATProtoLink("bafkreicaptionen"), mimeType = "text/vtt", size = enBody.length)
            val esBlob = Blob(ref = ATProtoLink("bafkreicaptiones"), mimeType = "text/vtt", size = esBody.length)
            coEvery { captionUploader.upload(match { String(it) == enBody }) } returns enBlob
            coEvery { captionUploader.upload(match { String(it) == esBody }) } returns esBlob
            val captured = captureCreateRecord()

            val draft =
                DraftPost(
                    text = "Captioned",
                    video =
                        PostVideo(
                            uri = Uri.parse("file:///video.mp4"),
                            durationMs = 10_000L,
                            width = 1080,
                            height = 1920,
                            captions =
                                listOf(
                                    VideoCaption(lang = "en", vttUri = vttFile("en.vtt", enBody)),
                                    VideoCaption(lang = "es", vttUri = vttFile("es.vtt", esBody)),
                                ),
                            preUploadedBlob = videoBlob,
                        ),
                )

            assertTrue(postingService.createPost(draft).isSuccess)

            coVerify(exactly = 2) { captionUploader.upload(any()) }
            coVerify(exactly = 1) { captionUploader.upload(match { String(it) == enBody }) }
            coVerify(exactly = 1) { captionUploader.upload(match { String(it) == esBody }) }
            val record = json.decodeFromJsonElement<AppBskyFeedPost>(captured.single().record)
            val embed = (record.embed as AppBskyFeedPostEmbedUnion.Video).value
            assertEquals(videoBlob, embed.video)
            val captions = requireNotNull(embed.captions)
            assertEquals(listOf("en", "es"), captions.map { it.lang.toString() })
            assertEquals(enBlob, captions[0].file)
            assertEquals(esBlob, captions[1].file)
        }

    @Test
    fun `createPost fails instead of dropping a caption whose upload failed`() =
        runTest {
            coEvery { captionUploader.upload(any()) } throws Exception("HTTP 500")
            captureCreateRecord()

            val draft =
                DraftPost(
                    text = "Captioned",
                    video =
                        PostVideo(
                            uri = Uri.parse("file:///video.mp4"),
                            durationMs = 10_000L,
                            width = 1080,
                            height = 1920,
                            captions = listOf(VideoCaption(lang = "en", vttUri = vttFile("en.vtt", "WEBVTT\n"))),
                            preUploadedBlob = videoBlob,
                        ),
                )

            assertFalse(postingService.createPost(draft).isSuccess)
            coVerify(exactly = 0) {
                atProtoClient.com.atproto.repo
                    .createRecord(any())
            }
        }

    @Test
    fun `createPost rejects a caption file over 20000 bytes without uploading it`() =
        runTest {
            coEvery { captionUploader.upload(any()) } returns videoBlob
            captureCreateRecord()
            val oversized = "WEBVTT\n" + "x".repeat(20_000)

            val draft =
                DraftPost(
                    text = "Captioned",
                    video =
                        PostVideo(
                            uri = Uri.parse("file:///video.mp4"),
                            durationMs = 10_000L,
                            width = 1080,
                            height = 1920,
                            captions = listOf(VideoCaption(lang = "en", vttUri = vttFile("big.vtt", oversized))),
                            preUploadedBlob = videoBlob,
                        ),
                )

            assertFalse(postingService.createPost(draft).isSuccess)
            coVerify(exactly = 0) { captionUploader.upload(any()) }
        }

    @Test
    fun `uploadVideo respects the service remaining daily byte allowance`() =
        runTest {
            val bytes = ByteArray(2048)
            val videoUri = mockk<Uri>()
            every { contentResolver.openInputStream(videoUri) } answers { ByteArrayInputStream(bytes) }
            every { context.cacheDir } returns tmp.root
            coEvery { videoUploader.getUploadLimits() } returns
                AppBskyVideoGetUploadLimitsOutput(canUpload = true, remainingDailyBytes = 1024)

            val result =
                runCatching {
                    postingService.uploadVideo(PostVideo(uri = videoUri, durationMs = 5_000L, width = 1, height = 1))
                }

            // The allowance check throws before any byte is sent.
            assertTrue(result.exceptionOrNull()?.message?.contains("remaining daily upload allowance") == true)
            coVerify(exactly = 0) { videoUploader.uploadMultipart(any(), any(), any(), any()) }
        }
}
