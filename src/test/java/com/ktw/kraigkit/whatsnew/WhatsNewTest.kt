package com.ktw.kraigkit.whatsnew

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * iOS KraigWhatsNew `WhatsNewTracker` + the host's launch decision (Boing `BoingWhatsNew`, #58 / #69),
 * with a fake store, fake versions and a fake notes table: nothing here knows any host app.
 */
class WhatsNewTest {
    private val store = MemoryWhatsNewStore()

    private val sample = listOf(
        WhatsNewItem(id = "alpha", title = "Alpha", detail = "First"),
        WhatsNewItem(id = "beta", title = "Beta"),
    )

    /** A notes table where only 1.1 has notes (1.0 has none). */
    private val notes1_1: (String) -> List<WhatsNewItem> = { if (it == "1.1") sample else emptyList() }

    /** One app launch: resolve, then present on a screen that is safe; returns what showed. */
    private fun launch(
        version: String,
        notes: (String) -> List<WhatsNewItem> = notes1_1,
        showsOnFirstInstall: Boolean = false,
    ): List<WhatsNewItem>? {
        val whatsNew = WhatsNew(store, version, notes, showsOnFirstInstall = showsOnFirstInstall)
        whatsNew.resolveAtLaunch()
        val shown = whatsNew.presentIfSafe(safeToPresent = true)
        assertNull(whatsNew.pending)
        return shown
    }

    // Versions

    @Test
    fun comparesDottedNumericVersions() {
        assertEquals(0, WhatsNewVersion.compare("1.2", "1.2.0"))
        assertTrue(WhatsNewVersion.compare("1.10", "1.9") > 0)
        assertTrue(WhatsNewVersion.compare("1.0", "1.1") < 0)
        assertTrue(WhatsNewVersion.compare("2", "1.9.9") > 0)
        assertEquals(0, WhatsNewVersion.compare("", ""))
    }

    @Test
    fun majorMinor() {
        assertEquals("1.1", WhatsNewVersion.majorMinor("1.1"))
        assertEquals("1.1", WhatsNewVersion.majorMinor("1.1.3"))
        assertEquals("2.0", WhatsNewVersion.majorMinor("2"))
        assertEquals("1.0", WhatsNewVersion.majorMinor(" 1.0 "))
    }

    @Test
    fun trackerOccasions() {
        assertEquals(WhatsNewOccasion.FirstInstall("1.0"), WhatsNewTracker(store, "1.0").peek())
        store.setLastSeenVersion("1.0")
        assertEquals(WhatsNewOccasion.SameVersion("1.0"), WhatsNewTracker(store, "1.0").peek())
        assertEquals(WhatsNewOccasion.Upgrade("1.0", "1.1"), WhatsNewTracker(store, "1.1").peek())
        assertEquals(WhatsNewOccasion.Downgrade("1.0", "0.9"), WhatsNewTracker(store, "0.9").peek())
        assertTrue(WhatsNewOccasion.Upgrade("1.0", "1.1").shouldShow)
        assertFalse(WhatsNewOccasion.FirstInstall("1.0").shouldShow)
        assertFalse(WhatsNewOccasion.Downgrade("1.1", "1.0").shouldShow)
    }

    @Test
    fun blankVersionIsNeverRecorded() {
        WhatsNewTracker(store, "  ").markSeen()
        assertNull(store.lastSeenVersion())
    }

    // The launch decision (issue's required tests)

    @Test
    fun oneZeroWithEmptyNotesDoesNotShowAndRecordsOneZero() {
        assertNull(launch("1.0"))
        assertEquals("1.0", store.lastSeenVersion())
        assertNull(launch("1.0"))
        assertEquals("1.0", store.lastSeenVersion())
    }

    @Test
    fun upgradeFromOneZeroToOneOneWithNotesShowsOnce() {
        assertNull(launch("1.0"))
        assertEquals(listOf("alpha", "beta"), launch("1.1")?.map { it.id })
        assertEquals("1.1", store.lastSeenVersion())
        assertNull("second launch", launch("1.1"))
        assertNull(launch("1.1"))
    }

    @Test
    fun freshInstallOfOneOneWithNotes() {
        // iOS (and the host default): a fresh install never shows notes, it records the version.
        assertNull(launch("1.1"))
        assertEquals("1.1", store.lastSeenVersion())
        assertNull(launch("1.1"))
    }

    @Test
    fun freshInstallOfOneOneShowsOnceWhenTheHostAsks() {
        assertEquals(sample, launch("1.1", showsOnFirstInstall = true))
        assertNull(launch("1.1", showsOnFirstInstall = true))
        // ...but never a version without notes.
        val other = MemoryWhatsNewStore()
        val whatsNew = WhatsNew(other, "1.0", notes1_1, showsOnFirstInstall = true)
        whatsNew.resolveAtLaunch()
        assertNull(whatsNew.pending)
        assertEquals("1.0", other.lastSeenVersion())
    }

    @Test
    fun downgradeFromOneOneSeenToOneZeroDoesNotShowAndRecordsOneZero() {
        store.setLastSeenVersion("1.1")
        assertNull("a downgrade never shows any notes", launch("1.0", notes = { sample }))
        assertEquals("1.0", store.lastSeenVersion())
        // The real 1.1 is an update again.
        assertEquals(sample, launch("1.1"))
    }

    @Test
    fun bugFixUpdateWithinAMajorMinorDoesNotRepeat() {
        store.setLastSeenVersion("1.1")
        assertNull(launch("1.1.1"))
        assertEquals("1.1.1", store.lastSeenVersion())
        store.setLastSeenVersion("1.0")
        assertNotNull("1.0 straight to 1.1.1 shows 1.1's notes", launch("1.1.1"))
    }

    @Test
    fun versionWithoutNotesIsRememberedSoTheNextIsAnUpdate() {
        store.setLastSeenVersion("1.1")
        assertNull(launch("1.2"))
        assertEquals("1.2", store.lastSeenVersion())
    }

    @Test
    fun notesAreLookedUpByMajorMinor() {
        val asked = mutableListOf<String>()
        store.setLastSeenVersion("1.0")
        WhatsNew(store, "1.1.4", { asked += it; emptyList() }).resolveAtLaunch()
        assertEquals(listOf("1.1"), asked)
    }

    // Safe to present

    @Test
    fun notSafeDoesNotShowAndDoesNotMarkSeen() {
        store.setLastSeenVersion("1.0")
        val whatsNew = WhatsNew(store, "1.1", notes1_1)
        whatsNew.resolveAtLaunch()
        assertNull(whatsNew.presentIfSafe(safeToPresent = false)) // balls flying / game over / another sheet
        assertNull(whatsNew.presentIfSafe(safeToPresent = false))
        assertEquals("1.0", store.lastSeenVersion())
        assertEquals(sample, whatsNew.pending)
        // The app closed before a safe moment: still owed next launch.
        assertEquals(sample, launch("1.1"))
    }

    @Test
    fun markedSeenWhenItAppearsAndOnlyOnce() {
        store.setLastSeenVersion("1.0")
        val whatsNew = WhatsNew(store, "1.1", notes1_1)
        whatsNew.resolveAtLaunch()
        assertEquals(sample, whatsNew.presentIfSafe(safeToPresent = true))
        assertEquals("1.1", store.lastSeenVersion())
        assertNull(whatsNew.presentIfSafe(safeToPresent = true))
    }

    @Test
    fun resolveRunsOncePerInstance() {
        store.setLastSeenVersion("1.0")
        val whatsNew = WhatsNew(store, "1.1", notes1_1)
        assertEquals(WhatsNewOccasion.Upgrade("1.0", "1.1"), whatsNew.resolveAtLaunch())
        assertEquals(sample, whatsNew.presentIfSafe(true))
        // A recreated screen asks again: same launch, nothing new owed.
        whatsNew.resolveAtLaunch()
        assertNull(whatsNew.pending)
    }

    @Test
    fun forceUsesTheVersionsNotesOrTheSample() {
        store.setLastSeenVersion("1.0")
        val none = WhatsNew(store, "1.0", notes1_1)
        none.resolveAtLaunch()
        none.force(sample = sample.take(1))
        assertEquals(sample.take(1), none.presentIfSafe(true))
        val some = WhatsNew(MemoryWhatsNewStore("1.1"), "1.1", notes1_1)
        some.resolveAtLaunch()
        some.force(sample = emptyList())
        assertEquals(sample, some.pending)
    }

    @Test
    fun forcedStillWaitsForASafeMoment() {
        val whatsNew = WhatsNew(store, "1.0", notes1_1)
        whatsNew.resolveAtLaunch()
        whatsNew.force(sample)
        assertNull(whatsNew.presentIfSafe(false))
        assertEquals(sample, whatsNew.presentIfSafe(true))
    }

    // Config / looks (supplied by the caller)

    @Test
    fun configNotesComeFromTheHost() {
        val config = WhatsNewConfig(notesByVersion = mapOf("2.3" to sample))
        assertEquals(sample, config.notesFor("2.3.9"))
        assertTrue(config.notesFor("2.4").isEmpty())
        assertTrue(WhatsNewConfig().notesFor("1.0").isEmpty())
        assertFalse(WhatsNewConfig().showsOnFirstInstall)
    }

    @Test(expected = IllegalArgumentException::class)
    fun configKeysMustBeMajorMinor() {
        WhatsNewConfig(notesByVersion = mapOf("2.3.1" to sample))
    }

    @Test
    fun versionBadgeFormatTakesTheNameFromTheCaller() {
        assertEquals("Dummy 1.0", WhatsNewVersion.badge(appName = "Dummy", version = "1.0.7"))
        assertEquals("Other 2.0", WhatsNewVersion.badge(appName = "Other", version = "2"))
    }

    @Test
    fun defaultStyleHasNoHostColors() {
        val style = WhatsNewStyle()
        assertNull(style.tint)
        assertNull(style.background)
        assertNull(style.foreground)
        assertNull(style.secondary)
        assertNull(style.rowBackground)
        assertNull(style.versionBadgeForeground)
        assertNull(style.versionBadgeBackground)
        assertEquals(28.0, style.iconWidth, 0.0)
        // Rows fall back to the sheet's background, as the iOS kit's `rowBackground(for:)`.
        assertEquals(0x123456, WhatsNewStyle(background = 0x123456).resolvedRowBackground)
        assertEquals(0x654321, WhatsNewStyle(background = 0x123456, rowBackground = 0x654321).resolvedRowBackground)
    }

    @Test
    fun sharedPreferencesStoreUsesTheHostKey() {
        assertEquals("KraigWhatsNew.lastSeenVersion", SharedPreferencesWhatsNewStore.defaultKey)
    }

    @Test
    fun theViewHasNoDoneOrCloseButton() {
        val view = File("src/main/java/com/ktw/kraigkit/whatsnew/WhatsNewView.kt").readText()
        // Nothing tappable: the host's sheet closes by swipe, scrim or Back (no Done / Close).
        assertFalse(view.contains("Button("))
        assertFalse(view.contains("clickable"))
        assertFalse(view.contains("\"Done\""))
    }
}
