package com.ktw.kraigkit.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** [A25] the kit writes and saves only its own, plainly named card files. */
class ShareFileNamesTest {
    @Test
    fun namesAreSafe() {
        assertEquals("score-wide", ShareFileNames.safe("score-wide"))
        assertEquals("a_b_c.png", ShareFileNames.safe("a/b c.png"))
        assertEquals("card", ShareFileNames.safe("..."))
        assertEquals(64, ShareFileNames.safe("x".repeat(100)).length)
    }

    @Test
    fun saveImageOnlyCopiesFilesInsideTheShareDirectory() {
        val root = Files.createTempDirectory("kit").toFile()
        val dir = File(root, ShareSheet.directoryName).apply { mkdirs() }
        assertTrue(ShareFileNames.isInside(File(dir, "card.png"), dir))
        assertFalse(ShareFileNames.isInside(File(dir, "../secret.txt"), dir))
        assertFalse(ShareFileNames.isInside(File(root, "other/card.png"), dir))
        root.deleteRecursively()
    }
}
