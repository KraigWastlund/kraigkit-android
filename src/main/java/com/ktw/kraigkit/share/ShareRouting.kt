package com.ktw.kraigkit.share

/**
 * [A25] What the host shares (iOS `SharePayload`): its own copy, the App Link path, and which
 * of its cards exist. The host draws the cards; the kit only routes them.
 */
data class SharePayload(
    /** Share-sheet preview title and mail subject. */
    val title: String,
    /** The text; the kit adds " — <link>". */
    val caption: String,
    /** App Link path (and its own query), e.g. `/game/challenge?score=12`. */
    val path: String,
    /** Description of the card image(s). */
    val altText: String,
    /** The wide (1.91:1) card. */
    val hasWideCard: Boolean,
    /** The 9:16 card for Stories / TikTok; without one they get the wide card. */
    val hasVerticalCard: Boolean = false,
    val campaign: ShareCampaign = ShareCampaign.PerDestination(),
)

enum class ShareImageKind { wide, vertical, none }

/** One target's share: its destination, text (caption — link with that destination's `ct`), and card. */
data class ShareContent(val destination: ShareDestination, val text: String, val image: ShareImageKind)

/**
 * The whole share for Android's share sheet: the [default] intent (any app the kit doesn't know,
 * and the sheet's own Copy), per-package replacements ([byPackage], Android's
 * `EXTRA_REPLACEMENT_EXTRAS`), and the Save Image action ([saveImage]).
 */
data class SharePlan(
    val title: String,
    val altText: String,
    val default: ShareContent,
    val byPackage: Map<String, ShareContent>,
    val saveImage: ShareContent,
)

/** Package names of well-known share targets → destination (only for `ct` and the card choice). */
data class ShareTargets(val packages: Map<String, ShareDestination>) {
    fun destination(packageName: String?): ShareDestination = packageName?.let { packages[it] } ?: ShareDestination.other

    companion object {
        val known = ShareTargets(
            buildMap {
                listOf("com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms")
                    .forEach { put(it, ShareDestination.messages) }
                put("com.instagram.android", ShareDestination.instagramStories)
                put("com.facebook.katana", ShareDestination.facebookStories)
                listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill").forEach { put(it, ShareDestination.tiktok) }
                put("com.twitter.android", ShareDestination.x)
                put("com.instagram.barcelona", ShareDestination.threads)
                listOf("com.whatsapp", "com.whatsapp.w4b").forEach { put(it, ShareDestination.whatsApp) }
                listOf(
                    "com.google.android.gm", "com.microsoft.office.outlook",
                    "com.samsung.android.email.provider", "com.yahoo.mobile.client.android.mail",
                ).forEach { put(it, ShareDestination.mail) }
                put("com.Slack", ShareDestination.slack)
                put("com.google.android.apps.photos", ShareDestination.photos)
            },
        )
    }
}

/** iOS `ShareRouting` for Android's one-intent share sheet. */
object ShareRouting {
    /** Stories and TikTok take the 9:16 card (iOS `verticalImage`). */
    private val verticalDestinations = setOf(ShareDestination.instagramStories, ShareDestination.facebookStories, ShareDestination.tiktok)

    fun imageKind(destination: ShareDestination, payload: SharePayload): ShareImageKind = when {
        destination in verticalDestinations && payload.hasVerticalCard -> ShareImageKind.vertical
        payload.hasWideCard -> ShareImageKind.wide
        payload.hasVerticalCard -> ShareImageKind.vertical
        else -> ShareImageKind.none
    }

    fun content(destination: ShareDestination, payload: SharePayload, builder: ShareLinkBuilder): ShareContent =
        ShareContent(
            destination,
            builder.textFallback(payload.caption, payload.path, destination, payload.campaign),
            imageKind(destination, payload),
        )

    fun plan(payload: SharePayload, builder: ShareLinkBuilder, targets: ShareTargets = ShareTargets.known): SharePlan =
        SharePlan(
            title = payload.title,
            altText = payload.altText,
            default = content(ShareDestination.other, payload, builder),
            byPackage = targets.packages.mapValues { (_, destination) -> content(destination, payload, builder) },
            saveImage = content(ShareDestination.photos, payload, builder).let {
                if (payload.hasWideCard) it.copy(image = ShareImageKind.wide) else it
            },
        )
}
