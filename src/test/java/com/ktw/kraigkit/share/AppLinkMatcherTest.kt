package com.ktw.kraigkit.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [A25] the generic App Link check (iOS `ChallengeLink.round` / `AppShare.isAppLink` matching), on a caller-supplied host and path. */
class AppLinkMatcherTest {
    private val host = "links.example.com"
    private val path = "/game/challenge"

    @Test
    fun matchesTheHttpsApexAndPathWithOrWithoutATrailingSlash() {
        assertTrue(AppLinkMatcher.matches("https://links.example.com/game/challenge?score=3", host, path))
        assertTrue(AppLinkMatcher.matches("https://links.example.com/game/challenge/?score=3", host, path))
        assertTrue(AppLinkMatcher.matches("HTTPS://LINKS.example.com/Game/Challenge", host, path))
        assertTrue(AppLinkMatcher.matches("https://links.example.com/game/challenge//", "LINKS.EXAMPLE.COM", path))
    }

    @Test
    fun rejectsEverythingElse() {
        for (url in listOf(
            "http://links.example.com/game/challenge",
            "https://www.links.example.com/game/challenge",
            "https://example.com/game/challenge",
            "https://links.example.com/game/challenge/extra",
            "https://links.example.com/game",
            "https://links.example.com/",
            "game://challenge",
            "not a url at all %%%",
            "",
        )) {
            assertFalse(url, AppLinkMatcher.matches(url, host, path))
        }
        assertFalse(AppLinkMatcher.matches("https://links.example.com/game/challenge", null, path))
        assertFalse(AppLinkMatcher.matches("https://links.example.com/game/challenge", "", path))
    }

    @Test
    fun readsTheFirstQueryValue() {
        assertEquals("12", AppLinkMatcher.queryParameter("https://h/p?ct=x&score=12&score=13", "score"))
        assertEquals("a b", AppLinkMatcher.queryParameter("https://h/p?q=a%20b", "q"))
        assertEquals("", AppLinkMatcher.queryParameter("https://h/p?score=", "score"))
        assertNull(AppLinkMatcher.queryParameter("https://h/p?Score=1", "score"))
        assertNull(AppLinkMatcher.queryParameter("https://h/p", "score"))
        assertNull(AppLinkMatcher.queryParameter("%%%", "score"))
    }
}
