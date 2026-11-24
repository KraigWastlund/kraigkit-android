package com.ktw.kraigkit.feedback

/**
 * iOS `FeedbackFailureDetail` (#54): domains and codes from a failed send. Safe to log and to show
 * on screen; the message, the App Check token and error text are never kept.
 */
data class FeedbackFailureDetail(
    val error: Link,
    val underlying: List<Link> = emptyList(),
    val httpStatus: Int? = null,
    val appCheckCode: Int? = null,
) {
    data class Link(val domain: String, val code: Int)

    /** Domains and numbers only, e.g. `com.firebase.functions 16, http 401, appcheck unknown`. */
    val codeLine: String
        get() {
            val parts = mutableListOf("${error.domain} ${error.code}")
            underlying.forEach { parts += "under ${it.domain} ${it.code}" }
            httpStatus?.let { parts += "http $it" }
            appCheckCode?.let { parts += "appcheck ${appCheckName(it)}" }
            return parts.joinToString(", ")
        }

    companion object {
        const val APP_CHECK_DOMAIN = "com.firebase.appCheck"
        const val FUNCTIONS_DOMAIN = "com.firebase.functions"
        const val MAXIMUM_UNDERLYING_DEPTH = 4

        /** iOS `appCheckName`. Android App Check errors carry no code, so they read "unknown" (0). */
        fun appCheckName(code: Int): String = when (code) {
            1 -> "server-unreachable"
            2 -> "invalid-configuration"
            3 -> "keychain"
            4 -> "unsupported"
            else -> "unknown"
        }

        /** A thrown error (network, I/O): its class and cause chain, never its message. */
        fun of(error: Throwable): FeedbackFailureDetail {
            val chain = chain(error)
            return FeedbackFailureDetail(
                error = Link(chain[0].javaClass.name, 0),
                underlying = chain.drop(1).map { Link(it.javaClass.name, 0) },
                httpStatus = chain.firstNotNullOfOrNull { httpStatusIn(it.message) },
            )
        }

        /**
         * The App Check token could not be had (the send ends before any call, as on iOS since
         * KraigKit 0.2.5). Android's App Check errors only carry text; the 3-digit HTTP status in
         * it ("code: 403") is kept and the rest dropped.
         */
        fun appCheckTokenFailure(error: Throwable): FeedbackFailureDetail {
            val chain = chain(error)
            return FeedbackFailureDetail(
                error = Link(APP_CHECK_DOMAIN, 0),
                underlying = chain.take(MAXIMUM_UNDERLYING_DEPTH).map { Link(it.javaClass.name, 0) },
                httpStatus = chain.firstNotNullOfOrNull { httpStatusIn(it.message) },
                appCheckCode = 0,
            )
        }

        /** A callable error response: its canonical status and the HTTP status. */
        fun callable(status: FunctionsErrorCode, httpStatus: Int?): FeedbackFailureDetail =
            FeedbackFailureDetail(error = Link(FUNCTIONS_DOMAIN, status.code), httpStatus = httpStatus?.takeIf { it in 100..599 })

        /**
         * iOS `classify`: App Check anywhere → app check; `unauthenticated` (no sign-in on this
         * callable, so it is App Check refusing) or `failed-precondition` naming App Check → app
         * check; `invalid-argument` → invalid; `resource-exhausted` → rate limited for 60 s;
         * unreachable-style codes and non-Functions errors → unavailable; the rest → rejected.
         */
        fun classify(detail: FeedbackFailureDetail, mentionsAppCheck: Boolean = false, nowMillis: Long): FeedbackError {
            if (detail.appCheckCode != null || detail.error.domain == APP_CHECK_DOMAIN) return FeedbackError.AppCheck
            if (detail.error.domain != FUNCTIONS_DOMAIN) return FeedbackError.Unavailable
            return when (FunctionsErrorCode.fromCode(detail.error.code)) {
                FunctionsErrorCode.UNAUTHENTICATED -> FeedbackError.AppCheck
                FunctionsErrorCode.FAILED_PRECONDITION -> if (mentionsAppCheck) FeedbackError.AppCheck else FeedbackError.Rejected
                FunctionsErrorCode.INVALID_ARGUMENT -> FeedbackError.Invalid
                FunctionsErrorCode.RESOURCE_EXHAUSTED -> FeedbackError.RateLimited(nowMillis + 60_000)
                FunctionsErrorCode.NOT_FOUND, FunctionsErrorCode.UNAVAILABLE, FunctionsErrorCode.DEADLINE_EXCEEDED,
                FunctionsErrorCode.UNKNOWN, FunctionsErrorCode.CANCELLED, FunctionsErrorCode.DATA_LOSS,
                FunctionsErrorCode.UNIMPLEMENTED, FunctionsErrorCode.ABORTED, FunctionsErrorCode.INTERNAL,
                FunctionsErrorCode.OK, null -> FeedbackError.Unavailable
                FunctionsErrorCode.PERMISSION_DENIED, FunctionsErrorCode.ALREADY_EXISTS,
                FunctionsErrorCode.OUT_OF_RANGE -> FeedbackError.Rejected
            }
        }

        /** True when [text] names App Check. The text itself is not kept. */
        fun mentionsAppCheck(text: String?): Boolean {
            val lowered = text?.lowercase() ?: return false
            return lowered.contains("app-check") || lowered.contains("app check") || lowered.contains("appcheck")
        }

        private fun chain(error: Throwable): List<Throwable> {
            val chain = mutableListOf(error)
            while (chain.size <= MAXIMUM_UNDERLYING_DEPTH) {
                val next = chain.last().cause ?: break
                if (next in chain) break
                chain += next
            }
            return chain
        }

        private val statusPattern = Regex("""(?:HTTP status code|code|status)[:=]?\s*(\d{3})\b""", RegexOption.IGNORE_CASE)

        /** A 3-digit HTTP status in an error's text ("code: 403", "HTTP status code: 403"). */
        internal fun httpStatusIn(text: String?): Int? =
            text?.let { statusPattern.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it in 100..599 }
    }
}

/** The callable protocol's canonical error codes (gRPC numbering, as iOS `FunctionsErrorCode`). */
enum class FunctionsErrorCode(val code: Int) {
    OK(0), CANCELLED(1), UNKNOWN(2), INVALID_ARGUMENT(3), DEADLINE_EXCEEDED(4), NOT_FOUND(5),
    ALREADY_EXISTS(6), PERMISSION_DENIED(7), RESOURCE_EXHAUSTED(8), FAILED_PRECONDITION(9), ABORTED(10),
    OUT_OF_RANGE(11), UNIMPLEMENTED(12), INTERNAL(13), UNAVAILABLE(14), DATA_LOSS(15), UNAUTHENTICATED(16),
    ;

    companion object {
        fun fromCode(code: Int): FunctionsErrorCode? = entries.firstOrNull { it.code == code }

        /** The callable error body's `status` (e.g. `UNAUTHENTICATED`). */
        fun fromStatus(status: String?): FunctionsErrorCode? = entries.firstOrNull { it.name == status?.uppercase()?.replace('-', '_') }

        /** The Firebase SDKs' mapping when the body has no status. */
        fun fromHttpStatus(status: Int): FunctionsErrorCode = when (status) {
            200 -> OK
            400 -> INVALID_ARGUMENT
            401 -> UNAUTHENTICATED
            403 -> PERMISSION_DENIED
            404 -> NOT_FOUND
            409 -> ABORTED
            429 -> RESOURCE_EXHAUSTED
            499 -> CANCELLED
            500 -> INTERNAL
            501 -> UNIMPLEMENTED
            503 -> UNAVAILABLE
            504 -> DEADLINE_EXCEEDED
            else -> UNKNOWN
        }
    }
}

/** iOS `FeedbackCallFailure`: a classified transport failure with its safe detail. */
class FeedbackCallFailure(val error: FeedbackError, val detail: FeedbackFailureDetail?) :
    Exception("feedback call failed: ${error.word}${detail?.let { " (${it.codeLine})" } ?: ""}")
