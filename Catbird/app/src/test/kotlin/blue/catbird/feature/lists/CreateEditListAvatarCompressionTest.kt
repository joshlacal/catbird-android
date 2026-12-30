package blue.catbird.feature.lists

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.services.media.ExifTestFixtures
import blue.catbird.ui.components.AspectCropContract
import blue.catbird.ui.components.AspectCropInput
import blue.catbird.ui.components.AspectCropResult
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CreateEditListAvatarCompressionTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `compressListAvatarUri downscales 4000x3000 JPEG within 512px and 900KB`() =
        runBlocking {
            val file = File(context.cacheDir, "list_avatar_4000x3000.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 4000,
                height = 3000,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )

            val result = compressListAvatarUri(context.contentResolver, Uri.fromFile(file))
            assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)

            val bytes = result.getOrThrow()
            assertTrue("Compressed avatar must be non-empty", bytes.isNotEmpty())
            assertTrue(
                "Compressed avatar size ${bytes.size} must be <= $LIST_AVATAR_MAX_BYTES",
                bytes.size <= LIST_AVATAR_MAX_BYTES,
            )

            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            assertTrue(
                "Width ${options.outWidth} must be in 1..$LIST_AVATAR_MAX_DIMENSION_PX",
                options.outWidth in 1..LIST_AVATAR_MAX_DIMENSION_PX,
            )
            assertTrue(
                "Height ${options.outHeight} must be in 1..$LIST_AVATAR_MAX_DIMENSION_PX",
                options.outHeight in 1..LIST_AVATAR_MAX_DIMENSION_PX,
            )
            // 4000x3000 rotated 90 degrees becomes portrait (384x512).
            assertTrue("Expected portrait orientation after EXIF rotation", options.outHeight > options.outWidth)
        }

    @Test
    fun `compressListAvatarUri fails safely on invalid or empty streams`() =
        runBlocking {
            val resolver = mockk<ContentResolver>()
            every { resolver.openInputStream(any()) } answers {
                ByteArrayInputStream("not-an-image".toByteArray(Charsets.UTF_8))
            }

            val invalidResult = compressListAvatarUri(resolver, Uri.parse("content://test/invalid"))
            assertTrue("Invalid image bytes must fail", invalidResult.isFailure)

            every { resolver.openInputStream(any()) } returns null
            val nullStreamResult = compressListAvatarUri(resolver, Uri.parse("content://test/missing"))
            assertTrue("Missing stream must fail", nullStreamResult.isFailure)
        }

    @Test
    fun `compressListAvatarUri rethrows CancellationException`() =
        runBlocking {
            val resolver = mockk<ContentResolver>()
            every { resolver.openInputStream(any()) } throws CancellationException("cancelled")

            var caughtCancellation = false
            try {
                compressListAvatarUri(resolver, Uri.parse("content://test/cancelled"))
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
            assertTrue("CancellationException must be rethrown", caughtCancellation)
        }

    @Test
    fun `CreateEditListSheet disables submit during compression, cancels on re-select, and clears on failure`() {
        var nextPickUri: Uri? = null
        val firstGate = CompletableDeferred<Result<ByteArray>>()
        val secondGate = CompletableDeferred<Result<ByteArray>>()
        val firstCancelled = AtomicInteger(0)
        val compressionCalls = AtomicInteger(0)
        var submittedAvatar: ByteArray? = null
        var submittedClearAvatar: Boolean? = null

        setSheetContent(
            nextUriProvider = { nextPickUri },
            onSubmit = { avatarBytes, clearAvatar ->
                submittedAvatar = avatarBytes
                submittedClearAvatar = clearAvatar
            },
            compressAvatar = {
                when (compressionCalls.getAndIncrement()) {
                    0 -> awaitOrCountCancellation(firstGate, firstCancelled)
                    1 -> secondGate.await()
                    else -> Result.failure(IllegalArgumentException("Bad image"))
                }
            },
        )

        nextPickUri = Uri.parse("file:///first.jpg")
        pickAvatarFromLibrary(buttonLabel = context.getString(R.string.lists_add_avatar))
        composeTestRule.onNodeWithText(context.getString(R.string.lists_save_changes)).performScrollTo().assertIsNotEnabled()

        nextPickUri = Uri.parse("file:///second.jpg")
        pickAvatarFromLibrary(buttonLabel = context.getString(R.string.lists_change_avatar))
        assertEquals(1, firstCancelled.get())
        composeTestRule.onNodeWithText(context.getString(R.string.lists_save_changes)).performScrollTo().assertIsNotEnabled()

        val expectedBytes = byteArrayOf(1, 2, 3, 4)
        secondGate.complete(Result.success(expectedBytes))
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText(context.getString(R.string.lists_save_changes))
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertArrayEquals(expectedBytes, submittedAvatar)
        assertEquals(false, submittedClearAvatar)

        nextPickUri = Uri.parse("file:///corrupt.jpg")
        pickAvatarFromLibrary(buttonLabel = context.getString(R.string.lists_change_avatar))
        composeTestRule
            .onNodeWithText(context.getString(R.string.lists_save_changes))
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertNull(submittedAvatar)
    }

    @Test
    fun `CreateEditListSheet Remove Avatar cancels in-flight compression and submits clearAvatar`() {
        var nextPickUri: Uri? = null
        val gate = CompletableDeferred<Result<ByteArray>>()
        val cancelled = AtomicInteger(0)
        var submittedAvatar: ByteArray? = byteArrayOf(9)
        var submittedClearAvatar: Boolean? = null

        setSheetContent(
            nextUriProvider = { nextPickUri },
            onSubmit = { avatarBytes, clearAvatar ->
                submittedAvatar = avatarBytes
                submittedClearAvatar = clearAvatar
            },
            compressAvatar = { awaitOrCountCancellation(gate, cancelled) },
        )

        nextPickUri = Uri.parse("file:///slow.jpg")
        pickAvatarFromLibrary(buttonLabel = context.getString(R.string.lists_add_avatar))
        composeTestRule.onNodeWithText(context.getString(R.string.lists_save_changes)).performScrollTo().assertIsNotEnabled()

        composeTestRule.onNodeWithText(context.getString(R.string.lists_remove_avatar)).performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, cancelled.get())
        composeTestRule
            .onNodeWithText(context.getString(R.string.lists_save_changes))
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertNull(submittedAvatar)
        assertEquals(true, submittedClearAvatar)
    }

    private fun pickAvatarFromLibrary(buttonLabel: String) {
        composeTestRule.onNodeWithText(buttonLabel).performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText(context.getString(R.string.identity_image_picker_choose_from_library))
            .performClick()
        composeTestRule.waitForIdle()
    }

    private fun setSheetContent(
        nextUriProvider: () -> Uri?,
        onSubmit: (ByteArray?, Boolean) -> Unit,
        compressAvatar: suspend (Uri) -> Result<ByteArray>,
    ) {
        val registryOwner = createPickerRegistryOwner(nextUriProvider)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                CreateEditListSheet(
                    initialList = sampleList(),
                    onDismiss = {},
                    onSubmit = { _, _, _, avatarBytes, clearAvatar -> onSubmit(avatarBytes, clearAvatar) },
                    compressAvatar = compressAvatar,
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private suspend fun awaitOrCountCancellation(
        gate: CompletableDeferred<Result<ByteArray>>,
        cancelledCount: AtomicInteger,
    ): Result<ByteArray> =
        try {
            gate.await()
        } catch (e: CancellationException) {
            cancelledCount.incrementAndGet()
            throw e
        }

    private fun createPickerRegistryOwner(nextUriProvider: () -> Uri?): ActivityResultRegistryOwner =
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry =
                object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        requestCode: Int,
                        contract: ActivityResultContract<I, O>,
                        input: I,
                        options: ActivityOptionsCompat?,
                    ) {
                        @Suppress("UNCHECKED_CAST")
                        when (contract) {
                            is ActivityResultContracts.PickVisualMedia -> {
                                dispatchResult(requestCode, nextUriProvider() as O)
                            }
                            is AspectCropContract -> {
                                val cropInput = input as AspectCropInput
                                dispatchResult(requestCode, AspectCropResult.Success(cropInput.destinationUri) as O)
                            }
                        }
                    }
                }
        }

    private fun sampleList(): AppList =
        AppList(
            uri = "at://did:plc:123/app.bsky.graph.list/abc",
            cid = "cid1",
            name = "Friends",
            purpose = ListPurpose.CURATE_LIST,
            description = "Close friends",
            avatarUrl = null,
            creator =
                ListCreator(
                    did = "did:plc:123",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                ),
            memberCount = 1,
            indexedAt = "2026-09-21T00:00:00Z",
        )
}
