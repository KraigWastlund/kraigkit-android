package com.ktw.kraigkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [A32] kraigkit-android is its own Gradle build (an Android library at the repo root) that a host can
 * also include as a project (`include(":kraigkit")` on a git submodule): plugin versions live only in
 * `settings.gradle.kts`, which Gradle ignores when the repo is a host's subproject.
 */
class StandaloneRepoTest {

    @Test
    fun repoRootIsAStandaloneGradleBuild() {
        val settings = KitRepoFiles.text("settings.gradle.kts")
        assertTrue(settings.contains("rootProject.name = \"kraigkit\""))
        for (plugin in listOf("com.android.library", "org.jetbrains.kotlin.android", "org.jetbrains.kotlin.plugin.compose")) {
            assertTrue("settings pins $plugin", Regex("""id\("${Regex.escape(plugin)}"\) version "[^"]+"""").containsMatchIn(settings))
        }
        assertTrue(settings.contains("google()") && settings.contains("mavenCentral()"))
        for (path in listOf("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.properties",
                "gradle/wrapper/gradle-wrapper.jar", "gradle.properties", ".gitignore")) {
            assertTrue("missing $path", KitRepoFiles.file(path).isFile)
        }
        assertTrue(KitRepoFiles.text("gradle.properties").contains("android.useAndroidX=true"))
    }

    @Test
    fun buildScriptAppliesPluginsWithoutVersionsSoAHostCanIncludeIt() {
        val build = KitRepoFiles.text("build.gradle.kts")
        assertTrue(build.contains("id(\"com.android.library\")"))
        assertFalse("versions belong in settings.gradle.kts, never in build.gradle.kts",
            Regex("""id\("[^"]+"\)\s+version""").containsMatchIn(build))
        assertTrue(build.contains("namespace = \"com.ktw.kraigkit\""))
    }

    @Test
    fun sdkLevelsMatchTheLockedDecision() {
        val build = KitRepoFiles.text("build.gradle.kts")
        assertEquals("36", Regex("""compileSdk = (\d+)""").find(build)?.groupValues?.get(1))
        assertEquals("26", Regex("""minSdk = (\d+)""").find(build)?.groupValues?.get(1))
    }

    @Test
    fun noPublishingNoCi() {
        // Private repo, consumed from source: no Maven publishing, no signing, no GitHub Actions or other CI.
        val scripts = listOf("build.gradle.kts", "settings.gradle.kts").joinToString("\n") { KitRepoFiles.text(it) }
        for (token in listOf("maven-publish", "publishing {", "signing {", "com.vanniktech", "nexus")) {
            assertFalse("found $token", scripts.contains(token))
        }
        for (ci in listOf(".github/workflows", ".gitlab-ci.yml", ".circleci", "bitrise.yml", "codemagic.yaml")) {
            val f = KitRepoFiles.file(ci)
            assertFalse("CI config found: $ci", f.exists() && f.walkTopDown().any { it.isFile })
        }
    }

    @Test
    fun gitignoreKeepsBuildOutputAndLocalSdkPathOut() {
        val ignore = KitRepoFiles.text(".gitignore").lines().map { it.trim() }
        for (entry in listOf("build/", ".gradle/", "local.properties", ".kotlin/")) {
            assertTrue("missing $entry in .gitignore", entry in ignore)
        }
    }

    @Test
    fun readmeHasTheModuleMapAndHostConfig() {
        val readme = KitRepoFiles.text("README.md")
        for (area in listOf("Logging", "Crashlytics", "Firebase", "App Check", "Feedback", "Billing", "Share",
                "Rating", "What's New", "More Apps")) {
            assertTrue("README module map lacks $area", readme.contains(area))
        }
        for (pkg in listOf("logging", "crashlytics", "firebase", "appcheck", "feedback", "store", "share",
                "rating", "whatsnew", "moreapps", "haptics", "sound")) {
            assertTrue("README lacks package $pkg", readme.contains("`$pkg`"))
            assertTrue("no package dir $pkg", KitRepoFiles.file("src/main/java/com/ktw/kraigkit/$pkg").isDirectory)
        }
        assertTrue(readme.contains("KraigKitConfig("))
        assertTrue(readme.contains("git submodule"))
        assertTrue(readme.contains("include(\":kraigkit\")"))
    }
}
