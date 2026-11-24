package com.ktw.kraigkit.feedback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ktw.kraigkit.logging.KraigLogger
import kotlinx.coroutines.CancellationException

/**
 * iOS `FeedbackSender`: builds a report from the typed draft and the host's log lines, then sends
 * it. A failed send keeps the draft. The typed message is never logged; the log lines it writes
 * carry only the outcome word, the channel and the safe [FeedbackFailureDetail.codeLine].
 *
 * [logLines] is the host's: its context line, plus recent redacted lines only while its crash
 * reports / diagnostics toggle is on (the kit has no opinion on which).
 */
class FeedbackSender(
    private val log: KraigLogger,
    private val transport: FeedbackTransport,
    private val store: FeedbackStateStoring,
    private val device: FeedbackDeviceInfo,
    private val rateLimit: FeedbackRateLimit = FeedbackRateLimit(),
    private val now: () -> Long = System::currentTimeMillis,
    private val logLines: () -> List<FeedbackLogLine> = { FeedbackMessage.lines(log.recentEntries()) },
) {
    var draft: String by mutableStateOf(store.draft)
        private set

    var status: FeedbackFormStatus by mutableStateOf(FeedbackFormStatus.Idle)
        private set

    /** Domains and codes from the last transport failure; `null` after a success, an empty message, or the client rate limit. */
    var failureDetail: FeedbackFailureDetail? by mutableStateOf(null)
        private set

    /** Called when a send fails; `detail` is set for a transport failure. */
    var onFailure: ((FeedbackError, FeedbackFailureDetail?) -> Unit)? = null

    fun updateDraft(text: String) {
        draft = text
        store.draft = text
    }

    /** Sends the current draft. On failure the draft is still here and [status] explains why. */
    suspend fun submit(): FeedbackError? {
        if (status == FeedbackFormStatus.Sending) return null
        failureDetail = null
        status = FeedbackFormStatus.Sending
        val message = FeedbackMessage.prepare(draft) ?: return recordFailure(FeedbackError.EmptyMessage, null)
        nextAllowedMillis()?.let { return recordFailure(FeedbackError.RateLimited(it), null) }
        val lines = logLines().takeLast(FeedbackMessage.MAXIMUM_LOG_LINES)
        val payload = FeedbackPayload(FeedbackReport(message, lines, device), store.rateLimitKey)
        try {
            transport.submit(payload)
        } catch (failure: FeedbackCallFailure) {
            return recordFailure(failure.error, failure.detail)
        } catch (cancelled: CancellationException) {
            status = FeedbackFormStatus.Idle
            throw cancelled
        } catch (other: Exception) {
            val detail = FeedbackFailureDetail.of(other)
            return recordFailure(FeedbackFailureDetail.classify(detail, nowMillis = now()), detail)
        }
        recordSubmission()
        draft = ""
        store.draft = ""
        status = FeedbackFormStatus.Sent
        log.info(LOG_CATEGORY, "feedback submit sent channel ${device.channel.wire}")
        return null
    }

    private fun nextAllowedMillis(): Long? = rateLimit.nextAllowedMillis(now(), store.submissionTimes)

    private fun recordSubmission() {
        val moment = now()
        store.submissionTimes = store.submissionTimes.filter { moment - it <= rateLimit.retentionSeconds * 1000 } + moment
    }

    private fun recordFailure(error: FeedbackError, detail: FeedbackFailureDetail?): FeedbackError {
        failureDetail = detail
        status = FeedbackFormStatus.Failed(error)
        val code = detail?.codeLine
        log.info(LOG_CATEGORY, if (code.isNullOrEmpty()) "feedback submit failed ${error.word}" else "feedback submit failed ${error.word} $code")
        onFailure?.invoke(error, detail)
        return error
    }

    companion object {
        const val LOG_CATEGORY = "feedback"

        /** iOS `FeedbackFormView.sendIsEnabled`. */
        fun sendIsEnabled(status: FeedbackFormStatus, confirmation: FeedbackSentConfirmation?): Boolean = when (status) {
            FeedbackFormStatus.Sending -> false
            FeedbackFormStatus.Sent -> confirmation == null
            else -> true
        }

        fun showsSentConfirmation(status: FeedbackFormStatus, confirmation: FeedbackSentConfirmation?): Boolean =
            status == FeedbackFormStatus.Sent && confirmation != null

        fun showsErrorCode(status: FeedbackFormStatus): Boolean = status is FeedbackFormStatus.Failed
    }
}
