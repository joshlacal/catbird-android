package blue.catbird.services.mls

/**
 * MLS Logger Interface
 *
 * Defines logging contract for MLS operations.
 * Implementations can route logs to Android Log, file system, or crash reporting.
 *
 * This interface mirrors the UniFFI MLSLogger callback interface for Rust-Kotlin bridging.
 */
interface MLSLogger {
    /**
     * Log levels matching standard logging frameworks
     */
    enum class Level {
        VERBOSE,
        DEBUG,
        INFO,
        WARN,
        ERROR
    }

    /**
     * Log a message at the specified level
     *
     * @param level Severity level of the log
     * @param tag Log tag/category for filtering
     * @param message Log message content
     * @param error Optional error/exception to log with stack trace
     */
    fun log(level: Level, tag: String, message: String, error: Throwable? = null)

    /**
     * Convenience methods for each log level
     */
    fun verbose(tag: String, message: String, error: Throwable? = null) = log(Level.VERBOSE, tag, message, error)
    fun debug(tag: String, message: String, error: Throwable? = null) = log(Level.DEBUG, tag, message, error)
    fun info(tag: String, message: String, error: Throwable? = null) = log(Level.INFO, tag, message, error)
    fun warn(tag: String, message: String, error: Throwable? = null) = log(Level.WARN, tag, message, error)
    fun error(tag: String, message: String, error: Throwable? = null) = log(Level.ERROR, tag, message, error)

    /**
     * Check if a log level is enabled (for performance optimization)
     * Allows skipping expensive log message construction when not needed
     */
    fun isLoggable(level: Level, tag: String): Boolean
}

/**
 * No-op logger implementation for production/testing
 */
object NoOpMLSLogger : MLSLogger {
    override fun log(level: MLSLogger.Level, tag: String, message: String, error: Throwable?) {
        // No-op
    }

    override fun isLoggable(level: MLSLogger.Level, tag: String): Boolean = false
}

/**
 * Logger that accumulates logs in memory for testing/debugging
 */
class MemoryMLSLogger : MLSLogger {
    data class LogEntry(
        val level: MLSLogger.Level,
        val tag: String,
        val message: String,
        val error: Throwable?,
        val timestamp: Long = System.currentTimeMillis()
    )

    private val logs = mutableListOf<LogEntry>()

    override fun log(level: MLSLogger.Level, tag: String, message: String, error: Throwable?) {
        synchronized(logs) {
            logs.add(LogEntry(level, tag, message, error))
        }
    }

    override fun isLoggable(level: MLSLogger.Level, tag: String): Boolean = true

    /**
     * Get all logged entries
     */
    fun getEntries(): List<LogEntry> = synchronized(logs) { logs.toList() }

    /**
     * Clear all logged entries
     */
    fun clear() = synchronized(logs) { logs.clear() }

    /**
     * Get entries by level
     */
    fun getEntriesByLevel(level: MLSLogger.Level): List<LogEntry> =
        synchronized(logs) { logs.filter { it.level == level } }

    /**
     * Get entries by tag
     */
    fun getEntriesByTag(tag: String): List<LogEntry> =
        synchronized(logs) { logs.filter { it.tag == tag } }
}
