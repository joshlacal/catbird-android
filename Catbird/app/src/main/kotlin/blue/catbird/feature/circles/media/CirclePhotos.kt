package blue.catbird.feature.circles.media

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import blue.catbird.R
import blue.catbird.feature.circles.data.CircleImage
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CirclePhotos(
    images: List<CircleImage>,
    load: suspend (CircleImage) -> Bitmap,
) {
    Column {
        for (image in images) {
            key(image) {
                val result by produceState<Result<Bitmap>?>(null, image) {
                    value =
                        try {
                            Result.success(load(image))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Result.failure(IllegalStateException("Failed to fetch Circle photo"))
                        }
                }
                val photo = result?.getOrNull()
                val ratio = image.width?.let { w -> image.height?.let { h -> w.toFloat() / h } } ?: 1.5f
                Box(
                    modifier = Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.75f, 2.5f)).clip(MaterialTheme.shapes.medium),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        photo != null ->
                            Image(
                                bitmap = photo.asImageBitmap(),
                                contentDescription = image.alt?.takeIf { it.isNotBlank() } ?: stringResource(R.string.circle_photo),
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = ContentScale.Fit,
                            )
                        result == null -> CircularWavyProgressIndicator()
                        else -> Text(stringResource(R.string.circle_photo_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
