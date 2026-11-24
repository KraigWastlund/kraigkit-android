package com.ktw.kraigkit

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the app-agnostic rule: nothing under kraigkit/src/main may mention the host app.
 * Gradle runs module unit tests with the module directory as the working directory.
 */
class AppAgnosticSourceTest {

    private val forbidden = listOf(
        "com.ktw.boing",
        "Boing",
        "boing",
        "GameTuning",
        "BoingPalette",
    )

    @Test
    fun mainSourcesNeverMentionAHostApp() {
        val main = File("src/main")
        assertTrue("run from the :kraigkit module dir; missing ${main.absolutePath}", main.isDirectory)
        val offenders = main.walkTopDown()
            .filter { it.isFile }
            .flatMap { file ->
                val text = file.readText()
                forbidden.filter { text.contains(it) }.map { "${file.path}: $it" }
            }
            .toList()
        assertTrue("Host-app references in :kraigkit: $offenders", offenders.isEmpty())
    }

    @Test
    fun kitTestsUseDummyProductIdsNeverTheHostsTips() {
        // [A24]: the kit's consumable tests use dummy ids; the host's real ids live in :app.
        val test = File("src/test")
        val offenders = test.walkTopDown()
            .filter { it.isFile && it.name != "AppAgnosticSourceTest.kt" }
            .filter { it.readText().contains("com.ktw.boing.") }
            .map { it.path }
            .toList()
        assertTrue("Host product ids in :kraigkit tests: $offenders", offenders.isEmpty())
    }
}
