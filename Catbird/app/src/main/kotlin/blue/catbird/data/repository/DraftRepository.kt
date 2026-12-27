package blue.catbird.data.repository

import android.content.Context
import androidx.core.content.edit
import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyDraftCreateDraftInput
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftWithId
import blue.catbird.petrel.generated.AppBskyDraftDeleteDraftInput
import blue.catbird.petrel.generated.AppBskyDraftGetDraftsParameters
import blue.catbird.petrel.generated.AppBskyDraftUpdateDraftInput
import blue.catbird.petrel.generated.createDraft
import blue.catbird.petrel.generated.deleteDraft
import blue.catbird.petrel.generated.getDrafts
import blue.catbird.petrel.generated.updateDraft
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeviceIdProvider
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val prefs = context.getSharedPreferences("catbird_device", Context.MODE_PRIVATE)

        fun getDeviceId(): String {
            var id = prefs.getString("device_id", null)
            if (id == null) {
                id = UUID.randomUUID().toString()
                prefs.edit { putString("device_id", id) }
            }
            return id
        }

        fun getDeviceName(): String {
            val manufacturer =
                android.os.Build.MANUFACTURER
                    .orEmpty()
            val model =
                android.os.Build.MODEL
                    .orEmpty()
            return "$manufacturer $model".trim().ifBlank { "Android Device" }
        }
    }

data class DraftSummary(
    val id: String,
    val createdAt: String,
    val updatedAt: String,
    val draft: AppBskyDraftDefsDraft,
    val postCount: Int,
    val mediaCount: Int,
    val hasMissingMedia: Boolean,
    val isOriginatingDevice: Boolean,
    val previewText: String,
    val localRefs: Set<String>,
)

@Singleton
class DraftRepository
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val mediaStore: DraftMediaStore,
        private val deviceIdProvider: DeviceIdProvider,
    ) {
        class DraftLimitReachedException : Exception("You've reached the maximum number of drafts")

        class DraftTextTooLongException : Exception("One or more posts are too long to save as a draft.")

        data class DraftPage(
            val drafts: List<DraftSummary>,
            val cursor: String?,
        )

        suspend fun list(cursor: String? = null): Result<DraftPage> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val resp =
                        atProtoClient.app.bsky.draft.getDrafts(
                            AppBskyDraftGetDraftsParameters(cursor = cursor, limit = 50),
                        )
                    val data = resp.data ?: throw Exception("Failed to load drafts: HTTP ${resp.responseCode}")

                    val currentDeviceId = deviceIdProvider.getDeviceId()

                    val summaries =
                        data.drafts.map { view ->
                            val draft = view.draft
                            val postCount = draft.posts.size
                            var mediaCount = 0
                            var missingCount = 0
                            val refs = mutableSetOf<String>()

                            draft.posts.forEach { post ->
                                post.embedGallery?.items?.forEach { item ->
                                    if (item is AppBskyDraftDefsDraftEmbedGalleryItemsDraftEmbedGalleryItemsUnion.DraftEmbedImage) {
                                        val path = item.value.localRef.path
                                        refs.add(path)
                                        mediaCount++
                                        if (!mediaStore.exists(path)) missingCount++
                                    }
                                }
                                post.embedImages?.forEach { img ->
                                    val path = img.localRef.path
                                    refs.add(path)
                                    mediaCount++
                                    if (!mediaStore.exists(path)) missingCount++
                                }
                                post.embedVideos?.forEach { vid ->
                                    val path = vid.localRef.path
                                    refs.add(path)
                                    mediaCount++
                                    if (!mediaStore.exists(path)) missingCount++
                                    vid.captions?.forEach { cap ->
                                        refs.add(DraftMapper.captionRefPath(path, cap.lang.toString()))
                                    }
                                }
                            }

                            val previewText =
                                draft.posts
                                    .firstOrNull()
                                    ?.text
                                    .orEmpty()
                            val isOriginatingDevice = draft.deviceId == currentDeviceId

                            DraftSummary(
                                id = view.id,
                                createdAt = view.createdAt.toString(),
                                updatedAt = view.updatedAt.toString(),
                                draft = draft,
                                postCount = postCount,
                                mediaCount = mediaCount,
                                hasMissingMedia = missingCount > 0,
                                isOriginatingDevice = isOriginatingDevice,
                                previewText = previewText,
                                localRefs = refs,
                            )
                        }

                    DraftPage(drafts = summaries, cursor = data.cursor)
                }
            }

        suspend fun save(
            state: ComposerThreadState,
            existingId: String? = null,
        ): Result<String> =
            withContext(Dispatchers.IO) {
                runCatching {
                    if (state.posts.any { it.serverDraftText.length > 1000 }) {
                        throw DraftTextTooLongException()
                    }

                    val deviceId = deviceIdProvider.getDeviceId()
                    val deviceName = deviceIdProvider.getDeviceName()
                    val (draft, mediaMap) = DraftMapper.toServerDraft(state, deviceId, deviceName)

                    val draftId =
                        if (existingId != null) {
                            val input =
                                AppBskyDraftUpdateDraftInput(
                                    draft = AppBskyDraftDefsDraftWithId(id = existingId, draft = draft),
                                )
                            val resp =
                                atProtoClient.app.bsky.draft
                                    .updateDraft(input)
                            if (resp.responseCode !in 200..299) {
                                throw Exception("Failed to update draft: HTTP ${resp.responseCode}")
                            }
                            existingId
                        } else {
                            val input = AppBskyDraftCreateDraftInput(draft = draft)
                            val resp =
                                atProtoClient.app.bsky.draft
                                    .createDraft(input)
                            if (resp.responseCode == 400 && resp.errorBody?.contains("DraftLimitReached") == true) {
                                throw DraftLimitReachedException()
                            }
                            val output =
                                resp.data ?: throw Exception("Failed to create draft: HTTP ${resp.responseCode} ${resp.errorBody ?: ""}")
                            output.id
                        }

                    // Save local media files
                    mediaMap.forEach { (refPath, sourceUri) ->
                        // Caption keys are per video + language, not per file, so always rewrite them.
                        if (!mediaStore.exists(refPath) || DraftMapper.isCaptionRefPath(refPath)) {
                            mediaStore.save(refPath, sourceUri)
                        }
                    }

                    draftId
                }
            }

        suspend fun loadDraftState(summary: DraftSummary): ComposerThreadState =
            withContext(Dispatchers.IO) {
                // Captions carried inline (drafts from another client, or an evicted local copy) are
                // written back to the media store so the composer has a file to upload.
                summary.draft.posts.forEach { post ->
                    post.embedVideos?.forEach { vid ->
                        vid.captions?.forEach { cap ->
                            val ref = DraftMapper.captionRefPath(vid.localRef.path, cap.lang.toString())
                            if (cap.content.isNotBlank() && !mediaStore.exists(ref)) {
                                mediaStore.saveText(ref, cap.content)
                            }
                        }
                    }
                }
                val loadedMedia = mutableMapOf<String, File>()
                summary.localRefs.forEach { refPath ->
                    mediaStore.load(refPath)?.let { loadedMedia[refPath] = it }
                }
                val state = DraftMapper.fromServerDraft(summary.draft, loadedMedia)
                state.copy(draftId = summary.id, isDirty = false)
            }

        suspend fun delete(
            id: String,
            localRefs: Set<String>,
        ): Result<Unit> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val response =
                        atProtoClient.app.bsky.draft.deleteDraft(
                            AppBskyDraftDeleteDraftInput(id = id),
                        )
                    // A cancelled transport can still return a response. Keep all local copies until confirmation.
                    currentCoroutineContext().ensureActive()
                    check(response.responseCode in 200..299) {
                        Timber.w("Draft deletion failed with HTTP %d", response.responseCode)
                        "Couldn’t delete this draft. Try again."
                    }
                    localRefs.forEach { refPath ->
                        currentCoroutineContext().ensureActive()
                        mediaStore.delete(refPath)
                    }
                }.onFailure { if (it is CancellationException) throw it }
            }
    }
