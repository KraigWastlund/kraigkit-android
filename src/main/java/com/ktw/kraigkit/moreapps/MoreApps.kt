package com.ktw.kraigkit.moreapps

import com.ktw.kraigkit.share.ShareCampaign
import com.ktw.kraigkit.share.StoreFallback

/**
 * One of the developer's apps (iOS KraigMoreApps `MoreApp`). The kit ships **no catalog**: the host
 * passes every entry, with only the ids and copy it has confirmed.
 *
 * A row opens, in order: the installed app ([applicationId]), its Play listing ([applicationId]),
 * its App Store listing ([appStoreId], the iOS fallback, unless the host turns it off with
 * [MoreAppsConfig.allowsAppStoreFallback]), or nothing (a stub with no button).
 */
data class MoreApp(
    val name: String,
    /** Short name in the campaign token, such as `alpha` in `alpha-moreapps`. */
    val slug: String,
    /** Bundled short description; empty shows none until the live store sends one. */
    val tagline: String = "",
    /** Android application id on Google Play. Null = not on Play (or not confirmed yet). */
    val applicationId: String? = null,
    /** Numeric App Store id (a leading `id` is accepted). Used for the iOS fallback and the live lookup. */
    val appStoreId: String? = null,
    /** iOS bundle id. iOS hides the running app by bundle id, so a match with the host id hides it too. */
    val bundleIdentifier: String? = null,
) {
    /** Stable row id: the Play id, else the iOS bundle id, else the slug. */
    val id: String get() = applicationId ?: bundleIdentifier ?: slug

    /** True when this entry is the app with [hostApplicationId] (by Play id or iOS bundle id). */
    fun isApp(hostApplicationId: String): Boolean =
        applicationId == hostApplicationId || bundleIdentifier == hostApplicationId
}

/** iOS `MoreAppsCatalog.entries`, minus the built-in list: the host's apps in order, the host hidden. */
object MoreAppsCatalog {
    /** [apps] in order; a later entry with the same [MoreApp.id] replaces the earlier one in its place. */
    fun entries(apps: List<MoreApp>, hiding: String?, excluded: Set<String> = emptySet()): List<MoreApp> {
        val byId = LinkedHashMap<String, MoreApp>()
        for (app in apps) byId[app.id] = app
        return byId.values.filter { app ->
            (hiding == null || !app.isApp(hiding)) && excluded.none { app.isApp(it) }
        }
    }
}

/**
 * KraigMoreApps stand-in config: a Settings row + sheet only, never a banner. The host supplies the
 * catalog, its campaign token (`ct`), and is hidden from its own list.
 */
data class MoreAppsConfig(
    val catalog: List<MoreApp>,
    val campaignToken: String,
    /** Extra ids to hide besides the host itself. */
    val excludedApplicationIds: Set<String> = emptySet(),
    /** Store campaign provider token (`pt`); null until the host has one. */
    val providerToken: String? = null,
    /**
     * True (default): an entry with no Play id is listed and opens its App Store listing. False: a
     * Play-only host; entries with no Play id are not listed and no App Store link is ever built.
     */
    val allowsAppStoreFallback: Boolean = true,
) {
    init {
        require(campaignToken.isNotBlank()) { "campaignToken is required" }
    }

    /** Catalog minus the host app and any explicit exclusions, order preserved. */
    fun visibleEntries(hostApplicationId: String): List<MoreApp> =
        MoreAppsCatalog.entries(catalog, hiding = hostApplicationId, excluded = excludedApplicationIds)
            .filter { allowsAppStoreFallback || it.playApplicationId != null }

    /** Whether the host's More Apps row has anything to open (no row means no empty sheet). */
    fun hasVisibleEntries(hostApplicationId: String): Boolean = visibleEntries(hostApplicationId).isNotEmpty()
}

/** The trimmed Play id, or null when there is none (blank counts as none). */
val MoreApp.playApplicationId: String? get() = applicationId?.trim()?.takeIf { it.isNotEmpty() }

/** iOS `MoreAppsCampaign`: `ct` for a More Apps store view. `alpha` becomes `alpha-moreapps`. */
object MoreAppsCampaign {
    fun token(sourceSlug: String): String {
        val slug = ShareCampaign.sanitize(sourceSlug.lowercase()) ?: "app"
        return ShareCampaign.sanitize("$slug-moreapps") ?: "moreapps"
    }

    /** [sourceSlug] when usable; else the last catalog entry for the source app; else the id's last piece. */
    fun token(sourceApplicationId: String, catalog: List<MoreApp>, sourceSlug: String? = null): String {
        if (sourceSlug != null && ShareCampaign.sanitize(sourceSlug) != null) return token(sourceSlug)
        catalog.lastOrNull { it.isApp(sourceApplicationId) }?.let { return token(it.slug) }
        return token(sourceApplicationId.split('.').lastOrNull() ?: "app")
    }
}

/** Which store a listing is in. */
enum class MoreAppsStore { play, appStore }

/** Where a row tap goes. */
sealed class MoreAppsTarget {
    /** The app is installed: launch it. */
    data class LaunchApp(val applicationId: String) : MoreAppsTarget()

    /** A store listing URL carrying `ct` (Play: inside `referrer`; App Store: a query item). */
    data class StoreListing(val store: MoreAppsStore, val url: String) : MoreAppsTarget()
}

/** The row's button word (iOS Open / View); [none] for a stub with nowhere to go. */
enum class MoreAppsAction { open, view, none }

/** iOS `MoreAppsOpening`: the installed app, else the store listing with the campaign. */
object MoreAppsOpening {
    fun target(
        app: MoreApp,
        campaignToken: String,
        isInstalled: (String) -> Boolean,
        providerToken: String? = null,
        /** False for a Play-only host ([MoreAppsConfig.allowsAppStoreFallback]): never an App Store link. */
        allowsAppStoreFallback: Boolean = true,
    ): MoreAppsTarget? {
        val items = buildList {
            providerToken?.trim()?.takeIf { it.isNotEmpty() }?.let { add("pt" to it) }
            add("ct" to campaignToken)
        }
        val playId = app.playApplicationId
        if (playId != null) {
            if (isInstalled(playId)) return MoreAppsTarget.LaunchApp(playId)
            StoreFallback.playStore(playId).url(items)?.let { return MoreAppsTarget.StoreListing(MoreAppsStore.play, it) }
        }
        if (!allowsAppStoreFallback) return null
        val appStoreId = app.appStoreId?.let(AppStoreArtworkLookup::numericID) ?: return null
        return StoreFallback.appStore(appStoreId).url(items)?.let { MoreAppsTarget.StoreListing(MoreAppsStore.appStore, it) }
    }

    fun action(app: MoreApp, isInstalled: (String) -> Boolean, allowsAppStoreFallback: Boolean = true): MoreAppsAction =
        when (target(app, "x", isInstalled, allowsAppStoreFallback = allowsAppStoreFallback)) {
            is MoreAppsTarget.LaunchApp -> MoreAppsAction.open
            is MoreAppsTarget.StoreListing -> MoreAppsAction.view
            null -> MoreAppsAction.none
        }
}

/** iOS `MoreAppsDisplay`: text chosen for one row field. Host text wins, then the live store, then bundled. */
object MoreAppsDisplay {
    fun preferred(hostOverride: String?, live: String?, bundled: String): String {
        hostOverride?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        live?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return bundled
    }

    /** Genre, then stars when the store sent both a rating and a count of at least 1. */
    fun caption(genre: String?, rating: Double?, ratingCount: Int?): String? {
        val parts = buildList {
            genre?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            if (rating != null && ratingCount != null && ratingCount >= 1) {
                add("★ " + String.format(java.util.Locale.US, "%.1f", rating))
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    /** The kit's localized genre for a known App Store `primaryGenreId`, else the store's own name. */
    fun genreCaption(id: Int?, fallbackName: String?, rating: Double?, ratingCount: Int?, genreName: (Int) -> String?): String? =
        caption(id?.let(genreName) ?: fallbackName, rating, ratingCount)
}

/** The App Store genre ids the kit names (iOS `MoreAppsCopy.genreName(id:)`); see [MoreAppsCopy.genreRes]. */
object MoreAppsCopy {
    val genreIds: Set<Int> = setOf(6014, 6010, 6003, 6004, 6016, 6002, 6012, 6013, 6011, 6007)
}

object MoreAppsIcons {
    fun monogram(name: String): String = name.trim().firstOrNull()?.uppercase() ?: "?"
}

/** iOS `MoreAppsLayout` (pt == dp). */
object MoreAppsLayout {
    const val horizontalPadding = 24.0
    const val verticalPadding = 16.0
    const val rowSpacing = 12.0
    const val contentSpacing = 12.0
    const val iconSize = 60.0
    /** About 22.37% of the icon, matching an app icon's corner. */
    const val iconCornerFactor = 0.2237
    const val rowCornerRadius = 16.0

    fun iconCornerRadius(side: Double): Double = side * iconCornerFactor
}
