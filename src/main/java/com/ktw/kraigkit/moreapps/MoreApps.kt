package com.ktw.kraigkit.moreapps

/** One app in the shared "More Apps" catalog. */
data class MoreAppsEntry(
    val applicationId: String,
    val name: String,
    val shortDescription: String = "",
)

/**
 * KraigMoreApps stand-in: a settings row + sheet only. The host hides itself and passes the
 * campaign token (`ct`) used on store links.
 */
data class MoreAppsConfig(
    val catalog: List<MoreAppsEntry>,
    val campaignToken: String,
    /** Extra ids to hide besides the host itself. */
    val excludedApplicationIds: Set<String> = emptySet(),
) {
    init {
        require(campaignToken.isNotBlank()) { "campaignToken is required" }
    }

    /** Catalog minus the host app and any explicit exclusions, order preserved. */
    fun visibleEntries(hostApplicationId: String): List<MoreAppsEntry> =
        catalog.filter { it.applicationId != hostApplicationId && it.applicationId !in excludedApplicationIds }
}
