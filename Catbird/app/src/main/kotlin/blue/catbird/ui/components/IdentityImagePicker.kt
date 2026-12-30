package blue.catbird.ui.components

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import blue.catbird.R
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import com.yalantis.ucrop.UCrop
import timber.log.Timber
import java.io.File
import java.util.UUID

private const val CAMERA_CAPTURE_DIR = "camera_captures"
private const val IDENTITY_CROP_DIR = "identity_crops"
private const val JPEG_COMPRESSION_QUALITY = 90
private const val AVATAR_MAX_DIMENSION_PX = 1000
private const val BANNER_MAX_WIDTH_PX = 1500
private const val BANNER_MAX_HEIGHT_PX = 500
private const val BANNER_ASPECT_X = 3f
private const val UNIT_ASPECT = 1f

enum class IdentityImagePreset(
    val aspectRatioX: Float,
    val aspectRatioY: Float,
    val maxWidth: Int,
    val maxHeight: Int,
    val circularOverlay: Boolean,
    @param:StringRes val sheetTitleRes: Int,
    @param:StringRes val cropTitleRes: Int,
) {
    USER_AVATAR(
        aspectRatioX = UNIT_ASPECT,
        aspectRatioY = UNIT_ASPECT,
        maxWidth = AVATAR_MAX_DIMENSION_PX,
        maxHeight = AVATAR_MAX_DIMENSION_PX,
        circularOverlay = true,
        sheetTitleRes = R.string.identity_image_picker_avatar_title,
        cropTitleRes = R.string.identity_image_picker_crop_avatar_title,
    ),
    LIST_AVATAR(
        aspectRatioX = UNIT_ASPECT,
        aspectRatioY = UNIT_ASPECT,
        maxWidth = AVATAR_MAX_DIMENSION_PX,
        maxHeight = AVATAR_MAX_DIMENSION_PX,
        circularOverlay = false,
        sheetTitleRes = R.string.identity_image_picker_list_avatar_title,
        cropTitleRes = R.string.identity_image_picker_crop_avatar_title,
    ),
    PROFILE_BANNER(
        aspectRatioX = BANNER_ASPECT_X,
        aspectRatioY = UNIT_ASPECT,
        maxWidth = BANNER_MAX_WIDTH_PX,
        maxHeight = BANNER_MAX_HEIGHT_PX,
        circularOverlay = false,
        sheetTitleRes = R.string.identity_image_picker_banner_title,
        cropTitleRes = R.string.identity_image_picker_crop_banner_title,
    ),
    ;

    companion object {
        val NullableSaver: Saver<IdentityImagePreset?, String> =
            Saver(
                save = { it?.name.orEmpty() },
                restore = { name -> entries.firstOrNull { it.name == name } },
            )
    }
}

@Immutable
data class AspectCropThemeColors(
    @param:ColorInt val toolbarColor: Int = Color.BLACK,
    val isLightStatusBar: Boolean = false,
    @param:ColorInt val toolbarWidgetColor: Int = Color.WHITE,
    @param:ColorInt val activeControlsWidgetColor: Int = Color.WHITE,
    @param:ColorInt val rootViewBackgroundColor: Int = Color.BLACK,
) {
    companion object {
        private const val LIGHT_SURFACE_LUMINANCE_THRESHOLD = 0.5f

        fun fromColorScheme(colorScheme: ColorScheme): AspectCropThemeColors =
            AspectCropThemeColors(
                toolbarColor = colorScheme.surface.toArgb(),
                isLightStatusBar = colorScheme.surface.luminance() > LIGHT_SURFACE_LUMINANCE_THRESHOLD,
                toolbarWidgetColor = colorScheme.onSurface.toArgb(),
                activeControlsWidgetColor = colorScheme.primary.toArgb(),
                rootViewBackgroundColor = colorScheme.background.toArgb(),
            )
    }
}

data class AspectCropInput(
    val sourceUri: Uri,
    val destinationUri: Uri,
    val preset: IdentityImagePreset,
    val themeColors: AspectCropThemeColors = AspectCropThemeColors(),
    val toolbarTitle: String? = null,
)

sealed interface AspectCropResult {
    data class Success(
        val uri: Uri,
    ) : AspectCropResult

    data object Cancelled : AspectCropResult

    data object Failed : AspectCropResult
}

class AspectCropContract : ActivityResultContract<AspectCropInput, AspectCropResult>() {
    override fun createIntent(
        context: Context,
        input: AspectCropInput,
    ): Intent {
        val options =
            UCrop.Options().apply {
                setCompressionFormat(Bitmap.CompressFormat.JPEG)
                setCompressionQuality(JPEG_COMPRESSION_QUALITY)
                setFreeStyleCropEnabled(false)
                setCircleDimmedLayer(input.preset.circularOverlay)
                setShowCropGrid(!input.preset.circularOverlay)
                setHideBottomControls(false)
                setToolbarColor(input.themeColors.toolbarColor)
                setStatusBarLight(input.themeColors.isLightStatusBar)
                setNavigationBarLight(input.themeColors.isLightStatusBar)
                setToolbarWidgetColor(input.themeColors.toolbarWidgetColor)
                setActiveControlsWidgetColor(input.themeColors.activeControlsWidgetColor)
                setRootViewBackgroundColor(input.themeColors.rootViewBackgroundColor)
                input.toolbarTitle?.let { setToolbarTitle(it) }
            }
        return UCrop
            .of(input.sourceUri, input.destinationUri)
            .withAspectRatio(input.preset.aspectRatioX, input.preset.aspectRatioY)
            .withMaxResultSize(input.preset.maxWidth, input.preset.maxHeight)
            .withOptions(options)
            .getIntent(context)
    }

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): AspectCropResult =
        when (resultCode) {
            Activity.RESULT_CANCELED -> AspectCropResult.Cancelled
            Activity.RESULT_OK ->
                intent?.let { UCrop.getOutput(it) }?.let { AspectCropResult.Success(it) }
                    ?: AspectCropResult.Failed
            else -> AspectCropResult.Failed
        }
}

data class PendingIdentityCapture(
    val preset: IdentityImagePreset,
    val token: UUID = UUID.randomUUID(),
) {
    fun file(context: Context): File {
        val dir = File(context.cacheDir, CAMERA_CAPTURE_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, "capture_$token.jpg")
    }

    fun contentUri(context: Context): Uri =
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file(context),
        )

    fun cleanup(context: Context) {
        runCatching { file(context).delete() }
    }

    companion object {
        val Saver: Saver<PendingIdentityCapture?, Any> =
            listSaver(
                save = { capture ->
                    capture?.let { listOf(it.preset.name, it.token.toString()) }.orEmpty()
                },
                restore = { saved ->
                    if (saved.size == 2) {
                        val preset = IdentityImagePreset.entries.firstOrNull { it.name == saved[0] }
                        val token = runCatching { UUID.fromString(saved[1]) }.getOrNull()
                        if (preset != null && token != null) PendingIdentityCapture(preset, token) else null
                    } else {
                        null
                    }
                },
            )
    }
}

data class PendingIdentityCrop(
    val preset: IdentityImagePreset,
    val destinationToken: UUID = UUID.randomUUID(),
    val cameraCaptureToken: UUID? = null,
) {
    fun destinationFile(context: Context): File {
        val dir = File(context.cacheDir, IDENTITY_CROP_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, "crop_${preset.name.lowercase()}_$destinationToken.jpg")
    }

    fun cameraCaptureFile(context: Context): File? =
        cameraCaptureToken?.let { token ->
            File(File(context.cacheDir, CAMERA_CAPTURE_DIR), "capture_$token.jpg")
        }

    fun accepts(
        context: Context,
        result: AspectCropResult,
    ): Boolean {
        cameraCaptureFile(context)?.let { captureFile ->
            runCatching { captureFile.delete() }
        }
        val destFile = destinationFile(context)
        if (result is AspectCropResult.Success && result.uri == Uri.fromFile(destFile)) {
            return true
        }
        runCatching { destFile.delete() }
        return false
    }

    fun cleanupAll(context: Context) {
        cameraCaptureFile(context)?.let { captureFile ->
            runCatching { captureFile.delete() }
        }
        runCatching { destinationFile(context).delete() }
    }

    companion object {
        val Saver: Saver<PendingIdentityCrop?, Any> =
            listSaver(
                save = { crop ->
                    crop
                        ?.let {
                            listOf(
                                it.preset.name,
                                it.destinationToken.toString(),
                                it.cameraCaptureToken?.toString().orEmpty(),
                            )
                        }.orEmpty()
                },
                restore = { saved ->
                    if (saved.size == 3) {
                        val preset = IdentityImagePreset.entries.firstOrNull { it.name == saved[0] }
                        val destToken = runCatching { UUID.fromString(saved[1]) }.getOrNull()
                        val captureToken =
                            saved[2].takeIf { it.isNotEmpty() }?.let { raw ->
                                runCatching { UUID.fromString(raw) }.getOrNull()
                            }
                        if (preset != null && destToken != null) {
                            PendingIdentityCrop(preset, destToken, captureToken)
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                },
            )
    }
}

/**
 * Deletes [uri] only if it points to a file inside this coordinator's managed cache directories
 * (`identity_crops` or `camera_captures`). External or gallery URIs are left untouched.
 */
fun deleteManagedIdentityImageCacheFile(
    context: Context,
    uri: Uri?,
): Boolean {
    val path = uri?.takeIf { it.scheme == "file" }?.path
    val cacheDir = context.cacheDir
    return if (path == null || cacheDir == null) {
        false
    } else {
        runCatching {
            val target = File(path).canonicalFile
            val cropDir = File(cacheDir, IDENTITY_CROP_DIR).canonicalFile
            val captureDir = File(cacheDir, CAMERA_CAPTURE_DIR).canonicalFile
            val isManaged = target.parentFile == cropDir || target.parentFile == captureDir
            isManaged && target.exists() && target.delete()
        }.getOrDefault(false)
    }
}

class IdentityImagePickerController internal constructor(
    private val openSheet: (preset: IdentityImagePreset, hasExistingImage: Boolean) -> Unit,
) {
    fun open(
        preset: IdentityImagePreset,
        hasExistingImage: Boolean,
    ) {
        openSheet(preset, hasExistingImage)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberIdentityImagePicker(
    onImageCropped: (IdentityImagePreset, Uri) -> Unit,
    onImageRemoved: (IdentityImagePreset) -> Unit,
    onError: (String) -> Unit,
): IdentityImagePickerController {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val themeColors = remember(colorScheme) { AspectCropThemeColors.fromColorScheme(colorScheme) }
    val hasCameraHardware =
        remember(context) {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        }

    val currentOnImageCropped by rememberUpdatedState(onImageCropped)
    val currentOnImageRemoved by rememberUpdatedState(onImageRemoved)
    val currentOnError by rememberUpdatedState(onError)
    val cameraPermissionDeniedMessage = stringResource(R.string.identity_image_picker_camera_permission_denied)
    val currentCameraPermissionDeniedMessage by rememberUpdatedState(cameraPermissionDeniedMessage)

    var activeSheetPreset by rememberSaveable(stateSaver = IdentityImagePreset.NullableSaver) {
        mutableStateOf(null)
    }
    var activeSheetCanRemove by rememberSaveable { mutableStateOf(false) }
    var pendingPermissionPreset by rememberSaveable(stateSaver = IdentityImagePreset.NullableSaver) {
        mutableStateOf(null)
    }
    var pendingLibraryPreset by rememberSaveable(stateSaver = IdentityImagePreset.NullableSaver) {
        mutableStateOf(null)
    }
    var pendingCapture by rememberSaveable(stateSaver = PendingIdentityCapture.Saver) {
        mutableStateOf(null)
    }
    var pendingCrop by rememberSaveable(stateSaver = PendingIdentityCrop.Saver) {
        mutableStateOf(null)
    }

    val cropLauncher =
        rememberLauncherForActivityResult(contract = AspectCropContract()) { result ->
            val crop = pendingCrop
            pendingCrop = null
            handleAspectCropResult(context, crop, result, currentOnImageCropped, currentOnError)
        }

    val takePictureLauncher =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.TakePicture()) { captured ->
            val capture = pendingCapture
            pendingCapture = null
            handleCameraCaptureResult(
                context = context,
                capture = capture,
                captured = captured,
                themeColors = themeColors,
                cropLauncher = cropLauncher,
                setPendingCrop = { pendingCrop = it },
                onError = currentOnError,
            )
        }

    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.RequestPermission()) { granted ->
            val preset = pendingPermissionPreset
            pendingPermissionPreset = null
            if (preset != null) {
                if (granted) {
                    launchIdentityCamera(context, preset, takePictureLauncher, { pendingCapture = it }, currentOnError)
                } else {
                    currentOnError(currentCameraPermissionDeniedMessage)
                }
            }
        }

    val photoPickerLauncher =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.PickVisualMedia()) { uri ->
            val preset = pendingLibraryPreset
            pendingLibraryPreset = null
            if (uri != null && preset != null) {
                launchIdentityCrop(
                    context = context,
                    preset = preset,
                    sourceUri = uri,
                    themeColors = themeColors,
                    cropLauncher = cropLauncher,
                    setPendingCrop = { pendingCrop = it },
                    onError = currentOnError,
                )
            }
        }

    activeSheetPreset?.let { preset ->
        IdentityImageSourceSheet(
            preset = preset,
            showCameraOption = hasCameraHardware,
            showRemoveOption = activeSheetCanRemove,
            onDismiss = { activeSheetPreset = null },
            onTakePhoto = {
                activeSheetPreset = null
                startIdentityCameraFlow(
                    context = context,
                    preset = preset,
                    permissionLauncher = cameraPermissionLauncher,
                    takePictureLauncher = takePictureLauncher,
                    setPendingPermissionPreset = { pendingPermissionPreset = it },
                    setPendingCapture = { pendingCapture = it },
                    onError = currentOnError,
                )
            },
            onChooseFromLibrary = {
                activeSheetPreset = null
                startIdentityLibraryFlow(
                    context = context,
                    preset = preset,
                    photoPickerLauncher = photoPickerLauncher,
                    setPendingLibraryPreset = { pendingLibraryPreset = it },
                    onError = currentOnError,
                )
            },
            onRemove = {
                activeSheetPreset = null
                currentOnImageRemoved(preset)
            },
        )
    }

    return remember {
        IdentityImagePickerController(
            openSheet = { preset, hasExistingImage ->
                activeSheetCanRemove = hasExistingImage
                activeSheetPreset = preset
            },
        )
    }
}

private fun handleAspectCropResult(
    context: Context,
    crop: PendingIdentityCrop?,
    result: AspectCropResult,
    onImageCropped: (IdentityImagePreset, Uri) -> Unit,
    onError: (String) -> Unit,
) {
    if (crop != null && crop.accepts(context, result)) {
        onImageCropped(crop.preset, (result as AspectCropResult.Success).uri)
    } else if (result == AspectCropResult.Failed) {
        onError(context.getString(R.string.identity_image_picker_crop_failed))
    }
}

private fun handleCameraCaptureResult(
    context: Context,
    capture: PendingIdentityCapture?,
    captured: Boolean,
    themeColors: AspectCropThemeColors,
    cropLauncher: ActivityResultLauncher<AspectCropInput>,
    setPendingCrop: (PendingIdentityCrop?) -> Unit,
    onError: (String) -> Unit,
) {
    if (capture == null) return
    val captureFile = capture.file(context)
    if (captured && captureFile.exists() && captureFile.length() > 0L) {
        launchIdentityCrop(
            context = context,
            preset = capture.preset,
            sourceUri = Uri.fromFile(captureFile),
            themeColors = themeColors,
            cropLauncher = cropLauncher,
            setPendingCrop = setPendingCrop,
            onError = onError,
            cameraCaptureToken = capture.token,
        )
    } else {
        capture.cleanup(context)
    }
}

private fun launchIdentityCrop(
    context: Context,
    preset: IdentityImagePreset,
    sourceUri: Uri,
    themeColors: AspectCropThemeColors,
    cropLauncher: ActivityResultLauncher<AspectCropInput>,
    setPendingCrop: (PendingIdentityCrop?) -> Unit,
    onError: (String) -> Unit,
    cameraCaptureToken: UUID? = null,
) {
    val crop = PendingIdentityCrop(preset = preset, cameraCaptureToken = cameraCaptureToken)
    setPendingCrop(crop)
    try {
        cropLauncher.launch(
            AspectCropInput(
                sourceUri = sourceUri,
                destinationUri = Uri.fromFile(crop.destinationFile(context)),
                preset = preset,
                themeColors = themeColors,
                toolbarTitle = context.getString(preset.cropTitleRes),
            ),
        )
    } catch (e: ActivityNotFoundException) {
        Timber.e(e, "Failed to launch UCrop for preset %s", preset.name)
        setPendingCrop(null)
        crop.cleanupAll(context)
        onError(context.getString(R.string.identity_image_picker_crop_failed))
    } catch (e: SecurityException) {
        Timber.e(e, "Security error launching UCrop for preset %s", preset.name)
        setPendingCrop(null)
        crop.cleanupAll(context)
        onError(context.getString(R.string.identity_image_picker_crop_failed))
    }
}

private fun startIdentityCameraFlow(
    context: Context,
    preset: IdentityImagePreset,
    permissionLauncher: ActivityResultLauncher<String>,
    takePictureLauncher: ActivityResultLauncher<Uri>,
    setPendingPermissionPreset: (IdentityImagePreset?) -> Unit,
    setPendingCapture: (PendingIdentityCapture?) -> Unit,
    onError: (String) -> Unit,
) {
    val hasPermission =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    if (hasPermission) {
        launchIdentityCamera(context, preset, takePictureLauncher, setPendingCapture, onError)
    } else {
        setPendingPermissionPreset(preset)
        permissionLauncher.launch(Manifest.permission.CAMERA)
    }
}

private fun launchIdentityCamera(
    context: Context,
    preset: IdentityImagePreset,
    takePictureLauncher: ActivityResultLauncher<Uri>,
    setPendingCapture: (PendingIdentityCapture?) -> Unit,
    onError: (String) -> Unit,
) {
    val capture = PendingIdentityCapture(preset = preset)
    setPendingCapture(capture)
    try {
        takePictureLauncher.launch(capture.contentUri(context))
    } catch (e: ActivityNotFoundException) {
        Timber.e(e, "No camera app available for preset %s", preset.name)
        setPendingCapture(null)
        capture.cleanup(context)
        onError(context.getString(R.string.identity_image_picker_camera_unavailable))
    } catch (e: IllegalArgumentException) {
        Timber.e(e, "Failed to create FileProvider URI for preset %s", preset.name)
        setPendingCapture(null)
        capture.cleanup(context)
        onError(context.getString(R.string.identity_image_picker_camera_unavailable))
    } catch (e: SecurityException) {
        Timber.e(e, "Security error launching camera for preset %s", preset.name)
        setPendingCapture(null)
        capture.cleanup(context)
        onError(context.getString(R.string.identity_image_picker_camera_permission_denied))
    }
}

private fun startIdentityLibraryFlow(
    context: Context,
    preset: IdentityImagePreset,
    photoPickerLauncher: ActivityResultLauncher<PickVisualMediaRequest>,
    setPendingLibraryPreset: (IdentityImagePreset?) -> Unit,
    onError: (String) -> Unit,
) {
    setPendingLibraryPreset(preset)
    try {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    } catch (e: ActivityNotFoundException) {
        Timber.e(e, "Failed to launch photo library picker for preset %s", preset.name)
        setPendingLibraryPreset(null)
        onError(context.getString(R.string.identity_image_picker_crop_failed))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IdentityImageSourceSheet(
    preset: IdentityImagePreset,
    showCameraOption: Boolean,
    showRemoveOption: Boolean,
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onChooseFromLibrary: () -> Unit,
    onRemove: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(preset.sheetTitleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )

            if (showCameraOption) {
                IdentityImageSourceOptionRow(
                    icon = Icons.Outlined.PhotoCamera,
                    label = stringResource(R.string.identity_image_picker_take_photo),
                    onClick = onTakePhoto,
                )
            }

            IdentityImageSourceOptionRow(
                icon = Icons.Outlined.PhotoLibrary,
                label = stringResource(R.string.identity_image_picker_choose_from_library),
                onClick = onChooseFromLibrary,
            )

            if (showRemoveOption) {
                IdentityImageSourceOptionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = stringResource(R.string.identity_image_picker_remove),
                    isDestructive = true,
                    onClick = onRemove,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun IdentityImageSourceOptionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    isDestructive: Boolean = false,
) {
    val tint =
        if (isDestructive) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
        )
    }
}
