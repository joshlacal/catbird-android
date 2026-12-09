package blue.catbird.util

import android.content.Context
import android.os.Build
import blue.catbird.BuildConfig
import java.io.File
import java.time.Instant

/**
 * Lightweight, telemetry-free local crash logger that captures at most one
 * sanitized uncaught exception trace in app-private storage for manual user export.
 *
 * Security guardrail: exception messages are stripped so handles, tokens, or PII
 * embedded in runtime exception strings are never written to disk.
 */
object LocalCrashLogStore {

    private const val CRASH_DIR = "crash_logs"
    private const val CRASH_FILE = "last_crash.txt"
    private const val MAX_STACK_FRAMES = 40
    private const val MAX_CAUSE_DEPTH = 5

    @Volatile
    private var installed: Boolean = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler(
                createDelegatingHandler(
                    crashFile = crashFile(appContext),
                    delegate = previous,
                )
            )
            installed = true
        }
    }

    internal fun createDelegatingHandler(
        crashFile: File,
        delegate: Thread.UncaughtExceptionHandler?,
    ): Thread.UncaughtExceptionHandler = Thread.UncaughtExceptionHandler { thread, throwable ->
        runCatching {
            val report = formatSanitizedCrashReport(
                throwable = throwable,
                threadName = thread.name,
            )
            writeCrashReport(crashFile, report)
        }
        delegate?.uncaughtException(thread, throwable)
    }

    internal fun writeCrashReport(crashFile: File, report: String) {
        crashFile.parentFile?.mkdirs()
        crashFile.writeText(report, Charsets.UTF_8)
    }

    internal fun formatSanitizedCrashReport(
        throwable: Throwable,
        threadName: String,
        timestampIso: String = Instant.now().toString(),
        versionName: String = BuildConfig.VERSION_NAME,
        versionCode: Int = BuildConfig.VERSION_CODE,
        androidRelease: String = Build.VERSION.RELEASE ?: "unknown",
        sdkInt: Int = Build.VERSION.SDK_INT,
        deviceLabel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    ): String = buildString {
        appendLine("Catbird Android Crash Report (sanitized)")
        appendLine("Timestamp: $timestampIso")
        appendLine("Version: $versionName ($versionCode)")
        appendLine("Android: $androidRelease (SDK $sdkInt)")
        appendLine("Device: $deviceLabel")
        appendLine("Thread: $threadName")
        appendLine()

        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            val prefix = if (depth == 0) "Exception: " else "Caused by: "
            // Intentionally omit current.message to avoid capturing handles, DIDs, or tokens.
            appendLine("$prefix${current.javaClass.name}")
            current.stackTrace.take(MAX_STACK_FRAMES).forEach { frame ->
                appendLine("    at ${frame.className}.${frame.methodName}(${frame.fileName ?: "Unknown"}:${frame.lineNumber})")
            }
            if (current.stackTrace.size > MAX_STACK_FRAMES) {
                appendLine("    ... ${current.stackTrace.size - MAX_STACK_FRAMES} more frames")
            }
            current = current.cause
            depth++
        }
    }

    fun readLastCrashLog(context: Context): String? {
        val file = crashFile(context.applicationContext)
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() } }.getOrNull()
    }

    fun clearLastCrashLog(context: Context) {
        runCatching { crashFile(context.applicationContext).delete() }
    }

    internal fun crashFile(context: Context): File =
        File(File(context.filesDir, CRASH_DIR), CRASH_FILE)
}
