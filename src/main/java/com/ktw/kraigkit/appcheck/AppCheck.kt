package com.ktw.kraigkit.appcheck

/** Which Firebase App Check provider to install. Debug tokens are never shared between apps or platforms. */
enum class AppCheckProvider { PLAY_INTEGRITY, DEBUG }

data class AppCheckConfig(
    val provider: AppCheckProvider,
    /** Token auto-refresh; off because sensitive calls fetch a fresh limited-use token each time. */
    val autoRefresh: Boolean = false,
) {
    companion object {
        /** iOS `KraigAppCheck.providerKind`: the debug provider in debug builds, else Play Integrity (App Attest's stand-in). */
        fun forBuild(isDebugBuild: Boolean): AppCheckConfig =
            AppCheckConfig(if (isDebugBuild) AppCheckProvider.DEBUG else AppCheckProvider.PLAY_INTEGRITY)
    }
}

/** KraigAppCheck stand-in: a fresh limited-use token for every sensitive call; never reused, never logged. */
fun interface LimitedUseTokenProvider {
    suspend fun freshLimitedUseToken(): String
}
