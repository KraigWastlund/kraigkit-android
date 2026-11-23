package com.ktw.kraigkit.whatsnew

/**
 * KraigWhatsNew stand-in: show once per `major.minor` version that has notes.
 * Notes are the host's (already localized) strings.
 */
data class WhatsNewConfig(
    /** Keyed by `major.minor`, e.g. "1.2". */
    val notesByVersion: Map<String, List<String>> = emptyMap(),
) {
    init {
        require(notesByVersion.keys.all { it.matches(Regex("""\d+\.\d+""")) }) {
            "What's New keys must be major.minor: ${notesByVersion.keys}"
        }
    }
}

interface WhatsNewPresenter {
    /** Notes to show now, or `null` if already shown for this major.minor or there are none. */
    fun notesToShow(versionName: String): List<String>?
    fun markShown(versionName: String)
}
