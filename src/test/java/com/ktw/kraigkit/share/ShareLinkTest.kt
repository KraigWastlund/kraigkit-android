package com.ktw.kraigkit.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [A25] KraigShare's link builder (iOS `ShareLinkBuilder`, `ShareCampaign`, `ShareDestination`):
 * every value comes from the caller. These tests use a made-up host, path and package, never a host app's.
 */
class ShareLinkTest {
    private val config = ShareLinkConfig(
        universalLinkHost = "links.example.com",
        storeFallback = StoreFallback.playStore("org.example.game"),
    )
    private val builder = ShareLinkBuilder(config)

    @Test
    fun universalLinkIsTheHttpsApexWithThePathAndThePerDestinationCampaign() {
        assertEquals(
            "https://links.example.com/game/challenge?score=12&ct=share-whatsapp",
            builder.universalLink("/game/challenge?score=12", ShareDestination.whatsApp),
        )
        assertEquals(
            "https://links.example.com/game/challenge?score=99999&ct=share-instagram-stories",
            builder.sharedUrl("/game/challenge?score=99999", ShareDestination.instagramStories),
        )
    }

    @Test
    fun everyDestinationHasTheIosCampaignSlug() {
        val slugs = ShareDestination.entries.associateWith { it.campaignToken }
        assertEquals("share-messages", slugs[ShareDestination.messages])
        assertEquals("share-facebook-stories", slugs[ShareDestination.facebookStories])
        assertEquals("share-tiktok", slugs[ShareDestination.tiktok])
        assertEquals("share-x", slugs[ShareDestination.x])
        assertEquals("share-threads", slugs[ShareDestination.threads])
        assertEquals("share-mail", slugs[ShareDestination.mail])
        assertEquals("share-slack", slugs[ShareDestination.slack])
        assertEquals("share-photos", slugs[ShareDestination.photos])
        assertEquals("share-copy", slugs[ShareDestination.copy])
        assertEquals("share-other", slugs[ShareDestination.other])
        assertEquals(12, ShareDestination.entries.size)
    }

    @Test
    fun anExactCampaignIsTheSameForEveryDestination() {
        val campaign = ShareCampaign.Exact("invite_friend")
        for (destination in ShareDestination.entries) {
            assertEquals(
                "https://links.example.com/game/app?src=invite_friend&ct=invite_friend",
                builder.sharedUrl("/game/app?src=invite_friend", destination, campaign),
            )
        }
    }

    @Test
    fun campaignTokensAreSanitizedLikeIos() {
        assertEquals("a-b_c", ShareCampaign.sanitize("--a-b_c!!__"))
        assertNull(ShareCampaign.sanitize("  "))
        assertEquals(40, ShareCampaign.sanitize("x".repeat(60))!!.length)
        assertEquals("share-other", ShareCampaign.Exact("???").token(ShareDestination.other))
        assertEquals("promo-mail", ShareCampaign.PerDestination("promo").token(ShareDestination.mail))
    }

    @Test
    fun aPathsOwnCampaignItemsAreReplacedAndOthersKept() {
        assertEquals(
            "https://links.example.com/p?a=1&b=two%20words&ct=share-x",
            builder.universalLink("p?a=1&ct=old&pt=old&mt=8&b=two words", ShareDestination.x),
        )
    }

    @Test
    fun theProviderTokenRidesAlongWhenSet() {
        val withToken = ShareLinkBuilder(config.copy(providerToken = " 12345 "))
        assertEquals("https://links.example.com/p?pt=12345&ct=share-mail", withToken.universalLink("/p", ShareDestination.mail))
    }

    @Test
    fun withoutAUsableHostTheStoreFallbackIsShared() {
        for (bad in listOf("", "  ", "user@links.example.com", "bad host", ".example.com", "a..b")) {
            val b = ShareLinkBuilder(config.copy(universalLinkHost = bad))
            assertNull(bad, b.universalLink("/p", ShareDestination.x))
            assertEquals(
                bad,
                "https://play.google.com/store/apps/details?id=org.example.game&referrer=ct%3Dshare-x",
                b.sharedUrl("/p", ShareDestination.x),
            )
        }
        // A scheme, port or path around the host is stripped, as on iOS.
        assertEquals(
            "https://links.example.com/p?ct=share-x",
            ShareLinkBuilder(config.copy(universalLinkHost = "https://Links.Example.com:8443/x")).universalLink("/p", ShareDestination.x),
        )
    }

    @Test
    fun playFallbackKeepsCtAndPtInTheInstallReferrer() {
        val b = ShareLinkBuilder(config.copy(universalLinkHost = "", providerToken = "999"))
        assertEquals(
            "https://play.google.com/store/apps/details?id=org.example.game&referrer=pt%3D999%26ct%3Dinvite",
            b.storeFallback(ShareDestination.copy, ShareCampaign.Exact("invite")),
        )
        assertNull(StoreFallback.playStore("not a package").url(emptyList()))
    }

    @Test
    fun appStoreFallbackMatchesKraigShare() {
        val b = ShareLinkBuilder(ShareLinkConfig(universalLinkHost = "", storeFallback = StoreFallback.appStore("id123")))
        assertEquals("https://apps.apple.com/app/id123?ct=share-messages&mt=8", b.sharedUrl("/p", ShareDestination.messages))
        assertNull(StoreFallback.appStore("abc").url(emptyList()))
    }

    @Test
    fun noHostAndNoFallbackMeansNoLink() {
        val b = ShareLinkBuilder(ShareLinkConfig(universalLinkHost = ""))
        assertNull(b.sharedUrl("/p", ShareDestination.x))
        assertEquals("Hello", b.textFallback("  Hello ", "/p", ShareDestination.x))
    }

    @Test
    fun textFallbackIsCaptionDashLink() {
        assertEquals(
            "Hi there — https://links.example.com/p?ct=share-slack",
            builder.textFallback(" Hi there ", "/p", ShareDestination.slack),
        )
        assertEquals("https://links.example.com/p?ct=share-slack", builder.textFallback("", "/p", ShareDestination.slack))
    }
}
