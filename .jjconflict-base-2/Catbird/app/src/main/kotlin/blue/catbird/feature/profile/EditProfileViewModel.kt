package blue.catbird.feature.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.core.types.Blob
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.io.ByteArrayOutputStream
import javax.inject.Inject

data class EditProfileUiState(
    val initialDisplayName: String = "",
    val initialDescription: String = "",
    val displayName: String = "",
    val description: String = "",
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val avatarUri: Uri? = null,
    val bannerUri: Uri? = null,
    val avatarCleared: Boolean = false,
    val bannerCleared: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
    val saveSuccess: Boolean = false
) {
    val hasUnsavedChanges: Boolean
        get() = displayName != initialDisplayName ||
                description != initialDescription ||
                avatarUri != null ||
                bannerUri != null ||
                avatarCleared ||
                bannerCleared
}

@HiltViewModel
class EditProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val sessionManager: SessionManager,
    private val json: Json,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditProfileUiState())
    val uiState: StateFlow<EditProfileUiState> = _uiState.asStateFlow()

    private var existingCid: String? = null
    private var existingRecord: JsonObject = JsonObject(emptyMap())

    init {
        loadProfile()
    }

    private fun loadProfile() {
        val myDid = sessionManager.getSession()?.did
        if (myDid == null) {
            _uiState.update { it.copy(isLoading = false, error = "Not authenticated") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val profileResult = profileRepository.getProfile(myDid)
            val recordResult = profileRepository.getSelfProfileRecord()

            if (profileResult.isSuccess && recordResult.isSuccess) {
                val profileDetailed = profileResult.getOrThrow()
                val selfProfileRecord = recordResult.getOrThrow()
                existingCid = selfProfileRecord.cid
                existingRecord = selfProfileRecord.record ?: JsonObject(emptyMap())

                _uiState.update {
                    it.copy(
                        initialDisplayName = profileDetailed.displayName ?: "",
                        initialDescription = profileDetailed.description ?: "",
                        displayName = profileDetailed.displayName ?: "",
                        description = profileDetailed.description ?: "",
                        avatarUrl = profileDetailed.avatarUrl,
                        bannerUrl = profileDetailed.bannerUrl,
                        isLoading = false
                    )
                }
            } else {
                val errorMsg = profileResult.exceptionOrNull()?.message
                    ?: recordResult.exceptionOrNull()?.message
                    ?: "Failed to load profile"
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = errorMsg
                    )
                }
            }
        }
    }

    fun onDisplayNameChanged(name: String) {
        _uiState.update { it.copy(displayName = name.take(64)) }
    }

    fun onDescriptionChanged(desc: String) {
        _uiState.update { it.copy(description = desc.take(256)) }
    }

    fun onAvatarSelected(uri: Uri) {
        _uiState.update { it.copy(avatarUri = uri, avatarCleared = false) }
    }

    fun onBannerSelected(uri: Uri) {
        _uiState.update { it.copy(bannerUri = uri, bannerCleared = false) }
    }

    fun clearAvatar() {
        _uiState.update { it.copy(avatarUri = null, avatarCleared = true) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerUri = null, bannerCleared = true) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun saveProfile() {
        val currentState = _uiState.value
        if (currentState.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, error = null) }
            try {
                var avatarBlob: Blob? = null
                var bannerBlob: Blob? = null

                if (currentState.avatarUri != null) {
                    val bytes = processImage(currentState.avatarUri, isAvatar = true)
                    if (bytes == null) {
                        throw IllegalStateException("Failed to process avatar image")
                    }
                    val blobResult = profileRepository.uploadBlob(bytes)
                    avatarBlob = blobResult.getOrThrow()
                }

                if (currentState.bannerUri != null) {
                    val bytes = processImage(currentState.bannerUri, isAvatar = false)
                    if (bytes == null) {
                        throw IllegalStateException("Failed to process banner image")
                    }
                    val blobResult = profileRepository.uploadBlob(bytes)
                    bannerBlob = blobResult.getOrThrow()
                }

                val mutable = existingRecord.toMutableMap()
                mutable["\$type"] = JsonPrimitive("app.bsky.actor.profile")
                mutable["displayName"] = JsonPrimitive(currentState.displayName)
                mutable["description"] = JsonPrimitive(currentState.description)

                if (currentState.avatarCleared) {
                    mutable.remove("avatar")
                } else if (avatarBlob != null) {
                    mutable["avatar"] = json.encodeToJsonElement(Blob.serializer(), avatarBlob)
                }

                if (currentState.bannerCleared) {
                    mutable.remove("banner")
                } else if (bannerBlob != null) {
                    mutable["banner"] = json.encodeToJsonElement(Blob.serializer(), bannerBlob)
                }

                val updatedRecord = JsonObject(mutable)
                profileRepository.updateProfileRecord(updatedRecord, existingCid)
                    .onSuccess {
                        _uiState.update { it.copy(isSaving = false, saveSuccess = true) }
                    }
                    .onFailure { e ->
                        _uiState.update { it.copy(isSaving = false, error = e.message ?: "Failed to save profile") }
                    }
            } catch (e: Exception) {
                Timber.e(e, "Error saving profile")
                _uiState.update { it.copy(isSaving = false, error = e.message ?: "Failed to save profile") }
            }
        }
    }

    private suspend fun processImage(
        uri: Uri,
        isAvatar: Boolean
    ): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val contentResolver = context.contentResolver
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }

            val srcWidth = options.outWidth
            val srcHeight = options.outHeight
            if (srcWidth <= 0 || srcHeight <= 0) return@withContext null

            val maxW = if (isAvatar) 1000 else 1500
            val maxH = if (isAvatar) 1000 else 500

            var sampleSize = 1
            if (isAvatar) {
                val longestEdge = maxOf(srcWidth, srcHeight)
                while (longestEdge / sampleSize > maxW) {
                    sampleSize *= 2
                }
            } else {
                val scale = maxOf(srcWidth.toFloat() / maxW, srcHeight.toFloat() / maxH)
                while (scale / sampleSize > 1f) {
                    sampleSize *= 2
                }
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
            }
            val bitmap = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOptions)
            } ?: return@withContext null

            val currentWidth = bitmap.width
            val currentHeight = bitmap.height

            val scaledBitmap = if (isAvatar) {
                if (currentWidth > maxW || currentHeight > maxW) {
                    val ratio = currentWidth.toFloat() / currentHeight.toFloat()
                    val (targetWidth, targetHeight) = if (currentWidth > currentHeight) {
                        maxW to (maxW / ratio).toInt().coerceAtLeast(1)
                    } else {
                        (maxW * ratio).toInt().coerceAtLeast(1) to maxW
                    }
                    Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true).also {
                        if (it != bitmap) bitmap.recycle()
                    }
                } else {
                    bitmap
                }
            } else {
                val widthRatio = currentWidth.toFloat() / maxW.toFloat()
                val heightRatio = currentHeight.toFloat() / maxH.toFloat()
                val maxRatio = maxOf(widthRatio, heightRatio)
                if (maxRatio > 1.0f) {
                    val targetWidth = (currentWidth / maxRatio).toInt().coerceAtLeast(1)
                    val targetHeight = (currentHeight / maxRatio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true).also {
                        if (it != bitmap) bitmap.recycle()
                    }
                } else {
                    bitmap
                }
            }

            var quality = 90
            var compressedBytes: ByteArray? = null
            while (quality >= 0) {
                val bos = ByteArrayOutputStream()
                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                val bytes = bos.toByteArray()
                if (bytes.size <= 1_000_000) {
                    compressedBytes = bytes
                    break
                }
                quality -= 10
            }
            scaledBitmap.recycle()
            compressedBytes
        } catch (e: Exception) {
            Timber.e(e, "Failed to process image: $uri")
            null
        }
    }
}
