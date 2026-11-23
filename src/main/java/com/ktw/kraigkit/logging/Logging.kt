package com.ktw.kraigkit.logging

/**
 * KraigLogging stand-in: categorized breadcrumbs. Debug lines are dropped in release builds.
 * Implementation lands in a later issue.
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

interface KraigLogger {
    fun log(level: LogLevel, category: String, message: String)
    fun debug(category: String, message: String) = log(LogLevel.DEBUG, category, message)
    fun info(category: String, message: String) = log(LogLevel.INFO, category, message)
    fun warning(category: String, message: String) = log(LogLevel.WARNING, category, message)
    fun error(category: String, message: String) = log(LogLevel.ERROR, category, message)

    /** Recent redacted lines, oldest first. */
    fun recentLines(): List<String>
}
