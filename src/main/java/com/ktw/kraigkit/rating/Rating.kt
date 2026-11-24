package com.ktw.kraigkit.rating

import android.content.SharedPreferences
import java.net.URLDecoder
import java.net.URLEncoder

/*
 * [A28] KraigRating stand-in (iOS KraigRating `RatingPolicy` / `RatingGate`), on Play In-App Review.
 *
 * The kit keeps the counts (launches, significant events this version, the last prompt's time and
 * version) and the quiet periods, and decides eligibility. The host decides which moments count
 * (what a significant event is, what a happy moment is) and passes every threshold in a
 * [RatingPolicy]: none has a default, so no host's numbers are assumed. There is no custom
 * pre-prompt, and no quota on top of Play's own: when the policy says yes the kit calls the API,
 * and Play may still show nothing.
 */

/** Rules for when a review prompt is allowed. The host chooses every number; none has a default. */
data class RatingPolicy(
    /** Significant events required in the current version before a prompt is allowed (iOS same name). */
    val significantEventThreshold: Int,
    /** Recorded launches (this one included) before a prompt is allowed. */
    val minimumLaunches: Int,
    /** Minimum time after a prompt before another prompt is allowed (iOS `cooldown`). */
    val cooldownSeconds: Double,
    /** At most one prompt for a given version string. */
    val oncePerVersion: Boolean,
    /** No prompt on the first recorded launch. */
    val suppressOnFirstLaunch: Boolean,
    /** How long the host's moment must have been on screen before asking. */
    val settleDelaySeconds: Double,
    /** No prompt for this long after a purchase or an error. */
    val quietPeriodSeconds: Double,
) {
    init {
        require(significantEventThreshold >= 0) { "significantEventThreshold must be >= 0" }
        require(minimumLaunches >= 0) { "minimumLaunches must be >= 0" }
        require(cooldownSeconds >= 0) { "cooldownSeconds must be >= 0" }
        require(settleDelaySeconds >= 0) { "settleDelaySeconds must be >= 0" }
        require(quietPeriodSeconds >= 0) { "quietPeriodSeconds must be >= 0" }
    }

    companion object {
        const val secondsPerDay: Double = 24.0 * 60 * 60
    }
}

/** Why the moment itself rules a prompt out (iOS `RatingSuppression`). */
enum class RatingSuppression {
    /** The host's moment isn't up, or something covers it (iOS: mid-game). */
    midActivity,

    /** Within the quiet period after a purchase or an error. */
    afterNegativeMoment,
}

/** The host's moment, as the host sees it when it might ask. */
data class RatingMoment(
    /** The host's happy-moment predicate said yes (the kit never decides what is happy). */
    val isHappy: Boolean,
    /** The moment is on screen and nothing covers it (and the app is in the foreground). */
    val isVisible: Boolean,
    /** How long the moment has been on screen. */
    val settledSeconds: Double,
)

/** iOS `RatingEligibility`, plus the moment's own checks (settle, happy, launches). */
sealed class RatingEligibility {
    data object Eligible : RatingEligibility()
    data class Suppressed(val reason: RatingSuppression) : RatingEligibility()
    data class Settling(val settledSeconds: Double, val requiredSeconds: Double) : RatingEligibility()
    data object NotHappy : RatingEligibility()
    data class TooFewLaunches(val current: Int, val required: Int) : RatingEligibility()
    data object FirstLaunch : RatingEligibility()
    data object AlreadyPromptedThisVersion : RatingEligibility()
    data class CoolingDown(val untilMillis: Long) : RatingEligibility()
    data class NeedsMoreEvents(val current: Int, val required: Int) : RatingEligibility()

    /** A short log word, e.g. "needs-events" (iOS "rating skipped <reason>"). */
    val logReason: String
        get() = when (this) {
            Eligible -> "eligible"
            is Suppressed -> "suppressed ${if (reason == RatingSuppression.midActivity) "mid-activity" else "after-negative-moment"}"
            is Settling -> "settling"
            NotHappy -> "not-happy"
            is TooFewLaunches -> "too-few-launches"
            FirstLaunch -> "first-launch"
            AlreadyPromptedThisVersion -> "already-this-version"
            is CoolingDown -> "cooling-down"
            is NeedsMoreEvents -> "needs-events"
        }
}

/** iOS `RatingSnapshot`: what the gate remembers between launches. */
data class RatingSnapshot(
    val launchCount: Int = 0,
    val significantEventCount: Int = 0,
    /** The version [significantEventCount] counts for; another version starts from zero. */
    val eventVersion: String = "",
    val lastPromptMillis: Long? = null,
    val lastPromptVersion: String? = null,
) {
    /** One line of `key=value` pairs (values URL-encoded), for a host's string store. */
    fun encode(): String = listOfNotNull(
        "launches=$launchCount",
        "events=$significantEventCount",
        "eventVersion=${enc(eventVersion)}",
        lastPromptMillis?.let { "lastPrompt=$it" },
        lastPromptVersion?.let { "lastPromptVersion=${enc(it)}" },
    ).joinToString("&")

    companion object {
        val empty = RatingSnapshot()

        /** Reads [encode]'s line; anything missing or garbled reads as its default. */
        fun decode(text: String?): RatingSnapshot {
            if (text.isNullOrBlank()) return empty
            val pairs = text.split("&").mapNotNull { part ->
                val at = part.indexOf('=')
                if (at <= 0) null else part.substring(0, at) to runCatching { dec(part.substring(at + 1)) }.getOrNull()
            }.toMap()
            return RatingSnapshot(
                launchCount = pairs["launches"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                significantEventCount = pairs["events"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                eventVersion = pairs["eventVersion"] ?: "",
                lastPromptMillis = pairs["lastPrompt"]?.toLongOrNull(),
                lastPromptVersion = pairs["lastPromptVersion"],
            )
        }

        private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        private fun dec(value: String) = URLDecoder.decode(value, "UTF-8")
    }
}

/** iOS `RatingStateStoring`. */
interface RatingStateStoring {
    fun load(): RatingSnapshot
    fun save(snapshot: RatingSnapshot)
}

/** iOS `MemoryRatingStore` (tests). */
class MemoryRatingStore(var snapshot: RatingSnapshot = RatingSnapshot.empty) : RatingStateStoring {
    override fun load(): RatingSnapshot = snapshot
    override fun save(snapshot: RatingSnapshot) {
        this.snapshot = snapshot
    }
}

/** iOS `UserDefaultsRatingStore`: SharedPreferences under the host's own [key]. */
class SharedPreferencesRatingStore(
    private val preferences: SharedPreferences,
    private val key: String = defaultKey,
) : RatingStateStoring {
    override fun load(): RatingSnapshot = RatingSnapshot.decode(preferences.getString(key, null))
    override fun save(snapshot: RatingSnapshot) {
        preferences.edit().putString(key, snapshot.encode()).apply()
    }

    companion object {
        const val defaultKey: String = "KraigRating.snapshot"
    }
}
