package com.ktw.kraigkit.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** iOS `UserDefaultsFeedbackStore` (#83, #88): the rate-limit key rotates after an hour without use. */
class FeedbackStoreTest {
    private val clock = FakeClock()
    private val values = MapKeyValues()
    private val store = KeyValueFeedbackStore(values, "p.", idleSeconds = 3600, now = { clock.millis })

    @Test
    fun theKeyStaysWhileUsedAndRotatesAfterAnIdleHour() {
        val first = store.rateLimitKey
        clock.advance(3000)
        assertEquals(first, store.rateLimitKey)
        clock.advance(3000)
        assertEquals("reading counts as use", first, store.rateLimitKey)
        clock.advance(3600)
        assertNotEquals(first, store.rateLimitKey)
    }

    @Test
    fun aKeyWithoutALastUseIsReplaced() {
        values.putString("p.rateLimitKey", "old")
        assertNotEquals("old", store.rateLimitKey)
    }

    @Test
    fun draftAndSendTimesPersist() {
        store.draft = "x"
        store.submissionTimes = listOf(1L, 2L)
        val again = KeyValueFeedbackStore(values, "p.", now = { clock.millis })
        assertEquals("x", again.draft)
        assertEquals(listOf(1L, 2L), again.submissionTimes)
        again.draft = ""
        assertEquals(null, values.getString("p.draft"))
    }
}
