package blue.catbird.ui.components

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.saveable.SaverScope
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.yalantis.ucrop.UCrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
class IdentityImagePickerTest {
    private lateinit var context: Context
    private val contract = AspectCropContract()
    private val allowAllSaverScope = SaverScope { true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `AspectCropContract configures 1to1 circular crop for USER_AVATAR`() {
        val source = Uri.fromFile(File(context.cacheDir, "src_avatar.jpg"))
        val dest = Uri.fromFile(File(context.cacheDir, "dst_avatar.jpg"))
        val colors =
            AspectCropThemeColors(
                toolbarColor = Color.DKGRAY,
                isLightStatusBar = true,
                toolbarWidgetColor = Color.WHITE,
                activeControlsWidgetColor = Color.CYAN,
                rootViewBackgroundColor = Color.BLACK,
            )

        val intent =
            contract.createIntent(
                context = context,
                input =
                    AspectCropInput(
                        sourceUri = source,
                        destinationUri = dest,
                        preset = IdentityImagePreset.USER_AVATAR,
                        themeColors = colors,
                        toolbarTitle = "Crop photo",
                    ),
            )

        assertEquals(1f, intent.getFloatExtra(UCrop.EXTRA_ASPECT_RATIO_X, 0f), 0.001f)
        assertEquals(1f, intent.getFloatExtra(UCrop.EXTRA_ASPECT_RATIO_Y, 0f), 0.001f)
        assertEquals(1000, intent.getIntExtra(UCrop.EXTRA_MAX_SIZE_X, 0))
        assertEquals(1000, intent.getIntExtra(UCrop.EXTRA_MAX_SIZE_Y, 0))
        assertTrue(intent.getBooleanExtra(UCrop.Options.EXTRA_CIRCLE_DIMMED_LAYER, false))
        assertFalse(intent.getBooleanExtra(UCrop.Options.EXTRA_SHOW_CROP_GRID, true))
        assertFalse(intent.getBooleanExtra(UCrop.Options.EXTRA_FREE_STYLE_CROP, true))
        assertEquals("JPEG", intent.getStringExtra(UCrop.Options.EXTRA_COMPRESSION_FORMAT_NAME))
        assertEquals(90, intent.getIntExtra(UCrop.Options.EXTRA_COMPRESSION_QUALITY, 0))
        assertEquals(Color.DKGRAY, intent.getIntExtra(UCrop.Options.EXTRA_TOOL_BAR_COLOR, 0))
        assertTrue(intent.getBooleanExtra(UCrop.Options.EXTRA_STATUS_BAR_LIGHT, false))
        assertTrue(intent.getBooleanExtra(UCrop.Options.EXTRA_NAVIGATION_BAR_LIGHT, false))
        assertEquals(Color.WHITE, intent.getIntExtra(UCrop.Options.EXTRA_UCROP_WIDGET_COLOR_TOOLBAR, 0))
        assertEquals(Color.CYAN, intent.getIntExtra(UCrop.Options.EXTRA_UCROP_COLOR_CONTROLS_WIDGET_ACTIVE, 0))
        assertEquals(Color.BLACK, intent.getIntExtra(UCrop.Options.EXTRA_UCROP_ROOT_VIEW_BACKGROUND_COLOR, -1))
        assertEquals("Crop photo", intent.getStringExtra(UCrop.Options.EXTRA_UCROP_TITLE_TEXT_TOOLBAR))
    }

    @Test
    fun `AspectCropContract configures 1to1 rectangular crop for LIST_AVATAR`() {
        val source = Uri.fromFile(File(context.cacheDir, "src_list.jpg"))
        val dest = Uri.fromFile(File(context.cacheDir, "dst_list.jpg"))

        val intent =
            contract.createIntent(
                context = context,
                input =
                    AspectCropInput(
                        sourceUri = source,
                        destinationUri = dest,
                        preset = IdentityImagePreset.LIST_AVATAR,
                    ),
            )

        assertEquals(1f, intent.getFloatExtra(UCrop.EXTRA_ASPECT_RATIO_X, 0f), 0.001f)
        assertEquals(1f, intent.getFloatExtra(UCrop.EXTRA_ASPECT_RATIO_Y, 0f), 0.001f)
        assertEquals(1000, intent.getIntExtra(UCrop.EXTRA_MAX_SIZE_X, 0))
        assertEquals(1000, intent.getIntExtra(UCrop.EXTRA_MAX_SIZE_Y, 0))
        assertFalse(intent.getBooleanExtra(UCrop.Options.EXTRA_CIRCLE_DIMMED_LAYER, true))
        assertTrue(intent.getBooleanExtra(UCrop.Options.EXTRA_SHOW_CROP_GRID, false))
        assertFalse(intent.getBooleanExtra(UCrop.Options.EXTRA_FREE_STYLE_CROP, true))
        assertEquals("JPEG", intent.getStringExtra(UCrop.Options.EXTRA_COMPRESSION_FORMAT_NAME))
        assertEquals(90, intent.getIntExtra(UCrop.Options.EXTRA_COMPRESSION_QUALITY, 0))
    }

    @Test
    fun `AspectCropContract configures 3to1 rectangular crop for PROFILE_BANNER`() {
        val source = Uri.fromFile(File(context.cacheDir, "src_banner.jpg"))
        val dest = Uri.fromFile(File(context.cacheDir, "dst_banner.jpg"))

        val intent =
            contract.createIntent(
                context = context,
                input =
                    AspectCropInput(
                        sourceUri = source,
                        destinationUri = dest,
                        preset = IdentityImagePreset.PROFILE_BANNER,
                    ),
            )

        assertEquals(3f, intent.getFloatExtra(UCrop.EXTRA_ASPECT_RATIO_X, 0f), 0.001f)
        assertEquals(1f, intent.getFloatExtra(UCrop.EXTRA_ASPECT_RATIO_Y, 0f), 0.001f)
        assertEquals(1500, intent.getIntExtra(UCrop.EXTRA_MAX_SIZE_X, 0))
        assertEquals(500, intent.getIntExtra(UCrop.EXTRA_MAX_SIZE_Y, 0))
        assertFalse(intent.getBooleanExtra(UCrop.Options.EXTRA_CIRCLE_DIMMED_LAYER, true))
        assertTrue(intent.getBooleanExtra(UCrop.Options.EXTRA_SHOW_CROP_GRID, false))
        assertFalse(intent.getBooleanExtra(UCrop.Options.EXTRA_FREE_STYLE_CROP, true))
        assertEquals("JPEG", intent.getStringExtra(UCrop.Options.EXTRA_COMPRESSION_FORMAT_NAME))
        assertEquals(90, intent.getIntExtra(UCrop.Options.EXTRA_COMPRESSION_QUALITY, 0))
    }

    @Test
    fun `AspectCropContract parseResult maps ok, cancelled, and failure states`() {
        val outputUri = Uri.fromFile(File(context.cacheDir, "cropped.jpg"))
        val okIntent = Intent().putExtra(UCrop.EXTRA_OUTPUT_URI, outputUri)

        assertEquals(
            AspectCropResult.Success(outputUri),
            contract.parseResult(Activity.RESULT_OK, okIntent),
        )
        assertEquals(
            AspectCropResult.Cancelled,
            contract.parseResult(Activity.RESULT_CANCELED, null),
        )
        assertEquals(
            AspectCropResult.Failed,
            contract.parseResult(Activity.RESULT_OK, Intent()),
        )
        assertEquals(
            AspectCropResult.Failed,
            contract.parseResult(UCrop.RESULT_ERROR, Intent()),
        )
    }

    @Test
    fun `FileProvider resolves camera_captures, shared_media, and starter pack QR shares only`() {
        val authority = "${context.packageName}.fileprovider"
        val providerInfo =
            context.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
        assertNotNull("Expected FileProvider to be registered for $authority", providerInfo)
        assertFalse("FileProvider must remain non-exported", providerInfo!!.exported)
        assertTrue("FileProvider must grant URI permissions", providerInfo.grantUriPermissions)

        val capture = PendingIdentityCapture(preset = IdentityImagePreset.USER_AVATAR)
        val captureFile = capture.file(context).apply { createNewFile() }
        val starterPackQrFile =
            File(File(context.cacheDir, "shares").apply { mkdirs() }, "starter_pack_qr.png").apply {
                createNewFile()
            }
        val sharedMediaFile =
            File(File(context.cacheDir, "shared_media").apply { mkdirs() }, "share_test.jpg").apply {
                createNewFile()
            }
        val unconfiguredFile =
            File(File(context.cacheDir, "media_share").apply { mkdirs() }, "disallowed.jpg").apply {
                createNewFile()
            }

        try {
            val captureUri = capture.contentUri(context)
            assertEquals("content", captureUri.scheme)
            assertEquals(authority, captureUri.authority)
            assertTrue(
                "Expected URI path to start with /camera_captures/, got ${captureUri.path}",
                captureUri.path?.startsWith("/camera_captures/") == true,
            )
            assertTrue(
                "Expected URI path to include capture token, got ${captureUri.path}",
                captureUri.path?.contains(capture.token.toString()) == true,
            )

            val starterPackQrUri = FileProvider.getUriForFile(context, authority, starterPackQrFile)
            assertEquals("content", starterPackQrUri.scheme)
            assertEquals(authority, starterPackQrUri.authority)
            assertEquals("/shares/starter_pack_qr.png", starterPackQrUri.path)

            val sharedMediaUri = FileProvider.getUriForFile(context, authority, sharedMediaFile)
            assertEquals("content", sharedMediaUri.scheme)
            assertEquals(authority, sharedMediaUri.authority)
            assertEquals("/shared_media/share_test.jpg", sharedMediaUri.path)

            assertThrows(IllegalArgumentException::class.java) {
                FileProvider.getUriForFile(context, authority, unconfiguredFile)
            }
        } finally {
            captureFile.delete()
            starterPackQrFile.delete()
            sharedMediaFile.delete()
            unconfiguredFile.delete()
        }
    }

    @Test
    fun `PendingIdentityCapture Saver round-trips preset and token`() {
        val original = PendingIdentityCapture(IdentityImagePreset.PROFILE_BANNER, UUID.randomUUID())

        val saved = with(PendingIdentityCapture.Saver) { allowAllSaverScope.save(original) }
        assertNotNull(saved)
        val restored = PendingIdentityCapture.Saver.restore(saved!!)

        assertEquals(original, restored)
    }

    @Test
    fun `PendingIdentityCrop Saver round-trips with and without camera token`() {
        val withCamera =
            PendingIdentityCrop(
                preset = IdentityImagePreset.LIST_AVATAR,
                destinationToken = UUID.randomUUID(),
                cameraCaptureToken = UUID.randomUUID(),
            )
        val withoutCamera =
            PendingIdentityCrop(
                preset = IdentityImagePreset.USER_AVATAR,
                destinationToken = UUID.randomUUID(),
                cameraCaptureToken = null,
            )

        val savedWithCamera = with(PendingIdentityCrop.Saver) { allowAllSaverScope.save(withCamera) }!!
        val savedWithoutCamera = with(PendingIdentityCrop.Saver) { allowAllSaverScope.save(withoutCamera) }!!

        assertEquals(withCamera, PendingIdentityCrop.Saver.restore(savedWithCamera))
        assertEquals(withoutCamera, PendingIdentityCrop.Saver.restore(savedWithoutCamera))
        assertNull(PendingIdentityCrop.Saver.restore(emptyList<String>()))
    }

    @Test
    fun `PendingIdentityCrop accepts cleans up camera capture on success and both files on cancel`() {
        val capture = PendingIdentityCapture(IdentityImagePreset.USER_AVATAR)
        val captureFile = capture.file(context).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val crop =
            PendingIdentityCrop(
                preset = IdentityImagePreset.USER_AVATAR,
                cameraCaptureToken = capture.token,
            )
        val destFile = crop.destinationFile(context).apply { writeBytes(byteArrayOf(4, 5, 6)) }

        assertTrue(crop.accepts(context, AspectCropResult.Success(Uri.fromFile(destFile))))
        assertFalse("Camera capture file should be deleted after crop succeeds", captureFile.exists())
        assertTrue("Cropped destination file should remain after crop succeeds", destFile.exists())

        // Now verify cancellation cleans up both files.
        val cancelCapture = PendingIdentityCapture(IdentityImagePreset.PROFILE_BANNER)
        val cancelCaptureFile = cancelCapture.file(context).apply { writeBytes(byteArrayOf(1, 2)) }
        val cancelCrop =
            PendingIdentityCrop(
                preset = IdentityImagePreset.PROFILE_BANNER,
                cameraCaptureToken = cancelCapture.token,
            )
        val cancelDestFile = cancelCrop.destinationFile(context).apply { writeBytes(byteArrayOf(3, 4)) }

        assertFalse(cancelCrop.accepts(context, AspectCropResult.Cancelled))
        assertFalse("Camera capture file should be deleted on cancel", cancelCaptureFile.exists())
        assertFalse("Destination crop file should be deleted on cancel", cancelDestFile.exists())

        // Clean up the remaining managed file via helper.
        assertTrue(deleteManagedIdentityImageCacheFile(context, Uri.fromFile(destFile)))
        assertFalse(destFile.exists())
    }

    @Test
    fun `deleteManagedIdentityImageCacheFile ignores unmanaged files and non-file URIs`() {
        val unmanagedFile = File(context.cacheDir, "unmanaged_file.jpg").apply { writeBytes(byteArrayOf(7, 8)) }
        try {
            assertFalse(deleteManagedIdentityImageCacheFile(context, Uri.fromFile(unmanagedFile)))
            assertTrue("Unmanaged file must not be deleted", unmanagedFile.exists())
            assertFalse(deleteManagedIdentityImageCacheFile(context, Uri.parse("content://media/external/images/1")))
            assertFalse(deleteManagedIdentityImageCacheFile(context, null))
        } finally {
            unmanagedFile.delete()
        }
    }
}
