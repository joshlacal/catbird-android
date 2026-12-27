package blue.catbird.feature.profile

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SelfProfileRecord
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.petrel.core.types.Blob
import blue.catbird.services.media.ExifTestFixtures
import blue.catbird.services.media.ImageCompressor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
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
class EditProfileImageOrientationTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private val sessionManager = mockk<SessionManager>()
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()

        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice",
                email = "alice@example.com",
                handle = "alice.bsky.social",
            )
        coEvery { profileRepository.getProfile("did:plc:alice") } returns
            Result.success(
                ProfileDetailed(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    description = "Bio",
                    avatarUrl = null,
                    bannerUrl = null,
                    followersCount = 0,
                    followsCount = 0,
                    postsCount = 0,
                    viewer = ProfileViewerState.EMPTY,
                    labels = emptyList(),
                    indexedAt = null,
                ),
            )
        coEvery { profileRepository.getSelfProfileRecord() } returns
            Result.success(
                SelfProfileRecord(
                    cid = "bafy-cid",
                    record =
                        JsonObject(
                            mapOf(
                                "\$type" to JsonPrimitive("app.bsky.actor.profile"),
                                "displayName" to JsonPrimitive("Alice"),
                                "description" to JsonPrimitive("Bio"),
                            ),
                        ),
                ),
            )
        coEvery { profileRepository.updateProfileRecord(any(), any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `saveProfile uploads upright downsampled avatar and banner under 1 MB for high-res rotated photos`() =
        runTest(testDispatcher) {
            val avatarFile = File(context.cacheDir, "high_res_avatar_rot90.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = avatarFile,
                width = 2400,
                height = 1600,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )
            val bannerFile = File(context.cacheDir, "high_res_banner_rot270.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = bannerFile,
                width = 3200,
                height = 1600,
                orientation = ExifInterface.ORIENTATION_ROTATE_270,
            )

            val uploadedBlobs = mutableListOf<ByteArray>()
            coEvery { profileRepository.uploadBlob(any()) } answers {
                val bytes = firstArg<ByteArray>()
                uploadedBlobs += bytes
                Result.success(Blob(cid = "bafy-upload-${uploadedBlobs.size}", mimeType = "image/jpeg", size = bytes.size))
            }

            val viewModel =
                EditProfileViewModel(
                    profileRepository = profileRepository,
                    sessionManager = sessionManager,
                    json = json,
                    context = context,
                    imageCompressor = ImageCompressor(context, testDispatcher, testDispatcher),
                )
            advanceUntilIdle()

            viewModel.onAvatarSelected(Uri.fromFile(avatarFile))
            viewModel.onBannerSelected(Uri.fromFile(bannerFile))
            viewModel.saveProfile()
            advanceUntilIdle()

            coVerify(exactly = 2) { profileRepository.uploadBlob(any()) }
            assertEquals(2, uploadedBlobs.size)

            assertUploadedPortrait(
                bytes = uploadedBlobs[0],
                expectedHeight = 1000,
                expectedWidthRange = 660..670,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )
            assertUploadedPortrait(
                bytes = uploadedBlobs[1],
                expectedHeight = 2000,
                expectedWidthRange = 1000..1000,
                orientation = ExifInterface.ORIENTATION_ROTATE_270,
            )

            assertTrue(viewModel.uiState.value.saveSuccess)
        }

    private fun assertUploadedPortrait(
        bytes: ByteArray,
        expectedHeight: Int,
        expectedWidthRange: IntRange,
        orientation: Int,
    ) {
        assertTrue("Uploaded image must be <= 1MB", bytes.size <= 1_000_000)
        val bitmap = ExifTestFixtures.decodeJpeg(bytes)
        try {
            assertTrue("Image should be portrait after rotation", bitmap.height > bitmap.width)
            assertEquals(expectedHeight, bitmap.height)
            assertTrue("Width ${bitmap.width} outside $expectedWidthRange", bitmap.width in expectedWidthRange)
            val spec = ExifTestFixtures.allEightOrientations.first { it.exifTag == orientation }
            ExifTestFixtures.assertQuadrants(bitmap, spec)
        } finally {
            bitmap.recycle()
        }
    }
}
