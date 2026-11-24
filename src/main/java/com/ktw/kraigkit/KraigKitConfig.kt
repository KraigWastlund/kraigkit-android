package com.ktw.kraigkit

import com.ktw.kraigkit.appcheck.AppCheckConfig
import com.ktw.kraigkit.crashlytics.CrashlyticsConfig
import com.ktw.kraigkit.feedback.FeedbackConfig
import com.ktw.kraigkit.firebase.FirebaseConfig
import com.ktw.kraigkit.logging.LoggingConfig
import com.ktw.kraigkit.moreapps.MoreAppsConfig
import com.ktw.kraigkit.rating.RatingPolicy
import com.ktw.kraigkit.share.ShareLinkConfig
import com.ktw.kraigkit.store.StoreConfig
import com.ktw.kraigkit.whatsnew.WhatsNewConfig

/**
 * Everything a host app tells KraigKit. Only [host] is required; every other area defaults to
 * "empty" or "off" (`null`), never to some particular app's values.
 */
data class KraigKitConfig(
    val host: HostApp,
    val logging: LoggingConfig = LoggingConfig(subsystem = host.applicationId),
    val crashlytics: CrashlyticsConfig = CrashlyticsConfig(),
    /** `null` = the host's own `google-services.json` resources are used as-is. */
    val firebase: FirebaseConfig? = null,
    val appCheck: AppCheckConfig = AppCheckConfig.forBuild(host.isDebugBuild),
    /** `null` = no feedback form. */
    val feedback: FeedbackConfig? = null,
    val store: StoreConfig = StoreConfig(),
    /** `null` = no share links. */
    val share: ShareLinkConfig? = null,
    /** `null` = never ask for a review. Every threshold is the host's (no defaults). */
    val rating: RatingPolicy? = null,
    val whatsNew: WhatsNewConfig = WhatsNewConfig(),
    /** `null` = no More Apps row. */
    val moreApps: MoreAppsConfig? = null,
)
