package blue.catbird.services.posting

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostImage
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleOutput
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesOutput
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobInput
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobOutput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.generated.resolveHandle
import blue.catbird.petrel.generated.uploadBlob
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PostingServiceConcurrencyTest {
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val httpClient = mockk<OkHttpClient>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var facetDetector: FacetDetector
    private lateinit var postingService: PostingService

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleKt")

        every { context.contentResolver } returns contentResolver
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:author1",
                handle = "author.bsky.social",
                accessToken = "jwt",
                refreshToken = "rjwt",
                email = "author@example.com",
            )

        facetDetector = FacetDetector(atProtoClient)
        postingService =
            PostingService(
                atProtoClient = atProtoClient,
                facetDetector = facetDetector,
                sessionManager = sessionManager,
                json = json,
                httpClient = httpClient,
                context = context,
            )
    }

    private val tagWidthByName =
        mapOf(
            "img0" to 16,
            "img1" to 24,
            "img2" to 32,
            "img3" to 40,
            "slow1" to 48,
            "bad" to 56,
        )

    private fun createMinimalJpeg(
        width: Int,
        height: Int = 16,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun tagFromCompressedJpeg(bytes: ByteArray): String {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return tagWidthByName.entries.first { it.value == options.outWidth }.key
    }

    @Test
    fun `publishThread uploads images and resolves mentions concurrently preserving exact image order`() =
        runBlocking {
            // 4 images across 2 posts + 4 distinct handles -> 8 network calls of 300ms each.
            // Sequential would take >= 2400ms; bounded concurrent (4 network + 4 handle) finishes far faster.
            val perCallDelayMs = 300L
            val activeUploads = AtomicInteger(0)
            val peakUploads = AtomicInteger(0)
            val handleCalls = AtomicInteger(0)
            val jpegByTag =
                mapOf(
                    "img0" to createMinimalJpeg(tagWidthByName.getValue("img0")),
                    "img1" to createMinimalJpeg(tagWidthByName.getValue("img1")),
                    "img2" to createMinimalJpeg(tagWidthByName.getValue("img2")),
                    "img3" to createMinimalJpeg(tagWidthByName.getValue("img3")),
                )

            every { contentResolver.openInputStream(any()) } answers {
                val tag = firstArg<Uri>().toString().substringAfterLast("/")
                ByteArrayInputStream(jpegByTag.getValue(tag))
            }

            coEvery {
                atProtoClient.com.atproto.identity
                    .resolveHandle(any())
            } coAnswers {
                handleCalls.incrementAndGet()
                delay(perCallDelayMs)
                val params = secondArg<ComAtprotoIdentityResolveHandleParameters>()
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoIdentityResolveHandleOutput(
                            did = DID.parse("did:plc:${params.handle.toString().substringBefore('.')}"),
                        ),
                )
            }

            coEvery {
                atProtoClient.com.atproto.repo
                    .uploadBlob(any())
            } coAnswers {
                val current = activeUploads.incrementAndGet()
                peakUploads.accumulateAndGet(current, ::maxOf)
                val input = secondArg<ComAtprotoRepoUploadBlobInput>()
                val tag = tagFromCompressedJpeg(input.data)
                // Reverse delay so earlier images finish later — proves index ordering is preserved!
                val extraDelay =
                    when (tag) {
                        "img0" -> 60L
                        "img1" -> 30L
                        else -> 0L
                    }
                delay(perCallDelayMs + extraDelay)
                activeUploads.decrementAndGet()
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        ComAtprotoRepoUploadBlobOutput(
                            blob = Blob(cid = "bafy_$tag", mimeType = "image/jpeg", size = input.data.size),
                        ),
                )
            }

            val writesSlot = slot<ComAtprotoRepoApplyWritesInput>()
            coEvery {
                atProtoClient.com.atproto.repo
                    .applyWrites(capture(writesSlot))
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = ComAtprotoRepoApplyWritesOutput(),
                )

            val request =
                ThreadPublishRequest(
                    posts =
                        listOf(
                            DraftPost(
                                text = "Post 1 @u1.test @u2.test",
                                images =
                                    listOf(
                                        PostImage(uri = Uri.parse("file:///img0"), altText = "Zero"),
                                        PostImage(uri = Uri.parse("file:///img1"), altText = "One"),
                                    ),
                            ),
                            DraftPost(
                                text = "Post 2 @u2.test @u3.test @u4.test",
                                images =
                                    listOf(
                                        PostImage(uri = Uri.parse("file:///img2"), altText = "Two"),
                                        PostImage(uri = Uri.parse("file:///img3"), altText = "Three"),
                                    ),
                            ),
                        ),
                )

            val startMs = System.currentTimeMillis()
            val result = postingService.publishThread(request)
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
            // u2.test deduplicated across posts => 4 unique handles
            assertEquals(4, handleCalls.get())
            assertTrue(
                "Peak upload concurrency (${peakUploads.get()}) must be in 2..4",
                peakUploads.get() in 2..PostingService.MAX_CONCURRENT_NETWORK_REQUESTS,
            )
            // Sequential = 8 * 300ms + 90ms = 2490ms; parallel must be well under 2000ms
            assertTrue("Expected parallel publish < 2000ms, took ${elapsedMs}ms", elapsedMs < 2000L)

            // Verify exact image order and single applyWrites call
            val writes = writesSlot.captured.writes.filterIsInstance<ComAtprotoRepoApplyWritesInputWritesUnion.Create>()
            assertEquals(2, writes.size)

            val post0Images =
                writes[0]
                    .value.value.jsonObject["embed"]!!
                    .jsonObject["images"]!!
                    .jsonArray
            assertEquals("Zero", post0Images[0].jsonObject["alt"]!!.jsonPrimitive.content)
            assertEquals("One", post0Images[1].jsonObject["alt"]!!.jsonPrimitive.content)

            val post1Images =
                writes[1]
                    .value.value.jsonObject["embed"]!!
                    .jsonObject["images"]!!
                    .jsonArray
            assertEquals("Two", post1Images[0].jsonObject["alt"]!!.jsonPrimitive.content)
            assertEquals("Three", post1Images[1].jsonObject["alt"]!!.jsonPrimitive.content)

            // Verify post 1 reply chains back to post 0
            val post1Reply =
                writes[1]
                    .value.value.jsonObject["reply"]!!
                    .jsonObject
            val post0Rkey = writes[0].value.rkey!!
            assertTrue(
                post1Reply["root"]!!
                    .jsonObject["uri"]!!
                    .jsonPrimitive.content
                    .endsWith("/$post0Rkey"),
            )
            assertTrue(
                post1Reply["parent"]!!
                    .jsonObject["uri"]!!
                    .jsonPrimitive.content
                    .endsWith("/$post0Rkey"),
            )
        }

    @Test
    fun `atomic thread upload failure cancels siblings and skips applyWrites`() =
        runBlocking {
            val jpegByTag =
                mapOf(
                    "slow1" to createMinimalJpeg(tagWidthByName.getValue("slow1")),
                    "bad" to createMinimalJpeg(tagWidthByName.getValue("bad")),
                )
            every { contentResolver.openInputStream(any()) } answers {
                val tag = firstArg<Uri>().toString().substringAfterLast("/")
                ByteArrayInputStream(jpegByTag.getValue(tag))
            }

            val applyWritesCalls = AtomicInteger(0)
            coEvery {
                atProtoClient.com.atproto.repo
                    .applyWrites(any())
            } coAnswers {
                applyWritesCalls.incrementAndGet()
                ATProtoResponse(responseCode = 200, data = ComAtprotoRepoApplyWritesOutput())
            }

            val siblingCancelled = AtomicInteger(0)
            coEvery {
                atProtoClient.com.atproto.repo
                    .uploadBlob(any())
            } coAnswers {
                val input = secondArg<ComAtprotoRepoUploadBlobInput>()
                val tag = tagFromCompressedJpeg(input.data)
                if (tag == "bad") {
                    delay(20)
                    throw IOException("Simulated upload failure")
                } else {
                    try {
                        delay(2_000)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        siblingCancelled.incrementAndGet()
                        throw e
                    }
                    ATProtoResponse(
                        responseCode = 200,
                        data = ComAtprotoRepoUploadBlobOutput(blob = Blob(cid = "bafy_$tag", mimeType = "image/jpeg", size = 10)),
                    )
                }
            }

            val request =
                ThreadPublishRequest(
                    posts =
                        listOf(
                            DraftPost(text = "Post 1", images = listOf(PostImage(Uri.parse("file:///slow1")))),
                            DraftPost(text = "Post 2", images = listOf(PostImage(Uri.parse("file:///bad")))),
                        ),
                )

            val result = postingService.publishThread(request)
            assertTrue(result.isFailure)
            assertEquals(1, siblingCancelled.get())
            assertEquals(0, applyWritesCalls.get())
        }
}
