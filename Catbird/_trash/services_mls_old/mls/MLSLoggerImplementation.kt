package blue.catbird.services.mls

import android.util.Log
import blue.catbird.mls.MlsLogger as UniFFIMLSLogger

/**
 * Android implementation of MLSLogger
 *
 * Routes MLS logs to Android's Log system with proper tag prefixing.
 * Implements both the Kotlin MLSLogger interface and UniFFI callback interface.
 */
class MLSLoggerImplementation : UniFFIMLSLogger {
    companion object {
        private const val TAG_PREFIX = "MLS:"
        private const val MAX_TAG_LENGTH = 23 // Android Log tag limit
    }

    /**
     * Kotlin MLSLogger interface implementation
     */
    fun log(level: MLSLogger.Level, tag: String, message: String, error: Throwable?) {
        val fullTag = formatTag(tag)
        val fullMessage = if (error != null) {
            "$message\n${Log.getStackTraceString(error)}"
        } else {
            message
        }

        when (level) {
            MLSLogger.Level.VERBOSE -> Log.v(fullTag, fullMessage)
            MLSLogger.Level.DEBUG -> Log.d(fullTag, fullMessage)
            MLSLogger.Level.INFO -> Log.i(fullTag, fullMessage)
            MLSLogger.Level.WARN -> Log.w(fullTag, fullMessage)
            MLSLogger.Level.ERROR -> Log.e(fullTag, fullMessage)
        }
    }

    fun isLoggable(level: MLSLogger.Level, tag: String): Boolean {
        val fullTag = formatTag(tag)
        val androidLevel = when (level) {
            MLSLogger.Level.VERBOSE -> Log.VERBOSE
            MLSLogger.Level.DEBUG -> Log.DEBUG
            MLSLogger.Level.INFO -> Log.INFO
            MLSLogger.Level.WARN -> Log.WARN
            MLSLogger.Level.ERROR -> Log.ERROR
        }
        return Log.isLoggable(fullTag, androidLevel)
    }

    /**
     * UniFFI MLSLogger callback interface implementation
     *
     * This is called from Rust code via UniFFI bindings.
     * Log levels are passed as strings: "trace", "debug", "info", "warn", "error"
     */
    override suspend fun log(level: String, message: String) {
        val kotlinLevel = when (level.lowercase()) {
            "trace" -> MLSLogger.Level.VERBOSE
            "debug" -> MLSLogger.Level.DEBUG
            "info" -> MLSLogger.Level.INFO
            "warn", "warning" -> MLSLogger.Level.WARN
            "error" -> MLSLogger.Level.ERROR
            else -> MLSLogger.Level.INFO
        }

        log(kotlinLevel, "MLSFFI", message, null)
    }

    /**
     * Format tag with prefix and length constraint
     */
    private fun formatTag(tag: String): String {
        val fullTag = "$TAG_PREFIX$tag"
        return if (fullTag.length > MAX_TAG_LENGTH) {
            // Truncate tag to fit Android limit
            fullTag.substring(0, MAX_TAG_LENGTH)
        } else {
            fullTag
        }
    }
}

/**
 * Filtered logger implementation for production
 *
 * Only logs WARN and ERROR levels in release builds to reduce log spam.
 */
class FilteredMLSLoggerImplementation(
    private val minLevel: MLSLogger.Level = MLSLogger.Level.WARN
) : UniFFIMLSLogger {
    private val delegate = MLSLoggerImplementation()

    fun log(level: MLSLogger.Level, tag: String, message: String, error: Throwable?) {
        if (shouldLog(level)) {
            delegate.log(level, tag, message, error)
        }
    }

    fun isLoggable(level: MLSLogger.Level, tag: String): Boolean {
        return shouldLog(level) && delegate.isLoggable(level, tag)
    }

    override suspend fun log(level: String, message: String) {
        val kotlinLevel = when (level.lowercase()) {
            "trace" -> MLSLogger.Level.VERBOSE
            "debug" -> MLSLogger.Level.DEBUG
            "info" -> MLSLogger.Level.INFO
            "warn", "warning" -> MLSLogger.Level.WARN
            "error" -> MLSLogger.Level.ERROR
            else -> MLSLogger.Level.INFO
        }

        if (shouldLog(kotlinLevel)) {
            delegate.log(level, message)
        }
    }

    private fun shouldLog(level: MLSLogger.Level): Boolean {
        val levelValue = when (level) {
            MLSLogger.Level.VERBOSE -> 0
            MLSLogger.Level.DEBUG -> 1
            MLSLogger.Level.INFO -> 2
            MLSLogger.Level.WARN -> 3
            MLSLogger.Level.ERROR -> 4
        }

        val minLevelValue = when (minLevel) {
            MLSLogger.Level.VERBOSE -> 0
            MLSLogger.Level.DEBUG -> 1
            MLSLogger.Level.INFO -> 2
            MLSLogger.Level.WARN -> 3
            MLSLogger.Level.ERROR -> 4
        }

        return levelValue >= minLevelValue
    }
}

/**
 * Composite logger that forwards to multiple logger implementations
 */
class CompositeMLSLogger(
    private val loggers: List<MLSLogger>
) : MLSLogger {
    override fun log(level: MLSLogger.Level, tag: String, message: String, error: Throwable?) {
        loggers.forEach { it.log(level, tag, message, error) }
    }

    override fun isLoggable(level: MLSLogger.Level, tag: String): Boolean {
        return loggers.any { it.isLoggable(level, tag) }
    }
}
