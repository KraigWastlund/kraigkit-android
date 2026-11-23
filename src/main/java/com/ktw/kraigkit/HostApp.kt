package com.ktw.kraigkit

/** Identity of the app embedding KraigKit, supplied by the host (usually from BuildConfig). */
data class HostApp(
    /** Android application id; also used to hide the host from its own More Apps list. */
    val applicationId: String,
    /** Player-facing app name (e.g. for What's New and share copy). */
    val displayName: String,
    val versionName: String,
    val versionCode: Long,
    /** Debug builds keep debug log lines and use debug-only providers. */
    val isDebugBuild: Boolean,
) {
    init {
        require(applicationId.isNotBlank()) { "applicationId is required" }
        require(displayName.isNotBlank()) { "displayName is required" }
        require(versionName.isNotBlank()) { "versionName is required" }
    }
}
