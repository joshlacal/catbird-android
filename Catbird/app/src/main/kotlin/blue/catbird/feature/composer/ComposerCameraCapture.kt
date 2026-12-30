package blue.catbird.feature.composer

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.UUID

internal const val CAMERA_CAPTURES_DIR = "camera_captures"

internal data class CameraCaptureTarget(
    val uri: Uri,
    val file: File,
)

internal fun Context.canCapturePhoto(): Boolean {
    val hasCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    if (!hasCamera) return false
    val captureIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
    return captureIntent.resolveActivity(packageManager) != null
}

internal fun Context.createCameraCaptureTarget(): CameraCaptureTarget {
    val dir = File(cacheDir, CAMERA_CAPTURES_DIR)
    if (!dir.exists() && !dir.mkdirs()) {
        throw IOException("Failed to create camera capture cache directory")
    }
    val file = File(dir, "capture_${UUID.randomUUID()}.jpg")
    if (!file.exists() && !file.createNewFile()) {
        throw IOException("Failed to create temporary camera capture file")
    }
    val uri =
        FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            file,
        )
    return CameraCaptureTarget(uri = uri, file = file)
}

internal fun deleteCameraCaptureFile(path: String?) {
    if (path.isNullOrBlank()) return
    val file = File(path)
    if (file.exists() && !file.delete()) {
        Timber.w("Failed to delete temporary camera capture file: %s", file.name)
    }
}

@Composable
internal fun rememberCameraCapture(viewModel: PostComposerViewModel): (() -> Unit)? {
    val context = LocalContext.current
    val canCapture = remember(context) { context.canCapturePhoto() }

    val takePictureLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.TakePicture(),
            onResult = viewModel::finishCameraCapture,
        )

    val launchCamera: () -> Unit = {
        val target =
            try {
                context.createCameraCaptureTarget()
            } catch (e: IOException) {
                Timber.w(e, "Failed to create camera capture file")
                viewModel.onCameraUnavailable()
                null
            } catch (e: IllegalArgumentException) {
                Timber.w(e, "Failed to resolve FileProvider URI for camera capture")
                viewModel.onCameraUnavailable()
                null
            }
        if (target != null) {
            viewModel.beginCameraCapture(target.uri, target.file.absolutePath)
            try {
                takePictureLauncher.launch(target.uri)
            } catch (e: ActivityNotFoundException) {
                Timber.w(e, "No camera activity available to handle TakePicture")
                viewModel.cancelCameraCapture()
                viewModel.onCameraUnavailable()
            }
        }
    }

    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                launchCamera()
            } else {
                viewModel.onCameraPermissionDenied()
            }
        }

    return if (!canCapture) {
        null
    } else {
        {
            val hasPermission =
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            if (hasPermission) {
                launchCamera()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }
}
