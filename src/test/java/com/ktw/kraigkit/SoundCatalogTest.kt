package com.ktw.kraigkit

import com.ktw.kraigkit.sound.SoundCatalog
import com.ktw.kraigkit.sound.SoundEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sound player's bookkeeping: missing files are reported, never replaced. */
class SoundCatalogTest {
    @Test
    fun missingFilesAreListedInTheSummary() {
        val catalog = SoundCatalog(listOf("a", "b", "c", "a"))
        assertEquals(listOf("a", "b", "c"), catalog.requested)
        catalog.markLoaded("a")
        catalog.markMissing("b")
        catalog.markMissing("b")
        catalog.markLoaded("c")
        assertTrue(catalog.isLoaded("a"))
        assertFalse(catalog.isLoaded("b"))
        assertEquals(listOf("b"), catalog.missingNames)
        assertEquals("audio: 2 of 3 sounds loaded, missing: b", catalog.summary())
    }

    @Test
    fun aCompleteSetHasAPlainSummary() {
        val catalog = SoundCatalog(listOf("x"))
        catalog.markLoaded("x")
        assertEquals("audio: 1 of 1 sounds loaded", catalog.summary())
    }

    @Test
    fun assetPaths() {
        assertEquals("sounds/hit1.wav", SoundCatalog.assetPath("sounds", "hit1"))
        assertEquals("hit1.wav", SoundCatalog.assetPath("", "hit1"))
    }

    @Test
    fun theSilentEngineDoesNothing() {
        SoundEngine.Silent.play("a", 1f)
        SoundEngine.Silent.playExclusive("c", "a", 1f)
        SoundEngine.Silent.stopExclusive("c")
    }
}
