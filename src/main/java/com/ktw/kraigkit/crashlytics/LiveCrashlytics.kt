package com.ktw.kraigkit.crashlytics

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * iOS `LiveCrashlyticsClient`: the real Firebase Crashlytics. The only file in the codebase that
 * touches `FirebaseCrashlytics`; its one id call clears the id (a blank id is Firebase's "none").
 * Firebase is initialized by its own content provider before `Application.onCreate`.
 */
class LiveCrashlytics private constructor(private val crashlytics: FirebaseCrashlytics) : CrashlyticsRecording {
    override fun log(message: String) = crashlytics.log(message)

    override fun recordException(error: Throwable) = crashlytics.recordException(error)

    override fun setCustomKey(key: String, value: CrashlyticsValue) = when (value) {
        is CrashlyticsValue.Text -> crashlytics.setCustomKey(key, value.value)
        is CrashlyticsValue.Int -> crashlytics.setCustomKey(key, value.value)
        is CrashlyticsValue.Double -> crashlytics.setCustomKey(key, value.value)
        is CrashlyticsValue.Bool -> crashlytics.setCustomKey(key, value.value)
    }

    override fun setCollectionEnabled(enabled: Boolean) = crashlytics.setCrashlyticsCollectionEnabled(enabled)

    override fun deleteUnsentReports() = crashlytics.deleteUnsentReports()

    override fun clearUserId() = crashlytics.setUserId(CLEARED_USER_ID)

    companion object {
        /** Firebase: "To clear a user ID after setting it, set the value to a blank string." */
        const val CLEARED_USER_ID = ""

        /** The live client, or [NoCrashlytics] when the host has no Firebase app configured. */
        fun orNone(context: Context): CrashlyticsRecording =
            if (FirebaseApp.getApps(context).isEmpty()) NoCrashlytics
            else runCatching { LiveCrashlytics(FirebaseCrashlytics.getInstance()) }.getOrDefault(NoCrashlytics)
    }
}
