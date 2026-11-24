package com.ktw.kraigkit.logging

/**
 * KraigLogging stand-in: categorized breadcrumbs. Debug lines are dropped in release builds.
 * [RecentLog] is the implementation ([A26]): redacted lines in a ring buffer for feedback context.
 */
data class LoggingConfig(
    /** Tag prefix for all lines, usually the host application id. */
    val subsystem: String = "",
    /** Host-defined categories (e.g. "lifecycle", "store"); empty = any category allowed. */
    val categories: Set<String> = emptySet(),
    /** How many recent redacted lines to keep for feedback / crash context. */
    val recentLineCapacity: Int = 200,
) {
    init {
        require(recentLineCapacity >= 0) { "recentLineCapacity must be >= 0" }
    }
}

enum class LogLevel { DEBUG, INFO, WARNING, ERROR }

/** One kept line: already redacted. */
data class LogEntry(
    val timestampMillis: Long,
    val level: LogLevel,
    val category: String,
    val message: String,
)

interface KraigLogger {
    fun log(level: LogLevel, category: String, message: String)
    fun debug(category: String, message: String) = log(LogLevel.DEBUG, category, message)
    fun info(category: String, message: String) = log(LogLevel.INFO, category, message)
    fun warning(category: String, message: String) = log(LogLevel.WARNING, category, message)
    fun error(category: String, message: String) = log(LogLevel.ERROR, category, message)

    /** Recent redacted lines, oldest first. */
    fun recentLines(): List<String> = recentEntries().map { "${it.level.name.lowercase()} [${it.category}] ${it.message}" }

    /** Recent redacted entries, oldest first. */
    fun recentEntries(): List<LogEntry>
}

/** A logger that keeps nothing (tests, or a host without logging). */
object SilentLogger : KraigLogger {
    override fun log(level: LogLevel, category: String, message: String) = Unit
    override fun recentEntries(): List<LogEntry> = emptyList()
}

/**
 * iOS `Log` with its recent-entries buffer: every line is redacted ([LogRedactor]) before it is
 * kept or handed to [sink] (logcat in the host). Debug lines are dropped unless [keepDebug] (debug
 * builds). Thread-safe.
 */
class RecentLog(
    private val config: LoggingConfig = LoggingConfig(),
    private val keepDebug: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
    private val sink: (LogEntry) -> Unit = {},
) : KraigLogger {
    private val buffer = ArrayDeque<LogEntry>()

    override fun log(level: LogLevel, category: String, message: String) {
        if (level == LogLevel.DEBUG && !keepDebug) return
        val entry = LogEntry(now(), level, category, LogRedactor.redact(message))
        synchronized(buffer) {
            if (config.recentLineCapacity > 0) {
                buffer.addLast(entry)
                while (buffer.size > config.recentLineCapacity) buffer.removeFirst()
            }
        }
        sink(entry)
    }

    override fun recentEntries(): List<LogEntry> = synchronized(buffer) { buffer.toList() }
}

/** [RecentLog] takes one sink; this fans a line out to several (e.g. logcat + Crashlytics breadcrumbs). */
object LogSinks {
    fun all(vararg sinks: (LogEntry) -> Unit): (LogEntry) -> Unit = { entry -> sinks.forEach { it(entry) } }
}
