package blue.catbird.feature.circles.data

import com.fasterxml.jackson.core.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val CIRCLE_READ_CONCURRENCY = 8

internal suspend inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    runCatching(block).onFailure { err ->
        if (err is CancellationException) throw err
    }

internal fun isUnsupportedSpaceProbe(probe: CircleHttpResult): Boolean =
    when (probe.status) {
        501 -> probe.errorName() == "MethodNotImplemented"
        404 -> probe.errorName() == "permissioned_endpoint_unavailable"
        else -> false
    }

internal fun parseCircleCapabilities(caps: CircleRawJson): CircleCapabilitiesInfo {
    val supportsImages = caps["supportsImages"]?.token == JsonToken.VALUE_TRUE
    val supportsEncrypted = caps["supportsEncryptedPosts"]?.token != JsonToken.VALUE_FALSE
    return when (caps.requireField("enabled").token) {
        JsonToken.VALUE_FALSE ->
            CircleCapabilitiesInfo(CircleAvailability.Disabled, supportsImages, supportsEncrypted)
        JsonToken.VALUE_TRUE -> {
            val availability =
                if (caps.requireField("protocolRevision").string == CIRCLE_PROTOCOL_REVISION) {
                    CircleAvailability.Available
                } else {
                    CircleAvailability.Unsupported
                }
            CircleCapabilitiesInfo(availability, supportsImages, supportsEncrypted)
        }
        else -> error("Invalid Circle capabilities.")
    }
}

internal suspend fun <T, R> mapBounded(
    items: List<T>,
    concurrency: Int,
    transform: suspend (T) -> R,
): List<R> {
    if (items.isEmpty()) return emptyList()
    val semaphore = Semaphore(concurrency)
    return coroutineScope {
        items
            .map { item ->
                async {
                    semaphore.withPermit {
                        transform(item)
                    }
                }
            }.awaitAll()
    }
}
