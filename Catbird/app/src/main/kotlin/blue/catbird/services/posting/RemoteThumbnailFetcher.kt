package blue.catbird.services.posting

import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.services.media.MediaTransferSecurity
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal class RemoteThumbnailRejectedException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Fetches link-card / GIF preview thumbnails that came from untrusted metadata
 * (cardyb `image`, Tenor `previewUrl`) before they are re-uploaded as public blobs.
 *
 * Guards (Stitch insight ca4b1aed):
 * - https only, DNS hostname only (no IP literals, no localhost / reserved suffixes),
 *   checked on the initial URL and on every redirect hop (redirects followed manually).
 * - Every connection resolves through [AndroidPlatformTransport.PublicIpOnlyDns], which
 *   refuses loopback, RFC 1918, link-local (incl. 169.254.169.254), CGNAT, ULA,
 *   v4-mapped/NAT64 private targets, so DNS rebinding to a private address fails.
 * - `Content-Type: image/` required; `Content-Length` and streamed bytes capped.
 * - Connect/read/call timeouts.
 *
 * Callers must additionally verify the bytes decode as a bitmap before uploading.
 */
internal class RemoteThumbnailFetcher(
    baseClient: OkHttpClient,
    private val maxBytes: Long = MAX_THUMBNAIL_BYTES,
    private val maxRedirects: Int = MAX_REDIRECTS,
) {
    private val client: OkHttpClient =
        baseClient
            .newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(AndroidPlatformTransport.PublicIpOnlyDns(baseClient.dns))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()

    /** Returns the image bytes, or throws [RemoteThumbnailRejectedException] / [IOException]. */
    fun fetch(rawUrl: String): ByteArray {
        var url = validate(rawUrl)
        var hops = 0
        while (true) {
            val request =
                Request
                    .Builder()
                    .url(url)
                    .get()
                    .build()
            client.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    if (hops >= maxRedirects) {
                        throw RemoteThumbnailRejectedException("Too many redirects")
                    }
                    val location =
                        response.header("Location")
                            ?: throw RemoteThumbnailRejectedException("Redirect without Location")
                    val next =
                        url.resolve(location)
                            ?: throw RemoteThumbnailRejectedException("Unparseable redirect target")
                    url = validate(next.toString())
                    hops++
                    return@use
                }
                if (!response.isSuccessful) {
                    throw RemoteThumbnailRejectedException("HTTP ${response.code}")
                }
                val contentType =
                    response
                        .header("Content-Type")
                        ?.substringBefore(';')
                        ?.trim()
                        ?.lowercase(Locale.ROOT)
                if (contentType == null || !contentType.startsWith("image/")) {
                    throw RemoteThumbnailRejectedException("Non-image content type: $contentType")
                }
                val declared = response.body.contentLength()
                if (declared > maxBytes) {
                    throw RemoteThumbnailRejectedException("Declared length $declared exceeds $maxBytes")
                }
                val out = ByteArrayOutputStream()
                response.body.byteStream().use { input ->
                    MediaTransferSecurity.copyBounded(input, out, maxBytes)
                }
                return out.toByteArray()
            }
        }
    }

    companion object {
        const val MAX_THUMBNAIL_BYTES: Long = 5L * 1024L * 1024L // 5 MiB
        const val MAX_REDIRECTS = 3

        /** https + public DNS hostname; throws [RemoteThumbnailRejectedException] otherwise. */
        fun validate(rawUrl: String): HttpUrl {
            val parsed =
                try {
                    MediaTransferSecurity.validateHttpsMediaUrl(rawUrl)
                } catch (e: IllegalArgumentException) {
                    throw RemoteThumbnailRejectedException(e.message ?: "Invalid URL", e)
                }
            val rejection =
                when {
                    !AndroidPlatformTransport.isValidPublicDomainHostname(parsed.host) -> "Non-public host: ${parsed.host}"
                    parsed.port != 443 -> "Non-default port: ${parsed.port}"
                    else -> null
                }
            if (rejection != null) throw RemoteThumbnailRejectedException(rejection)
            return parsed
        }

        fun isAcceptableUrl(rawUrl: String?): Boolean = rawUrl != null && runCatching { validate(rawUrl) }.isSuccess
    }
}
