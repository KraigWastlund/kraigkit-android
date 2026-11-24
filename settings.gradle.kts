// kraigkit-android: KraigKit for Android as its own Gradle build (an Android library at the repo root).
// A host app can instead include this repo as a project (git submodule + `include(":kraigkit")`); Gradle
// then ignores this file and the host's root build supplies the plugins. So plugin versions are pinned
// here only, never in build.gradle.kts. Keep them in step with the hosts (AGP 8.10.1, Kotlin 2.1.10).
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.library") version "8.10.1"
        id("org.jetbrains.kotlin.android") version "2.1.10"
        id("org.jetbrains.kotlin.plugin.compose") version "2.1.10"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "kraigkit"
