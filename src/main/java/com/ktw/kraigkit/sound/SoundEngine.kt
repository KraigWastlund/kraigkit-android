package com.ktw.kraigkit.sound

/**
 * A preloaded sound-effect player (the iOS host apps' `SoundPlayer`: one engine, a small pool of
 * voices, sounds keyed by file name). The host decides *what* plays and when; this only plays.
 * Calls never block the caller on audio work, and an unknown or unloaded name plays nothing.
 */
interface SoundEngine {
    /**
     * Plays [name] on the shared voice pool at [volume] (0…1) and playback [rate] (1 = as
     * recorded; pitch and length change together). When every voice is busy, the oldest voice
     * of the lowest [priority] is reused.
     */
    fun play(name: String, volume: Float, rate: Float = 1f, priority: Int = 1)

    /**
     * Plays [name] on [channel]'s own voice, cutting off whatever that channel is still playing
     * (a sample/preview button). Never steals a pool voice's sound.
     */
    fun playExclusive(channel: String, name: String, volume: Float)

    /** Stops whatever [channel] is playing. */
    fun stopExclusive(channel: String)

    /** Plays nothing (the default until a host attaches a real engine; tests). */
    object Silent : SoundEngine {
        override fun play(name: String, volume: Float, rate: Float, priority: Int) = Unit
        override fun playExclusive(channel: String, name: String, volume: Float) = Unit
        override fun stopExclusive(channel: String) = Unit
    }
}

/**
 * Which names [SoundEngine]'s loader found, and which it could not (reported, never replaced by a
 * synthesized stand-in). Pure bookkeeping, so it is testable on the JVM.
 */
class SoundCatalog(requested: List<String>) {
    val requested: List<String> = requested.distinct()

    private val loaded = mutableSetOf<String>()
    private val missing = mutableListOf<String>()

    /** Names that were asked for but are missing or unreadable, in request order. */
    val missingNames: List<String> get() = missing.toList()

    fun markLoaded(name: String) {
        loaded += name
    }

    fun markMissing(name: String) {
        if (name !in missing) missing += name
    }

    fun isLoaded(name: String): Boolean = name in loaded

    /** One summary line for the log, e.g. `audio: 78 of 79 sounds loaded, missing: wall`. */
    fun summary(): String {
        val base = "audio: ${requested.size - missing.size} of ${requested.size} sounds loaded"
        return if (missing.isEmpty()) base else "$base, missing: ${missing.joinToString()}"
    }

    companion object {
        /** The asset path of [name] in [directory] (e.g. `sounds/hit1.wav`). */
        fun assetPath(directory: String, name: String, extension: String = "wav"): String =
            if (directory.isEmpty()) "$name.$extension" else "$directory/$name.$extension"
    }
}
