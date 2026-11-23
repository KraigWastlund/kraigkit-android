package com.ktw.kraigkit.feedback

/**
 * KraigFeedback stand-in: in-app form sent to a callable function, client rate limit,
 * device + host context, no mail fallback. All values come from the host.
 */
data class FeedbackConfig(
    /** Callable Cloud Function that receives the feedback. */
    val callableFunctionName: String,
    val maxSendsPerWindow: Int,
    val rateLimitWindowSeconds: Long,
    /** The anonymous rate-limit key rotates after this much idle time. */
    val rateLimitKeyIdleRotationSeconds: Long = rateLimitWindowSeconds,
) {
    init {
        require(callableFunctionName.isNotBlank()) { "callableFunctionName is required" }
        require(maxSendsPerWindow > 0) { "maxSendsPerWindow must be > 0" }
        require(rateLimitWindowSeconds > 0) { "rateLimitWindowSeconds must be > 0" }
        require(rateLimitKeyIdleRotationSeconds > 0) { "rateLimitKeyIdleRotationSeconds must be > 0" }
    }
}

/** Extra host-specific context line(s) attached to each send (never the player's identity). */
fun interface FeedbackContextProvider {
    fun hostContext(): Map<String, String>
}

sealed interface FeedbackResult {
    data object Sent : FeedbackResult
    data object RateLimited : FeedbackResult
    /** The draft is kept; [errorCode] is shown to the player. */
    data class Failed(val errorCode: String) : FeedbackResult
}

interface FeedbackSender {
    suspend fun send(message: String): FeedbackResult
}
