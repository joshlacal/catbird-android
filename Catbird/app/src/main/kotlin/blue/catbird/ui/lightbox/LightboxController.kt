package blue.catbird.ui.lightbox

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class LightboxImage(
    val fullsizeUri: String,
    val thumbUri: String?,
    val alt: String?,
    val aspectRatio: Pair<Int, Int>? = null,
)

/**
 * Optional origin bounds in window coordinates (pixels) for shared-element / hero entry transitions.
 */
data class LightboxSourceBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

data class LightboxRequest(
    val images: List<LightboxImage>,
    val initialIndex: Int,
    val sourceKey: String? = null,
    val sourceBounds: LightboxSourceBounds? = null,
)

@Singleton
class LightboxController
    @Inject
    constructor() {
        private val _current = MutableStateFlow<LightboxRequest?>(null)
        val current: StateFlow<LightboxRequest?> = _current.asStateFlow()

        fun open(request: LightboxRequest) {
            if (_current.value == null && request.images.isNotEmpty()) {
                _current.value = request
            }
        }

        fun open(
            images: List<LightboxImage>,
            initialIndex: Int,
            sourceKey: String? = null,
            sourceBounds: LightboxSourceBounds? = null,
        ) {
            open(
                LightboxRequest(
                    images = images,
                    initialIndex = initialIndex,
                    sourceKey = sourceKey,
                    sourceBounds = sourceBounds,
                ),
            )
        }

        fun close(): Boolean =
            if (_current.value != null) {
                _current.value = null
                true
            } else {
                false
            }
    }

val LocalLightboxController =
    staticCompositionLocalOf<LightboxController> {
        error("LightboxController not provided")
    }
