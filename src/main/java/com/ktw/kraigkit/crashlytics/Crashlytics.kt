package com.ktw.kraigkit.crashlytics

import com.ktw.kraigkit.logging.LogEntry
import com.ktw.kraigkit.logging.LogLevel
import com.ktw.kraigkit.logging.LogRedactor

/**
 * KraigCrashlytics stand-in: opt-in/out collection, non-fatals and breadcrumbs gated by the host's
 * toggle. There is deliberately no way to set a user id: [CrashlyticsRecording] can only clear one.
 */
data class CrashlyticsConfig(
    /** Value of the host's Crash Reports toggle before the player has touched it. */
    val collectionEnabledByDefault: Boolean = true,
)

interface CrashReporter {
    /** Applies the player's Crash Reports toggle. Off = nothing is collected or sent. */
    fun setCollectionEnabled(enabled: Boolean)
    val isCollectionEnabled: Boolean

    /** Records a non-fatal; a no-op while collection is off. */
    fun recordNonFatal(error: Throwable)
}

/** iOS `CrashlyticsCollection`: when collection may be on. The host passes its own opt-out. */
object CrashlyticsCollection {
    /**
     * The host's `AndroidManifest.xml` `<meta-data>` (iOS `FirebaseCrashlyticsCollectionEnabled`).
     * Set it to `false` so nothing is collected before the host applies its policy at launch.
     */
    const val MANIFEST_KEY = "firebase_crashlytics_collection_enabled"

    /** Collection stays on only when every gate is clear. */
    fun shouldEnableCollection(isDebug: Boolean, isRunningTests: Boolean, userOptOut: Boolean): Boolean =
        !isDebug && !isRunningTests && !userOptOut

    /** Classes only a test process (instrumented or JVM) loads. */
    val testRunnerClasses = listOf(
        "androidx.test.platform.app.InstrumentationRegistry",
        "org.junit.runner.JUnitCore",
        "org.robolectric.RobolectricTestRunner",
    )

    /** True when [classExists] finds a test runner class in this process. */
    fun isRunningUnderTests(classExists: (String) -> Boolean): Boolean = testRunnerClasses.any(classExists)

    /** [isRunningUnderTests] for this process's class loader. */
    fun isRunningUnderTests(): Boolean = isRunningUnderTests { name ->
        runCatching { Class.forName(name, false, CrashlyticsCollection::class.java.classLoader) }.isSuccess
    }
}

/** Where the collection gates come from (iOS `DiagnosticsController.Environment`). */
data class CrashlyticsEnvironment(
    val isDebugBuild: Boolean,
    val isRunningTests: Boolean,
    /** Debug builds only: a host launch flag lets a debug build collect, to try reporting end to end. */
    val forceCollectionInDebug: Boolean = false,
)

/** A custom key's value. Strings are scrubbed before they are stored. */
sealed interface CrashlyticsValue {
    data class Text(val value: String) : CrashlyticsValue
    data class Int(val value: kotlin.Int) : CrashlyticsValue
    data class Double(val value: kotlin.Double) : CrashlyticsValue
    data class Bool(val value: Boolean) : CrashlyticsValue
}

/**
 * The Crashlytics operations the kit needs (iOS `CrashlyticsRecording`), so tests pass a spy and
 * never start Firebase. Unlike iOS there is **no user-id setter**: [clearUserId] is the only id call.
 */
interface CrashlyticsRecording {
    fun log(message: String)
    fun recordException(error: Throwable)
    fun setCustomKey(key: String, value: CrashlyticsValue)

    /** Firebase's persisted automatic-collection flag (overrides the manifest key). */
    fun setCollectionEnabled(enabled: Boolean)

    /** Drops reports stored on the device without sending them. */
    fun deleteUnsentReports()

    /** Clears any user id an earlier build or library left (Firebase: a blank id). */
    fun clearUserId()
}

/** No Firebase (no `google-services.json` resources): nothing is collected. */
object NoCrashlytics : CrashlyticsRecording {
    override fun log(message: String) = Unit
    override fun recordException(error: Throwable) = Unit
    override fun setCustomKey(key: String, value: CrashlyticsValue) = Unit
    override fun setCollectionEnabled(enabled: Boolean) = Unit
    override fun deleteUnsentReports() = Unit
    override fun clearUserId() = Unit
}

/**
 * iOS `CrashlyticsSink` + `CollectionGatedSink` + the app-agnostic half of `DiagnosticsController`:
 *
 *  - [applyCollectionPolicy] takes "enabled" from the host's toggle (the kit never reads settings),
 *    adds the debug / test gates, sets Firebase's flag, closes or opens the in-process gate, clears
 *    the user id every time, and on the player's opt-out deletes reports left on the device.
 *  - [breadcrumb] (a `RecentLog` sink) and [recordNonFatal] reach Crashlytics only while the gate is
 *    open, so an opt-out stops them at once (Firebase's own flag covers crashes).
 *  - [setKey] remembers custom keys and sends them only while on; off blanks them (Android has no
 *    key removal).
 *
 * Starts closed: nothing is sent until the host applies a policy. Thread-safe.
 */
class KraigCrashlytics(
    private val client: CrashlyticsRecording,
    environment: CrashlyticsEnvironment,
    /** Lines below this level are not sent as breadcrumbs (iOS: info). Non-fatals are unaffected. */
    private val minimumBreadcrumbLevel: LogLevel = LogLevel.INFO,
) : CrashReporter {
    private val lock = Any()
    private val keys = sortedMapOf<String, CrashlyticsValue>()

    @Volatile
    var environment: CrashlyticsEnvironment = environment

    @Volatile
    override var isCollectionEnabled: Boolean = false
        private set

    /** Applies the host's toggle ([enabled]) with the debug / test gates; returns whether collection is on. */
    fun applyCollectionPolicy(enabled: Boolean): Boolean = synchronized(lock) {
        val env = environment
        val isDebug = env.isDebugBuild && !env.forceCollectionInDebug
        val on = CrashlyticsCollection.shouldEnableCollection(isDebug, env.isRunningTests, userOptOut = !enabled)
        client.setCollectionEnabled(on)
        isCollectionEnabled = on
        // iOS #83: never a user id; cleared every time so nothing an older build set stays on a report.
        client.clearUserId()
        if (on) {
            keys.forEach { (key, value) -> client.setCustomKey(key, value) }
        } else {
            keys.keys.forEach { client.setCustomKey(it, BLANK) }
            // The player's opt-out: a crash stored on the device while off is never sent later.
            if (!enabled) client.deleteUnsentReports()
        }
        on
    }

    override fun setCollectionEnabled(enabled: Boolean) {
        applyCollectionPolicy(enabled)
    }

    /** Sends [entry] as a breadcrumb while collection is on and it is at least [minimumBreadcrumbLevel]. */
    fun breadcrumb(entry: LogEntry) {
        if (!isCollectionEnabled || entry.level < minimumBreadcrumbLevel) return
        client.log("[${entry.level.name.lowercase()}] [${entry.category}] ${LogRedactor.redact(entry.message)}")
    }

    override fun recordNonFatal(error: Throwable) {
        if (isCollectionEnabled) client.recordException(error)
    }

    /** Remembers a custom key; sent only while collection is on. Sensitive keys and strings are scrubbed. */
    fun setKey(key: String, value: CrashlyticsValue) = synchronized(lock) {
        val clean = CrashlyticsKeySanitizer.sanitize(key, value)
        if (keys[key] == clean) return@synchronized
        keys[key] = clean
        if (isCollectionEnabled) client.setCustomKey(key, clean)
    }

    private companion object {
        val BLANK = CrashlyticsValue.Text("")
    }
}

/** iOS `CrashlyticsCustomValueSanitizer`: keys naming a person, address, phone, token or password are `<private>`. */
object CrashlyticsKeySanitizer {
    fun sanitize(key: String, value: CrashlyticsValue): CrashlyticsValue = when {
        keyIsSensitive(key) -> CrashlyticsValue.Text(LogRedactor.PRIVATE_PLACEHOLDER)
        value is CrashlyticsValue.Text -> CrashlyticsValue.Text(LogRedactor.redact(value.value))
        else -> value
    }

    fun keyIsSensitive(key: String): Boolean {
        val compact = key.lowercase().filter { it.isLetterOrDigit() }
        if (listOf("email", "password", "token", "secret").any { compact.contains(it) }) return true
        if (compact in sensitive) return true
        return components(key).any { it in sensitive }
    }

    private fun components(key: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) parts += current.toString().lowercase()
            current.clear()
        }
        for (c in key) {
            when {
                c == '_' || c == '-' || c == ' ' || c == '.' -> flush()
                c.isUpperCase() && current.isNotEmpty() -> { flush(); current.append(c) }
                else -> current.append(c)
            }
        }
        flush()
        return parts
    }

    private val sensitive = setOf(
        "email", "name", "username", "displayname", "fullname", "firstname", "lastname", "givenname",
        "surname", "screenname", "token", "secret", "password", "passwd", "pwd", "phone", "address",
        "apikey", "authorization", "credential", "credentials",
    )
}
