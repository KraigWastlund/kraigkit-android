package com.ktw.kraigkit.rating

/**
 * KraigRating stand-in (Play In-App Review). Every threshold is the host's policy, so none
 * has a default. The store may still show nothing.
 */
data class RatingConfig(
    val minimumSessions: Int,
    /** Host-defined "completed" actions (e.g. finished games). */
    val minimumCompletedActions: Int,
    /** Delay after the host's happy-moment trigger before asking. */
    val delayAfterTriggerSeconds: Double,
    /** No prompt for this long after a purchase or an error. */
    val quietPeriodAfterPurchaseOrErrorSeconds: Double,
    val minimumDaysBetweenPrompts: Int,
    val oncePerVersion: Boolean,
) {
    init {
        require(minimumSessions >= 0) { "minimumSessions must be >= 0" }
        require(minimumCompletedActions >= 0) { "minimumCompletedActions must be >= 0" }
        require(delayAfterTriggerSeconds >= 0) { "delayAfterTriggerSeconds must be >= 0" }
        require(quietPeriodAfterPurchaseOrErrorSeconds >= 0) { "quietPeriodAfterPurchaseOrErrorSeconds must be >= 0" }
        require(minimumDaysBetweenPrompts >= 0) { "minimumDaysBetweenPrompts must be >= 0" }
    }
}

interface ReviewRequester {
    /** Called by the host at a happy moment; the policy decides whether to actually ask. */
    fun happyMoment()
    fun recordSession()
    fun recordCompletedAction()
    fun recordPurchaseOrError()
}
