package com.ktw.kraigkit.firebase

/**
 * KraigFirebase (`FirebaseBootstrap`) stand-in. Optional overrides; when the host passes
 * `null`, its own `google-services.json` resources are used.
 */
data class FirebaseConfig(
    val projectId: String,
    /** Region for callable Cloud Functions. */
    val region: String,
) {
    init {
        require(projectId.isNotBlank()) { "projectId is required" }
        require(region.isNotBlank()) { "region is required" }
    }
}

interface FirebaseBootstrap {
    /** Idempotent; safe to call from `Application.onCreate`. */
    fun configure()
}
