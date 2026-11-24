package com.ktw.kraigkit.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS KraigLogging `LogRedactor` rules and the [RecentLog] buffer. */
class LogRedactorTest {
    @Test
    fun emailsAndSecretsAreReplaced() {
        assertEquals("mail <redacted-email> now", LogRedactor.redact("mail a.b+c@example.co.uk now"))
        assertEquals("Bearer <redacted-secret>", LogRedactor.redact("Bearer abc.def-ghi"))
        assertEquals("password=<redacted-secret>", LogRedactor.redact("password=hunter2"))
        assertEquals("url?token=<redacted-secret>&x=1", LogRedactor.redact("url?token=abc&x=1"))
        assertEquals("<redacted-secret>", LogRedactor.redact("ghp_" + "a".repeat(30)))
        assertEquals("<redacted-secret>", LogRedactor.redact("AIza" + "b".repeat(35)))
        assertEquals("<redacted-secret>", LogRedactor.redact("0123456789abcdef0123456789abcdef"))
        assertEquals("one two", LogRedactor.redact("one\ntwo"))
        assertEquals("round 12, skin classic", LogRedactor.redact("round 12, skin classic"))
    }

    @Test
    fun recentLogKeepsRedactedLinesUpToItsCapacity() {
        var t = 0L
        val sunk = mutableListOf<LogEntry>()
        val log = RecentLog(LoggingConfig(recentLineCapacity = 3), keepDebug = false, now = { t++ }, sink = { sunk += it })
        log.debug("x", "dropped in release")
        repeat(4) { log.info("c", "line $it me@example.com") }
        val kept = log.recentEntries()
        assertEquals(listOf("line 1 <redacted-email>", "line 2 <redacted-email>", "line 3 <redacted-email>"), kept.map { it.message })
        assertEquals(4, sunk.size)
        assertTrue(sunk.none { it.message.contains("example.com") })
        assertFalse(log.recentLines().any { it.contains("dropped") })
    }
}
