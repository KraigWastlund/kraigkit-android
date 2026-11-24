package com.ktw.kraigkit.rating

import com.ktw.kraigkit.logging.LogEntry
import com.ktw.kraigkit.logging.LogLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [A28] KraigRating on a fake clock and a fake Play review gateway, with caller-supplied policies. */
class RatingGateTest {
    private var clock = 1_000_000_000L
    private val store = MemoryRatingStore()
    private val gateway = FakeReviewGateway()
    private val requester = PlayReviewRequester(gateway)

    /** Deliberately not any host's numbers. */
    private val policy = RatingPolicy(
        significantEventThreshold = 4,
        minimumLaunches = 2,
        cooldownSeconds = 7 * RatingPolicy.secondsPerDay,
        oncePerVersion = true,
        suppressOnFirstLaunch = true,
        settleDelaySeconds = 2.0,
        quietPeriodSeconds = 60.0,
    )

    private fun gate(version: String = "2.0", policy: RatingPolicy = this.policy, quiet: RatingQuietPeriods = RatingQuietPeriods()) =
        RatingGate(policy, store, version, now = { clock }, quiet = quiet)

    private val happy = RatingMoment(isHappy = true, isVisible = true, settledSeconds = 2.0)

    private fun RatingGate.ready(launches: Int = 2, events: Int = 4): RatingGate {
        repeat(launches) { noteLaunch() }
        repeat(events) { recordSignificantEvent() }
        return this
    }

    @Test
    fun asksWhenEveryGatePassesAndCallsPlayOnce() {
        val gate = gate().ready()
        assertTrue(gate.shouldAsk(happy))
        assertTrue(gate.ask(requester, happy))
        assertEquals(1, gateway.flowsRequested)
        assertEquals(1, gateway.flowsLaunched)
        assertEquals(clock, store.snapshot.lastPromptMillis)
        assertEquals("2.0", store.snapshot.lastPromptVersion)
    }

    @Test
    fun belowThePolicysMinimumsNeverAsks() {
        assertEquals(RatingEligibility.TooFewLaunches(1, 2), gate().ready(launches = 1).eligibility(happy))
        store.snapshot = RatingSnapshot.empty
        assertEquals(RatingEligibility.NeedsMoreEvents(3, 4), gate().ready(events = 3).eligibility(happy))
        assertFalse(gate().ask(requester, happy))
        assertEquals(0, gateway.flowsRequested)
    }

    @Test
    fun firstLaunchNeverAsksEvenWithNoLaunchMinimum() {
        val gate = gate(policy = policy.copy(minimumLaunches = 0)).ready(launches = 1)
        assertEquals(RatingEligibility.FirstLaunch, gate.eligibility(happy))
        gate.noteLaunch()
        assertTrue(gate.shouldAsk(happy))
    }

    @Test
    fun theHostsMomentMustBeVisibleSettledAndHappy() {
        val gate = gate().ready()
        assertEquals(RatingEligibility.Suppressed(RatingSuppression.midActivity), gate.eligibility(happy.copy(isVisible = false)))
        assertEquals(RatingEligibility.Settling(1.9, 2.0), gate.eligibility(happy.copy(settledSeconds = 1.9)))
        assertEquals(RatingEligibility.NotHappy, gate.eligibility(happy.copy(isHappy = false)))
        assertTrue(gate.shouldAsk(happy))
    }

    @Test
    fun aPurchaseOrAnErrorIsQuietForThePolicysPeriod() {
        for (note in listOf<(RatingGate) -> Unit>({ it.notePurchase() }, { it.noteError() })) {
            store.snapshot = RatingSnapshot.empty
            val gate = gate().ready()
            note(gate)
            clock += 59_999
            assertEquals(RatingEligibility.Suppressed(RatingSuppression.afterNegativeMoment), gate.eligibility(happy))
            clock += 1
            assertTrue(gate.shouldAsk(happy))
        }
    }

    @Test
    fun errorLogLinesStartAQuietPeriodButWarningsDoNot() {
        val quiet = RatingQuietPeriods()
        val gate = gate(quiet = quiet).ready()
        quiet.errorWatcher(LogEntry(clock, LogLevel.WARNING, "x", "careful"))
        assertTrue(gate.shouldAsk(happy))
        quiet.errorWatcher(LogEntry(clock - 10_000, LogLevel.ERROR, "x", "broke"))
        assertFalse(gate.shouldAsk(happy))
        clock += 50_000
        assertTrue(gate.shouldAsk(happy))
    }

    @Test
    fun oncePerVersionThenCooldownAcrossVersions() {
        val gate = gate().ready()
        assertTrue(gate.ask(requester, happy))
        recordMore(gate)
        assertEquals(RatingEligibility.AlreadyPromptedThisVersion, gate.eligibility(happy))
        assertFalse(gate.ask(requester, happy))
        assertEquals(1, gateway.flowsRequested)

        // A new version: its own event count starts at zero, and the cooldown still applies.
        val next = gate(version = "2.1")
        assertEquals(0, next.significantEventsThisVersion)
        assertEquals(3, next.launchCount)
        recordMore(next)
        val until = store.snapshot.lastPromptMillis!! + (7 * RatingPolicy.secondsPerDay * 1000).toLong()
        assertEquals(RatingEligibility.CoolingDown(until), next.eligibility(happy))
        clock = until
        assertTrue(next.ask(requester, happy))
        assertEquals("2.1", store.snapshot.lastPromptVersion)
    }

    private fun recordMore(gate: RatingGate) {
        gate.noteLaunch()
        repeat(4) { gate.recordSignificantEvent() }
    }

    @Test
    fun aDifferentHostPolicyChangesEveryThreshold() {
        val loose = RatingPolicy(
            significantEventThreshold = 1,
            minimumLaunches = 1,
            cooldownSeconds = 0.0,
            oncePerVersion = false,
            suppressOnFirstLaunch = false,
            settleDelaySeconds = 0.0,
            quietPeriodSeconds = 0.0,
        )
        val gate = gate(policy = loose).ready(launches = 1, events = 1)
        gate.notePurchase()
        val instant = RatingMoment(isHappy = true, isVisible = true, settledSeconds = 0.0)
        assertTrue(gate.ask(requester, instant))
        assertTrue(gate.ask(requester, instant))
        assertEquals(2, gateway.flowsLaunched)
    }

    @Test
    fun playFailuresAreLoggedNeverThrownAndStillCountAsAsked() {
        val lines = mutableListOf<String>()
        gateway.requestFails = true
        val gate = gate().ready()
        assertTrue(gate.ask(PlayReviewRequester(gateway) { lines += it }, happy))
        assertEquals(0, gateway.flowsLaunched)
        assertTrue(lines.single().startsWith("rating: review flow unavailable"))
        assertFalse(gate.shouldAsk(happy))
    }

    @Test
    fun skippedAndPromptedDecisionsAreLogged() {
        val lines = mutableListOf<String>()
        val gate = RatingGate(policy, store, "2.0", now = { clock }, log = { lines += it })
        gate.ask(requester, happy)
        gate.ready()
        gate.ask(requester, happy)
        assertEquals(listOf("rating skipped too-few-launches", "rating prompted"), lines)
    }

    @Test
    fun snapshotRoundTripsThroughItsLineAndToleratesGarbage() {
        val snapshot = RatingSnapshot(5, 7, "1.0 beta&x=y", 123L, "1.0 beta&x=y")
        assertEquals(snapshot, RatingSnapshot.decode(snapshot.encode()))
        assertEquals(RatingSnapshot.empty, RatingSnapshot.decode(null))
        assertEquals(RatingSnapshot.empty, RatingSnapshot.decode("garbage"))
        assertEquals(RatingSnapshot(launchCount = 9), RatingSnapshot.decode("launches=9"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeThresholdsAreRejected() {
        policy.copy(quietPeriodSeconds = -1.0)
    }
}
