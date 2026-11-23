package com.ktw.kraigkit

/**
 * Android KraigKit: app-agnostic player-facing building blocks shared by Kraig's apps.
 *
 * Everything app-specific (product ids, campaign tokens, What's New notes, catalog, Firebase
 * project, rating thresholds) comes from the host through [KraigKitConfig]. Nothing here may
 * hardcode a host app's values.
 */
object KraigKit {
    /** Version of this Android library (independent of iOS KraigKit's numbering). */
    const val VERSION: String = "0.1.0"
}
