package com.ktw.kraigkit.rating

/** iOS `ReviewRequesting`: whatever actually asks the platform for a review. */
fun interface ReviewRequesting {
    fun requestReview()
}

/** iOS `ClosureReviewRequester`. */
class ClosureReviewRequester(private val action: () -> Unit) : ReviewRequesting {
    override fun requestReview() = action()
}

/** An opaque Play `ReviewInfo` (or a fake's stand-in), good for one launch of the flow. */
class ReviewFlowTicket(val handle: Any)

/**
 * The two Play In-App Review calls, so [PlayReviewRequester] runs in JVM tests on
 * [FakeReviewGateway]. [PlayReviewGateway] is the only file that imports Play's review library.
 */
interface ReviewGateway {
    /** Play `requestReviewFlow`: a ticket, or the failure (e.g. Play Store missing). */
    fun requestReviewFlow(onResult: (Result<ReviewFlowTicket>) -> Unit)

    /** Play `launchReviewFlow`: completes whether or not Play showed anything. */
    fun launchReviewFlow(ticket: ReviewFlowTicket, onComplete: (Result<Unit>) -> Unit)
}

/**
 * iOS `SystemReviewRequester`, on Play In-App Review: requests a flow and launches it. Play applies
 * its own quota and may show nothing; the result never says whether a sheet appeared or what the
 * player did, so nothing here retries or counts. Failures are logged, never thrown.
 */
class PlayReviewRequester(
    private val gateway: ReviewGateway,
    private val log: (String) -> Unit = {},
) : ReviewRequesting {
    override fun requestReview() {
        gateway.requestReviewFlow { result ->
            result.fold(
                onSuccess = { ticket ->
                    gateway.launchReviewFlow(ticket) { done ->
                        log(if (done.isSuccess) "rating: review flow finished" else "rating: review flow failed to launch (${done.exceptionOrNull()?.javaClass?.simpleName})")
                    }
                },
                onFailure = { log("rating: review flow unavailable (${it.javaClass.simpleName})") },
            )
        }
    }
}

/**
 * Play In-App Review in memory (tests and hosts' tests): no Play. [requestFails] makes
 * `requestReviewFlow` fail; [launchFails] makes the launch fail. Counts every call.
 */
class FakeReviewGateway : ReviewGateway {
    var requestFails: Boolean = false
    var launchFails: Boolean = false

    var flowsRequested: Int = 0
        private set
    var flowsLaunched: Int = 0
        private set

    override fun requestReviewFlow(onResult: (Result<ReviewFlowTicket>) -> Unit) {
        flowsRequested += 1
        onResult(if (requestFails) Result.failure(IllegalStateException("no review flow")) else Result.success(ReviewFlowTicket(flowsRequested)))
    }

    override fun launchReviewFlow(ticket: ReviewFlowTicket, onComplete: (Result<Unit>) -> Unit) {
        flowsLaunched += 1
        onComplete(if (launchFails) Result.failure(IllegalStateException("launch failed")) else Result.success(Unit))
    }
}
