package com.ktw.kraigkit

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [A32] The standalone repo is app-agnostic as a whole tree, not just `src/main`: no host package, no
 * host tuning type, no host display name in any source, resource, build script or doc. The tokens are
 * assembled here so this file does not trip its own scan.
 */
class KitTreeAppAgnosticTest {

    private val host = "Bo" + "ing"
    private val hostPackage = "com.ktw." + host.lowercase()
    private val hostTuning = "Game" + "Tuning"
    private val hostDisplayName = "$host..."

    /** The guard tests name the host on purpose (they are the scans). */
    private val guardTests = setOf("AppAgnosticSourceTest.kt", "KitStringsTest.kt", "KitTreeAppAgnosticTest.kt")

    @Test
    fun treeHasNoHostPackageTuningOrDisplayName() {
        val offenders = KitRepoFiles.textFiles()
            .filter { it.name !in guardTests }
            .flatMap { file ->
                val text = file.readText()
                listOf(hostPackage, hostTuning, hostDisplayName)
                    .filter { text.contains(it) }
                    .map { "${KitRepoFiles.relative(file)}: $it" }
            }
        assertTrue("Host references in kraigkit-android: $offenders", offenders.isEmpty())
    }

    @Test
    fun treeNeverNamesTheFirstHostAtAll() {
        // Stricter than the acceptance grep: the first host's name appears nowhere outside the guard tests.
        val offenders = KitRepoFiles.textFiles()
            .filter { it.name !in guardTests }
            .filter { it.readText().contains(host, ignoreCase = true) }
            .map { KitRepoFiles.relative(it) }
        assertTrue("First host named in kraigkit-android: $offenders", offenders.isEmpty())
    }

    @Test
    fun scanCoversTheWholeTree() {
        val paths = KitRepoFiles.textFiles().map { KitRepoFiles.relative(it) }.toSet()
        for (expected in listOf("README.md", "build.gradle.kts", "settings.gradle.kts",
                "src/main/AndroidManifest.xml", "src/main/res/values/strings_kraigkit.xml",
                "src/main/java/com/ktw/kraigkit/KraigKitConfig.kt")) {
            assertTrue("scan misses $expected (saw ${paths.size} files)", expected in paths)
        }
    }
}
