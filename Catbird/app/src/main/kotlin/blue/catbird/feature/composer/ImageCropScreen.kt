package blue.catbird.feature.composer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerThreadState
import com.yalantis.ucrop.UCrop
import java.io.File
import java.util.UUID

sealed interface AddImagesResult {
    data object Full : AddImagesResult

    data class Partial(
        val added: Int,
        val dropped: Int,
    ) : AddImagesResult

    data object Ok : AddImagesResult
}

fun applyGalleryCap(
    current: Int,
    incoming: Int,
): AddImagesResult {
    if (current >= blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES) return AddImagesResult.Full
    if (current + incoming > blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES) {
        val added = blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES - current
        val dropped = incoming - added
        return AddImagesResult.Partial(added = added, dropped = dropped)
    }
    return AddImagesResult.Ok
}

data class CropImageInput(
    val sourceUri: Uri,
    val destinationUri: Uri,
)

internal data class CropTarget(
    val postId: String,
    val imageId: String,
    val sourceUri: String,
) {
    fun matches(thread: ComposerThreadState): Boolean =
        thread.posts.any { post ->
            post.id == postId && post.images.any { it.id == imageId && it.uri == sourceUri }
        }

    fun cropAction(
        thread: ComposerThreadState,
        uri: Uri,
        width: Int,
        height: Int,
    ): ComposerAction.SetImageCrop? =
        if (matches(thread)) {
            ComposerAction.SetImageCrop(postId, imageId, uri.toString(), width, height)
        } else {
            null
        }

    companion object {
        val Saver =
            listSaver<CropTarget?, String>(
                save = { target -> target?.let { listOf(it.postId, it.imageId, it.sourceUri) }.orEmpty() },
                restore = { if (it.size == 3) CropTarget(it[0], it[1], it[2]) else null },
            )
    }
}

internal sealed interface CropResult {
    data class Success(
        val uri: Uri,
    ) : CropResult

    data object Cancelled : CropResult

    data object Failed : CropResult
}

internal class CropImageContract : ActivityResultContract<CropImageInput, CropResult>() {
    override fun createIntent(
        context: Context,
        input: CropImageInput,
    ): Intent {
        val options =
            UCrop.Options().apply {
                setCompressionFormat(android.graphics.Bitmap.CompressFormat.JPEG)
                setCompressionQuality(90)
                setFreeStyleCropEnabled(true)
                setHideBottomControls(false)
            }
        return UCrop
            .of(input.sourceUri, input.destinationUri)
            .withOptions(options)
            .getIntent(context)
    }

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): CropResult =
        when (resultCode) {
            Activity.RESULT_CANCELED -> CropResult.Cancelled
            Activity.RESULT_OK -> intent?.let { UCrop.getOutput(it) }?.let { CropResult.Success(it) } ?: CropResult.Failed
            else -> CropResult.Failed
        }
}

@Composable
internal fun rememberCropImage(
    onCropped: (CropTarget, Uri) -> Unit,
    onFailure: () -> Unit,
): (CropTarget) -> Unit {
    val context = LocalContext.current
    var pending by rememberSaveable(stateSaver = CropTarget.Saver) { mutableStateOf(null) }
    val launcher =
        rememberLauncherForActivityResult(CropImageContract()) { result ->
            val target = pending
            pending = null
            when (result) {
                CropResult.Cancelled -> Unit
                CropResult.Failed -> onFailure()
                is CropResult.Success -> if (target != null) onCropped(target, result.uri) else onFailure()
            }
        }
    return { target ->
        if (pending == null) {
            pending = target
            try {
                launcher.launch(CropImageInput(target.sourceUri.toUri(), createCropDestinationUri(context)))
            } catch (_: RuntimeException) {
                pending = null
                onFailure()
            }
        }
    }
}

fun createCropDestinationUri(context: Context): Uri {
    val file = File(context.cacheDir, "crop_${UUID.randomUUID()}.jpg")
    return Uri.fromFile(file)
}
