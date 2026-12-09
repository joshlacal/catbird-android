package blue.catbird.services.media

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

internal class MediaSizeLimitExceededException(message: String) : IOException(message)

/**
 * Shared HTTPS URL validation, bounded streaming, and filename/path confinement
 * helpers for [MediaDownloadService] and [MediaShareService].
 */
internal object MediaTransferSecurity {
    const val DEFAULT_MAX_MEDIA_BYTES: Long = 50L * 1024L * 1024L // 50 MiB
    private const val MAX_BASE_NAME_LENGTH = 80
    private const val COPY_BUFFER_SIZE = 8 * 1024

    private val SAFE_EXTENSION_BY_MIME = mapOf(
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/png" to "png",
        "image/gif" to "gif",
        "image/webp" to "webp",
        "video/mp4" to "mp4",
    )

    private val NON_SAFE_NAME_CHARS = Regex("[^A-Za-z0-9_-]")

    fun defaultMediaOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    fun httpsOnlyClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    fun validateHttpsMediaUrl(rawUrl: String): HttpUrl {
        if (rawUrl.isEmpty() || rawUrl != rawUrl.trim() || rawUrl.any { it.isISOControl() }) {
            throw IllegalArgumentException("Media URL must be a valid non-empty HTTPS URL")
        }
        val parsed = rawUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Media URL must use https://")
        if (!parsed.isHttps || parsed.host.isBlank()) {
            throw IllegalArgumentException("Media URL must use https:// with a valid host")
        }
        return parsed
    }

    fun copyBounded(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long = DEFAULT_MAX_MEDIA_BYTES,
    ): Long {
        require(maxBytes > 0L) { "maxBytes must be positive" }
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw MediaSizeLimitExceededException("Media response exceeded maximum allowed size of $maxBytes bytes")
            }
            output.write(buffer, 0, read)
        }
        return total
    }

    fun sanitizeFileExtension(mimeType: String?): String {
        val normalized = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?: return "bin"
        return SAFE_EXTENSION_BY_MIME[normalized] ?: "bin"
    }

    fun sanitizeBaseFileName(rawName: String?, fallbackPrefix: String = "catbird"): String {
        val cleaned = rawName
            ?.replace(NON_SAFE_NAME_CHARS, "_")
            ?.replace(Regex("_+"), "_")
            ?.trim('_')
            ?.take(MAX_BASE_NAME_LENGTH)
            .orEmpty()
        return if (cleaned.isNotEmpty()) cleaned else "${fallbackPrefix}_${System.currentTimeMillis()}"
    }

    fun sanitizedFileName(
        rawBaseName: String?,
        mimeType: String?,
        fallbackPrefix: String = "catbird",
    ): String {
        val safeBase = sanitizeBaseFileName(rawBaseName, fallbackPrefix)
        val safeExt = sanitizeFileExtension(mimeType)
        return "$safeBase.$safeExt"
    }

    fun resolveConfinedFile(
        targetDir: File,
        rawBaseName: String?,
        mimeType: String?,
        fallbackPrefix: String = "catbird",
    ): File {
        if (!targetDir.exists()) targetDir.mkdirs()
        val canonicalDir = targetDir.canonicalFile
        val fileName = sanitizedFileName(rawBaseName, mimeType, fallbackPrefix)
        val candidate = File(canonicalDir, fileName).canonicalFile
        val expectedPrefix = canonicalDir.path + File.separator
        if (!candidate.path.startsWith(expectedPrefix) || candidate.parentFile != canonicalDir) {
            throw SecurityException("Refused media file path outside target directory")
        }
        return candidate
    }
}
