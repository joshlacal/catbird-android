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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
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
}

// Keep the destination token, never a caller-supplied path, across activity recreation.
internal data class PendingCrop(
    val target: CropTarget,
    private val token: UUID = UUID.randomUUID(),
) {
    fun destination(context: Context): File = File(context.cacheDir, "crop_$token.jpg")

    fun accepts(
        context: Context,
        result: CropResult,
    ): Boolean {
        val file = destination(context)
        if (result is CropResult.Success && result.uri == Uri.fromFile(file)) return true
        file.delete()
        return false
    }

    suspend fun applyTo(
        context: Context,
        ioDispatcher: CoroutineDispatcher,
        thread: () -> ComposerThreadState,
        dispatch: (ComposerAction.SetImageCrop) -> Unit,
    ): Boolean {
        val input = destination(context)
        var staged: File? = null
        try {
            if (!target.matches(thread())) return false
            val (file, width, height) =
                withContext(ioDispatcher) {
                    // Track the output before the cancellable hop back to the main thread.
                    context.processAndSaveImage(Uri.fromFile(input), context.contentResolver).also { staged = it.first }
                }
            val action = target.cropAction(thread(), Uri.fromFile(file), width, height)
            if (action != null) {
                dispatch(action)
                staged = null
            }
            return action != null
        } finally {
            input.delete()
            staged?.delete()
        }
    }

    companion object {
        val Saver =
            listSaver<PendingCrop?, String>(
                save = { crop ->
                    crop?.run { listOf(target.postId, target.imageId, target.sourceUri, token.toString()) }.orEmpty()
                },
                restore = {
                    if (it.size == 4) PendingCrop(CropTarget(it[0], it[1], it[2]), UUID.fromString(it[3])) else null
                },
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
    onCropped: (PendingCrop) -> Unit,
    onFailure: () -> Unit,
): (CropTarget) -> Unit {
    val context = LocalContext.current
    var pending by rememberSaveable(stateSaver = PendingCrop.Saver) { mutableStateOf(null) }
    val launcher =
        rememberLauncherForActivityResult(CropImageContract()) { result ->
            val crop = pending
            pending = null
            if (crop != null && crop.accepts(context, result)) {
                onCropped(crop)
            } else if (result != CropResult.Cancelled) {
                onFailure()
            }
        }
    return { target ->
        if (pending == null) {
            val crop = PendingCrop(target)
            pending = crop
            try {
                launcher.launch(CropImageInput(target.sourceUri.toUri(), Uri.fromFile(crop.destination(context))))
            } catch (_: RuntimeException) {
                pending = null
                crop.destination(context).delete()
                onFailure()
            }
        }
    }
}
