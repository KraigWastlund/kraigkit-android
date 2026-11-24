package com.ktw.kraigkit.crashlytics

import com.ktw.kraigkit.logging.LogEntry
import com.ktw.kraigkit.logging.LogLevel
import com.ktw.kraigkit.logging.LogSinks
import com.ktw.kraigkit.logging.LoggingConfig
import com.ktw.kraigkit.logging.RecentLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Records every call the kit makes to Crashlytics. It has no user-id setter to call. */
class SpyCrashlytics : CrashlyticsRecording {
    val calls = mutableListOf<String>()
    val breadcrumbs = mutableListOf<String>()
    val nonFatals = mutableListOf<Throwable>()
    val keys = mutableMapOf<String, CrashlyticsValue>()
    val collection = mutableListOf<Boolean>()
    var userIdClears = 0
    var unsentDeletes = 0

    override fun log(message: String) {
        calls += "log"
        breadcrumbs += message
    }

    override fun recordException(error: Throwable) {
        calls += "record"
        nonFatals += error
    }

    override fun setCustomKey(key: String, value: CrashlyticsValue) {
        calls += "key $key"
        keys[key] = value
    }

    override fun setCollectionEnabled(enabled: Boolean) {
        calls += "collection $enabled"
        collection += enabled
    }

    override fun deleteUnsentReports() {
        calls += "deleteUnsent"
        unsentDeletes += 1
    }

    override fun clearUserId() {
        calls += "clearUserId"
        userIdClears += 1
    }
}

class KraigCrashlyticsTest {
    private val release = CrashlyticsEnvironment(isDebugBuild = false, isRunningTests = false)

    private fun entry(level: LogLevel, category: String = "alpha", message: String = "hello") =
        LogEntry(timestampMillis = 0, level = level, category = category, message = message)

    @Test
    fun startsOffAndSendsNothingBeforeAPolicyIsApplied() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        assertFalse(crashlytics.isCollectionEnabled)
        crashlytics.breadcrumb(entry(LogLevel.INFO))
        crashlytics.recordNonFatal(IllegalStateException("x"))
        crashlytics.setKey("round", CrashlyticsValue.Int(3))
        assertTrue(spy.calls.isEmpty())
    }

    @Test
    fun toggleOffMeansNoCollectionNoNonFatalsNoBreadcrumbs() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        assertFalse(crashlytics.applyCollectionPolicy(enabled = false))
        crashlytics.breadcrumb(entry(LogLevel.ERROR))
        crashlytics.recordNonFatal(IllegalStateException("x"))
        crashlytics.setKey("round", CrashlyticsValue.Int(3))
        assertEquals(listOf(false), spy.collection)
        assertTrue(spy.breadcrumbs.isEmpty())
        assertTrue(spy.nonFatals.isEmpty())
        assertTrue(spy.keys.isEmpty())
        // The player's opt-out also drops reports a crash left on the device.
        assertEquals(1, spy.unsentDeletes)
    }

    @Test
    fun toggleOnRecordsABreadcrumbAndANonFatal() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        assertTrue(crashlytics.applyCollectionPolicy(enabled = true))
        crashlytics.breadcrumb(entry(LogLevel.INFO, "beta", "turn ended"))
        val error = IllegalStateException("send failed")
        crashlytics.recordNonFatal(error)
        assertEquals(listOf(true), spy.collection)
        assertEquals(listOf("[info] [beta] turn ended"), spy.breadcrumbs)
        assertEquals(listOf<Throwable>(error), spy.nonFatals)
        assertEquals(0, spy.unsentDeletes)
    }

    @Test
    fun everyPolicyClearsTheUserIdAndNothingSetsOne() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        crashlytics.applyCollectionPolicy(enabled = true)
        crashlytics.applyCollectionPolicy(enabled = false)
        crashlytics.setCollectionEnabled(true)
        assertEquals(3, spy.userIdClears)
        // The recording interface has no way to set an id at all.
        val methods = CrashlyticsRecording::class.java.methods.map { it.name }
        assertFalse(methods.any { it.contains("setUserId", ignoreCase = true) })
    }

    @Test
    fun turningItOffThenOnFollowsTheToggleAtOnce() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        crashlytics.setCollectionEnabled(true)
        crashlytics.breadcrumb(entry(LogLevel.INFO, message = "one"))
        crashlytics.setCollectionEnabled(false)
        crashlytics.breadcrumb(entry(LogLevel.INFO, message = "two"))
        crashlytics.recordNonFatal(IllegalStateException("x"))
        crashlytics.setCollectionEnabled(true)
        crashlytics.breadcrumb(entry(LogLevel.INFO, message = "three"))
        assertEquals(listOf(true, false, true), spy.collection)
        assertEquals(listOf("[info] [alpha] one", "[info] [alpha] three"), spy.breadcrumbs)
        assertTrue(spy.nonFatals.isEmpty())
    }

    @Test
    fun debugBuildsAndTestsNeverCollectUnlessForced() {
        val debugSpy = SpyCrashlytics()
        val debug = KraigCrashlytics(debugSpy, CrashlyticsEnvironment(isDebugBuild = true, isRunningTests = false))
        assertFalse(debug.applyCollectionPolicy(enabled = true))
        assertEquals(listOf(false), debugSpy.collection)
        // A debug or test gate is not the player's opt-out: a waiting test-crash report stays.
        assertEquals(0, debugSpy.unsentDeletes)

        val testSpy = SpyCrashlytics()
        val tests = KraigCrashlytics(testSpy, CrashlyticsEnvironment(isDebugBuild = false, isRunningTests = true))
        assertFalse(tests.applyCollectionPolicy(enabled = true))

        debug.environment = debug.environment.copy(forceCollectionInDebug = true)
        assertTrue(debug.applyCollectionPolicy(enabled = true))
        assertFalse(debug.applyCollectionPolicy(enabled = false))
    }

    @Test
    fun breadcrumbsStartAtInfo() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        crashlytics.applyCollectionPolicy(enabled = true)
        LogLevel.entries.forEach { crashlytics.breadcrumb(entry(it, message = it.name)) }
        assertEquals(
            listOf("[info] [alpha] INFO", "[warning] [alpha] WARNING", "[error] [alpha] ERROR"),
            spy.breadcrumbs,
        )
    }

    @Test
    fun releaseLogDropsDebugLinesButKeepsInfoAndErrorAsBreadcrumbs() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release, minimumBreadcrumbLevel = LogLevel.DEBUG)
        crashlytics.applyCollectionPolicy(enabled = true)
        val log = RecentLog(LoggingConfig(), keepDebug = false, sink = crashlytics::breadcrumb)
        log.debug("alpha", "per-shot detail")
        log.info("alpha", "game started")
        log.error("alpha", "save failed")
        assertEquals(listOf("[info] [alpha] game started", "[error] [alpha] save failed"), spy.breadcrumbs)
        assertEquals(listOf("game started", "save failed"), log.recentEntries().map { it.message })
    }

    @Test
    fun debugLogKeepsDebugLinesLocallyOnly() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        crashlytics.applyCollectionPolicy(enabled = true)
        val log = RecentLog(LoggingConfig(), keepDebug = true, sink = crashlytics::breadcrumb)
        log.debug("alpha", "detail")
        assertEquals(listOf("detail"), log.recentEntries().map { it.message })
        assertTrue(spy.breadcrumbs.isEmpty())
    }

    @Test
    fun keysAreRememberedAndSentOnlyWhileOnThenBlankedWhenOff() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        crashlytics.applyCollectionPolicy(enabled = false)
        crashlytics.setKey("round", CrashlyticsValue.Int(4))
        assertTrue(spy.keys.isEmpty())
        crashlytics.applyCollectionPolicy(enabled = true)
        assertEquals(CrashlyticsValue.Int(4), spy.keys["round"])
        crashlytics.setKey("skin", CrashlyticsValue.Text("classic"))
        assertEquals(CrashlyticsValue.Text("classic"), spy.keys["skin"])
        crashlytics.applyCollectionPolicy(enabled = false)
        assertEquals(CrashlyticsValue.Text(""), spy.keys["round"])
        assertEquals(CrashlyticsValue.Text(""), spy.keys["skin"])
    }

    @Test
    fun sensitiveKeysAndStringValuesAreScrubbed() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        crashlytics.applyCollectionPolicy(enabled = true)
        crashlytics.setKey("userEmail", CrashlyticsValue.Text("a@b.co"))
        crashlytics.setKey("display_name", CrashlyticsValue.Text("Kim"))
        crashlytics.setKey("note", CrashlyticsValue.Text("write to a@b.co"))
        crashlytics.setKey("round", CrashlyticsValue.Int(2))
        assertEquals(CrashlyticsValue.Text("<private>"), spy.keys["userEmail"])
        assertEquals(CrashlyticsValue.Text("<private>"), spy.keys["display_name"])
        assertFalse((spy.keys["note"] as CrashlyticsValue.Text).value.contains("a@b.co"))
        assertEquals(CrashlyticsValue.Int(2), spy.keys["round"])
    }

    @Test
    fun breadcrumbsAreRedacted() {
        val spy = SpyCrashlytics()
        val crashlytics = KraigCrashlytics(spy, release)
        crashlytics.applyCollectionPolicy(enabled = true)
        crashlytics.breadcrumb(entry(LogLevel.INFO, message = "mail a@b.co"))
        assertFalse(spy.breadcrumbs.single().contains("a@b.co"))
    }

    @Test
    fun shouldEnableCollectionNeedsEveryGateClear() {
        assertTrue(CrashlyticsCollection.shouldEnableCollection(isDebug = false, isRunningTests = false, userOptOut = false))
        assertFalse(CrashlyticsCollection.shouldEnableCollection(isDebug = true, isRunningTests = false, userOptOut = false))
        assertFalse(CrashlyticsCollection.shouldEnableCollection(isDebug = false, isRunningTests = true, userOptOut = false))
        assertFalse(CrashlyticsCollection.shouldEnableCollection(isDebug = false, isRunningTests = false, userOptOut = true))
    }

    @Test
    fun testProcessesAreDetectedByTheirRunnerClasses() {
        assertTrue(CrashlyticsCollection.isRunningUnderTests { it == "androidx.test.platform.app.InstrumentationRegistry" })
        assertTrue(CrashlyticsCollection.isRunningUnderTests { it == "org.junit.runner.JUnitCore" })
        assertFalse(CrashlyticsCollection.isRunningUnderTests { false })
    }

    @Test
    fun theManifestKeyIsFirebases() {
        assertEquals("firebase_crashlytics_collection_enabled", CrashlyticsCollection.MANIFEST_KEY)
    }

    @Test
    fun noCrashlyticsIsSilent() {
        NoCrashlytics.log("x")
        NoCrashlytics.recordException(IllegalStateException())
        NoCrashlytics.clearUserId()
        val crashlytics = KraigCrashlytics(NoCrashlytics, release)
        assertTrue(crashlytics.applyCollectionPolicy(enabled = true))
    }

    @Test
    fun sinkForwardsToEachTarget() {
        val seen = mutableListOf<String>()
        val sink = LogSinks.all({ e -> seen += "a ${e.message}" }, { e -> seen += "b ${e.message}" })
        sink(entry(LogLevel.INFO, message = "m"))
        assertEquals(listOf("a m", "b m"), seen)
    }
}
