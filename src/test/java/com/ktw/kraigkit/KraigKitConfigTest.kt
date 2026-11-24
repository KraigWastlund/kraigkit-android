package com.ktw.kraigkit

import com.ktw.kraigkit.appcheck.AppCheckConfig
import com.ktw.kraigkit.appcheck.AppCheckProvider
import com.ktw.kraigkit.crashlytics.CrashlyticsConfig
import com.ktw.kraigkit.feedback.FeedbackConfig
import com.ktw.kraigkit.feedback.FeedbackRateLimit
import com.ktw.kraigkit.feedback.FeedbackRateWindow
import com.ktw.kraigkit.firebase.FirebaseConfig
import com.ktw.kraigkit.logging.LoggingConfig
import com.ktw.kraigkit.moreapps.MoreAppsConfig
import com.ktw.kraigkit.moreapps.MoreApp
import com.ktw.kraigkit.rating.RatingPolicy
import com.ktw.kraigkit.share.ShareLinkConfig
import com.ktw.kraigkit.share.StoreFallback
import com.ktw.kraigkit.store.StoreConfig
import com.ktw.kraigkit.whatsnew.WhatsNewConfig
import com.ktw.kraigkit.whatsnew.WhatsNewItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KraigKitConfigTest {

    private val host = HostApp(
        applicationId = "com.example.dummy",
        displayName = "Dummy App",
        versionName = "2.3.4",
        versionCode = 42,
        isDebugBuild = true,
    )

    @Test
    fun libraryVersionIsSemantic() {
        assertTrue(KraigKit.VERSION.matches(Regex("""\d+\.\d+\.\d+""")))
    }

    @Test
    fun minimalConfigHasEveryFeatureOffAndNoProductIds() {
        val config = KraigKitConfig(host = host)

        assertEquals(host, config.host)
        assertTrue(config.store.nonConsumableProductIds.isEmpty())
        assertTrue(config.store.consumableProductIds.isEmpty())
        assertTrue(config.store.allProductIds.isEmpty())
        assertNull(config.firebase)
        assertNull(config.feedback)
        assertNull(config.share)
        assertNull(config.rating)
        assertNull(config.moreApps)
        assertTrue(config.whatsNew.notesByVersion.isEmpty())
        assertFalse(config.whatsNew.showsOnFirstInstall)
        assertTrue(config.logging.categories.isEmpty())
    }

    @Test
    fun everyAreaTakesCallerSuppliedValues() {
        val config = KraigKitConfig(
            host = host,
            logging = LoggingConfig(subsystem = "com.example.dummy", categories = setOf("alpha", "beta")),
            crashlytics = CrashlyticsConfig(collectionEnabledByDefault = false),
            firebase = FirebaseConfig(projectId = "dummy-project", region = "europe-west1"),
            appCheck = AppCheckConfig(provider = AppCheckProvider.PLAY_INTEGRITY),
            feedback = FeedbackConfig(
                callableFunctionName = "dummyFeedback",
                rateLimit = FeedbackRateLimit(minimumIntervalSeconds = 1, windows = listOf(FeedbackRateWindow(2, 60))),
            ),
            store = StoreConfig(
                nonConsumableProductIds = setOf("dummy.skin.one"),
                consumableProductIds = setOf("dummy.tip.small"),
            ),
            share = ShareLinkConfig(universalLinkHost = "example.com", storeFallback = StoreFallback.playStore("dummy.app")),
            rating = RatingPolicy(
                significantEventThreshold = 2,
                minimumLaunches = 1,
                cooldownSeconds = 5 * RatingPolicy.secondsPerDay,
                oncePerVersion = false,
                suppressOnFirstLaunch = false,
                settleDelaySeconds = 3.0,
                quietPeriodSeconds = 4.0,
            ),
            whatsNew = WhatsNewConfig(notesByVersion = mapOf("2.3" to listOf(WhatsNewItem(id = "dummy", title = "Dummy note")))),
            moreApps = MoreAppsConfig(
                catalog = listOf(
                    MoreApp(name = "Dummy App", slug = "dummy", applicationId = "com.example.dummy"),
                    MoreApp(name = "Other App", slug = "other", applicationId = "com.example.other"),
                ),
                campaignToken = "dummy-moreapps",
            ),
        )

        assertEquals(setOf("dummy.skin.one", "dummy.tip.small"), config.store.allProductIds)
        assertEquals("dummyFeedback", config.feedback?.callableFunctionName)
        assertEquals("dummy-project", config.firebase?.projectId)
        assertFalse(config.crashlytics.collectionEnabledByDefault)
        assertEquals(AppCheckProvider.PLAY_INTEGRITY, config.appCheck.provider)
        assertEquals(5 * RatingPolicy.secondsPerDay, config.rating?.cooldownSeconds ?: 0.0, 0.0)
        assertEquals(listOf("Dummy note"), config.whatsNew.notesFor("2.3.4").map { it.title })
        assertEquals("dummy-moreapps", config.moreApps?.campaignToken)
        // The host app hides itself from its own More Apps list.
        assertEquals(
            listOf("com.example.other"),
            config.moreApps?.visibleEntries(host.applicationId)?.map { it.applicationId },
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun productIdCannotBeBothConsumableAndNonConsumable() {
        StoreConfig(nonConsumableProductIds = setOf("x"), consumableProductIds = setOf("x"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun hostApplicationIdIsRequired() {
        HostApp(applicationId = "", displayName = "X", versionName = "1.0", versionCode = 1, isDebugBuild = false)
    }

    @Test
    fun appCheckDefaultsToPlayIntegrityInReleaseAndDebugProviderInDebug() {
        assertEquals(AppCheckProvider.PLAY_INTEGRITY, AppCheckConfig.forBuild(isDebugBuild = false).provider)
        assertEquals(AppCheckProvider.DEBUG, AppCheckConfig.forBuild(isDebugBuild = true).provider)
    }
}
