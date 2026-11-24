package com.ktw.kraigkit.feedback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** [A26] tests with fake Functions + App Check: iOS KraigKit 0.3.1 `FeedbackSender` behaviour. */
class FeedbackSenderTest {
    private val clock = FakeClock()
    private val appCheck = FakeAppCheck()
    private val functions = FakeFunctions()
    private val log = SpyLog()
    private val keyValues = MapKeyValues()
    private val store = KeyValueFeedbackStore(keyValues, "test.feedback.", idleSeconds = 3600, now = { clock.millis })
    private val transport = CallableFeedbackTransport(
        functionUrl = CallableFeedbackTransport.functionUrl("dummy-project", "europe-west1", "dummyFeedback"),
        tokens = appCheck,
        http = functions,
        now = { clock.millis },
    )
    private val hourly = FeedbackRateLimit(
        minimumIntervalSeconds = 30,
        windows = listOf(FeedbackRateWindow(5, 3600), FeedbackRateWindow(8, 86_400)),
    )

    private fun sender(
        rateLimit: FeedbackRateLimit = hourly,
        lines: () -> List<FeedbackLogLine> = { emptyList() },
    ) = FeedbackSender(log, transport, store, dummyDevice, rateLimit, now = { clock.millis }, logLines = lines)

    private fun FeedbackSender.send(text: String): FeedbackError? = runBlocking {
        updateDraft(text)
        submit()
    }

    private fun wireOf(call: FakeFunctions.Call): Map<*, *> =
        (CallableJson.parse(call.body) as Map<*, *>)["data"] as Map<*, *>

    @Test
    fun aSuccessfulSendClearsTheDraftAndFetchesOneFreshTokenPerSend() {
        val s = sender()
        assertNull(s.send("Great game"))
        assertEquals(FeedbackFormStatus.Sent, s.status)
        assertEquals("", s.draft)
        assertEquals("", store.draft)
        assertEquals(1, appCheck.fetches)
        clock.advance(60)
        assertNull(s.send("Another idea"))
        assertEquals("two sends → two token fetches", 2, appCheck.fetches)
        assertEquals(2, functions.calls.size)
        val tokens = functions.calls.map { it.headers.getValue(CallableFeedbackTransport.APP_CHECK_HEADER) }
        assertEquals("every send carries its own token", 2, tokens.toSet().size)
        assertEquals("https://europe-west1-dummy-project.cloudfunctions.net/dummyFeedback", functions.calls[0].url)
        assertTrue(functions.calls[0].headers.getValue("Content-Type").startsWith("application/json"))
    }

    @Test
    fun tokensAreNeverLogged() {
        val s = sender()
        s.send("hello")
        assertTrue(log.lines.isNotEmpty())
        assertTrue(log.lines.none { it.contains("fake-limited-use-token") })
    }

    @Test
    fun aNetworkFailureKeepsTheDraftAndShowsACode() {
        functions.networkFailure = IOException("Unable to resolve host")
        val s = sender()
        assertEquals(FeedbackError.Unavailable, s.send("my report"))
        assertEquals(FeedbackFormStatus.Failed(FeedbackError.Unavailable), s.status)
        assertEquals("my report", s.draft)
        assertEquals("my report", store.draft)
        assertEquals("java.io.IOException 0", s.failureDetail?.codeLine)
        assertTrue(store.submissionTimes.isEmpty())
    }

    @Test
    fun anAppCheckTokenFailureEndsTheSendBeforeAnyCall() {
        appCheck.failure = RuntimeException("Error returned from API. code: 403 body: App attestation failed.")
        val s = sender()
        assertEquals(FeedbackError.AppCheck, s.send("my report"))
        assertEquals("my report", s.draft)
        assertTrue(functions.calls.isEmpty())
        val code = s.failureDetail!!.codeLine
        assertEquals("com.firebase.appCheck 0, under java.lang.RuntimeException 0, http 403, appcheck unknown", code)
        assertFalse("error text is not kept", code.contains("attestation"))
    }

    @Test
    fun httpFailuresAreClassifiedAndCarryTheStatus() {
        val cases = listOf(
            FakeFunctions.error(401, "UNAUTHENTICATED") to FeedbackError.AppCheck,
            FakeFunctions.error(400, "FAILED_PRECONDITION", "App Check token missing") to FeedbackError.AppCheck,
            FakeFunctions.error(400, "FAILED_PRECONDITION", "no repo") to FeedbackError.Rejected,
            FakeFunctions.error(400, "INVALID_ARGUMENT") to FeedbackError.Invalid,
            FakeFunctions.error(403, "PERMISSION_DENIED") to FeedbackError.Rejected,
            FakeFunctions.error(500, "INTERNAL") to FeedbackError.Unavailable,
            CallableHttpResponse(503, "<html>Service Unavailable</html>") to FeedbackError.Unavailable,
            CallableHttpResponse(404, "") to FeedbackError.Unavailable,
        )
        for ((response, expected) in cases) {
            functions.response = response
            clock.advance(3600 * 24)
            val s = sender()
            assertEquals(response.toString(), expected, s.send("report"))
            assertEquals("report", s.draft)
            assertTrue(s.failureDetail!!.codeLine.contains("http ${response.status}"))
            assertTrue(s.failureDetail!!.codeLine.startsWith("com.firebase.functions "))
        }
        functions.response = FakeFunctions.error(401, "UNAUTHENTICATED")
        val s = sender()
        s.send("x")
        assertEquals("com.firebase.functions 16, http 401", s.failureDetail?.codeLine)
    }

    @Test
    fun theServersResourceExhaustedIsARateLimitForAMinute() {
        functions.response = FakeFunctions.error(429, "RESOURCE_EXHAUSTED")
        val s = sender()
        assertEquals(FeedbackError.RateLimited(clock.millis + 60_000), s.send("report"))
    }

    @Test
    fun theSixthSendInsideAnHourIsRejectedClientSide() {
        val s = sender()
        repeat(5) {
            assertNull("send ${it + 1}", s.send("idea $it"))
            clock.advance(5 * 60)
        }
        val error = s.send("idea 6")
        assertTrue(error is FeedbackError.RateLimited)
        assertEquals("no call for a client-side refusal", 5, functions.calls.size)
        assertEquals(5, appCheck.fetches)
        assertEquals("idea 6", s.draft)
        assertNull("no code line for the client rate limit", s.failureDetail)
    }

    @Test
    fun afterAnHourIdleTheKeyIsNewAndSendsGoAgain() {
        val s = sender()
        repeat(5) {
            s.send("idea $it")
            clock.advance(60)
        }
        val firstKey = wireOf(functions.calls.last())["rateLimitKey"]
        assertTrue(s.send("too soon") is FeedbackError.RateLimited)
        clock.advance(3601)
        assertNull(s.send("later"))
        val secondKey = wireOf(functions.calls.last())["rateLimitKey"]
        assertNotNull(firstKey)
        assertNotEquals(firstKey, secondKey)
    }

    @Test
    fun sendsInsideTheHourShareTheKey() {
        val s = sender()
        s.send("a")
        clock.advance(10 * 60)
        s.send("b")
        assertEquals(wireOf(functions.calls[0])["rateLimitKey"], wireOf(functions.calls[1])["rateLimitKey"])
    }

    @Test
    fun theIosDefaultLimitIsThirtySecondsAndEightADay() {
        val s = sender(rateLimit = FeedbackRateLimit())
        assertNull(s.send("a"))
        clock.advance(10)
        assertEquals(FeedbackError.RateLimited(clock.millis + 20_000), s.send("b"))
        repeat(7) {
            clock.advance(31)
            assertNull(s.send("c$it"))
        }
        clock.advance(31)
        assertTrue(s.send("ninth") is FeedbackError.RateLimited)
    }

    @Test
    fun anEmptyMessageIsNotSent() {
        val s = sender()
        assertEquals(FeedbackError.EmptyMessage, s.send("   \n "))
        assertTrue(functions.calls.isEmpty())
        assertEquals(0, appCheck.fetches)
    }

    @Test
    fun emailsAndSecretsAreScrubbedAndTheMessageIsNeverLogged() {
        val s = sender()
        val typed = "Crash on round 9, write me at player.one@example.com token=abcd1234secret"
        s.send(typed)
        val message = wireOf(functions.calls.single())["message"] as String
        assertFalse(message.contains("player.one@example.com"))
        assertTrue(message.contains("<redacted-email>"))
        assertTrue(message.contains("token=<redacted-secret>"))
        assertTrue(message.startsWith("Crash on round 9"))
        assertTrue(log.lines.none { it.contains("Crash on round") || it.contains("example.com") })
    }

    @Test
    fun issueBoundFieldsNeverCarryTheRateLimitKeyOrAnInstallId() {
        val s = sender()
        s.send("hi")
        val wire = wireOf(functions.calls.single())
        val key = wire["rateLimitKey"] as String
        val issue = wire.filterKeys { it != "rateLimitKey" }
        assertFalse(CallableJson.encode(issue).contains(key))
        assertEquals(
            setOf("message", "logs", "appID", "version", "build", "systemVersion", "deviceModel", "channel"),
            issue.keys,
        )
        val payload = FeedbackPayload(FeedbackReport("hi", emptyList(), dummyDevice), "k-123")
        assertFalse(payload.issueFields.containsKey("rateLimitKey"))
        assertFalse(payload.issueFields.values.any { it.toString().contains("k-123") })
        // Nothing stored besides the draft, the rotating key and send times: no install id.
        assertEquals(
            setOf("test.feedback.rateLimitKey", "test.feedback.rateLimitUsedAt", "test.feedback.submissions"),
            keyValues.map.keys,
        )
    }

    @Test
    fun theHostsLogLinesAreSentAsGiven() {
        val line = FeedbackLogLine(clock.millis, "info", "context", "host context line", "Host")
        val s = sender(lines = { listOf(line) })
        s.send("hi")
        val logs = wireOf(functions.calls.single())["logs"] as List<*>
        assertEquals(1, logs.size)
        assertEquals("host context line", (logs[0] as Map<*, *>)["message"])
        assertEquals("testflight", wireOf(functions.calls.single())["channel"])
    }

    @Test
    fun onFailureHearsRealFailuresWithTheirDetail() {
        functions.networkFailure = IOException()
        val s = sender()
        var heard: Pair<FeedbackError, FeedbackFailureDetail?>? = null
        s.onFailure = { e, d -> heard = e to d }
        s.send("x")
        assertEquals(FeedbackError.Unavailable, heard?.first)
        assertNotNull(heard?.second)
    }

    @Test
    fun theSimulatedAppCheckFailureIsA403BeforeAnyFetch() {
        val failing = CallableFeedbackTransport("https://x", appCheck, functions, simulateAppCheckFailure = true)
        val s = FeedbackSender(log, failing, store, dummyDevice, hourly, now = { clock.millis }, logLines = { emptyList() })
        assertEquals(FeedbackError.AppCheck, s.send("x"))
        assertEquals(0, appCheck.fetches)
        assertEquals("com.firebase.appCheck 0, http 403, appcheck unknown", s.failureDetail?.codeLine)
    }

    @Test
    fun notConfiguredFailsWithoutAFetch() {
        val t = CallableFeedbackTransport("https://x", appCheck, functions, isConfigured = { false })
        val s = FeedbackSender(log, t, store, dummyDevice, hourly, now = { clock.millis }, logLines = { emptyList() })
        assertEquals(FeedbackError.NotConfigured, s.send("x"))
        assertEquals(0, appCheck.fetches)
    }

    @Test
    fun formRules() {
        val c = FeedbackSentConfirmation.standard
        assertEquals(1.75, c.durationSeconds, 0.0)
        assertFalse(FeedbackSender.sendIsEnabled(FeedbackFormStatus.Sending, c))
        assertFalse(FeedbackSender.sendIsEnabled(FeedbackFormStatus.Sent, c))
        assertTrue(FeedbackSender.sendIsEnabled(FeedbackFormStatus.Failed(FeedbackError.Unavailable), c))
        assertTrue(FeedbackSender.showsSentConfirmation(FeedbackFormStatus.Sent, c))
        assertTrue(FeedbackSender.showsErrorCode(FeedbackFormStatus.Failed(FeedbackError.Invalid)))
        assertFalse(FeedbackSender.showsErrorCode(FeedbackFormStatus.Sent))
    }

    @Test
    fun theConfirmationWaitsThenClosesTheSheet() = runBlocking {
        val events = mutableListOf<String>()
        FeedbackSentDismissal.perform(
            message = "Thanks! Feedback sent.",
            durationSeconds = FeedbackSentConfirmation.DEFAULT_DURATION_SECONDS,
            sleep = { events += "sleep $it" },
            announce = { events += "announce $it" },
            onSent = { events += "sent" },
            dismiss = { events += "dismiss" },
        )
        assertEquals(listOf("announce Thanks! Feedback sent.", "sleep 1.75", "sent", "dismiss"), events)
    }

    @Test
    fun theDraftSurvivesANewSender() {
        sender().apply { updateDraft("half typed") }
        assertEquals("half typed", sender().draft)
    }

    @Test
    fun jsonRoundTrips() {
        val value = mapOf("a" to "x\"y\n\u0001é", "b" to listOf(1L, true, null), "c" to mapOf<String, Any?>())
        assertEquals(value, CallableJson.parse(CallableJson.encode(value)))
    }
}
