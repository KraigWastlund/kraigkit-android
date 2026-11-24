package com.ktw.kraigkit.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [A25] per-target routing (iOS `ShareRouting`): the Android share sheet takes one intent plus
 * per-package replacements, so every known target gets its own `ct` and card.
 */
class ShareRoutingTest {
    private val builder = ShareLinkBuilder(ShareLinkConfig(universalLinkHost = "links.example.com"))
    private val payload = SharePayload(
        title = "Title",
        caption = "Caption!",
        path = "/game/challenge?score=7",
        altText = "Alt",
        hasWideCard = true,
        hasVerticalCard = true,
    )

    @Test
    fun theDefaultTargetIsOtherWithTheWideCardAndCaptionLink() {
        val plan = ShareRouting.plan(payload, builder)
        assertEquals(ShareDestination.other, plan.default.destination)
        assertEquals(ShareImageKind.wide, plan.default.image)
        assertEquals("Caption! — https://links.example.com/game/challenge?score=7&ct=share-other", plan.default.text)
        assertEquals("Title", plan.title)
    }

    @Test
    fun knownPackagesGetTheirOwnCampaign() {
        val plan = ShareRouting.plan(payload, builder)
        assertEquals("Caption! — https://links.example.com/game/challenge?score=7&ct=share-whatsapp", plan.byPackage.getValue("com.whatsapp").text)
        assertEquals(ShareDestination.x, plan.byPackage.getValue("com.twitter.android").destination)
        assertEquals(ShareDestination.mail, plan.byPackage.getValue("com.google.android.gm").destination)
        assertEquals(ShareDestination.messages, plan.byPackage.getValue("com.google.android.apps.messaging").destination)
        assertEquals(ShareImageKind.wide, plan.byPackage.getValue("com.Slack").image)
    }

    @Test
    fun storiesAndTikTokGetTheVerticalCardWhenThereIsOne() {
        val plan = ShareRouting.plan(payload, builder)
        for (pkg in listOf("com.instagram.android", "com.facebook.katana", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill")) {
            assertEquals(pkg, ShareImageKind.vertical, plan.byPackage.getValue(pkg).image)
        }
        val wideOnly = ShareRouting.plan(payload.copy(hasVerticalCard = false), builder)
        assertEquals(ShareImageKind.wide, wideOnly.byPackage.getValue("com.instagram.android").image)
        val noCards = ShareRouting.plan(payload.copy(hasWideCard = false, hasVerticalCard = false), builder)
        assertTrue(noCards.byPackage.values.all { it.image == ShareImageKind.none })
        assertEquals(ShareImageKind.none, noCards.default.image)
    }

    @Test
    fun anExactCampaignReachesEveryTarget() {
        val plan = ShareRouting.plan(payload.copy(path = "/game/app?src=s", campaign = ShareCampaign.Exact("s")), builder)
        assertTrue((plan.byPackage.values + plan.default).all { it.text.endsWith("/game/app?src=s&ct=s") })
    }

    @Test
    fun unknownPackagesAreOther() {
        assertEquals(ShareDestination.other, ShareTargets.known.destination("org.example.unknown"))
        assertEquals(ShareDestination.other, ShareTargets.known.destination(null))
        assertEquals(ShareDestination.whatsApp, ShareTargets.known.destination("com.whatsapp.w4b"))
    }

    @Test
    fun saveImageIsThePhotosDestination() {
        val plan = ShareRouting.plan(payload, builder)
        assertEquals(ShareDestination.photos, plan.saveImage.destination)
        assertEquals(ShareImageKind.wide, plan.saveImage.image)
    }
}
