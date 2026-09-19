package blue.catbird.feature.composer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import com.yalantis.ucrop.UCrop
import java.io.File
import java.util.UUID

sealed interface AddImagesResult {
    data object Full : AddImagesResult
    data class Partial(val added: Int, val dropped: Int) : AddImagesResult
    data object Ok : AddImagesResult
}

fun applyGalleryCap(current: Int, incoming: Int): AddImagesResult {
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

class CropImageContract : ActivityResultContract<CropImageInput, Uri?>() {
    override fun createIntent(context: Context, input: CropImageInput): Intent {
        val options = UCrop.Options().apply {
            setCompressionFormat(android.graphics.Bitmap.CompressFormat.JPEG)
            setCompressionQuality(90)
            setFreeStyleCropEnabled(true)
            setHideBottomControls(false)
        }
        return UCrop.of(input.sourceUri, input.destinationUri)
            .withOptions(options)
            .getIntent(context)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        if (resultCode == Activity.RESULT_OK && intent != null) {
            return UCrop.getOutput(intent)
        }
        return null
    }
}

fun createCropDestinationUri(context: Context): Uri {
    val file = File(context.cacheDir, "crop_${UUID.randomUUID()}.jpg")
    return Uri.fromFile(file)
}
