package blue.catbird.services.posting

import blue.catbird.petrel.core.types.Blob
import kotlinx.serialization.json.Json

/**
 * Encodes the video blob uploaded by [VideoUploadManager] into `ComposerVideoState.Done.blobJson`
 * so it survives SavedStateHandle and is reused at publish time.
 */
internal object VideoBlobCodec {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    fun encode(blob: Blob): String = json.encodeToString(Blob.serializer(), blob)

    /**
     * Returns the blob, or null for legacy CID-only strings and anything without a reference;
     * callers then upload from the video URI as before.
     */
    fun decode(blobJson: String?): Blob? {
        if (blobJson.isNullOrBlank() || !blobJson.trimStart().startsWith("{")) return null
        val blob =
            runCatching { json.decodeFromString(Blob.serializer(), blobJson) }.getOrNull()
                ?: return null
        val hasRef = !blob.ref?.link.isNullOrBlank() || !blob.cid.isNullOrBlank()
        return if (hasRef && blob.size > 0) blob else null
    }
}
