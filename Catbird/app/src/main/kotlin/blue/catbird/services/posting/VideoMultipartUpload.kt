package blue.catbird.services.posting

import blue.catbird.petrel.generated.AppBskyVideoDefsJobStatus
import blue.catbird.petrel.generated.AppBskyVideoGetUploadStatusOutput
import blue.catbird.petrel.generated.AppBskyVideoStartUploadInput
import blue.catbird.petrel.generated.AppBskyVideoStartUploadOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Multipart upload failures that are not a single service answer (iOS VideoMultipartUpload.swift:27-56). */
sealed class VideoMultipartException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class InvalidPlan : VideoMultipartException("The video service returned an invalid upload plan.")

    class InvalidReceipt : VideoMultipartException("The video service did not acknowledge the expected video part.")

    class InvalidStatus : VideoMultipartException("The video service returned an inconsistent upload status.")

    /** startUpload may have allocated a session whose answer was lost; it is never replayed automatically. */
    class StartUncertain(
        cause: Throwable,
    ) : VideoMultipartException(
            "The video service may have started an upload, but its response was lost. Your video is preserved; retry to start again.",
            cause,
        )

    class SessionTerminal(
        val reason: String,
    ) : VideoMultipartException("This video upload cannot continue: $reason")

    class TransferTimedOut : VideoMultipartException("Video upload is taking too long. Your video is preserved for retry.")
}

/** Tunables, defaults from iOS VideoMultipartUpload.swift:11-25 and social-app multipart/constants.ts. */
data class VideoMultipartConfig(
    val workerCount: Int = 4,
    val partAttempts: Int = 5,
    val finishAttempts: Int = 3,
    val finalizationPollLimit: Int = 60,
    val statusAttempts: Int = 3,
    val abortAttempts: Int = 3,
    val operationTimeoutMs: Long = 30 * 60 * 1000L,
    val pollIntervalMs: Long = 2_000L,
    val now: () -> Instant = Instant::now,
    val sleep: suspend (Long) -> Unit = { delay(it) },
)

/**
 * The server's part plan, validated against the local size. Parts are 1-based; every part is
 * `partSizeBytes` except the last, which carries the remainder.
 */
internal class VideoUploadPartPlan(
    val sizeBytes: Long,
    val partSizeBytes: Long,
    val partCount: Long,
) {
    init {
        val consistent = sizeBytes > 0 && partSizeBytes > 0 && partCount > 0 && partCount == 1 + (sizeBytes - 1) / partSizeBytes
        if (!consistent) throw VideoMultipartException.InvalidPlan()
    }

    fun offset(partNumber: Long): Long = (partNumber - 1) * partSizeBytes

    fun size(partNumber: Long): Long = minOf(partSizeBytes, sizeBytes - offset(partNumber))

    fun receivedParts(parts: List<Long>): Set<Long> {
        if (parts.any { it !in 1..partCount }) throw VideoMultipartException.InvalidReceipt()
        return parts.toSet()
    }

    /** The status must describe this session and plan (iOS VideoMultipartUpload.swift:509-518). */
    fun validate(
        status: AppBskyVideoGetUploadStatusOutput,
        jobId: String,
    ): Set<Long> {
        val matches = status.jobId == jobId && status.partSizeBytes == partSizeBytes && status.partCount == partCount
        if (!matches) throw VideoMultipartException.InvalidStatus()
        return receivedParts(status.receivedParts)
    }
}

/** Hands out the missing part numbers in ascending order without a list proportional to partCount. */
private class PartCursor(
    private val partCount: Long,
    private val received: Set<Long>,
) {
    private var next = 1L

    @Synchronized
    fun take(): Long? {
        while (next <= partCount) {
            val part = next++
            if (part !in received) return part
        }
        return null
    }
}

/**
 * The multipart upload engine, ported from Catbird iOS `VideoMultipartUpload` (without its
 * on-disk checkpoint store, which Android has no equivalent of). startUpload once, then the
 * server's `getUploadStatus` alone decides each step: send the missing parts (4 at a time, 5
 * attempts each on transient failures), finishUpload, poll while finishing. A failure or
 * cancellation after start releases the reservation with abortUpload.
 */
internal class VideoMultipartUpload(
    private val transport: VideoMultipartTransport,
    private val config: VideoMultipartConfig = VideoMultipartConfig(),
    private val abortScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val aborter = VideoMultipartAbort(transport, config)

    /** Returns the processing job's status. [onProgress] gets confirmed part bytes as 0..1, monotonic. */
    suspend fun run(
        source: VideoUploadSource,
        mimeType: String,
        accountDid: String,
        durationMs: Long?,
        onProgress: (Float) -> Unit,
    ): AppBskyVideoDefsJobStatus {
        val session = start(AppBskyVideoStartUploadInput(source.length, mimeType, "${UUID.randomUUID()}.mp4", durationMs))
        val jobId = session.jobId
        val outcome =
            runCatching {
                if (jobId.isEmpty()) throw VideoMultipartException.InvalidPlan()
                val plan = VideoUploadPartPlan(source.length, session.partSizeBytes, session.partCount)
                val progress = ProgressReporter(source.length, onProgress)
                withTimeoutOrNull(config.operationTimeoutMs) { reconcile(jobId, plan, source, progress) }
                    ?: throw VideoMultipartException.TransferTimedOut()
            }
        val status = outcome.getOrNull() ?: recoverOrRethrow(jobId, checkNotNull(outcome.exceptionOrNull()))
        return checkOwner(status, accountDid)
    }

    private suspend fun start(input: AppBskyVideoStartUploadInput): AppBskyVideoStartUploadOutput =
        runCatching { transport.start(input) }.getOrElse { throw classifyStartFailure(it) }

    private class CreatedOutcome(
        val jobStatus: AppBskyVideoDefsJobStatus? = null,
        val finishError: Throwable? = null,
    )

    private suspend fun reconcile(
        jobId: String,
        plan: VideoUploadPartPlan,
        source: VideoUploadSource,
        progress: ProgressReporter,
    ): AppBskyVideoDefsJobStatus {
        var finishAttempts = 0
        var lastFinishError: Throwable? = null
        repeat(config.finalizationPollLimit) {
            val status = uploadStatus(jobId)
            val received = plan.validate(status, jobId)
            val done =
                when (status.state) {
                    "created" -> {
                        val pendingError = lastFinishError
                        lastFinishError = null
                        if (pendingError != null && (pendingError as? VideoMultipartTransportException)?.code !in RECONCILE_CODES) {
                            backOffOrThrow(pendingError, finishAttempts - 1, config.finishAttempts)
                        }
                        ensureCanFinish(finishAttempts, status, config)
                        finishAttempts++
                        val outcome = created(status, plan, received, source, progress)
                        lastFinishError = outcome.finishError
                        outcome.jobStatus
                    }
                    "finishing" -> {
                        lastFinishError = null
                        progress.complete()
                        config.sleep(config.pollIntervalMs)
                        null
                    }
                    "completed" -> completed(status)
                    else -> terminal(status)
                }
            if (done != null) return done
        }
        throw VideoMultipartException.TransferTimedOut()
    }

    private suspend fun created(
        status: AppBskyVideoGetUploadStatusOutput,
        plan: VideoUploadPartPlan,
        received: Set<Long>,
        source: VideoUploadSource,
        progress: ProgressReporter,
    ): CreatedOutcome {
        try {
            transfer(status.jobId, plan, received, source, progress)
        } catch (e: VideoMultipartTransportException) {
            // Another response may have been lost; the next status read chooses the next step.
            if (e.code in RECONCILE_CODES) return CreatedOutcome()
            throw e
        }
        progress.complete()
        val finish = runCatching { transport.finish(status.jobId) }
        // Even a timeout or 5xx can mean finish committed: read the status before anything else.
        finish.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        return CreatedOutcome(finish.getOrNull()?.jobStatus, finish.exceptionOrNull())
    }

    private suspend fun completed(status: AppBskyVideoGetUploadStatusOutput): AppBskyVideoDefsJobStatus {
        val completedId = status.completedJobId?.takeIf { it.isNotEmpty() } ?: throw VideoMultipartException.InvalidStatus()
        return status.jobStatus ?: transport.jobStatus(completedId)
    }

    private suspend fun transfer(
        jobId: String,
        plan: VideoUploadPartPlan,
        received: Set<Long>,
        source: VideoUploadSource,
        progress: ProgressReporter,
    ) {
        val acknowledged = AtomicLong(received.sumOf { plan.size(it) })
        progress.report(acknowledged.get())
        val cursor = PartCursor(plan.partCount, received)
        // A failed part cancels its siblings (structured concurrency), as iOS cancels its task group.
        coroutineScope {
            repeat(config.workerCount.coerceIn(1, MAX_WORKERS)) {
                launch {
                    generateSequence { cursor.take() }.forEach { part ->
                        progress.report(acknowledged.addAndGet(sendPart(jobId, part, plan, source)))
                    }
                }
            }
        }
    }

    /** One part, retried only on transient failures; a non-matching receipt fails the upload. */
    private suspend fun sendPart(
        jobId: String,
        partNumber: Long,
        plan: VideoUploadPartPlan,
        source: VideoUploadSource,
    ): Long {
        val offset = plan.offset(partNumber)
        val size = plan.size(partNumber)
        val attempts = config.partAttempts.coerceIn(1, MAX_PART_ATTEMPTS)
        repeat(attempts) { attempt ->
            val outcome = runCatching { transport.uploadPart(jobId, partNumber) { VideoUploadPartBody(source, offset, size) } }
            outcome.onSuccess { receipt ->
                if (receipt.partNumber != partNumber || receipt.sizeBytes != size) throw VideoMultipartException.InvalidReceipt()
                return size
            }
            backOffOrThrow(checkNotNull(outcome.exceptionOrNull()), attempt, attempts)
        }
        throw VideoMultipartException.TransferTimedOut()
    }

    private suspend fun uploadStatus(jobId: String): AppBskyVideoGetUploadStatusOutput {
        repeat(config.statusAttempts - 1) { attempt ->
            val outcome = runCatching { transport.status(jobId) }
            outcome.onSuccess { return it }
            backOffOrThrow(checkNotNull(outcome.exceptionOrNull()), attempt, config.statusAttempts)
        }
        return transport.status(jobId)
    }

    private suspend fun backOffOrThrow(
        error: Throwable,
        attempt: Int,
        attempts: Int,
    ) {
        val retry = error !is CancellationException && attempt + 1 < attempts && VideoMultipartTransportException.isTransient(error)
        if (!retry) throw error
        config.sleep(retryDelayMs(error, attempt))
    }

    /**
     * Cancellation: abort in the background so the caller is not held, and rethrow. Failure:
     * abort and wait; if the abort lost a race with completion, continue with that job instead
     * (social-app multipart/upload.ts:216-236). A terminal session needs no abort.
     */
    private suspend fun recoverOrRethrow(
        jobId: String,
        error: Throwable,
    ): AppBskyVideoDefsJobStatus {
        if (error is CancellationException) {
            if (jobId.isNotEmpty()) abortScope.launch { aborter.abort(jobId) }
            throw error
        }
        val completedId = if (jobId.isEmpty() || error is VideoMultipartException.SessionTerminal) null else aborter.abort(jobId)
        return completedId?.let { transport.jobStatus(it) } ?: throw error
    }

    private companion object {
        const val MAX_WORKERS = 4
        const val MAX_PART_ATTEMPTS = 5
        val RECONCILE_CODES = setOf("UploadNotReady", "UploadAlreadyCompleted")
    }
}

/**
 * Releases a session's reservation with abortUpload: best effort, up to 3 attempts, 10 s each
 * (social-app multipart/constants.ts:16-19; iOS VideoMultipartUpload.swift:614-654). Returns the
 * completed job id when the session had already completed, so the caller can continue with it.
 */
internal class VideoMultipartAbort(
    private val transport: VideoMultipartTransport,
    private val config: VideoMultipartConfig,
) {
    private class Attempt(
        val completedJobId: String?,
        val retry: Boolean = false,
    )

    suspend fun abort(jobId: String): String? {
        repeat(config.abortAttempts - 1) {
            val attempt = attempt(jobId)
            if (!attempt.retry) return attempt.completedJobId
            config.sleep(ABORT_RETRY_DELAY_MS)
        }
        return attempt(jobId).completedJobId
    }

    private suspend fun attempt(jobId: String): Attempt {
        val outcome = runCatching { transport.abort(jobId) }
        val error = outcome.exceptionOrNull()
        return when {
            error == null -> Attempt(outcome.getOrNull()?.takeIf { it.state == "completed" }?.completedJobId)
            // Finalization is already underway: reconcile once.
            (error as? VideoMultipartTransportException)?.code == "UploadNotReady" -> Attempt(completedFromStatus(jobId))
            error !is CancellationException && VideoMultipartTransportException.isTransient(error) -> Attempt(null, retry = true)
            else -> Attempt(null)
        }
    }

    private suspend fun completedFromStatus(jobId: String): String? {
        val status = runCatching { transport.status(jobId) }.getOrNull()
        return status?.takeIf { it.jobId == jobId && it.state == "completed" }?.completedJobId
    }

    private companion object {
        const val ABORT_RETRY_DELAY_MS = 1_000L
    }
}

/** iOS VideoMultipartUpload.swift:229-250: only a definite refusal is reported as-is. */
private fun classifyStartFailure(error: Throwable): Throwable =
    when {
        error is CancellationException -> error
        error is VideoMultipartStartNotSentException -> error.cause ?: error
        error is VideoMultipartTransportException && error.isDefiniteRejection -> error
        else -> VideoMultipartException.StartUncertain(error)
    }

private fun terminal(status: AppBskyVideoGetUploadStatusOutput): Nothing =
    when (status.state) {
        "failed", "aborted", "expired" -> throw VideoMultipartException.SessionTerminal(status.failureReason ?: status.state)
        // An unknown state cannot safely be treated as created or completed.
        else -> throw VideoMultipartException.InvalidStatus()
    }

private fun ensureCanFinish(
    finishAttempts: Int,
    status: AppBskyVideoGetUploadStatusOutput,
    config: VideoMultipartConfig,
) {
    if (finishAttempts >= config.finishAttempts) throw VideoMultipartException.TransferTimedOut()
    if (isExpired(status.expiresAt.value, config.now())) throw VideoMultipartException.SessionTerminal("expired")
}

private fun isExpired(
    expiresAt: String,
    now: Instant,
): Boolean =
    try {
        !Instant.parse(expiresAt).isAfter(now)
    } catch (_: DateTimeParseException) {
        false
    }

private fun checkOwner(
    status: AppBskyVideoDefsJobStatus,
    accountDid: String,
): AppBskyVideoDefsJobStatus {
    if (status.did.toString() != accountDid) throw VideoMultipartException.InvalidStatus()
    return status
}

/** Server Retry-After when given, else 1, 2, 4, 8, 8 s (iOS VideoMultipartUpload.swift:570-575). */
private fun retryDelayMs(
    error: Throwable,
    attempt: Int,
): Long {
    val retryAfter = (error as? VideoMultipartTransportException)?.retryAfterSeconds
    return if (retryAfter != null) {
        (retryAfter * MILLIS_PER_SECOND).toLong().coerceAtLeast(0)
    } else {
        minOf(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl attempt)
    }
}

private const val BASE_BACKOFF_MS = 1_000L
private const val MAX_BACKOFF_MS = 8_000L
private const val MILLIS_PER_SECOND = 1000.0

/** Monotonic 0..1 progress over confirmed bytes; safe to call from parallel part workers. */
private class ProgressReporter(
    private val totalBytes: Long,
    private val onProgress: (Float) -> Unit,
) {
    private var last = -1f

    @Synchronized
    fun report(confirmedBytes: Long) {
        val fraction = (confirmedBytes.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat()
        if (fraction > last) {
            last = fraction
            onProgress(fraction)
        }
    }

    fun complete() = report(totalBytes)
}
