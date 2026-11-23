package com.ktw.kraigkit.crashlytics

/**
 * KraigCrashlytics stand-in: opt-in/out collection, non-fatals gated by the player's toggle.
 * There is deliberately no way to set a user id.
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
    fun recordNonFatal(error: Throwable, context: Map<String, String> = emptyMap())
}
