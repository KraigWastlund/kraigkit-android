package com.ktw.kraigkit.whatsnew

import android.content.SharedPreferences

/*
 * KraigWhatsNew (iOS KraigKit 0.3.1 `WhatsNewTracker`, `WhatsNewItem`, `WhatsNewStyle`) plus the
 * launch decision every host made on iOS: show the host's notes once per major.minor marketing
 * version that has notes, only after an update, only when the host says it is safe, and mark them
 * seen when they appear. The kit supplies no notes, names, strings or colors: the host passes them.
 */

/**
 * A row's icon as vector path data (the Android stand-in for an SF Symbol name): one or more
 * SVG path strings on a [viewportWidth] × [viewportHeight] canvas, tinted by the row.
 */
data class WhatsNewIcon(
    val pathData: List<String>,
    val viewportWidth: Float = 24f,
    val viewportHeight: Float = 24f,
) {
    constructor(pathData: String, viewportWidth: Float = 24f, viewportHeight: Float = 24f) :
        this(listOf(pathData), viewportWidth, viewportHeight)

    init {
        require(pathData.isNotEmpty() && pathData.all { it.isNotBlank() }) { "What's New icon needs path data" }
    }
}

/** iOS `WhatsNewItem`: one row the host supplies (already localized). */
data class WhatsNewItem(
    val id: String,
    val title: String,
    val detail: String = "",
    val icon: WhatsNewIcon? = null,
    /** 0xRRGGBB tint for the icon; null uses [WhatsNewStyle.tint]. */
    val iconColor: Int? = null,
)

/** iOS `WhatsNewOccasion`: why this launch might show What's New. Only an upgrade shows. */
sealed interface WhatsNewOccasion {
    val shouldShow: Boolean get() = this is Upgrade

    data class FirstInstall(val version: String) : WhatsNewOccasion
    data class Upgrade(val from: String, val to: String) : WhatsNewOccasion
    data class Downgrade(val from: String, val to: String) : WhatsNewOccasion
    data class SameVersion(val version: String) : WhatsNewOccasion
}

/** iOS `WhatsNewVersion`. */
object WhatsNewVersion {
    /**
     * Compares dotted numeric versions: negative if [current] is before [previous], 0 if the same,
     * positive if after. `1.2` == `1.2.0`; `1.10` is after `1.9`.
     */
    fun compare(current: String, previous: String): Int {
        val left = components(current)
        val right = components(previous)
        for (index in 0 until maxOf(left.size, right.size)) {
            val order = compareComponent(left.getOrElse(index) { "0" }, right.getOrElse(index) { "0" })
            if (order != 0) return order
        }
        return 0
    }

    /** `1.1.3` → `1.1`, `2` → `2.0` (iOS `WhatsNewContent.majorMinor`). */
    fun majorMinor(version: String): String {
        val parts = version.trim().split('.').filter { it.isNotEmpty() }
        return (parts.take(2) + List(maxOf(0, 2 - parts.size)) { "0" }).joinToString(".")
    }

    /** The version badge above the rows: the host's name and the major.minor, e.g. "Name 1.0". */
    fun badge(appName: String, version: String): String = "$appName ${majorMinor(version)}"

    private fun components(version: String): List<String> = version.trim().split('.').filter { it.isNotEmpty() }

    private fun compareComponent(lhs: String, rhs: String): Int {
        val left = lhs.toIntOrNull()
        val right = rhs.toIntOrNull()
        return if (left != null && right != null) left.compareTo(right) else lhs.compareTo(rhs).coerceIn(-1, 1)
    }
}

/** iOS `WhatsNewVersionStoring`: the last version the host marked seen. One store (key) per app. */
interface WhatsNewVersionStoring {
    fun lastSeenVersion(): String?
    fun setLastSeenVersion(version: String?)
}

/** iOS `MemoryWhatsNewStore` (tests). */
class MemoryWhatsNewStore(private var version: String? = null) : WhatsNewVersionStoring {
    override fun lastSeenVersion(): String? = version
    override fun setLastSeenVersion(version: String?) {
        this.version = version
    }
}

/** iOS `UserDefaultsWhatsNewStore`: SharedPreferences under the host's own [key]. */
class SharedPreferencesWhatsNewStore(
    private val preferences: SharedPreferences,
    private val key: String = defaultKey,
) : WhatsNewVersionStoring {
    override fun lastSeenVersion(): String? = preferences.getString(key, null)

    override fun setLastSeenVersion(version: String?) {
        val editor = preferences.edit()
        if (version.isNullOrEmpty()) editor.remove(key) else editor.putString(key, version)
        editor.apply()
    }

    companion object {
        const val defaultKey: String = "KraigWhatsNew.lastSeenVersion"
    }
}

/** iOS `WhatsNewTracker`: remembers the last version marked seen; says what this launch is. */
class WhatsNewTracker(private val store: WhatsNewVersionStoring, currentVersion: String) {
    val currentVersion: String = currentVersion.trim()

    fun peek(): WhatsNewOccasion {
        if (currentVersion.isEmpty()) return WhatsNewOccasion.SameVersion(currentVersion)
        val seen = store.lastSeenVersion()?.trim().orEmpty()
        if (seen.isEmpty()) return WhatsNewOccasion.FirstInstall(currentVersion)
        val order = WhatsNewVersion.compare(currentVersion, seen)
        return when {
            order < 0 -> WhatsNewOccasion.Downgrade(from = seen, to = currentVersion)
            order > 0 -> WhatsNewOccasion.Upgrade(from = seen, to = currentVersion)
            else -> WhatsNewOccasion.SameVersion(currentVersion)
        }
    }

    /** Records the current version so a later launch does not show What's New again. */
    fun markSeen() {
        if (currentVersion.isNotEmpty()) store.setLastSeenVersion(currentVersion)
    }
}

/**
 * What a host tells the kit: its notes, keyed by `major.minor` (empty = no version has notes).
 * [showsOnFirstInstall] false (the iOS rule, and the default) records a fresh install's version
 * without showing anything, so the next real update shows its notes.
 */
data class WhatsNewConfig(
    val notesByVersion: Map<String, List<WhatsNewItem>> = emptyMap(),
    val showsOnFirstInstall: Boolean = false,
) {
    init {
        require(notesByVersion.keys.all { it.matches(Regex("""\d+\.\d+""")) }) {
            "What's New keys must be major.minor: ${notesByVersion.keys}"
        }
    }

    /** The notes for [version]'s major.minor, or none. */
    fun notesFor(version: String): List<WhatsNewItem> = notesByVersion[WhatsNewVersion.majorMinor(version)].orEmpty()
}

/**
 * The launch decision (the iOS host apps' What's New launch check, made app-agnostic): [resolveAtLaunch] once per
 * launch, then [presentIfSafe] whenever the host's screen might allow it. Shown at most once per
 * major.minor with notes, after an upgrade; a first install, a downgrade, a bug-fix update within
 * the same major.minor, or a version without notes records the version and shows nothing.
 *
 * [notes] is asked with the current `major.minor` and returns the host's localized rows.
 */
class WhatsNew(
    private val store: WhatsNewVersionStoring,
    currentVersion: String,
    private val notes: (majorMinor: String) -> List<WhatsNewItem>,
    private val showsOnFirstInstall: Boolean = false,
    private val log: (String) -> Unit = {},
) {
    constructor(
        store: WhatsNewVersionStoring,
        currentVersion: String,
        config: WhatsNewConfig,
        log: (String) -> Unit = {},
    ) : this(store, currentVersion, { config.notesFor(it) }, config.showsOnFirstInstall, log)

    val tracker = WhatsNewTracker(store, currentVersion)

    /** The rows still owed this launch; null when there is nothing to show. */
    var pending: List<WhatsNewItem>? = null
        private set

    private var resolved: WhatsNewOccasion? = null

    private fun currentNotes(): List<WhatsNewItem> = notes(WhatsNewVersion.majorMinor(tracker.currentVersion))

    /** Decides whether this launch owes the notes. Runs once per instance; later calls just report. */
    fun resolveAtLaunch(): WhatsNewOccasion {
        resolved?.let { return it }
        val occasion = tracker.peek()
        resolved = occasion
        val items = currentNotes()
        val owed = items.isNotEmpty() && when (occasion) {
            is WhatsNewOccasion.Upgrade -> WhatsNewVersion.majorMinor(occasion.from) != WhatsNewVersion.majorMinor(occasion.to)
            is WhatsNewOccasion.FirstInstall -> showsOnFirstInstall
            else -> false
        }
        if (owed) {
            pending = items
            log("what's new: $occasion, will show when safe")
        } else {
            pending = null
            if (occasion !is WhatsNewOccasion.SameVersion) tracker.markSeen()
            log("what's new: $occasion, not shown")
        }
        return occasion
    }

    /**
     * The host's screen is (or is not) safe to present on. When it is and rows are owed, returns
     * them and marks this version seen (it never comes back); otherwise returns null and changes nothing.
     */
    fun presentIfSafe(safeToPresent: Boolean): List<WhatsNewItem>? {
        val items = pending ?: return null
        if (!safeToPresent) return null
        pending = null
        tracker.markSeen()
        log("what's new: shown for ${tracker.currentVersion}")
        return items
    }

    /** Debug hook: owe the sheet this launch whatever was seen (this version's notes, else [sample]). */
    fun force(sample: List<WhatsNewItem>) {
        pending = currentNotes().ifEmpty { sample }.ifEmpty { null }
    }

    /** Debug hook: pretend [version] was the last one seen (call before [resolveAtLaunch]). */
    fun setLastSeenVersion(version: String?) = store.setLastSeenVersion(version)
}

/**
 * iOS `WhatsNewStyle`: the host's colors (0xRRGGBB; null = the platform default) and metrics for
 * [WhatsNewView]. The kit picks no app's tint or background.
 */
data class WhatsNewStyle(
    val tint: Int? = null,
    /** Sheet background. */
    val background: Int? = null,
    val foreground: Int? = null,
    val secondary: Int? = null,
    /** Row fill; null uses [background]. */
    val rowBackground: Int? = null,
    /** Width reserved for an item icon so titles line up (pt / dp). */
    val iconWidth: Double = 28.0,
    val versionBadgeForeground: Int? = null,
    /** Capsule behind the badge; null draws none. */
    val versionBadgeBackground: Int? = null,
    val versionBadgeBold: Boolean = false,
) {
    /** iOS `WhatsNewView.rowBackground(for:)`: a row color wins, else the sheet's background. */
    val resolvedRowBackground: Int? get() = rowBackground ?: background
}
