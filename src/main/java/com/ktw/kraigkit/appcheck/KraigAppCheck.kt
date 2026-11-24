package com.ktw.kraigkit.appcheck

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * iOS KraigFirebase `KraigAppCheck` on Android: installs Firebase App Check's provider once, with
 * token auto-refresh off (only limited-use tokens are used, one per sensitive call).
 *
 * Release: Play Integrity. Debug: the App Check debug provider, which the host passes in
 * ([debugFactory]) because it is a debug-only dependency; it never ships in a release build. The
 * debug provider prints its own token to logcat for the developer to register in the Firebase
 * console; the kit never reads, logs or stores a token.
 */
object KraigAppCheck {
    /** The provider installed this process (`null` until [install] succeeds). */
    @Volatile
    var installed: AppCheckProvider? = null
        private set

    /** True when the host's Firebase app exists (google-services resources were merged). */
    fun isFirebaseConfigured(context: Context): Boolean = FirebaseApp.getApps(context).isNotEmpty()

    /**
     * Installs the provider for [config]. A debug config without a [debugFactory] falls back to
     * nothing installed (the token fetch then fails and the send reports App Check), never to Play
     * Integrity in a debug build. Returns the provider installed, or `null`.
     */
    fun install(context: Context, config: AppCheckConfig, debugFactory: (() -> AppCheckProviderFactory)?): AppCheckProvider? {
        installed?.let { return it }
        if (!isFirebaseConfigured(context)) return null
        val factory = when (config.provider) {
            AppCheckProvider.PLAY_INTEGRITY -> PlayIntegrityAppCheckProviderFactory.getInstance()
            AppCheckProvider.DEBUG -> debugFactory?.invoke() ?: return null
        }
        val appCheck = FirebaseAppCheck.getInstance()
        appCheck.installAppCheckProviderFactory(factory, config.autoRefresh)
        appCheck.setTokenAutoRefreshEnabled(config.autoRefresh)
        installed = config.provider
        return config.provider
    }

    /** The real fresh limited-use token (each call is a new attestation / exchange). */
    val limitedUseTokens: LimitedUseTokenProvider = LimitedUseTokenProvider {
        FirebaseAppCheck.getInstance().limitedUseAppCheckToken.await().token
    }
}

/** `Task.await` without another dependency. */
internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        val error = task.exception
        when {
            error != null -> continuation.resumeWithException(error)
            task.isCanceled -> continuation.cancel()
            else -> continuation.resume(task.result)
        }
    }
}
