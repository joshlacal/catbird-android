package blue.catbird.services.posting

import blue.catbird.feature.composer.state.VideoCaptionRules
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.generated.ComAtprotoRepoUploadBlobOutput
import blue.catbird.petrel.network.ATProtoResponse
import javax.inject.Inject

/**
 * Uploads one WebVTT caption track as a blob with `Content-Type: text/vtt`.
 *
 * The generated `uploadBlob` sends `*` + `/` + `*`; the PDS cannot sniff a text file's type,
 * so the blob would not satisfy `app.bsky.embed.video#caption.file` (accept `text/vtt`).
 */
open class VideoCaptionUploader
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
    ) {
        open suspend fun upload(bytes: ByteArray): Blob {
            require(bytes.size <= VideoCaptionRules.MAX_CAPTION_BYTES) {
                "Caption file exceeds ${VideoCaptionRules.MAX_CAPTION_BYTES} bytes"
            }
            val response: ATProtoResponse<ComAtprotoRepoUploadBlobOutput> =
                atProtoClient.networkService.performRequest(
                    method = "POST",
                    endpoint = "com.atproto.repo.uploadBlob",
                    headers =
                        mapOf(
                            "Content-Type" to VideoCaptionRules.VTT_MIME_TYPE,
                            "Accept" to "application/json",
                        ),
                    body = bytes,
                )
            return response.data?.blob
                ?: throw IllegalStateException("Failed to upload caption: HTTP ${response.responseCode} ${response.errorBody ?: ""}")
        }
    }
