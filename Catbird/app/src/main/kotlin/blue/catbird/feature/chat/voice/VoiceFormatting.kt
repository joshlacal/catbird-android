package blue.catbird.feature.chat.voice

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
private const val MIN_BAR_AMPLITUDE = 0.08f
private const val MAX_BAR_AMPLITUDE = 1.0f
private const val DEFAULT_BAR_AMPLITUDE = 0.16f
private const val SHORT_MAX_FLOAT = 32_767f
private const val RMS_VISUAL_GAIN = 2.6f
private const val BYTE_MASK = 0xFF
private const val BITS_PER_BYTE = 8

/**
 * Formats a voice message duration in milliseconds as `M:SS` (e.g. `0:05`, `1:23`, `5:00`).
 * Negative durations are clamped to `0:00`.
 */
fun formatVoiceDuration(durationMs: Long): String {
    val totalSeconds = durationMs.coerceAtLeast(0L) / MILLIS_PER_SECOND
    val minutes = totalSeconds / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return "%d:%02d".format(minutes, seconds)
}

/**
 * Resamples [waveform] into exactly [targetBars] amplitude values clamped to
 * `[MIN_BAR_AMPLITUDE, MAX_BAR_AMPLITUDE]`. Returns a subtle flat baseline when
 * [waveform] is empty.
 */
fun normalizeWaveform(
    waveform: List<Float>,
    targetBars: Int = 32,
): List<Float> =
    when {
        targetBars <= 0 -> emptyList()
        waveform.isEmpty() -> List(targetBars) { DEFAULT_BAR_AMPLITUDE }
        else -> {
            val sanitized =
                waveform.map { value ->
                    if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
                }
            val peak = sanitized.maxOrNull() ?: 0f
            val scale = if (peak > 0f && peak < MAX_BAR_AMPLITUDE) MAX_BAR_AMPLITUDE / peak else 1f
            List(targetBars) { index ->
                val start = floor(index * sanitized.size.toDouble() / targetBars).toInt().coerceIn(0, sanitized.lastIndex)
                val end = ceil((index + 1) * sanitized.size.toDouble() / targetBars).toInt().coerceIn(start + 1, sanitized.size)
                var bucketPeak = 0f
                for (i in start until end) {
                    bucketPeak = max(bucketPeak, sanitized[i])
                }
                (bucketPeak * scale).coerceIn(MIN_BAR_AMPLITUDE, MAX_BAR_AMPLITUDE)
            }
        }
    }

/**
 * Computes a normalized `[0f, 1f]` RMS level from signed 16-bit PCM samples,
 * gently boosted for responsive live waveform metering.
 */
fun computePcmRmsLevel(
    samples: ShortArray,
    count: Int = samples.size,
): Float {
    val length = count.coerceIn(0, samples.size)
    if (length == 0) return 0f
    var sumSquares = 0.0
    for (i in 0 until length) {
        val normalized = samples[i].toFloat() / SHORT_MAX_FLOAT
        sumSquares += normalized * normalized
    }
    val rms = sqrt(sumSquares / length).toFloat()
    return (rms * RMS_VISUAL_GAIN).coerceIn(0f, 1f)
}

/**
 * Converts little-endian 16-bit mono PCM bytes into a [ShortArray].
 * Any trailing odd byte is ignored safely.
 */
fun pcmBytesToShortArray(pcmBytes: ByteArray): ShortArray {
    val sampleCount = pcmBytes.size / 2
    val samples = ShortArray(sampleCount)
    for (i in 0 until sampleCount) {
        val low = pcmBytes[i * 2].toInt() and BYTE_MASK
        val high = pcmBytes[i * 2 + 1].toInt() shl BITS_PER_BYTE
        samples[i] = (high or low).toShort()
    }
    return samples
}

/**
 * Converts a normalized playback progress `[0f, 1f]` into a clamped PCM frame offset.
 */
fun seekSampleOffset(
    progress: Float,
    totalSamples: Int,
): Int {
    if (totalSamples <= 0) return 0
    val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    return (clamped * totalSamples).toInt().coerceIn(0, totalSamples)
}

/**
 * Calculates remaining or elapsed milliseconds from [durationMs] and [progress].
 */
fun positionMsForProgress(
    durationMs: Long,
    progress: Float,
): Long {
    if (durationMs <= 0L) return 0L
    val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    return (durationMs * clamped).toLong().coerceIn(0L, durationMs)
}
