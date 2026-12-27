package blue.catbird.feature.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.badgeState
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.petrel.core.types.Blob
import blue.catbird.util.Graphemes
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    val isVerified: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
    val saveSuccess: Boolean = false,
) {
    val displayNameGraphemes: Int get() = Graphemes.count(displayName)
    val descriptionGraphemes: Int get() = Graphemes.count(description)
    val isDisplayNameOverLimit: Boolean get() = displayNameGraphemes > 64
    val isDescriptionOverLimit: Boolean get() = descriptionGraphemes > 256

    val showVerificationLossWarning: Boolean
        get() = isVerified && displayName != initialDisplayName

    val hasUnsavedChanges: Boolean
        get() =
            displayName != initialDisplayName ||
                description != initialDescription ||
                avatarUri != null ||
                bannerUri != null ||
                avatarCleared ||
                bannerCleared

    val canSave: Boolean
        get() = hasUnsavedChanges && !isDisplayNameOverLimit && !isDescriptionOverLimit && !isSaving
}

@HiltViewModel
class EditProfileViewModel
    @Inject
    constructor(
        private val profileRepository: ProfileRepository,
        private val sessionManager: SessionManager,
        private val json: Json,
        @ApplicationContext private val context: Context,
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

                    val isVerified =
                        profileDetailed.verification?.let {
                            badgeState(it, hideBadges = false).isVerified
                        } == true

                    _uiState.update {
                        it.copy(
                            initialDisplayName = profileDetailed.displayName ?: "",
                            initialDescription = profileDetailed.description ?: "",
                            displayName = profileDetailed.displayName ?: "",
                            description = profileDetailed.description ?: "",
                            avatarUrl = profileDetailed.avatarUrl,
                            bannerUrl = profileDetailed.bannerUrl,
                            isVerified = isVerified,
                            isLoading = false,
                        )
                    }
                } else {
                    val failure = profileResult.exceptionOrNull() ?: recordResult.exceptionOrNull()
                    Timber.e(failure, "Failed to load profile for editing")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = failure ?: IllegalStateException("Failed to load profile"),
                            fallbackTitle = "Couldn't load profile",
                            fallbackMessage = "We couldn't load your profile right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = mapped.message,
                        )
                    }
                }
            }
        }

        fun onDisplayNameChanged(name: String) {
            _uiState.update { it.copy(displayName = name) }
        }

        fun onDescriptionChanged(desc: String) {
            _uiState.update { it.copy(description = desc) }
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
            if (!currentState.canSave) return

            val myDid = sessionManager.getSession()?.did ?: return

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
                    profileRepository.updateProfileRecord(updatedRecord, swapRecord = existingCid).getOrThrow()

                    // Poll profile up to 5 times (1s apart) to verify commit
                    repeat(5) {
                        val p = profileRepository.getProfile(myDid).getOrNull()
                        if (p != null &&
                            (p.displayName ?: "") == currentState.displayName &&
                            (p.description ?: "") == currentState.description
                        ) {
                            _uiState.update { it.copy(isSaving = false, saveSuccess = true) }
                            return@launch
                        }
                        delay(1000)
                    }

                    _uiState.update { it.copy(isSaving = false, saveSuccess = true) }
                } catch (e: Exception) {
                    Timber.e(e, "Failed to save profile")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't save profile",
                            fallbackMessage = "We couldn't save your profile right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            error = mapped.message,
                        )
                    }
                }
            }
        }

        private suspend fun processImage(
            uri: Uri,
            isAvatar: Boolean,
        ): ByteArray? =
            withContext(Dispatchers.IO) {
                try {
                    val inputStream = context.contentResolver.openInputStream(uri) ?: return@withContext null
                    val original = BitmapFactory.decodeStream(inputStream)
                    inputStream.close()

                    if (original == null) return@withContext null

                    val maxDimension = if (isAvatar) 1000 else 2000
                    val maxBytes = 1_000_000 // 1MB

                    var width = original.width
                    var height = original.height

                    if (width > maxDimension || height > maxDimension) {
                        val ratio = width.toFloat() / height.toFloat()
                        if (width > height) {
                            width = maxDimension
                            height = (maxDimension / ratio).toInt()
                        } else {
                            height = maxDimension
                            width = (maxDimension * ratio).toInt()
                        }
                    }

                    val scaled =
                        if (width != original.width || height != original.height) {
                            original.scale(width, height)
                        } else {
                            original
                        }

                    var quality = 90
                    var output = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)

                    while (output.size() > maxBytes && quality > 10) {
                        quality -= 10
                        output = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
                    }

                    if (scaled != original) {
                        scaled.recycle()
                    }
                    original.recycle()

                    output.toByteArray()
                } catch (e: Exception) {
                    Timber.e(e, "Image processing failed")
                    null
                }
            }
    }
