package blue.catbird.services.posting

import android.content.ContentResolver
import android.net.Uri
import blue.catbird.domain.model.DraftPost
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/** The video is over the shared size cap; thrown before (known length) or while (unknown) reading. */
class VideoTooLargeException(
    val sizeBytes: Long?,
) : Exception(
        if (sizeBytes != null) {
            "Video size exceeds ${DraftPost.MAX_VIDEO_SIZE_MB} MB limit ($sizeBytes bytes)"
        } else {
            "Video size exceeds ${DraftPost.MAX_VIDEO_SIZE_MB} MB limit"
        },
    )

/** The heap could not hold the video; reported to the user instead of crashing the app. */
class VideoTooLargeForDeviceException(
    cause: Throwable,
) : Exception("This video is too large to upload on this device. Try a shorter or smaller clip.", cause)

/**
 * Reads a video fully into memory for `app.bsky.video.uploadVideo` (Petrel takes a ByteArray).
 * Known length: size checked before opening the stream, then one exact allocation (no
 * doubling growth). Unknown length: chunked read that aborts once past [maxBytes].
 */
internal object VideoBytesReader {
    fun read(
        resolver: ContentResolver,
        uri: Uri,
        maxBytes: Long = DraftPost.MAX_VIDEO_SIZE_BYTES,
    ): ByteArray {
        val length = knownLength(resolver, uri)
        if (length != null && length > maxBytes) throw VideoTooLargeException(length)
        return try {
            openVideo(resolver, uri).use {
                if (length != null) readExact(it, length.toInt()) else readBounded(it, maxBytes)
            }
        } catch (e: OutOfMemoryError) {
            throw VideoTooLargeForDeviceException(e)
        }
    }

    private fun openVideo(
        resolver: ContentResolver,
        uri: Uri,
    ): InputStream = resolver.openInputStream(uri) ?: throw IOException("Could not open video $uri")

    /** Byte length when the provider reports one; null (unknown) for 0, negative or failures. */
    internal fun knownLength(
        resolver: ContentResolver,
        uri: Uri,
    ): Long? {
        val length =
            runCatching {
                val path = uri.path
                if (uri.scheme == "file" && path != null) {
                    File(path).takeIf { it.isFile }?.length()
                } else {
                    resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                }
            }.getOrNull()
        return length?.takeIf { it > 0 }
    }

    internal fun readExact(
        input: InputStream,
        length: Int,
    ): ByteArray {
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(bytes, offset, length - offset)
            if (read < 0) break
            offset += read
        }
        if (offset < length) return bytes.copyOf(offset)
        if (input.read() != -1) throw IOException("Video changed while it was being read")
        return bytes
    }

    internal fun readBounded(
        input: InputStream,
        maxBytes: Long,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw VideoTooLargeException(null)
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
