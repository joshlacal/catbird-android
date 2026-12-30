package blue.catbird.services.posting

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostImage
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobInput
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.uploadBlob
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.media.ExifTestFixtures
import blue.catbird.services.media.ImageCompressor
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostingServiceImageUploadTest {
    private lateinit var baseContext: Context
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val httpClient = mockk<OkHttpClient>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        baseContext = ApplicationProvider.getApplicationContext()
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobKt")

        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:author1",
                handle = "author.bsky.social",
                accessToken = "jwt",
                refreshToken = "rjwt",
                email = "author@example.com",
            )
    }

    @Test
    fun `four-image post bounds concurrent stream decodes to compressionSemaphore and enforces limits and EXIF`() =
        runBlocking {
            val files = createFour12MpJpegs()
            val tracker = StreamConcurrencyTracker()
            val testContext =
                object : ContextWrapper(baseContext) {
                    override fun getContentResolver(): ContentResolver = tracker.resolver
                }
            val uploadedBlobs = stubUploadAndCreateRecord()
            val service = createService(testContext)

            val draft =
                DraftPost(
                    text = "Four 12MP images",
                    images =
                        files.mapIndexed { idx, file ->
                            PostImage(uri = Uri.fromFile(file), altText = "Image $idx")
                        },
                )

            val result = service.createPost(draft)
            assertTrue("Expected createPost to succeed, got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(4, uploadedBlobs.size)
            val maxAllowed = PostingService.MAX_CONCURRENT_IMAGE_COMPRESSIONS
            assertTrue(
                "Peak open InputStreams (${tracker.peakActiveStreams.get()}) must be <= $maxAllowed",
                tracker.peakActiveStreams.get() <= maxAllowed,
            )
            assertTrue(
                "Peak concurrent URIs (${tracker.peakConcurrentUris.get()}) must be <= $maxAllowed",
                tracker.peakConcurrentUris.get() <= maxAllowed,
            )
            assertUploadedBlobsValidWithExif(uploadedBlobs)
        }

    @Test
    fun `unreadable image URI fails createPost without uploading blob`() =
        runBlocking {
            val missingFile = File(baseContext.cacheDir, "does_not_exist_${System.currentTimeMillis()}.jpg")
            val uploadCalls = AtomicInteger(0)
            coEvery {
                atProtoClient.com.atproto.repo
                    .uploadBlob(any())
            } coAnswers {
                uploadCalls.incrementAndGet()
                ATProtoResponse(responseCode = 200, data = null)
            }

            val service = createService(baseContext)
            val result =
                service.createPost(
                    DraftPost(
                        text = "Broken image",
                        images = listOf(PostImage(uri = Uri.fromFile(missingFile))),
                    ),
                )
            assertTrue("Expected createPost to fail for missing image", result.isFailure)
            assertEquals(0, uploadCalls.get())
        }

    @Test
    fun `in-limit transparent PNG preserves alpha channel without JPEG conversion`() =
        runBlocking {
            val pngFile = File(baseContext.cacheDir, "transparent_32x32.png")
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.TRANSPARENT)
                bitmap.setPixel(16, 16, Color.RED)
                val out = ByteArrayOutputStream()
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                pngFile.writeBytes(out.toByteArray())
            } finally {
                bitmap.recycle()
            }

            val uploadedBlobs = stubUploadAndCreateRecord()
            val service = createService(baseContext)

            val result =
                service.createPost(
                    DraftPost(
                        text = "Transparent PNG",
                        images = listOf(PostImage(uri = Uri.fromFile(pngFile), altText = "Transparent icon")),
                    ),
                )

            assertTrue("Expected createPost to succeed, got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(1, uploadedBlobs.size)
            val uploaded = uploadedBlobs.single()
            assertTrue("Uploaded PNG must be <= 1_000_000 bytes", uploaded.size <= 1_000_000)

            val decoded = BitmapFactory.decodeByteArray(uploaded, 0, uploaded.size)
            assertTrue("Uploaded bytes must decode as a valid bitmap", decoded != null)
            try {
                assertEquals(32, decoded!!.width)
                assertEquals(32, decoded.height)
                assertEquals("Transparent background pixel at (0,0) must keep alpha 0", 0, Color.alpha(decoded.getPixel(0, 0)))
                assertEquals("Opaque pixel at (16,16) must keep alpha 255", 255, Color.alpha(decoded.getPixel(16, 16)))
            } finally {
                decoded?.recycle()
            }
        }

    @Test
    fun `malformed truncated PNG fails createPost without uploading blob`() =
        runBlocking {
            val validPngBytes =
                run {
                    val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.TRANSPARENT)
                        bitmap.setPixel(16, 16, Color.RED)
                        val out = ByteArrayOutputStream()
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        out.toByteArray()
                    } finally {
                        bitmap.recycle()
                    }
                }
            // Keep PNG signature + IHDR chunk (33 bytes) so inJustDecodeBounds succeeds, then truncate IDAT.
            val truncatedPngFile = File(baseContext.cacheDir, "truncated_32x32.png")
            truncatedPngFile.writeBytes(validPngBytes.copyOf(40))

            val uploadCalls = AtomicInteger(0)
            coEvery {
                atProtoClient.com.atproto.repo
                    .uploadBlob(any())
            } coAnswers {
                uploadCalls.incrementAndGet()
                ATProtoResponse(responseCode = 200, data = null)
            }

            val service = createService(baseContext)
            val result =
                service.createPost(
                    DraftPost(
                        text = "Corrupt PNG",
                        images = listOf(PostImage(uri = Uri.fromFile(truncatedPngFile))),
                    ),
                )

            assertTrue("Expected createPost to fail for truncated PNG", result.isFailure)
            assertEquals(0, uploadCalls.get())
        }

    @Test
    fun `oversized dimension PNG falls back to ImageCompressor and enforces limits`() =
        runBlocking {
            val oversizedPngFile = File(baseContext.cacheDir, "oversized_2400x1200.png")
            val bitmap = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.BLUE)
                val out = ByteArrayOutputStream()
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                oversizedPngFile.writeBytes(out.toByteArray())
            } finally {
                bitmap.recycle()
            }

            val uploadedBlobs = stubUploadAndCreateRecord()
            val service = createService(baseContext)

            val result =
                service.createPost(
                    DraftPost(
                        text = "Oversized PNG",
                        images = listOf(PostImage(uri = Uri.fromFile(oversizedPngFile))),
                    ),
                )

            assertTrue("Expected createPost to succeed, got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(1, uploadedBlobs.size)
            val uploaded = uploadedBlobs.single()
            assertTrue("Uploaded bytes (${uploaded.size}) must be <= 1_000_000", uploaded.size <= 1_000_000)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(uploaded, 0, uploaded.size, options)
            assertTrue("Width ${options.outWidth} must be in 1..2048", options.outWidth in 1..2048)
            assertTrue("Height ${options.outHeight} must be in 1..2048", options.outHeight in 1..2048)
        }

    private fun createService(ctx: Context): PostingService =
        PostingService(
            atProtoClient = atProtoClient,
            facetDetector = mockk<FacetDetector>(relaxed = true),
            sessionManager = sessionManager,
            json = json,
            httpClient = httpClient,
            context = ctx,
            imageCompressor = ImageCompressor(ctx, Dispatchers.Default, Dispatchers.IO),
        )

    private fun createFour12MpJpegs(): List<File> =
        (0 until 4).map { idx ->
            val file = File(baseContext.cacheDir, "post_4k_$idx.jpg")
            val orientation =
                if (idx == 0) {
                    ExifInterface.ORIENTATION_ROTATE_90
                } else {
                    ExifInterface.ORIENTATION_NORMAL
                }
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 4000,
                height = 3000,
                orientation = orientation,
            )
            file
        }

    private fun stubUploadAndCreateRecord(): CopyOnWriteArrayList<ByteArray> {
        val uploadedBlobs = CopyOnWriteArrayList<ByteArray>()
        val blobCounter = AtomicInteger(0)
        coEvery {
            atProtoClient.com.atproto.repo
                .uploadBlob(any())
        } coAnswers {
            val input = secondArg<ComAtprotoRepoUploadBlobInput>()
            uploadedBlobs.add(input.data)
            ATProtoResponse(
                responseCode = 200,
                data =
                    ComAtprotoRepoUploadBlobOutput(
                        blob =
                            Blob(
                                cid = "bafy_img_${blobCounter.getAndIncrement()}",
                                mimeType = "image/jpeg",
                                size = input.data.size,
                            ),
                    ),
            )
        }
        coEvery {
            atProtoClient.com.atproto.repo
                .createRecord(any())
        } returns
            ATProtoResponse(
                responseCode = 200,
                data =
                    ComAtprotoRepoCreateRecordOutput(
                        uri = ATProtocolURI("at://did:plc:author1/app.bsky.feed.post/rkey1"),
                        cid = CID("bafyreihdwdcefgh4dqkjv67uzcmw7ojee6xedzdetojuzjevtenxquvyku"),
                    ),
            )
        return uploadedBlobs
    }

    private fun assertUploadedBlobsValidWithExif(uploadedBlobs: List<ByteArray>) {
        var foundRotatedPortrait = false
        for (blobBytes in uploadedBlobs) {
            assertTrue("Blob size ${blobBytes.size} must be <= 1_000_000", blobBytes.size <= 1_000_000)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(blobBytes, 0, blobBytes.size, options)
            assertTrue("Width ${options.outWidth} must be in 1..2048", options.outWidth in 1..2048)
            assertTrue("Height ${options.outHeight} must be in 1..2048", options.outHeight in 1..2048)

            if (options.outHeight > options.outWidth) {
                foundRotatedPortrait = true
                val decoded = ExifTestFixtures.decodeJpeg(blobBytes)
                try {
                    val rot90Spec =
                        ExifTestFixtures.allEightOrientations.first {
                            it.exifTag == ExifInterface.ORIENTATION_ROTATE_90
                        }
                    ExifTestFixtures.assertQuadrants(decoded, rot90Spec)
                } finally {
                    decoded.recycle()
                }
            }
        }
        assertTrue("Expected rotated 90-degree image to be uploaded with portrait dimensions", foundRotatedPortrait)
    }

    private class StreamConcurrencyTracker {
        val activeStreams = AtomicInteger(0)
        val peakActiveStreams = AtomicInteger(0)
        val peakConcurrentUris = AtomicInteger(0)
        private val activeUris = mutableSetOf<Uri>()

        val resolver: ContentResolver =
            mockk<ContentResolver>(relaxed = true).also { mock ->
                every { mock.openInputStream(any()) } answers {
                    val uri = firstArg<Uri>()
                    val file = File(requireNotNull(uri.path))
                    val openNow = activeStreams.incrementAndGet()
                    peakActiveStreams.accumulateAndGet(openNow, ::maxOf)
                    synchronized(activeUris) {
                        activeUris.add(uri)
                        peakConcurrentUris.accumulateAndGet(activeUris.size, ::maxOf)
                    }
                    // Brief pause so any unbounded concurrency across all 4 coroutines overlaps here.
                    Thread.sleep(60)
                    object : FilterInputStream(FileInputStream(file)) {
                        private var closed = false

                        override fun close() {
                            if (!closed) {
                                closed = true
                                activeStreams.decrementAndGet()
                                synchronized(activeUris) {
                                    activeUris.remove(uri)
                                }
                            }
                            super.close()
                        }
                    }
                }
            }
    }
}
