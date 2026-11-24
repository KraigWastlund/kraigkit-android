package com.ktw.kraigkit

import java.io.File

/**
 * [A32] The kraigkit-android repository root. Gradle runs unit tests from the project directory, which
 * is the repo root both standalone and when a host includes this repo (a git submodule) as `:kraigkit`.
 */
internal object KitRepoFiles {
    val root: File = File(".").canonicalFile

    /** Generated or local-only paths that are never part of the tracked tree. */
    private val skippedDirs = setOf(".git", "build", ".gradle", ".kotlin", ".idea", ".cxx", "captures")
    private val textExtensions = setOf("kt", "kts", "xml", "md", "pro", "properties", "json", "txt", "toml", "gitignore", "bat", "")

    fun file(path: String): File = File(root, path)

    fun text(path: String): String = file(path).readText()

    /** Every text file in the tree (source, resources, build scripts, docs), relative paths. */
    fun textFiles(): List<File> = root.walkTopDown()
        .onEnter { it == root || it.name !in skippedDirs }
        .filter { it.isFile && it.extension in textExtensions && it.name != "local.properties" }
        .filter { it.name != "gradle-wrapper.jar" }
        .toList()

    fun relative(file: File): String = file.relativeTo(root).path
}
