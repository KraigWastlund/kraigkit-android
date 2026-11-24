package com.ktw.kraigkit.feedback

import com.ktw.kraigkit.logging.LogEntry
import com.ktw.kraigkit.logging.LogRedactor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * KraigFeedback stand-in ([A26], iOS KraigKit 0.3.1 `KraigFeedback`): an in-app form sent to a
 * callable Cloud Function, a client rate limit, device + host context, no mail fallback. Every
 * value (function name, region, project, context line, diagnostics gate) comes from the host.
 */
data class FeedbackConfig(
    /** Callable Cloud Function that receives the feedback. */
    val callableFunctionName: String,
    val rateLimit: FeedbackRateLimit = FeedbackRateLimit(),
    /** The anonymous rate-limit key rotates after this much time with no use (iOS `idleInterval`, 1 h). */
    val rateLimitKeyIdleSeconds: Long = FeedbackStateDefaults.IDLE_SECONDS,
) {
    init {
        require(callableFunctionName.isNotBlank()) { "callableFunctionName is required" }
        require(rateLimitKeyIdleSeconds > 0) { "rateLimitKeyIdleSeconds must be > 0" }
    }
}

/** At most [maximum] sends in any [windowSeconds] (a sliding window over the stored send times). */
data class FeedbackRateWindow(val maximum: Int, val windowSeconds: Long) {
    init {
        require(maximum > 0) { "maximum must be > 0" }
        require(windowSeconds > 0) { "windowSeconds must be > 0" }
    }
}

/**
 * iOS `FeedbackRateLimit()`: at least 30 s between sends and at most 8 sends per 24 h. A host may
 * add windows (each must hold); the default is exactly iOS's.
 */
data class FeedbackRateLimit(
    val minimumIntervalSeconds: Long = 30,
    val windows: List<FeedbackRateWindow> = listOf(FeedbackRateWindow(maximum = 8, windowSeconds = 24 * 60 * 60)),
) {
    init {
        require(minimumIntervalSeconds >= 0) { "minimumIntervalSeconds must be >= 0" }
    }

    /** The longest window: send times older than this are dropped. */
    val retentionSeconds: Long get() = maxOf(windows.maxOfOrNull { it.windowSeconds } ?: 0, minimumIntervalSeconds)

    /** When the next send may go, or `null` if it may go now. Times in epoch milliseconds. */
    fun nextAllowedMillis(nowMillis: Long, sends: List<Long>): Long? {
        val recent = sends.filter { nowMillis - it <= retentionSeconds * 1000 }.sorted()
        val last = recent.lastOrNull()
        if (last != null && nowMillis - last < minimumIntervalSeconds * 1000) return last + minimumIntervalSeconds * 1000
        var until: Long? = null
        for (window in windows) {
            val inWindow = recent.filter { nowMillis - it <= window.windowSeconds * 1000 }
            if (inWindow.size >= window.maximum) {
                // The oldest send that has to leave the window before another fits.
                val blocking = inWindow[inWindow.size - window.maximum] + window.windowSeconds * 1000
                until = maxOf(until ?: blocking, blocking)
            }
        }
        return until
    }
}

/** iOS `FeedbackChannel`: raw values are the server's (debug builds report as testing). */
enum class FeedbackChannel(val wire: String) {
    TESTING("testflight"),
    PRODUCTION("production"),
    ;

    companion object {
        /** Debug builds never open production issues (iOS `FeedbackChannelDetector`). */
        fun forBuild(isDebugBuild: Boolean): FeedbackChannel = if (isDebugBuild) TESTING else PRODUCTION
    }
}

/** iOS `FeedbackError`. */
sealed interface FeedbackError {
    data object EmptyMessage : FeedbackError
    data class RateLimited(val untilMillis: Long) : FeedbackError
    data object NotConfigured : FeedbackError

    /** The network failed, or the function could not be reached. */
    data object Unavailable : FeedbackError

    /** App Check refused the send (a token fetch failure, `unauthenticated`, or an App Check precondition). */
    data object AppCheck : FeedbackError

    /** The function rejected the payload (`invalid-argument`). */
    data object Invalid : FeedbackError

    /** The function refused the send for another reason. */
    data object Rejected : FeedbackError

    /** The short word for logs and non-fatals (iOS `word(for:)`). */
    val word: String
        get() = when (this) {
            EmptyMessage -> "empty"
            is RateLimited -> "rate-limited"
            NotConfigured -> "not-configured"
            Unavailable -> "unavailable"
            AppCheck -> "app-check"
            Invalid -> "invalid"
            Rejected -> "rejected"
        }
}

/** iOS `FeedbackFormStatus`. */
sealed interface FeedbackFormStatus {
    data object Idle : FeedbackFormStatus
    data object Sending : FeedbackFormStatus
    data object Sent : FeedbackFormStatus
    data class Failed(val error: FeedbackError) : FeedbackFormStatus
}

data class FeedbackLogLine(
    val timestampMillis: Long,
    val level: String,
    val category: String,
    val message: String,
    val source: String,
) {
    companion object {
        fun from(entry: LogEntry, source: String = ""): FeedbackLogLine =
            FeedbackLogLine(entry.timestampMillis, entry.level.name.lowercase(), entry.category, entry.message, source)
    }
}

/** iOS `FeedbackDeviceInfo`: hardware model, never the device's user-given name. */
data class FeedbackDeviceInfo(
    val appId: String,
    val version: String,
    val build: String,
    val systemVersion: String,
    val deviceModel: String,
    val channel: FeedbackChannel,
)

data class FeedbackReport(
    val message: String,
    val logs: List<FeedbackLogLine>,
    val device: FeedbackDeviceInfo,
)

/**
 * Sent to the callable. [rateLimitKey] is a random id for server rate limiting; the function must
 * not copy it into the GitHub issue, so it is kept out of [issueFields].
 */
data class FeedbackPayload(val report: FeedbackReport, val rateLimitKey: String) {
    /** Everything the function may put in the issue (iOS `wire` minus `rateLimitKey`). */
    val issueFields: Map<String, Any?>
        get() = linkedMapOf(
            "message" to report.message,
            "logs" to report.logs.map { line ->
                linkedMapOf(
                    "timestamp" to FeedbackMessage.timestampString(line.timestampMillis),
                    "level" to line.level,
                    "category" to line.category,
                    "message" to line.message,
                    "source" to line.source,
                )
            },
            "appID" to report.device.appId,
            "version" to report.device.version,
            "build" to report.device.build,
            "systemVersion" to report.device.systemVersion,
            "deviceModel" to report.device.deviceModel,
            "channel" to report.device.channel.wire,
        )

    /** The callable's `data` (iOS `FeedbackPayload.wire`, same keys). */
    val wire: Map<String, Any?> get() = issueFields + ("rateLimitKey" to rateLimitKey)
}

/** iOS `FeedbackMessage`. */
object FeedbackMessage {
    const val MAXIMUM_LENGTH = 5_000
    const val MAXIMUM_LOG_LINES = 200

    /** ISO 8601 in UTC, seconds (iOS `.withInternetDateTime`). */
    fun timestampString(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))

    /**
     * Trims, caps the length, and strips emails and key-like secrets from each line. Newlines stay
     * so the first line can be an issue title. Empty text returns `null`.
     */
    fun prepare(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        var text = trimmed.split("\r\n", "\n", "\r").joinToString("\n") { LogRedactor.redact(it) }
        if (text.length > MAXIMUM_LENGTH) text = text.take(MAXIMUM_LENGTH)
        val collapsed = text.trim()
        return collapsed.ifEmpty { null }
    }

    /** The last [limit] kept log entries as report lines. */
    fun lines(entries: List<LogEntry>, limit: Int = MAXIMUM_LOG_LINES): List<FeedbackLogLine> =
        entries.takeLast(maxOf(0, limit)).map { FeedbackLogLine.from(it) }
}

/** iOS `FeedbackSentConfirmation`: the checkmark shown after a send, then the sheet closes. */
data class FeedbackSentConfirmation(
    /** `null` = the kit's localized "Thanks! Feedback sent." */
    val message: String? = null,
    val durationSeconds: Double = DEFAULT_DURATION_SECONDS,
) {
    companion object {
        const val DEFAULT_DURATION_SECONDS: Double = 1.75
        val standard = FeedbackSentConfirmation()
    }
}

/** iOS `FeedbackSentDismissal.perform`: announce, wait, tell the app, then close. */
object FeedbackSentDismissal {
    suspend fun perform(
        message: String,
        durationSeconds: Double,
        sleep: suspend (Double) -> Unit,
        announce: suspend (String) -> Unit,
        onSent: () -> Unit,
        dismiss: () -> Unit,
    ) {
        announce(message)
        sleep(maxOf(0.0, durationSeconds))
        onSent()
        dismiss()
    }
}
