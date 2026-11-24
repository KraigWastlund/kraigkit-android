package com.ktw.kraigkit.moreapps

import com.ktw.kraigkit.share.percentDecode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [A29] KraigMoreApps stand-in: catalog, hiding, campaign, opening and row text. Dummy apps only. */
class MoreAppsTest {
    private val host = "com.example.host"
    private val alpha = MoreApp(name = "Alpha", slug = "alpha", tagline = "Alpha tagline.", applicationId = "com.example.alpha")
    private val beta = MoreApp(name = "Beta", slug = "beta", tagline = "Beta tagline.", appStoreId = "123456", bundleIdentifier = "com.example.beta.ios")
    private val self = MoreApp(name = "Host", slug = "host", applicationId = host, appStoreId = "999")

    @Test
    fun hostWithTwoSuppliedEntriesListsBoth() {
        val config = MoreAppsConfig(catalog = listOf(alpha, beta), campaignToken = "test-campaign")
        assertEquals(listOf(alpha, beta), config.visibleEntries(host))
    }

    @Test
    fun anEntryEqualToTheHostIdIsFilteredOutEvenWhenPassedByMistake() {
        val config = MoreAppsConfig(catalog = listOf(alpha, self, beta), campaignToken = "test-campaign")
        assertEquals(listOf("alpha", "beta"), config.visibleEntries(host).map { it.slug })
        // iOS hides by bundle id: an entry whose iOS bundle id is the host id is hidden too.
        val iosTwin = MoreApp(name = "Twin", slug = "twin", appStoreId = "1", bundleIdentifier = host)
        assertEquals(listOf(alpha), MoreAppsCatalog.entries(listOf(alpha, iosTwin), hiding = host))
    }

    @Test
    fun extraExclusionsAndDuplicatesFollowIos() {
        val config = MoreAppsConfig(catalog = listOf(alpha, beta), campaignToken = "test-campaign", excludedApplicationIds = setOf("com.example.alpha"))
        assertEquals(listOf(beta), config.visibleEntries(host))
        // A later entry with the same id replaces the earlier one in its place (iOS `entries`).
        val alpha2 = alpha.copy(tagline = "Newer.")
        assertEquals(listOf(alpha2, beta), MoreAppsCatalog.entries(listOf(alpha, beta, alpha2), hiding = host))
    }

    @Test
    fun noDefaultCatalogInTheKit() {
        val config = MoreAppsConfig(catalog = emptyList(), campaignToken = "test-campaign")
        assertTrue(config.visibleEntries(host).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun campaignIsRequired() {
        MoreAppsConfig(catalog = listOf(alpha), campaignToken = " ")
    }

    @Test
    fun campaignTokenIsSlugMoreApps() {
        assertEquals("test-moreapps", MoreAppsCampaign.token(sourceSlug = "Test"))
        assertEquals("app-moreapps", MoreAppsCampaign.token(sourceSlug = "!!"))
        assertEquals("alpha-moreapps", MoreAppsCampaign.token(sourceApplicationId = "com.example.alpha", catalog = listOf(alpha)))
        assertEquals("unknown-moreapps", MoreAppsCampaign.token(sourceApplicationId = "com.example.unknown", catalog = listOf(alpha)))
        assertEquals("given-moreapps", MoreAppsCampaign.token(sourceApplicationId = "com.example.alpha", catalog = listOf(alpha), sourceSlug = "given"))
    }

    @Test
    fun installedPlayAppOpensTheApp() {
        val target = MoreAppsOpening.target(alpha, "test-campaign", isInstalled = { it == "com.example.alpha" })
        assertEquals(MoreAppsTarget.LaunchApp("com.example.alpha"), target)
        assertEquals(MoreAppsAction.open, MoreAppsOpening.action(alpha, isInstalled = { true }))
    }

    @Test
    fun notInstalledPlayAppOpensItsListingWithTheCampaign() {
        val target = MoreAppsOpening.target(alpha, "test-campaign", isInstalled = { false }) as MoreAppsTarget.StoreListing
        assertEquals(MoreAppsStore.play, target.store)
        assertTrue(target.url.startsWith("https://play.google.com/store/apps/details?id=com.example.alpha&referrer="))
        assertEquals("ct=test-campaign", percentDecode(target.url.substringAfter("referrer=")))
        assertEquals(MoreAppsAction.view, MoreAppsOpening.action(alpha, isInstalled = { false }))
    }

    @Test
    fun appStoreOnlyEntryOpensTheAppStoreWithTheCampaign() {
        val target = MoreAppsOpening.target(beta, "test-campaign", isInstalled = { true }) as MoreAppsTarget.StoreListing
        assertEquals(MoreAppsStore.appStore, target.store)
        assertEquals("https://apps.apple.com/app/id123456?ct=test-campaign&mt=8", target.url)
        assertTrue(target.url.contains("ct=test-campaign"))
        // Nothing on Play to launch, so the button says View.
        assertEquals(MoreAppsAction.view, MoreAppsOpening.action(beta, isInstalled = { true }))
    }

    @Test
    fun providerTokenRidesAlong() {
        val target = MoreAppsOpening.target(beta, "test-campaign", isInstalled = { false }, providerToken = "42") as MoreAppsTarget.StoreListing
        assertEquals("https://apps.apple.com/app/id123456?pt=42&ct=test-campaign&mt=8", target.url)
    }

    @Test
    fun appStoreFallbackIsOnByDefault() {
        val config = MoreAppsConfig(catalog = listOf(alpha, beta), campaignToken = "test-campaign")
        assertTrue(config.allowsAppStoreFallback)
        assertTrue(config.hasVisibleEntries(host))
    }

    @Test
    fun playOnlyHostListsOnlyEntriesWithAPlayId() {
        val config = MoreAppsConfig(catalog = listOf(alpha, beta, self), campaignToken = "test-campaign", allowsAppStoreFallback = false)
        assertEquals(listOf(alpha), config.visibleEntries(host))
        assertTrue(config.hasVisibleEntries(host))
        // A blank Play id is no Play id.
        val blank = alpha.copy(applicationId = " ", bundleIdentifier = "com.example.blank")
        val none = MoreAppsConfig(catalog = listOf(blank, beta, self), campaignToken = "test-campaign", allowsAppStoreFallback = false)
        assertEquals(emptyList<MoreApp>(), none.visibleEntries(host))
        assertFalse(none.hasVisibleEntries(host))
    }

    @Test
    fun playOnlyHostNeverGetsAnAppStoreTarget() {
        assertNull(MoreAppsOpening.target(beta, "test-campaign", isInstalled = { true }, allowsAppStoreFallback = false))
        assertEquals(MoreAppsAction.none, MoreAppsOpening.action(beta, isInstalled = { true }, allowsAppStoreFallback = false))
        val both = alpha.copy(appStoreId = "123456")
        val target = MoreAppsOpening.target(both, "test-campaign", isInstalled = { false }, allowsAppStoreFallback = false) as MoreAppsTarget.StoreListing
        assertEquals(MoreAppsStore.play, target.store)
    }

    @Test
    fun entryWithNoStoreIsAStubWithNoTarget() {
        val stub = MoreApp(name = "Stub", slug = "stub")
        assertNull(MoreAppsOpening.target(stub, "test-campaign", isInstalled = { true }))
        assertEquals(MoreAppsAction.none, MoreAppsOpening.action(stub, isInstalled = { true }))
    }

    @Test
    fun displayPrefersHostThenLiveThenBundled() {
        assertEquals("Host", MoreAppsDisplay.preferred(" Host ", live = "Live", bundled = "Bundled"))
        assertEquals("Live", MoreAppsDisplay.preferred(null, live = " Live ", bundled = "Bundled"))
        assertEquals("Bundled", MoreAppsDisplay.preferred("  ", live = "", bundled = "Bundled"))
    }

    @Test
    fun captionShowsGenreThenStarsOnlyWithARatingCount() {
        assertEquals("Games · ★ 4.5", MoreAppsDisplay.caption("Games", 4.46, 3))
        assertEquals("Games", MoreAppsDisplay.caption("Games", 4.46, 0))
        assertEquals("★ 5.0", MoreAppsDisplay.caption(" ", 5.0, 1))
        assertNull(MoreAppsDisplay.caption(null, null, null))
        val genre = { id: Int -> if (id == 6014) "Spiele" else null }
        assertEquals("Spiele", MoreAppsDisplay.genreCaption(6014, "Games", null, null, genre))
        assertEquals("Weather", MoreAppsDisplay.genreCaption(6001, "Weather", null, null, genre))
    }

    @Test
    fun monogramAndIconCorner() {
        assertEquals("A", MoreAppsIcons.monogram(" alpha"))
        assertEquals("?", MoreAppsIcons.monogram(""))
        assertEquals(60.0 * 0.2237, MoreAppsLayout.iconCornerRadius(MoreAppsLayout.iconSize), 1e-9)
    }

    @Test
    fun kitGenreIdsMatchIos() {
        assertEquals(10, MoreAppsCopy.genreIds.size)
        assertTrue(6014 in MoreAppsCopy.genreIds)
        assertFalse(6001 in MoreAppsCopy.genreIds)
    }
}
