package com.ktw.kraigkit.rating

import com.ktw.kraigkit.logging.LogEntry
import com.ktw.kraigkit.logging.LogLevel
import java.util.concurrent.atomic.AtomicLong

/**
 * iOS `RatingGate`: asks for a review only when the [policy] allows it.
 *
 * The host calls [noteLaunch] once per launch, [recordSignificantEvent] for each moment it counts,
 * [notePurchase] / [noteError] (or feeds [RatingQuietPeriods.errorWatcher] its log), and [ask] only
 * at a moment it would be glad to ask. [shouldAsk] / [eligibility] answer without asking.
 *
 * Counts are read from and written to [store] on every call (nothing cached), so a host that wipes
 * the store (a debug reset) starts over at once. Call it from one thread (the main thread);
 * [RatingQuietPeriods] alone is thread-safe.
 */
class RatingGate(
    val policy: RatingPolicy,
    private val store: RatingStateStoring,
    /** The running app's version; per-version counts and the once-per-version rule use it. */
    val version: String,
    private val now: () -> Long = System::currentTimeMillis,
    val quiet: RatingQuietPeriods = RatingQuietPeriods(),
    private val log: (String) -> Unit = {},
) {
    /** Launches recorded so far (this one included once [noteLaunch] ran). */
    val launchCount: Int get() = store.load().launchCount

    /** Significant events recorded in this [version]. */
    val significantEventsThisVersion: Int
        get() = store.load().let { if (it.eventVersion == version) it.significantEventCount else 0 }

    /** Once per launch. The first recorded launch never prompts (with [RatingPolicy.suppressOnFirstLaunch]). */
    fun noteLaunch() {
        val snapshot = aligned()
        store.save(snapshot.copy(launchCount = snapshot.launchCount + 1))
    }

    /** One moment the host counts (e.g. a finished game). This never asks. */
    fun recordSignificantEvent() {
        val snapshot = aligned()
        store.save(snapshot.copy(significantEventCount = snapshot.significantEventCount + 1))
    }

    /** A purchase (or a pending one) starts a quiet period. */
    fun notePurchase(atMillis: Long = now()) = quiet.notePurchase(atMillis)

    /** An error starts a quiet period. */
    fun noteError(atMillis: Long = now()) = quiet.noteError(atMillis)

    fun eligibility(moment: RatingMoment, atMillis: Long = now()): RatingEligibility {
        val snapshot = aligned()
        if (!moment.isVisible) return RatingEligibility.Suppressed(RatingSuppression.midActivity)
        if (moment.settledSeconds < policy.settleDelaySeconds) {
            return RatingEligibility.Settling(moment.settledSeconds, policy.settleDelaySeconds)
        }
        if (quiet.isQuiet(atMillis, policy.quietPeriodSeconds)) {
            return RatingEligibility.Suppressed(RatingSuppression.afterNegativeMoment)
        }
        if (!moment.isHappy) return RatingEligibility.NotHappy
        if (snapshot.launchCount < policy.minimumLaunches) {
            return RatingEligibility.TooFewLaunches(snapshot.launchCount, policy.minimumLaunches)
        }
        if (policy.suppressOnFirstLaunch && snapshot.launchCount < 2) return RatingEligibility.FirstLaunch
        if (policy.oncePerVersion && snapshot.lastPromptVersion == version) {
            return RatingEligibility.AlreadyPromptedThisVersion
        }
        snapshot.lastPromptMillis?.let { last ->
            val until = last + (policy.cooldownSeconds * 1000).toLong()
            if (atMillis < until) return RatingEligibility.CoolingDown(until)
        }
        val required = maxOf(1, policy.significantEventThreshold)
        if (snapshot.significantEventCount < required) {
            return RatingEligibility.NeedsMoreEvents(snapshot.significantEventCount, required)
        }
        return RatingEligibility.Eligible
    }

    /** The issue's `shouldAsk(now, panelVisible, settleElapsed, version)`: [moment] carries the visible / settled / happy parts. */
    fun shouldAsk(moment: RatingMoment, atMillis: Long = now()): Boolean =
        eligibility(moment, atMillis) == RatingEligibility.Eligible

    /**
     * iOS `requestReviewIfEligible(using:)`: when [shouldAsk], calls [requester] (Play In-App Review)
     * and records the prompt (time and version). Returns true only when the requester was called.
     * Play decides whether anything is shown; the kit adds no quota of its own.
     */
    fun ask(requester: ReviewRequesting, moment: RatingMoment, atMillis: Long = now()): Boolean {
        val decision = eligibility(moment, atMillis)
        if (decision != RatingEligibility.Eligible) {
            log("rating skipped ${decision.logReason}")
            return false
        }
        requester.requestReview()
        store.save(aligned().copy(lastPromptMillis = atMillis, lastPromptVersion = version))
        log("rating prompted")
        return true
    }

    /** A new version starts its significant-event count from zero (iOS `alignEventsToVersion`). */
    private fun aligned(): RatingSnapshot {
        val snapshot = store.load()
        if (snapshot.eventVersion == version) return snapshot
        val reset = snapshot.copy(eventVersion = version, significantEventCount = 0)
        store.save(reset)
        return reset
    }
}

/**
 * The iOS host's `RatingQuietPeriods`: when the player last bought something or the app last
 * logged an error, so a prompt never follows either. In memory (a relaunch forgets it, as on iOS).
 * Thread-safe: errors arrive from any thread through [errorWatcher].
 */
class RatingQuietPeriods {
    private val lastEventMillis = AtomicLong(NONE)

    fun notePurchase(atMillis: Long) = note(atMillis)
    fun noteError(atMillis: Long) = note(atMillis)

    fun isQuiet(atMillis: Long, periodSeconds: Double): Boolean {
        val last = lastEventMillis.get()
        if (last == NONE) return false
        return atMillis - last < (periodSeconds * 1000).toLong()
    }

    /** A log sink: every error line starts a quiet period at its own time (iOS `ErrorWatcher`). */
    val errorWatcher: (LogEntry) -> Unit = { entry -> if (entry.level == LogLevel.ERROR) noteError(entry.timestampMillis) }

    private fun note(atMillis: Long) {
        lastEventMillis.updateAndGet { last -> if (last == NONE) atMillis else maxOf(last, atMillis) }
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
