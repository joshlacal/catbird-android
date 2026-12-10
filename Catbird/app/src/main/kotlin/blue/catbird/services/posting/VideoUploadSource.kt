package blue.catbird.services.posting

import android.content.ContentResolver
import android.net.Uri
import blue.catbird.domain.model.DraftPost
import io.ktor.http.ContentType
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/** The video is over the shared size cap; thrown before (known length) or while (unknown) spooling. */
class VideoTooLargeException(
    val sizeBytes: Long?,
) : Exception(
        if (sizeBytes != null) {
            "Video size exceeds ${DraftPost.MAX_VIDEO_SIZE_MB} MB limit ($sizeBytes bytes)"
        } else {
            "Video size exceeds ${DraftPost.MAX_VIDEO_SIZE_MB} MB limit"
        },
    )

/** The file produced fewer or more bytes than its declared length while it was being sent. */
class VideoChangedDuringUploadException(
    expected: Long,
    actual: Long,
) : IOException(
        "Video changed while it was being uploaded " +
            "(expected $expected bytes, read ${if (actual > expected) "more" else actual.toString()})",
    )

/**
 * A video with a known byte length that can be opened (again) as a stream, so the upload body
 * never holds the file in heap and can be replayed if the HTTP stack retries. Unknown-length
 * providers are spooled to a cache file first (bounded by the cap), never into memory.
 */
class VideoUploadSource internal constructor(
    val length: Long,
    private val opener: () -> InputStream,
    private val cleanup: () -> Unit = {},
) : Closeable {
    fun openStream(): InputStream = opener()

    override fun close() = cleanup()

    companion object {
        private const val COPY_BUFFER_BYTES = 64 * 1024

        fun open(
            resolver: ContentResolver,
            uri: Uri,
            spoolDir: File,
            maxBytes: Long = DraftPost.MAX_VIDEO_SIZE_BYTES,
        ): VideoUploadSource {
            val opener = { checkNotNull(resolver.openInputStream(uri)) { "Could not open video $uri" } }
            val length = knownLength(resolver, uri)
            if (length != null) {
                if (length > maxBytes) throw VideoTooLargeException(length)
                return VideoUploadSource(length, opener)
            }
            val spool = File.createTempFile("video-upload-", ".bin", spoolDir)
            var spooled = false
            try {
                opener().use { input -> spool.outputStream().use { copyBounded(input, it, maxBytes) } }
                spooled = true
            } finally {
                if (!spooled) spool.delete()
            }
            return VideoUploadSource(spool.length(), { FileInputStream(spool) }, { spool.delete() })
        }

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

        internal fun copyBounded(
            input: InputStream,
            output: java.io.OutputStream,
            maxBytes: Long,
        ): Long {
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return total
                total += read
                if (total > maxBytes) throw VideoTooLargeException(null)
                output.write(buffer, 0, read)
            }
        }
    }
}

/**
 * Streaming request body for `app.bsky.video.uploadVideo`: a fixed `Content-Length` (so the
 * engine uses fixed-length streaming instead of buffering) and a 64 KiB copy loop from a fresh
 * stream per write. Reports `(sent, total)` after every chunk, checks cancellation between
 * chunks, and fails with [VideoChangedDuringUploadException] if the file is shorter or longer
 * than declared.
 */
class VideoUploadBody(
    private val source: VideoUploadSource,
    override val contentType: ContentType,
    private val onBytesSent: (sent: Long, total: Long) -> Unit = { _, _ -> },
) : OutgoingContent.WriteChannelContent() {
    override val contentLength: Long get() = source.length

    override suspend fun writeTo(channel: ByteWriteChannel) {
        val total = source.length
        source.openStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            var sent = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (sent + read > total) throw VideoChangedDuringUploadException(total, sent + read)
                channel.writeFully(buffer, 0, read)
                sent += read
                onBytesSent(sent, total)
            }
            if (sent != total) throw VideoChangedDuringUploadException(total, sent)
        }
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}
