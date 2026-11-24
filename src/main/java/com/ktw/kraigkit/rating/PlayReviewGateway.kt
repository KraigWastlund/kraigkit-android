package com.ktw.kraigkit.rating

import android.app.Activity
import com.google.android.play.core.review.ReviewInfo
import com.google.android.play.core.review.ReviewManager
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * [A28] The production [ReviewGateway]: Play In-App Review (`com.google.android.play:review`). The
 * sheet is drawn over [activity]; build one per ask from the resumed activity. Play shows nothing
 * for a build not installed from Play (use internal app sharing or a testing track), or once its
 * own quota is used; both look like success here.
 */
class PlayReviewGateway(private val activity: Activity) : ReviewGateway {
    private val manager: ReviewManager = ReviewManagerFactory.create(activity.applicationContext)

    override fun requestReviewFlow(onResult: (Result<ReviewFlowTicket>) -> Unit) {
        manager.requestReviewFlow().addOnCompleteListener { task ->
            if (task.isSuccessful) {
                onResult(Result.success(ReviewFlowTicket(task.result)))
            } else {
                onResult(Result.failure(task.exception ?: IllegalStateException("requestReviewFlow failed")))
            }
        }
    }

    override fun launchReviewFlow(ticket: ReviewFlowTicket, onComplete: (Result<Unit>) -> Unit) {
        val info = ticket.handle as? ReviewInfo
        if (info == null || activity.isFinishing || activity.isDestroyed) {
            onComplete(Result.failure(IllegalStateException("no review info or activity")))
            return
        }
        manager.launchReviewFlow(activity, info).addOnCompleteListener { task ->
            onComplete(if (task.isSuccessful) Result.success(Unit) else Result.failure(task.exception ?: IllegalStateException("launchReviewFlow failed")))
        }
    }
}
