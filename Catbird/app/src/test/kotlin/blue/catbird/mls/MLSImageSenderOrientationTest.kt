package blue.catbird.mls

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.services.media.ExifTestFixtures
import blue.catbird.services.media.ImageCompressor
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MLSImageSenderOrientationTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var imageCompressor: ImageCompressor
    private val mlsClient = mockk<MLSClient>(relaxed = true)
    private val sdkManager = mockk<MlsSdkManager>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        imageCompressor = ImageCompressor(context, testDispatcher, testDispatcher)
        every { mlsClient.sdkManager() } returns sdkManager
    }

    @Test
    fun `sendImage Uri overload emits upright JPEG and matching post-rotation MLSImageEmbedData`() =
        runTest(testDispatcher) {
            val file = File(context.cacheDir, "mls_uri_rot90.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 240,
                height = 120,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )

            val uploadedBytesSlot = slot<ByteArray>()
            val payloadJsonSlot = slot<String>()
            every {
                sdkManager.uploadConversationAttachment(
                    conversationId = "convo-1",
                    plaintext = capture(uploadedBytesSlot),
                    mimeType = "image/jpeg",
                )
            } answers { fakeUpload("bafy123", "rkey-1", uploadedBytesSlot.captured.size) }
            coEvery { mlsClient.sendPayloadJson("convo-1", capture(payloadJsonSlot)) } returns mockk<MessageEntity>(relaxed = true)

            val sender =
                MLSImageSender(
                    context = context,
                    mlsClient = mlsClient,
                    imageCompressor = imageCompressor,
                    ioDispatcher = testDispatcher,
                )

            sender.sendImage(
                conversationId = "convo-1",
                imageUri = Uri.fromFile(file),
                caption = "Portrait test",
                altText = "Upright portrait",
            )

            val decoded = ExifTestFixtures.decodeJpeg(uploadedBytesSlot.captured)
            try {
                assertEquals(120, decoded.width)
                assertEquals(240, decoded.height)
                val rot90Spec = ExifTestFixtures.allEightOrientations.first { it.exifTag == ExifInterface.ORIENTATION_ROTATE_90 }
                ExifTestFixtures.assertQuadrants(decoded, rot90Spec)
            } finally {
                decoded.recycle()
            }

            val payload = json.decodeFromString<MLSMessagePayload>(payloadJsonSlot.captured)
            val embedData = payload.embed?.data
            assertNotNull(embedData)
            assertEquals(120, embedData!!.width)
            assertEquals(240, embedData.height)
            assertEquals("Upright portrait", embedData.altText)
        }

    @Test
    fun `sendImage ByteArray overload records provided post-rotation dimensions in MLSImageEmbedData`() =
        runTest(testDispatcher) {
            val file = File(context.cacheDir, "mls_bytes_rot270.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 240,
                height = 120,
                orientation = ExifInterface.ORIENTATION_ROTATE_270,
            )
            val compressed = imageCompressor.compressImage(Uri.fromFile(file)).getOrThrow()

            val payloadJsonSlot = slot<String>()
            every {
                sdkManager.uploadConversationAttachment(
                    conversationId = "convo-2",
                    plaintext = compressed.bytes,
                    mimeType = "image/jpeg",
                )
            } returns fakeUpload("bafy456", "rkey-2", compressed.bytes.size)
            coEvery { mlsClient.sendPayloadJson("convo-2", capture(payloadJsonSlot)) } returns mockk<MessageEntity>(relaxed = true)

            val sender =
                MLSImageSender(
                    context = context,
                    mlsClient = mlsClient,
                    imageCompressor = imageCompressor,
                    ioDispatcher = testDispatcher,
                )

            sender.sendImage(
                conversationId = "convo-2",
                imageBytes = compressed.bytes,
                width = compressed.width,
                height = compressed.height,
            )

            val payload = json.decodeFromString<MLSMessagePayload>(payloadJsonSlot.captured)
            val embedData = payload.embed?.data
            assertNotNull(embedData)
            assertEquals(120, embedData!!.width)
            assertEquals(240, embedData.height)
        }

    @Test
    fun `compressAvatar used by GroupDetailViewModel emits upright JPEG under 512px and 900KB`() =
        runTest(testDispatcher) {
            val file = File(context.cacheDir, "group_avatar_rot90.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 1200,
                height = 600,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )

            val bytes = imageCompressor.compressAvatar(Uri.fromFile(file)).getOrThrow()
            assertTrue(bytes.size <= 900 * 1024)
            val decoded = ExifTestFixtures.decodeJpeg(bytes)
            try {
                assertEquals(256, decoded.width)
                assertEquals(512, decoded.height)
                val rot90Spec = ExifTestFixtures.allEightOrientations.first { it.exifTag == ExifInterface.ORIENTATION_ROTATE_90 }
                ExifTestFixtures.assertQuadrants(decoded, rot90Spec)
            } finally {
                decoded.recycle()
            }
        }

    private fun fakeUpload(
        cid: String,
        rkey: String,
        size: Int,
    ): UploadedConversationAttachment =
        UploadedConversationAttachment(
            locator = "at://did:plc:alice/space|did:plc:alice|$cid",
            spaceUri = "at://did:plc:alice/space",
            repoDid = "did:plc:alice",
            cid = cid,
            rkey = rkey,
            symmetricKey = ByteArray(32) { 1 },
            iv = ByteArray(12) { 2 },
            ciphertextSha256 = ByteArray(32) { 3 },
            mimeType = "image/jpeg",
            ciphertextSize = size.toULong(),
        )
}
